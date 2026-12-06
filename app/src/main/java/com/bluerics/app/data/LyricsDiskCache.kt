package com.bluerics.app.data

import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

class LyricsDiskCache(
    private val cacheDir: File,
    private val maxEntries: Int = 250,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val dir: File by lazy {
        File(cacheDir, "lyrics_cache").apply { mkdirs() }
    }

    suspend fun get(trackCacheKey: String, provider: LyricsProviderId?): LyricsDocument? =
        withContext(Dispatchers.IO) {
            val file = fileFor(trackCacheKey, provider)
            if (!file.exists()) return@withContext null
            runCatching {
                file.setLastModified(System.currentTimeMillis())
                json.decodeFromString<LyricsDocument>(file.readText(Charsets.UTF_8))
            }.getOrNull()
        }

    suspend fun put(trackCacheKey: String, document: LyricsDocument) = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = json.encodeToString(document)
            // Save under both specific provider key and "best" key
            fileFor(trackCacheKey, document.provider).writeText(encoded, Charsets.UTF_8)
            fileFor(trackCacheKey, null).writeText(encoded, Charsets.UTF_8)
            pruneIfNeeded()
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        runCatching {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) {
        dir.listFiles()?.count { it.extension == "json" } ?: 0
    }

    private fun fileFor(trackCacheKey: String, provider: LyricsProviderId?): File {
        val raw = "${provider?.name ?: "AUTO"}|$trackCacheKey"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
        return File(dir, "$digest.json")
    }

    private fun pruneIfNeeded() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= maxEntries) return
        files.sortedBy { it.lastModified() }
            .take(files.size - maxEntries)
            .forEach { it.delete() }
    }
}
