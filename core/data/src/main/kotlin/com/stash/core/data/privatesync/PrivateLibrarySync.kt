package com.stash.core.data.privatesync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal data class RemoteLibrary(val sha: String, val bytes: ByteArray)

internal class PrivateGitHubClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(90, TimeUnit.SECONDS).build(),
    private val base: HttpUrl = "https://api.github.com/".toHttpUrl(),
) {
    private val shaPattern = Regex("^[0-9a-f]{40}$")
    private val maxResponse = 12 * 1024 * 1024

    // All public sync operations call verify under the service mutex before reading/writing.
    private var repositoryName = "N-STOP"

    private fun repositoryUrl(owner: String, name: String): HttpUrl.Builder =
        base.newBuilder().addPathSegment("repos").addPathSegment(owner).addPathSegment(name)

    private fun url(owner: String, vararg parts: String): HttpUrl.Builder =
        repositoryUrl(owner, repositoryName)
            .apply { parts.forEach { addPathSegment(it) } }

    fun verify(link: PrivateSyncLink) {
        link.validate()
        // A rename changes the slug, not the GitHub repository ID. Never follow a
        // redirect with the publisher's token or silently accept a replacement repo.
        val canonical = request(repositoryUrl(link.owner, "Sonora").build(), link.token, allowMissing = true)
        val selected = if (canonical != null) "Sonora" else "N-STOP"
        val repo = canonical ?: request(repositoryUrl(link.owner, selected).build(), link.token)
            ?: throw PrivateSyncException(PrivateSyncError.INVALID_REPOSITORY)
        if (repo["id"]?.jsonPrimitive?.longOrNull != 1420013032L ||
            !repo["full_name"]?.jsonPrimitive?.contentOrNull.equals("${link.owner}/$selected", ignoreCase = true))
            throw PrivateSyncException(PrivateSyncError.INVALID_REPOSITORY)
        repositoryName = selected
        val metadata = request(url(link.owner, "branches", link.branch).build(), link.token)
            ?: throw PrivateSyncException(PrivateSyncError.INVALID_REPOSITORY)
        if (metadata["name"]?.jsonPrimitive?.contentOrNull != link.branch)
            throw PrivateSyncException(PrivateSyncError.INVALID_REPOSITORY)
    }

    fun read(link: PrivateSyncLink): RemoteLibrary? {
        val metadata = request(url(link.owner, "contents", "library.enc")
            .addQueryParameter("ref", link.branch).build(), link.token, allowMissing = true,
            accept = "application/vnd.github.object+json") ?: return null
        if (metadata["type"]?.jsonPrimitive?.contentOrNull != "file")
            throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT)
        if ((metadata["size"]?.jsonPrimitive?.longOrNull ?: 0L) > PrivateSyncCrypto.MAX_CIPHERTEXT)
            throw PrivateSyncException(PrivateSyncError.TOO_LARGE)
        val sha = metadata["sha"]?.jsonPrimitive?.contentOrNull?.takeIf(shaPattern::matches)
            ?: throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT)
        // Read immutable blob by SHA; Contents omits inline bytes for files over 1 MiB.
        val blob = request(url(link.owner, "git", "blobs", sha).build(), link.token)
            ?: throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT)
        if (blob["encoding"]?.jsonPrimitive?.contentOrNull != "base64" ||
            blob["sha"]?.jsonPrimitive?.contentOrNull != sha)
            throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT)
        val content = blob["content"]?.jsonPrimitive?.contentOrNull
            ?: throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT)
        val bytes = try { Base64.getDecoder().decode(content.replace("\n", "").replace("\r", "")) }
        catch (_: IllegalArgumentException) { throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT) }
        if (bytes.size > PrivateSyncCrypto.MAX_CIPHERTEXT) throw PrivateSyncException(PrivateSyncError.TOO_LARGE)
        return RemoteLibrary(sha, bytes)
    }

    fun write(link: PrivateSyncLink, bytes: ByteArray, expectedSha: String?): String {
        link.validate()
        if (!PrivateSyncLink.validToken(link.token)) throw PrivateSyncException(PrivateSyncError.WRONG_ROLE)
        if (bytes.size > PrivateSyncCrypto.MAX_CIPHERTEXT) throw PrivateSyncException(PrivateSyncError.TOO_LARGE)
        val body = buildJsonObject {
            put("message", "Update encrypted Sonora library")
            put("branch", link.branch)
            put("content", Base64.getEncoder().encodeToString(bytes))
            if (expectedSha != null) put("sha", expectedSha)
        }
        val response = request(url(link.owner, "contents", "library.enc").build(), link.token, body)
            ?: throw PrivateSyncException(PrivateSyncError.NETWORK)
        return response["content"]?.jsonObject?.get("sha")?.jsonPrimitive?.contentOrNull?.takeIf(shaPattern::matches)
            ?: throw PrivateSyncException(PrivateSyncError.NETWORK)
    }

    private fun request(url: HttpUrl, token: String, body: JsonObject? = null, allowMissing: Boolean = false,
        accept: String = "application/vnd.github+json"): JsonObject? {
        val request = Request.Builder().url(url)
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", "2022-11-28")
            .apply { if (body != null) put(body.toString().toRequestBody("application/json".toMediaType())) }
            .build()
        try {
            return client.newCall(request).execute().use { response ->
                if (allowMissing && response.code == 404) return@use null
                if (!response.isSuccessful) throw PrivateSyncException(when (response.code) {
                    401, 403, 429 -> PrivateSyncError.AUTH
                    404 -> PrivateSyncError.INVALID_REPOSITORY
                    409, 422 -> PrivateSyncError.CONFLICT
                    else -> PrivateSyncError.NETWORK
                })
                val stream = response.body?.byteStream() ?: throw PrivateSyncException(PrivateSyncError.NETWORK)
                PrivateSyncCrypto.json.parseToJsonElement(
                    PrivateSyncCrypto.readBounded(stream, maxResponse).decodeToString()
                ).jsonObject
            }
        } catch (e: PrivateSyncException) { throw e }
        catch (_: IOException) { throw PrivateSyncException(PrivateSyncError.NETWORK) }
        catch (_: Exception) { throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT) }
    }
}

