package com.stash.data.ytmusic

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import com.metrolist.innertubex.sabr.SabrAudioStream
import com.metrolist.innertubex.sabr.sabrRequestOrigin
import com.metrolist.innertubex.sabr.toSabrBootstrap
import com.stash.data.ytmusic.potoken.PoTokenPair
import kotlinx.coroutines.flow.Flow
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.selectBestAudioFormat
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.PlayerResponse
import com.stash.core.auth.TokenManager
import com.stash.core.model.YouTubeVideoId
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.statement.bodyAsText
import io.ktor.serialization.kotlinx.json.json
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val wire = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

internal fun musicHttpClient() = HttpClient(CIO) {
    install(ContentNegotiation) { json(wire) }
    install(HttpTimeout) {
        connectTimeoutMillis = 8_000
        requestTimeoutMillis = 14_000
    }
}

/** One authorized rendition. Keep the endpoint and session out of URIs and disk caches. */
class MusicSabr internal constructor(
    val contentLength: Long?,
    val formatKey: String,
    private val source: () -> Flow<ByteArray>,
) {
    fun bytes(): Flow<ByteArray> = source()
}

data class MusicAudio(
    val url: String, val codec: String?, val bitrate: Int?, val sampleRate: Int?, val lifetimeSeconds: Int,
    val sabr: MusicSabr? = null,
)

enum class MusicFailure { LOGIN, RESTRICTED, BUSY, UNAVAILABLE, NETWORK }
class MusicRequestException(val kind: MusicFailure) : IOException(kind.name)

/** InnerTubeX owns the session, WEB_REMIX requests, player wire model and format choice.
 * Song IDs are opaque. Neither text similarity nor a second catalog lookup gates playback.
 */
internal class MetrolistMusic(
    private val tokens: TokenManager,
    private val http: HttpClient,
    private val playbackSession: suspend (String) -> Pair<String, PoTokenPair>? = { null },
) {
    private val api = InnerTube(http)
    private val lock = Mutex()
    // One hand-off from preparation to Media3.open, scoped to the active login.
    private data class Prepared(val audio: MusicAudio, val until: Long)
    private val ready = linkedMapOf<Pair<String, Boolean>, Prepared>()
    private var generation = 0L

    private suspend fun session(): InnerTube = lock.withLock {
        val cookie = tokens.getYouTubeCookie()?.takeIf { it.isNotBlank() }
        if (api.cookie != cookie) {
            ready.clear()
            generation++
            api.replaceSession(cookie, null, null, "0", false)
        }
        api
    }

    suspend fun search(query: String, filter: MusicSearchFilter?, cursor: String?): MusicSearchPage {
        val response = try {
            session().search(
                YouTubeClient.WEB_REMIX, query = query.takeIf { cursor == null },
                params = filter?.params.takeIf { cursor == null }, continuation = cursor, setLogin = false,
            )
        } catch (error: InnerTubeHttpException) {
            throw SearchUnavailableException(error.status.value)
        }
        return parseMusicPage(wire.parseToJsonElement(response.bodyAsText()).jsonObject, filter)
    }

    suspend fun audio(id: String, saveData: Boolean, prepare: Boolean, renew: Boolean): MusicAudio {
        require(YouTubeVideoId.isValid(id))
        val client = session()
        val key = id to saveData
        val start = lock.withLock {
            val prepared = ready.remove(key)
            if (!renew && !prepare && prepared != null && System.nanoTime() < prepared.until) return prepared.audio
            generation
        }
        val binding = playbackSession(id)
        val profile = when {
            binding != null -> YouTubeClient.WEB_REMIX_SABR
            client.hasSapCookieAuth() -> YouTubeClient.WEB_REMIX
            else -> YouTubeClient.ANDROID_MUSIC
        }
        val response = try {
            client.player(profile, id, poToken = binding?.second?.playerToken, requestVisitorData = binding?.first)
        } catch (error: InnerTubeHttpException) {
            throw MusicRequestException(when (error.status.value) {
                401 -> MusicFailure.LOGIN
                403 -> MusicFailure.RESTRICTED
                429 -> MusicFailure.BUSY
                in 500..599 -> MusicFailure.NETWORK
                else -> MusicFailure.UNAVAILABLE
            })
        }
        val audio = selectMusicAudio(id, response.bodyAsText(), saveData, http, profile, binding?.second?.sessionToken)
        session()
        lock.withLock {
            if (start != generation) throw MusicRequestException(MusicFailure.LOGIN)
            if (prepare && audio.lifetimeSeconds > 30) {
                if (ready.size >= 8) ready.remove(ready.keys.first())
                ready[key] = Prepared(audio, System.nanoTime() + 15_000_000_000L)
            }
        }
        return audio
    }
}

