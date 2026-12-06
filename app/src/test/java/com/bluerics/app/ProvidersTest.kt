package com.bluerics.app

import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.TrackInfo
import com.bluerics.app.provider.KuGouProvider
import com.bluerics.app.provider.LrcLibProvider
import com.bluerics.app.provider.LrcRedProvider
import com.bluerics.app.provider.LyricsRepository
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

class ProvidersTest {

    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `LrcRedProvider queries search json, sends identifying User-Agent, and parses ELRC`() = runTest {
        var capturedUserAgent: String? = null
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                capturedUserAgent = request.getHeader("User-Agent")
                return when {
                    request.path.orEmpty().startsWith("/search.json") -> MockResponse().setBody(
                        """
                        {
                          "hits": [
                            {"isrc": "MIX123", "title": "Creep (Club Remix)", "artist": "Radiohead", "duration": 390.0},
                            {"isrc": "GBAYE9200070", "title": "Creep", "artist": "Radiohead", "album": "Pablo Honey", "duration": 238.64}
                          ]
                        }
                        """.trimIndent()
                    )
                    request.path == "/s/GBAYE9200070.lrc" -> MockResponse().setBody(
                        """
                        [00:18.50]<00:18.50>When <00:19.00>you <00:19.40>were <00:19.90>here <00:20.40>before <00:21.50>
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val provider = LrcRedProvider(client, baseUrl = server.url("/").toString().trimEnd('/'))
        val doc = provider.fetchLyrics(TrackInfo("Creep", "Radiohead", "Pablo Honey", 239_000L))

        assertNotNull(doc)
        assertEquals(LyricsProviderId.LRC_RED, doc!!.provider)
        assertTrue(doc.isSynced)
        assertEquals("When you were here before", doc.lines.first().text)
        assertEquals("https://lrc.red/s/GBAYE9200070", doc.sourceUrl)
        assertTrue(capturedUserAgent.orEmpty().contains("Bluerics"))
        assertTrue(capturedUserAgent.orEmpty().contains("@"))
    }

    @Test
    fun `LrcLibProvider falls back to search endpoint when exact get returns 404`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/get") -> MockResponse().setResponseCode(404)
                    path.startsWith("/api/search") -> MockResponse().setBody(
                        """
                        [
                          {
                            "id": 999,
                            "trackName": "Test Song",
                            "artistName": "Test Artist",
                            "albumName": "Test Album",
                            "duration": 200.0,
                            "instrumental": false,
                            "syncedLyrics": "[00:05.00]First synced line\n[00:10.00]Second synced line"
                          }
                        ]
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val provider = LrcLibProvider(client, baseUrl = server.url("/").toString().trimEnd('/'))
        val doc = provider.fetchLyrics(TrackInfo("Test Song", "Test Artist", durationMs = 200_000L))

        assertNotNull(doc)
        assertEquals(LyricsProviderId.LRCLIB, doc!!.provider)
        assertEquals(2, doc.lines.size)
        assertEquals("First synced line", doc.lines[0].text)
    }

    @Test
    fun `KuGouProvider decodes KRC and falls back to LRC when KRC unavailable`() = runTest {
        val krcPayload = ParsersTest.encodeTestKrc("[1000,2000]<0,500,0>KuGou <500,500,0>KRC")
        val lrcBase64 = Base64.getEncoder().encodeToString("[00:01.00]KuGou LRC Fallback".toByteArray(Charsets.UTF_8))

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/search") -> MockResponse().setBody(
                        """
                        {
                          "candidates": [
                            {"id": "101", "accesskey": "KEY1", "song": "Jay Song", "singer": "Jay Chou", "duration": 240000, "score": 90}
                          ]
                        }
                        """.trimIndent()
                    )
                    path.contains("fmt=krc") -> MockResponse().setBody(
                        """{"status":200,"fmt":"krc","content":"$krcPayload"}"""
                    )
                    path.contains("fmt=lrc") -> MockResponse().setBody(
                        """{"status":200,"fmt":"lrc","content":"$lrcBase64"}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val baseUrl = server.url("/").toString().trimEnd('/')
        val provider = KuGouProvider(client, lyricsBaseUrl = baseUrl, songSearchBaseUrl = baseUrl)
        val doc = provider.fetchLyrics(TrackInfo("Jay Song", "Jay Chou", durationMs = 240_000L))

        assertNotNull(doc)
        assertEquals(LyricsProviderId.KUGOU, doc!!.provider)
        assertEquals("KuGou KRC", doc.lines.first().text)
        assertEquals(2, doc.lines.first().words.size)
    }

    @Test
    fun `LyricsRepository waterfalls across providers and caches hits`() = runTest {
        val baseUrl = server.url("/").toString().trimEnd('/')
        var lrclibHits = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/search.json") -> MockResponse().setBody("""{"hits":[]}""")
                    path.startsWith("/api/get") -> {
                        lrclibHits++
                        MockResponse().setBody(
                            """
                            {
                              "id": 77,
                              "trackName": "Fallback Hit",
                              "artistName": "Indie Band",
                              "duration": 180.0,
                              "syncedLyrics": "[00:02.00]Found on LRCLIB"
                            }
                            """.trimIndent()
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repo = LyricsRepository(
            providersList = listOf(
                LrcRedProvider(client, baseUrl = baseUrl),
                LrcLibProvider(client, baseUrl = baseUrl),
                KuGouProvider(client, lyricsBaseUrl = baseUrl, songSearchBaseUrl = baseUrl),
            )
        )

        val track = TrackInfo("Fallback Hit", "Indie Band", durationMs = 180_000L)
        val first = repo.fetchLyrics(track, LyricsProviderId.defaultOrder, LyricsProviderId.entries.toSet())
        assertNotNull(first.document)
        assertEquals(LyricsProviderId.LRCLIB, first.document!!.provider)
        assertEquals(listOf(LyricsProviderId.LRC_RED, LyricsProviderId.LRCLIB), first.triedProviders)
        assertEquals(false, first.fromCache)

        // Second request must be served from cache without hitting LRCLIB again
        val second = repo.fetchLyrics(track, LyricsProviderId.defaultOrder, LyricsProviderId.entries.toSet())
        assertTrue(second.fromCache)
        assertEquals(1, lrclibHits)
    }
}