data class PrivateSyncStatus(val publisher: Boolean, val owner: String)
data class PrivateSyncResult(val counts: PrivateLibraryCounts, val unchanged: Boolean = false)

/**
 * Explicit one-way sync: one designated publisher, any number of receiving
 * devices. Never silently overwrites a revision it did not publish; receiving
 * only adds library data. No background uploads or additional infrastructure.
 */
@Singleton
class PrivateLibrarySync internal constructor(
    private val vault: PrivateSyncVault,
    private val library: PrivateLibraryStore,
    private val remote: PrivateGitHubClient,
) {
    @Inject internal constructor(vault: PrivateSyncVault, library: PrivateLibraryStore) :
        this(vault, library, PrivateGitHubClient())

    private val mutex = Mutex()

    private suspend fun <T> operation(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: PrivateSyncException) { throw e }
            catch (_: Exception) { throw PrivateSyncException(PrivateSyncError.UNKNOWN) }
        }
    }

    suspend fun status(): PrivateSyncStatus? = operation {
        vault.load()?.let { PrivateSyncStatus(it.publisher, it.link.owner) }
    }

    suspend fun configure(token: String): PrivateSyncStatus = operation {
        if (vault.load() != null) throw PrivateSyncException(PrivateSyncError.WRONG_ROLE)
        val name = PrivateSyncLink.OWNER
        val secret = token.trim()
        if (!PrivateSyncLink.validToken(secret)) throw PrivateSyncException(PrivateSyncError.INVALID_CODE)
        val link = PrivateSyncLink(name, PrivateSyncLink.BRANCH, secret, PrivateSyncCrypto.newKey())
        remote.verify(link)
        // A new secret must never replace a snapshot encrypted under another key.
        if (remote.read(link) != null) throw PrivateSyncException(PrivateSyncError.CONFLICT)
        vault.save(PrivateSyncConfig(link, publisher = true))
        PrivateSyncStatus(true, name)
    }

    suspend fun join(code: String): PrivateSyncStatus = operation {
        if (vault.load() != null) throw PrivateSyncException(PrivateSyncError.WRONG_ROLE)
        val link = PrivateSyncCrypto.parseCode(code)
        remote.verify(link)
        val snapshot = remote.read(link) ?: throw PrivateSyncException(PrivateSyncError.NO_SNAPSHOT)
        // Validate the code's encryption key before accepting it.
        PrivateSyncCrypto.decode(PrivateSyncCrypto.open(snapshot.bytes, link))
        vault.save(PrivateSyncConfig(link, publisher = false))
        PrivateSyncStatus(false, link.owner)
    }

    suspend fun code(): String = operation {
        val config = vault.load() ?: throw PrivateSyncException(PrivateSyncError.WRONG_ROLE)
        if (!config.publisher || config.lastSha == null) throw PrivateSyncException(PrivateSyncError.NO_SNAPSHOT)
        PrivateSyncCrypto.linkCode(config.link)
    }

    suspend fun publish(): PrivateSyncResult = operation {
        val config = vault.load()?.takeIf { it.publisher } ?: throw PrivateSyncException(PrivateSyncError.WRONG_ROLE)
        remote.verify(config.link)
        val snapshot = library.snapshot()
        val plaintext = PrivateSyncCrypto.encode(snapshot)
        val current = remote.read(config.link)
        val unchanged = current != null && PrivateSyncCrypto.open(current.bytes, config.link).contentEquals(plaintext)
        if (!unchanged && current?.sha != config.lastSha)
            throw PrivateSyncException(PrivateSyncError.CONFLICT)
        val revision = if (unchanged) checkNotNull(current).sha else remote.write(
            config.link, PrivateSyncCrypto.seal(plaintext, config.link), config.lastSha
        )
        vault.save(config.copy(lastSha = revision))
        PrivateSyncResult(PrivateLibraryCounts(snapshot.tracks.size, snapshot.playlists.size,
            (snapshot.tracks.filter { it.likedAt != null }.map { it.id } + snapshot.playlists
                .filter { it.type == "LIKED_SONGS" }.flatMap { it.members }.map { it.track }).distinct().size,
            snapshot.omitted), unchanged)
    }

    suspend fun receive(): PrivateSyncResult = operation {
        val config = vault.load()?.takeUnless { it.publisher } ?: throw PrivateSyncException(PrivateSyncError.WRONG_ROLE)
        remote.verify(config.link)
        val current = remote.read(config.link) ?: throw PrivateSyncException(PrivateSyncError.NO_SNAPSHOT)
        val snapshot = PrivateSyncCrypto.decode(PrivateSyncCrypto.open(current.bytes, config.link))
        val counts = library.merge(snapshot)
        vault.save(config.copy(lastSha = current.sha))
        PrivateSyncResult(counts)
    }

    suspend fun disconnect() = operation { vault.clear() }
}
