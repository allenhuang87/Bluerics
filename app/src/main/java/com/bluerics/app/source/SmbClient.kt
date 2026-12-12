package com.bluerics.app.source

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * SMB2/SMB3 reader built on smbj. One instance serves one [SmbSourceConfig].
 *
 * An anonymous source first tries a true anonymous SMB session and then falls back to the
 * Guest account, which is what most passwordless Windows shares expect. Other sources use
 * normal NTLM username/password authentication.
 *
 * The connection is opened lazily and reused until [close] is called.
 */
class SmbClient(
    private val config: SmbSourceConfig,
    private val password: String?,
) : SmbFileReader {

    private val lock = Any()
    private var connection: Connection? = null
    private var session: Session? = null
    private var share: DiskShare? = null

    private val client: SMBClient by lazy {
        SMBClient(
            SmbConfig.builder()
                .withDialects(SMB2Dialect.SMB_2_0_2, SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_3_1_1)
                .withTimeout(20, TimeUnit.SECONDS)
                .withSoTimeout(20, TimeUnit.SECONDS)
                .withSigningRequired(false)
                .build()
        )
    }

    /** Authentication choices for this source, tried in order. */
    private fun authenticationContexts(): List<AuthenticationContext> =
        if (config.anonymous) {
            listOf(AuthenticationContext.anonymous(), AuthenticationContext.guest())
        } else {
            listOf(
                AuthenticationContext(
                    config.username.ifBlank { "guest" },
                    password.orEmpty().toCharArray(),
                    null,
                )
            )
        }

    private fun ensureConnected(): DiskShare {
        synchronized(lock) {
            val existing = share
            if (existing != null && existing.isConnected) return existing
            closeQuietly()

            var lastError: Exception? = null
            for (auth in authenticationContexts()) {
                var conn: Connection? = null
                var sess: Session? = null
                var disk: DiskShare? = null
                try {
                    conn = client.connect(config.host, config.port)
                    sess = conn.authenticate(auth)
                    disk = sess.connectShare(config.share) as? DiskShare
                        ?: throw SmbException("Share \"${config.share}\" is not a disk share")
                    connection = conn
                    session = sess
                    share = disk
                    return disk
                } catch (e: Exception) {
                    lastError = e
                    // A failed anonymous/Guest attempt must not leave a half-open session behind.
                    runCatching { disk?.close() }
                    runCatching { sess?.close() }
                    runCatching { conn?.close() }
                }
            }
            throw translate(lastError ?: SmbException("Cannot connect to ${config.host}"))
        }
    }

    override suspend fun list(path: String): SmbListing = withContext(Dispatchers.IO) {
        val diskShare = ensureConnected()
        val normalized = normalize(path)
        val infos = try {
            diskShare.list(normalized)
        } catch (e: Exception) {
            throw translate(e)
        }
        val folders = mutableListOf<SmbEntry>()
        val files = mutableListOf<SmbEntry>()
        for (info in infos) {
            val name = info.fileName
            if (name == "." || name == "..") continue
            val childPath = joinPath(normalized, name)
            val isDir = info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
            if (isDir) {
                if (!name.startsWith(".")) folders += SmbEntry(name, childPath, isDirectory = true)
            } else {
                files += SmbEntry(name, childPath, isDirectory = false, size = info.endOfFile)
            }
        }
        SmbListing(
            path = normalized,
            folders = folders.sortedBy { it.name.lowercase() },
            files = files.sortedBy { it.name.lowercase() },
        )
    }

    override suspend fun open(path: String): SmbOpenFile = withContext(Dispatchers.IO) {
        val disk = ensureConnected()
        val normalized = normalize(path)
        val file = try {
            disk.openFile(
                normalized,
                EnumSet.of(AccessMask.FILE_READ_DATA, AccessMask.FILE_READ_ATTRIBUTES),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                null,
            )
        } catch (e: Exception) {
            throw translate(e)
        }
        SmbOpenFileImpl(file)
    }

    override suspend fun close() {
        withContext(Dispatchers.IO) { closeQuietly() }
    }

    private fun closeQuietly() {
        synchronized(lock) {
            runCatching { share?.close() }
            runCatching { session?.close() }
            runCatching { connection?.close() }
            share = null
            session = null
            connection = null
        }
    }

    /** Turns the common SMB status codes into a message the user can act on. */
    private fun translate(e: Exception): Exception {
        val api = e as? SMBApiException ?: e.cause as? SMBApiException
            ?: return if (e is SmbException) e else SmbException(e.message ?: "Unknown SMB error", e)
        val message = when (api.statusCode) {
            0xC000006DL, 0xC000006AL -> "Wrong username or password"
            0xC0000034L -> "Folder not found"
            0xC00000BBL -> "Share \"${config.share}\" not found"
            0xC0000022L -> "Access denied. Check the account permissions or enable anonymous access on the server."
            else -> api.message ?: "SMB error"
        }
        return SmbException(message, api)
    }

    companion object {
        /** Normalizes a path to the form "/a/b" without a trailing slash; the share root is "". */
        fun normalize(path: String): String {
            val cleaned = path.trim().replace('\\', '/')
            if (cleaned.isEmpty() || cleaned == "/") return ""
            return "/" + cleaned.trim('/').split('/').filter { it.isNotEmpty() }.joinToString("/")
        }

        fun joinPath(parent: String, child: String): String {
            val base = normalize(parent)
            return if (base.isEmpty()) "/$child" else "$base/$child"
        }
    }
}

/** A file opened on the share. [readAt] is called by Media3 from its loading thread. */
private class SmbOpenFileImpl(private val file: File) : SmbOpenFile {

    override val size: Long = file.fileInformation.standardInformation.endOfFile

    override fun readAt(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        if (length == 0) return 0
        if (offset >= size) return -1
        val max = minOf(length.toLong(), size - offset).toInt()
        val read = file.read(dest, offset, destOffset, max)
        return if (read <= 0) -1 else read
    }

    override fun close() {
        runCatching { file.close() }
    }
}
