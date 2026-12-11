package com.bluerics.app.source

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceFactory

/**
 * Creates [SmbDataSource] instances. Media3 may open several sources in parallel
 * (for example while preloading the next track), so every call returns a new instance
 * that shares the same [SmbFileReader].
 */
class SmbDataSourceFactory(
    private val readerProvider: () -> SmbFileReader,
) : DataSourceFactory {

    override fun createDataSource(): DataSource = SmbDataSource(readerProvider())

    override fun setContentType(contentType: Int) = Unit
}

/** Builds and parses the custom URIs used to address a track on an SMB share. */
object SmbUri {
    const val SCHEME = "smbmusic"
    const val PARAM_SOURCE = "source"
    const val PARAM_PATH = "path"

    fun build(sourceId: String, path: String): Uri = Uri.Builder()
        .scheme(SCHEME)
        .authority("track")
        .appendQueryParameter(PARAM_SOURCE, sourceId)
        .appendQueryParameter(PARAM_PATH, SmbClient.normalize(path))
        .build()

    data class Parsed(val sourceId: String, val path: String)

    fun parse(uri: Uri): Parsed? {
        if (uri.scheme != SCHEME) return null
        val sourceId = uri.getQueryParameter(PARAM_SOURCE) ?: return null
        val path = uri.getQueryParameter(PARAM_PATH) ?: return null
        return Parsed(sourceId, path)
    }
}
