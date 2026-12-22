package com.stash.data.ytmusic

import com.google.common.truth.Truth.assertThat
import com.stash.core.auth.TokenManager
import com.stash.core.auth.youtube.YouTubeCookieHelper
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** A format miss permits another candidate. An access decision is final. */
class InnerTubeClientVariantOrderTest {

    private lateinit var server: MockWebServer
    private lateinit var client: InnerTubeClient

    private val noFormats = """{"playabilityStatus":{"status":"OK"}}"""
    private val served = """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[""" +
        """{"mimeType":"audio/webm; codecs=\"opus\"","bitrate":140000,"url":"https://rr1.googlevideo.com/videoplayback?id=1"}]}}"""

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        val token: TokenManager = mock()
        val cookies: YouTubeCookieHelper = mock()
        runBlocking { whenever(token.getYouTubeCookie()).thenReturn(null) }
        client = InnerTubeClient(OkHttpClient(), token, cookies).also {
            it.apiBaseOverride = server.url("/youtubei/v1").toString().trimEnd('/')
        }
    }

    @Test fun guestPlaybackDoesNotConsultImportCredentials() = runBlocking {
        val tokens: TokenManager = mock()
        val guest = InnerTubeClient(OkHttpClient(), tokens, mock()).also {
            it.apiBaseOverride = server.url("/youtubei/v1").toString().trimEnd('/')
        }
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(MockResponse().setBody(served))
        guest.warmPoTokens()
        guest.playerForAudio("vid1") { _, _ -> "https://example.org/audio" }
        org.mockito.kotlin.verify(tokens, org.mockito.kotlin.never()).getYouTubeCookie()
        assertThat(server.requestCount).isEqualTo(2)
        repeat(2) {
            val request = server.takeRequest()
            assertThat(request.getHeader("Cookie")).isNull()
            assertThat(request.getHeader("Authorization")).isNull()
        }
    }

    @After fun tearDown() { server.shutdown() }

    @Test
    fun explicitDenialStopsBeforeFormatSelectionAndNeverSwitchesClient() = runBlocking {
        for (status in listOf("LOGIN_REQUIRED", "AGE_CHECK_REQUIRED", "CONTENT_CHECK_REQUIRED", "AGE_VERIFICATION_REQUIRED")) {
            val before = server.requestCount
            val body = """{"playabilityStatus":{"status":"$status"}}"""
            server.enqueue(MockResponse().setBody(body))
            val error = runCatching {
                client.playerForAudio("vid1") { _, _ -> error("access denial reached the URL judge") }
            }.exceptionOrNull()
            assertThat(error).isInstanceOf(InnerTubeClient.AudioAccessDenied::class.java)
            assertThat((error as InnerTubeClient.AudioAccessDenied).loginRequired).isEqualTo(status == "LOGIN_REQUIRED")
            assertThat(server.requestCount).isEqualTo(before + 1)
        }
    }

    @Test
    fun responseTextCannotTurnAnAllowedFormatIntoALoginFailure() = runBlocking {
        server.enqueue(MockResponse().setBody(served.replace("\"OK\"", "\"OK\",\"reason\":\"LOGIN_REQUIRED\"")))
        assertThat(client.playerForAudio("vid1", firstDirectUrl)).isNotNull()
        assertThat(server.requestCount).isEqualTo(1)
    }

    /** The judge a real play uses: the first direct audio URL, as-is. */
    private val firstDirectUrl: suspend (JsonObject, String?) -> String? = { response, _ ->
        response["streamingData"]?.jsonObject?.get("adaptiveFormats")?.jsonArray
            ?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.content
    }

    @Test
    fun `the audio order keeps the Apple fallbacks behind the mobile clients`() {
        val names = InnerTubeClient.AUDIO_VARIANT_ORDER.map { it.name }
        assertThat(names).containsAtLeast("ANDROID_VR", "IOS", "VISIONOS", "IPADOS").inOrder()
    }

    @Test
    fun `the client that last served goes first next time`() = runBlocking {
        // The first two responses have no formats. The third has a usable format.
        server.enqueue(MockResponse().setResponseCode(200).setBody(noFormats))
        server.enqueue(MockResponse().setResponseCode(200).setBody(noFormats))
        server.enqueue(MockResponse().setResponseCode(200).setBody(served))
        val first = client.playerForAudio("vid1", firstDirectUrl)
        assertThat(first?.variant).isEqualTo(InnerTubeVariant.VISIONOS)
        repeat(3) { server.takeRequest() }

        // Second play: VISIONOS is asked first, and one request is all it takes.
        server.enqueue(MockResponse().setResponseCode(200).setBody(served))
        val second = client.playerForAudio("vid2", firstDirectUrl)

        assertThat(second?.url).isEqualTo("https://rr1.googlevideo.com/videoplayback?id=1")
        val request = server.takeRequest()
        assertThat(request.getHeader("X-YouTube-Client-Name")).isEqualTo(InnerTubeVariant.VISIONOS.clientNameId)
        assertThat(server.requestCount).isEqualTo(4)
    }

    /**
     * 2026-09-06 on the Pixel 6: IOS returned direct URLs that the tail probe
     * refused with 403 (the GVS wall, even with a web PO token), and the walk
     * ended there. A refused URL must move the walk on to the next client.
     */
    @Test
    fun `a refused direct url moves the walk on to the next client`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(noFormats))   // ANDROID_VR
        server.enqueue(MockResponse().setResponseCode(200).setBody(served))    // IOS: direct URL, but gated
        server.enqueue(MockResponse().setResponseCode(200).setBody(served))    // VISIONOS
        val offered = mutableListOf<String>()
        val judge: suspend (JsonObject, String?) -> String? = { response, _ ->
            val url = firstDirectUrl(response, null)!!
            offered += url
            if (offered.size == 1) null else url // the first offer is the gated one
        }

        val stream = client.playerForAudio("vid1", judge)

        assertThat(stream?.variant).isEqualTo(InnerTubeVariant.VISIONOS)
        assertThat(offered).hasSize(2)
        // And the next play asks VISIONOS first.
        server.enqueue(MockResponse().setResponseCode(200).setBody(served))
        client.playerForAudio("vid2", firstDirectUrl)
        repeat(3) { server.takeRequest() }
        assertThat(server.takeRequest().getHeader("X-YouTube-Client-Name")).isEqualTo(InnerTubeVariant.VISIONOS.clientNameId)
    }

    @Test fun httpDenialCannotBecomeAFormatMiss() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody(served))
        val error = runCatching { client.playerForAudio("vid1", firstDirectUrl) }.exceptionOrNull()
        assertThat((error as? InnerTubeClient.AudioAccessDenied)?.loginRequired).isTrue()
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test fun transportFailureDiffersFromOkWithoutFormats() = runBlocking {
        repeat(InnerTubeClient.AUDIO_VARIANT_ORDER.size) { server.enqueue(MockResponse().setResponseCode(503)) }
        val error = runCatching { client.playerForAudio("vid1", firstDirectUrl) }.exceptionOrNull()
        assertThat(error).isInstanceOf(java.io.IOException::class.java)
        repeat(InnerTubeClient.AUDIO_VARIANT_ORDER.size) { server.enqueue(MockResponse().setBody(noFormats)) }
        assertThat(client.playerForAudio("vid1", firstDirectUrl)).isNull()
    }

    @Test fun rateLimitAndUnplayableAreNotAuthenticationOrTechnicalMisses() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setBody(noFormats.replace("OK", "UNPLAYABLE")))
        server.enqueue(MockResponse().setBody(served))
        val rate = runCatching { client.playerForAudio("vid1", firstDirectUrl) }.exceptionOrNull()
        assertThat(rate).isInstanceOf(InnerTubeClient.AudioRateLimited::class.java)
        val unavailable = runCatching { client.playerForAudio("vid2", firstDirectUrl) }.exceptionOrNull()
        assertThat(unavailable).isInstanceOf(InnerTubeClient.AudioUnplayable::class.java)
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test fun technicalFailureDoesNotInvalidateLaterSuccess() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(502))
        server.enqueue(MockResponse().setBody(served))
        assertThat(client.playerForAudio("vid1", firstDirectUrl)).isNotNull()
        assertThat(server.requestCount).isEqualTo(2)
    }
}