@OptIn(ExperimentalSabrApi::class)
internal fun selectMusicAudio(
    id: String, payload: String, saveData: Boolean, http: HttpClient? = null,
    profile: YouTubeClient = YouTubeClient.ANDROID_MUSIC, sessionToken: String? = null,
): MusicAudio {
    val player = wire.decodeFromString(PlayerResponse.serializer(), payload)
    when (player.playabilityStatus.status) {
        "OK" -> Unit
        "LOGIN_REQUIRED" -> throw MusicRequestException(MusicFailure.LOGIN)
        else -> throw MusicRequestException(MusicFailure.RESTRICTED)
    }
    val returned = player.videoDetails?.videoId.orEmpty()
    if (returned.isNotBlank() && returned != id) throw MusicRequestException(MusicFailure.UNAVAILABLE)
    val streams = player.streamingData ?: throw MusicRequestException(MusicFailure.UNAVAILABLE)
    val quality = if (saveData) AudioQuality.LOW else AudioQuality.AUTO
    val ttl = (streams.expiresInSeconds ?: 300).coerceIn(1, 21600)
    // A server may offer only SABR. A URL on each adaptive format is not required.
    if (http != null && !streams.serverAbrStreamingUrl.isNullOrBlank()) {
        val track = selectBestAudioFormat(
            streams.adaptiveFormats.filter { (it.lastModified?.toLongOrNull() ?: 0L) > 0L && it.itag > 0 },
            quality, requireUrl = false,
        )
        if (track != null) {
            val init = try {
                player.toSabrBootstrap(
                    clientId = profile.clientId.toInt(), clientVersion = profile.clientVersion,
                    audioFormat = track, poToken = sessionToken,
                    requestUserAgent = profile.userAgent, requestOrigin = sabrRequestOrigin(profile.clientName),
                )
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
            if (init != null) {
                val length = init.contentLengthBytes?.takeIf { it > 0 }
                val key = listOf(init.audioFormat, init.audioTrackId, init.isDrc, length).joinToString("|")
                val transport = MusicSabr(length, key) { SabrAudioStream(http, init).bytes() }
                val marker = "sonora-sabr://music/$id?itag=${track.itag}&clen=${length ?: -1}&open=${java.util.UUID.randomUUID()}"
                val codec = when {
                    "opus" in track.mimeType -> "opus"
                    "mp4a" in track.mimeType -> "aac"
                    else -> null
                }
                return MusicAudio(marker, codec, track.bitrate.takeIf { it > 0 }?.div(1000),
                    track.audioSampleRate, ttl, transport)
            }
        }
    }
    val format = selectBestAudioFormat(
        (streams.adaptiveFormats + streams.formats.orEmpty()).filter {
            val url = it.url?.toHttpUrlOrNull()
            url != null && url.isHttps && (url.host == "googlevideo.com" || url.host.endsWith(".googlevideo.com"))
        },
        quality,
    ) ?: throw MusicRequestException(MusicFailure.UNAVAILABLE)
    val codec = when {
        "opus" in format.mimeType -> "opus"
        "mp4a" in format.mimeType -> "aac"
        else -> null
    }
    return MusicAudio(requireNotNull(format.url), codec, format.bitrate.takeIf { it > 0 }?.div(1000),
        format.audioSampleRate, ttl)
}
