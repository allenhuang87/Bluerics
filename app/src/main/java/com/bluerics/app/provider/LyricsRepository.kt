package com.bluerics.app.provider

import com.bluerics.app.data.LyricsDiskCache
import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.TrackInfo
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

data class LyricsFetchResult(
    val document: LyricsDocument?,
    val triedProviders: List<LyricsProviderId>,
    val fromCache: Boolean = false,
)

class LyricsRepository(
    providersList: List<LyricsProvider>,
    private val diskCache: LyricsDiskCache? = null,
) {
    private val providersById: Map<LyricsProviderId, LyricsProvider> =
        providersList.associateBy { it.id }

    private val memoryCache = ConcurrentHashMap<String, LyricsDocument>()

    suspend fun fetchLyrics(
        track: TrackInfo,
        providerOrder: List<LyricsProviderId>,
        enabledProviders: Set<LyricsProviderId>,
        forcedProvider: LyricsProviderId? = null,
        bypassCache: Boolean = false,
    ): LyricsFetchResult {
        if (!track.isValid) return LyricsFetchResult(null, emptyList())

        val orderedTargets = if (forcedProvider != null) {
            listOfNotNull(providersById[forcedProvider])
        } else {
            providerOrder
                .filter { it in enabledProviders }
                .mapNotNull { providersById[it] }
        }

        if (orderedTargets.isEmpty()) {
            return LyricsFetchResult(null, emptyList())
        }

        // Check caches unless bypassed
        if (!bypassCache) {
            val cacheKey = "${forcedProvider?.name ?: "AUTO"}|${track.cacheKey}"
            memoryCache[cacheKey]?.let { cached ->
                if (forcedProvider != null || cached.provider in enabledProviders) {
                    return LyricsFetchResult(cached, listOf(cached.provider), fromCache = true)
                }
            }
            diskCache?.get(track.cacheKey, forcedProvider)?.let { cached ->
                if (forcedProvider != null || cached.provider in enabledProviders) {
                    memoryCache[cacheKey] = cached
                    return LyricsFetchResult(cached, listOf(cached.provider), fromCache = true)
                }
            }
        }

        val tried = mutableListOf<LyricsProviderId>()
        var fallbackDoc: LyricsDocument? = null

        for (provider in orderedTargets) {
            tried += provider.id
            val doc = runCatching { provider.fetchLyrics(track) }.getOrNull() ?: continue

            // Immediately accept synced lyrics with actual lines
            if (doc.isSynced && doc.lines.isNotEmpty()) {
                cacheDocument(track, doc, forcedProvider)
                return LyricsFetchResult(doc, tried, fromCache = false)
            }

            // Keep instrumental or unsynced lyrics as fallback if later providers find nothing synced
            if (fallbackDoc == null || (doc.instrumental && !fallbackDoc.instrumental)) {
                fallbackDoc = doc
            }
        }

        if (fallbackDoc != null) {
            cacheDocument(track, fallbackDoc, forcedProvider)
        }
        return LyricsFetchResult(fallbackDoc, tried, fromCache = false)
    }

    suspend fun searchAcrossProviders(
        query: String,
        providers: List<LyricsProviderId>,
    ): List<LyricsSearchCandidate> = coroutineScope {
        if (query.isBlank()) return@coroutineScope emptyList()
        providers.mapNotNull { providersById[it] }
            .map { provider ->
                async {
                    runCatching { provider.search(query) }.getOrDefault(emptyList())
                }
            }
            .awaitAll()
            .flatten()
    }

    suspend fun fetchCandidate(candidate: LyricsSearchCandidate): LyricsDocument? {
        val provider = providersById[candidate.provider] ?: return null
        return runCatching { provider.fetchCandidate(candidate) }.getOrNull()
    }

    suspend fun clearCache() {
        memoryCache.clear()
        diskCache?.clear()
    }

    suspend fun cachedCount(): Int = diskCache?.count() ?: memoryCache.size

    private suspend fun cacheDocument(
        track: TrackInfo,
        doc: LyricsDocument,
        forcedProvider: LyricsProviderId?,
    ) {
        memoryCache["${doc.provider.name}|${track.cacheKey}"] = doc
        if (forcedProvider == null) {
            memoryCache["AUTO|${track.cacheKey}"] = doc
        }
        diskCache?.put(track.cacheKey, doc)
    }
}
