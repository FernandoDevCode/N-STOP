package com.stash.data.ytmusic

import com.stash.core.auth.TokenManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

class YTMusicCatalogSearchTest {
    @Test
    fun `nested shelf selects the row identity over a different overlay`() {
        val overlay = """{"musicItemThumbnailOverlayRenderer":{"content":{"musicPlayButtonRenderer":{"playNavigationEndpoint":{"watchEndpoint":{"videoId":"overlayAB12"}}}}}}"""
        val song = row("ATVtrackAB1", "Faixa", "MUSIC_VIDEO_TYPE_ATV", """{"text":"Autor"}""")
            .replace("\"flexColumns\"", "\"overlay\":$overlay,\"flexColumns\"")
        val shelf = """{"musicShelfRenderer":{"contents":[$song],"continuations":[{"nextContinuationData":{"continuation":"more"}}]}}"""
        val content = """{"contents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[$shelf]}}]}}}"""
        val page = parseMusicPage(kotlinx.serialization.json.Json.parseToJsonElement(content) as kotlinx.serialization.json.JsonObject,
            MusicSearchFilter.SONG)
        assertEquals("ATVtrackAB1", page.items.single().id)
        assertEquals("more", page.continuation)
    }

    @Test
    fun `filtered music uses native params and follows only its own cursor`() = runBlocking {
        val song = row("ATVtrackAB1", "Faixa", "MUSIC_VIDEO_TYPE_UNKNOWN", """{"text":"Autor"}""")
        val clip = row("UGCdemoAB12", "Clipe", "MUSIC_VIDEO_TYPE_UGC", """{"text":"Autor"}""")
        val shelf = """{"contents":[$song,$clip],"continuations":[{"nextContinuationData":{"continuation":"a+b/c="}}]}"""
        val requests = mutableListOf<String>()
        val engine = MockEngine { request ->
            requests.add(request.body.toByteArray().decodeToString())
            val page = if (requests.size == 1) {
                """{"contents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":$shelf}]}}}"""
            } else {
                assertEquals("a+b/c=", request.url.parameters["continuation"])
                """{"continuationContents":{"musicShelfContinuation":{"contents":[$song]}}}"""
            }
            respond(page, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        HttpClient(engine) {
            install(ContentNegotiation) { json(Json { encodeDefaults = true; explicitNulls = false }) }
        }.use { http ->
            val api = MetrolistMusic(mock(), http)
            val first = api.search("Autor", MusicSearchFilter.SONG, null)
            assertEquals(listOf("ATVtrackAB1"), first.items.map { it.id })
            assertEquals("a+b/c=", first.continuation)
            assertTrue(requests.single().contains(MusicSearchFilter.SONG.params))
            val second = api.search("Autor", MusicSearchFilter.SONG, first.continuation)
            assertNull(second.continuation)
            assertEquals(first.items, second.items)
            assertEquals(2, requests.size)
        }
    }

    @Test
    fun `native artist and album filters only return the requested catalog type`() {
        val data = Json.parseToJsonElement(response) as kotlinx.serialization.json.JsonObject
        for ((filter, id) in listOf(MusicSearchFilter.ARTIST to "UCArtist", MusicSearchFilter.ALBUM to "MPREb_release")) {
            assertEquals(listOf(id), parseMusicPage(data, filter).items.map { it.id })
        }
    }

    @Test
    fun `audio choice uses the music id regardless of title or duration`() {
        val body = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"ATVtrackAB1"},
            "streamingData":{"adaptiveFormats":[
              {"itag":251,"url":"https://r1.googlevideo.com/a","bitrate":130000,"mimeType":"audio/webm; codecs=opus"},
              {"itag":140,"url":"https://r1.googlevideo.com/b","bitrate":64000,"mimeType":"audio/mp4; codecs=mp4a"}]}}"""
        assertEquals("opus", selectMusicAudio("ATVtrackAB1", body, false).codec)
        assertEquals("aac", selectMusicAudio("ATVtrackAB1", body, true).codec)
        assertTrue(runCatching { selectMusicAudio("ATVtrackAB2", body, true) }.exceptionOrNull() is MusicRequestException)
        assertTrue(runCatching { selectMusicAudio("ATVtrackAB1", body.replace("OK","LOGIN_REQUIRED"), true) }
            .exceptionOrNull() is MusicRequestException)
    }

    @Test
    fun `search returns native types and IDs in response order without a player call`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(response))
            val hits = client(server).searchCatalog("Hangar 18")
            assertEquals(
                listOf("UGCdemoAB12", "UCArtist", "ATVtrackAB1", "MPREb_release"),
                hits.map { it.id },
            )
            assertEquals(
                listOf(
                    YTMusicCatalogItem.Kind.VIDEO, YTMusicCatalogItem.Kind.ARTIST,
                    YTMusicCatalogItem.Kind.TRACK, YTMusicCatalogItem.Kind.ALBUM,
                ),
                hits.map { it.kind },
            )
            assertEquals(listOf(0, 1, 2, 4), hits.map { it.rank })
            assertEquals("Hangar 18 (Demo)", hits[0].title)
            assertNull(hits[0].durationMs)
            assertEquals(215000L, hits[2].durationMs)
            assertEquals("Rust in Peace", hits[2].releaseTitle)
            assertTrue(hits[2].verifiedAudio)
            assertTrue(!hits[0].verifiedAudio)
            assertEquals("UCArtist", hits[2].artistBrowseId)
            assertEquals("1990", hits[3].releaseYear)
            assertEquals("Album", hits[3].releaseType)
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertTrue(request.path!!.startsWith("/youtubei/v1/search?"))
            assertTrue(request.body.readUtf8().contains("Hangar 18"))
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `song shelf labels without authoritative audio evidence are not verified`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(response
                .replace("MUSIC_VIDEO_TYPE_ATV", "MUSIC_VIDEO_TYPE_UNKNOWN")
                .replace("{\"text\":\"Megadeth\",\"navigationEndpoint\"", "{\"text\":\"Song\"},{\"text\":\" • \"},{\"text\":\"Megadeth\",\"navigationEndpoint\"")))
            val hits = client(server).searchCatalog("Hangar 18")
            assertTrue(hits.any { it.id == "ATVtrackAB1" && it.kind == YTMusicCatalogItem.Kind.TRACK })
            assertTrue(hits.none { it.verifiedAudio })
        }
    }

    @Test
    fun `audio evidence must be bound to the same video and not contradict another endpoint`() {
        fun endpoint(id: String, type: String) = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"videoId":"$id","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"$type"}}}""",
        ) as kotlinx.serialization.json.JsonObject
        val atv = endpoint("ATVtrackAB1", "MUSIC_VIDEO_TYPE_ATV")
        val omv = endpoint("ATVtrackAB1", "MUSIC_VIDEO_TYPE_OMV")
        val another = endpoint("UGCdemoAB12", "MUSIC_VIDEO_TYPE_ATV")
        assertEquals(AudioProvenance.ART_TRACK, listOf(atv).audioProvenanceFor("ATVtrackAB1"))
        assertEquals(AudioProvenance.CONFLICTING_CONTENT, listOf(atv, omv).audioProvenanceFor("ATVtrackAB1"))
        assertEquals(AudioProvenance.UNSPECIFIED, listOf(another).audioProvenanceFor("ATVtrackAB1"))
        assertEquals(AudioProvenance.CONFLICTING_CONTENT, listOf(omv).audioProvenanceFor("ATVtrackAB1"))
    }

    @Test
    fun `http failure differs from an explicit empty response`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody(fixture("search_empty.json")))
            val api = client(server)
            val error = runCatching { api.searchCatalog("test") }.exceptionOrNull()
            assertEquals(503, (error as SearchUnavailableException).statusCode)
            assertTrue(api.searchCatalog("test").isEmpty())
        }
    }

    @Test
    fun `canceling the search cancels the real OkHttp call`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val canceled = CompletableDeferred<Boolean>()
            val api = client(server, object : EventListener() {
                override fun canceled(call: Call) {
                    canceled.complete(call.isCanceled())
                }
            })
            val job = launch { api.searchCatalog("Hangar 18") }
            kotlinx.coroutines.yield()
            assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)
            job.cancelAndJoin()
            assertTrue(withTimeout(5_000) { canceled.await() })
        }
    }

    @Test
    fun `player consumes prepared audio once and renews the same id without a catalog lookup`() = runBlocking {
        val id = "ATVtrackAB1"
        var calls = 0
        val engine = MockEngine { request ->
            assertTrue(request.url.encodedPath.endsWith("/player"))
            assertTrue(request.body.toByteArray().decodeToString().contains(id))
            calls++
            val body = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"$id"},
                "streamingData":{"adaptiveFormats":[{"itag":251,"url":"https://r1.googlevideo.com/a?request=$calls",
                "bitrate":130000,"mimeType":"audio/webm; codecs=opus"}]}}"""
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        HttpClient(engine) {
            install(ContentNegotiation) { json(Json { encodeDefaults = true; explicitNulls = false }) }
        }.use { http ->
            val api = MetrolistMusic(mock(), http)
            val prepared = api.audio(id, false, prepare = true, renew = false)
            assertEquals(prepared, api.audio(id, false, prepare = false, renew = false))
            assertEquals(1, calls)
            val renewed = api.audio(id, false, prepare = false, renew = true)
            assertTrue(prepared.url != renewed.url)
            assertEquals(2, calls)
        }
    }

    @Test
    fun `a rejected session never tries a different provider`() = runBlocking {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("", status = io.ktor.http.HttpStatusCode.Forbidden)
        }
        HttpClient(engine) {
            install(ContentNegotiation) { json(Json { encodeDefaults = true; explicitNulls = false }) }
        }.use { http ->
            val api = MetrolistMusic(mock(), http)
            val failure = runCatching { api.audio("ATVtrackAB1", false, false, false) }.exceptionOrNull()
            assertEquals(MusicFailure.RESTRICTED, (failure as MusicRequestException).kind)
            assertEquals(1, calls)
        }
    }

    @Test
    fun `SABR only response streams the same song twice through the real UMP reader`() = runBlocking {
        val id = "ATVtrackAB1"
        val body = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"$id","lengthSeconds":"1"},
          "playerConfig":{"mediaCommonConfig":{"mediaUstreamerRequestConfig":{"videoPlaybackUstreamerConfig":"AQID"}}},
          "streamingData":{"serverAbrStreamingUrl":"https://example.googlevideo.com/videoplayback?sabr=1",
            "adaptiveFormats":[
              {"itag":140,"lastModified":"100","xtags":"x","mimeType":"audio/mp4; codecs=mp4a.40.2","bitrate":128000,"contentLength":"7","approxDurationMs":"1000"},
              {"itag":160,"lastModified":"200","mimeType":"video/mp4; codecs=avc1","height":144,"width":256,"bitrate":90000}]}}"""
        // UMP parts with protobuf headers, followed by audio payloads and end-of-track.
        fun part(type: Int, vararg payload: Int) =
            byteArrayOf(type.toByte(), payload.size.toByte()) + payload.map { it.toByte() }.toByteArray()
        val ump = part(42, 18,8,8,140,1,16,100,26,1,120,24,232,7,32,0) +
            part(20, 8,1,24,140,1,32,100,42,1,120,64,1,72,0,112,4) +
            part(21, 1,1,2,3,4) + part(22, 1) +
            part(20, 8,2,24,140,1,32,100,42,1,120,72,0,96,232,7,112,3) +
            part(21, 2,5,6,7) + part(22, 2) + part(62)
        var players = 0
        var posts = 0
        val engine = MockEngine { request ->
            if (request.url.encodedPath.endsWith("/player")) {
                players++
                assertEquals("music.youtube.com", request.url.host)
                assertTrue(request.body.toByteArray().decodeToString().contains(id))
                respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                posts++
                assertEquals("POST", request.method.value)
                assertEquals("example.googlevideo.com", request.url.host)
                assertTrue(request.body.toByteArray().isNotEmpty())
                respond(ump, headers = headersOf(HttpHeaders.ContentType, "application/vnd.yt-ump"))
            }
        }
        HttpClient(engine) {
            install(ContentNegotiation) { json(Json { encodeDefaults = true; explicitNulls = false }) }
        }.use { http ->
            val api = MetrolistMusic(mock(), http)
            repeat(2) {
                val audio = api.audio(id, false, false, false)
                val stream = requireNotNull(audio.sabr)
                assertTrue(!audio.url.contains("googlevideo"))
                assertEquals(7L, stream.contentLength)
                val bytes = withTimeout(5000) { stream.bytes().toList().flatMap { it.toList() } }
                assertEquals((1..7).map { it.toByte() }, bytes)
            }
            assertEquals(2, players)
            assertEquals(2, posts)
            val invalid = body.replace("example.googlevideo.com", "example.invalid")
            assertTrue(runCatching { selectMusicAudio(id, invalid, false, http) }.isFailure)
            assertTrue(runCatching { selectMusicAudio("OTHERid1234", body, false, http) }.isFailure)
        }
    }

    private fun client(server: MockWebServer, listener: EventListener = EventListener.NONE): YTMusicApiClient {
        val http = OkHttpClient.Builder().eventListener(listener).addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath +
                "?" + request.url.encodedQuery.orEmpty())).build())
        }.build()
        return YTMusicApiClient(InnerTubeClient(http, mock<TokenManager>(), mock()))
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResource("fixtures/$name")).readText()

    private fun row(id: String, title: String, type: String, subtitle: String): String = """
        {"musicResponsiveListItemRenderer":{
          "navigationEndpoint":{"watchEndpoint":{"videoId":"$id",
            "watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"$type"}}}},
          "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$title"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[$subtitle]}}}
          ]
        }}
    """.trimIndent()

    private val response = """
        {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{
          "sectionListRenderer":{"contents":[
            {"itemSectionRenderer":{"contents":[
              ${row("UGCdemoAB12", "Hangar 18 (Demo)", "MUSIC_VIDEO_TYPE_UGC", """{"text":"Megadeth"}""")},
              {"musicResponsiveListItemRenderer":{
                "navigationEndpoint":{"browseEndpoint":{"browseId":"UCArtist",
                  "browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{
                    "pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}},
                "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{
                  "text":{"runs":[{"text":"Megadeth"}]}}}]
              }},
              ${row("ATVtrackAB1", "Hangar 18", "MUSIC_VIDEO_TYPE_ATV",
                  """{"text":"Megadeth","navigationEndpoint":{"browseEndpoint":{"browseId":"UCArtist"}}},
                    {"text":" • "},{"text":"Rust in Peace","navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_release"}}},
                    {"text":" • "},{"text":"3:35"}""")},
              ${row("PodcastAB12", "Episode", "MUSIC_VIDEO_TYPE_PODCAST_EPISODE", "")}
            ]}},
            {"musicShelfRenderer":{"title":{"runs":[{"text":"Albums"}]},"contents":[
              {"musicTwoRowItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_release"}},
                "title":{"runs":[{"text":"Rust in Peace"}]},
                "subtitle":{"runs":[{"text":"Album"},{"text":" • "},{"text":"Megadeth"},{"text":" • "},{"text":"1990"}]}}}
            ]}}
          ]}
        }}}]}}}
    """.trimIndent()
}
