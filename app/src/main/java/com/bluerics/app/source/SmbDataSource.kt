package com.bluerics.app.source

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking

/**
 * Media3 [DataSource] that reads a track straight from an SMB share.
 *
 * Media3 opens the source on its loading thread and calls [read] repeatedly, so the
 * suspend call in [SmbFileReader.open] is bridged with [runBlocking].
 */
class SmbDataSource(
    private val reader: SmbFileReader,
) : BaseDataSource(/* isNetwork = */ true) {

    private var opened: SmbOpenFile? = null
    private var uri: Uri? = null
    private var position: Long = 0L
    private var bytesRemaining: Long = 0L
    private var openedFlag = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val path = dataSpec.uri.path.orEmpty()
        val file = runBlocking { reader.open(path) }
        opened = file
        openedFlag = true
        position = dataSpec.position
        bytesRemaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            file.size - position
        } else {
            dataSpec.length
        }
        transferInitializing(dataSpec)
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val file = opened ?: throw java.io.IOException("Source not opened")
        if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT
        val max = minOf(length.toLong(), bytesRemaining).toInt()
        val read = file.readAt(position, buffer, offset, max)
        if (read <= 0) return C.RESULT_END_OF_INPUT
        position += read
        bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        opened?.close()
        opened = null
        openedFlag = false
        transferEnded()
    }
}
