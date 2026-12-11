package com.bluerics.app.source

/**
 * A configured SMB music source. The password is stored encrypted by [SmbCredentialStore]
 * and is only held in memory while the app is running.
 */
data class SmbSourceConfig(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = DEFAULT_PORT,
    val share: String,
    val directory: String,
    val username: String,
    val password: String = "",
    /** True when this source allows anonymous (guest) access. */
    val anonymous: Boolean = false,
) {
    val displayAddress: String
        get() = buildString {
            append("smb://")
            append(host)
            if (port != DEFAULT_PORT) append(":").append(port)
            append("/")
            append(share)
            if (directory.isNotEmpty() && directory != "/") append(directory)
        }

    companion object {
        const val DEFAULT_PORT = 445

        fun newId(): String = java.util.UUID.randomUUID().toString()
    }
}

/** One entry returned when listing a directory on an SMB share. */
data class SmbEntry(
    val name: String,
    /** Path on the share, always starting with "/" and without a trailing slash. */
    val path: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
)

/** Result of listing a directory. */
data class SmbListing(
    val path: String,
    val folders: List<SmbEntry>,
    val files: List<SmbEntry>,
)

/** Outcome of a connection test, with a user-friendly reason when it fails. */
sealed class SmbTestResult {
    data object Success : SmbTestResult()
    data class Failure(val reason: String) : SmbTestResult()
}

/**
 * Reads files from one SMB share. Implementations must support random access reads so that
 * Media3 can seek inside a track without downloading the whole file.
 */
interface SmbFileReader {
    /** Lists [path] on the share. Throws [SmbException] with a readable message on failure. */
    suspend fun list(path: String): SmbListing

    /** Opens [path] and returns its size in bytes plus a reader positioned at offset 0. */
    suspend fun open(path: String): SmbOpenFile

    suspend fun close()
}

/** A file opened on the share. [readAt] may be called from any thread. */
interface SmbOpenFile {
    val size: Long

    /**
     * Reads up to [length] bytes starting at [offset] into [dest] at [destOffset].
     * Returns the number of bytes read, or -1 at end of file.
     */
    fun readAt(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int

    fun close()
}

class SmbException(message: String, cause: Throwable? = null) : Exception(message, cause)
