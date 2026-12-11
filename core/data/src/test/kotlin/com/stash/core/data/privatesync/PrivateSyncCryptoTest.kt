package com.stash.core.data.privatesync

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.Base64

class PrivateSyncCryptoTest {
    private fun link() = PrivateSyncLink("test-user", "main", "github_pat_" + "x".repeat(60), PrivateSyncCrypto.newKey())

    @Test fun encryptedSnapshotRoundTripAndRandomNonce() {
        val link = link()
        val snapshot = PrivateLibrarySnapshot(tracks = emptyList(), playlists = emptyList())
        val plain = PrivateSyncCrypto.encode(snapshot)
        val first = PrivateSyncCrypto.seal(plain, link)
        val second = PrivateSyncCrypto.seal(plain, link)
        assertFalse(first.contentEquals(second))
        assertEquals(snapshot, PrivateSyncCrypto.decode(PrivateSyncCrypto.open(first, link)))
    }

    @Test fun tamperingAndWrongKeyFailBeforeDecode() {
        val link = link()
        val sealed = PrivateSyncCrypto.seal("test".encodeToByteArray(), link)
        val tampered = sealed.clone().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        for ((blob, credentials) in listOf(tampered to link, sealed to link.copy(key = PrivateSyncCrypto.newKey()), sealed to link.copy(owner = "different"))) {
            val error = runCatching { PrivateSyncCrypto.open(blob, credentials) }.exceptionOrNull()
            assertEquals(PrivateSyncError.INVALID_SNAPSHOT, (error as PrivateSyncException).reason)
        }
    }

    @Test fun codeRoundTripAndCredentialRedaction() {
        val link = link()
        val code = PrivateSyncCrypto.linkCode(link)
        assertEquals(link, PrivateSyncCrypto.parseCode(code))
        assertFalse(link.toString().contains(link.token))
        assertFalse(PrivateSyncConfig(link, true).toString().contains(link.key))
        assertTrue(runCatching { PrivateSyncCrypto.parseCode("SONORA1.invalid") }.isFailure)
        assertTrue(runCatching { PrivateSyncCrypto.linkCode(link.copy(token = "ghp_classic")) }.isFailure)
    }

    @Test fun boundedReadRejectsExcess() {
        assertArrayEquals(byteArrayOf(1,2), PrivateSyncCrypto.readBounded(ByteArrayInputStream(byteArrayOf(1,2)), 2))
        val error = runCatching {
            PrivateSyncCrypto.readBounded(ByteArrayInputStream(byteArrayOf(1,2,3)), 2)
        }.exceptionOrNull()
        assertEquals(PrivateSyncError.TOO_LARGE, (error as PrivateSyncException).reason)
    }

    @Test fun refusesPublicRepositoryAndNeverWrites() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"private":false,"full_name":"test-user/Sonora-Sync","default_branch":"main"}"""))
            val api = PrivateGitHubClient(base = server.url("/"))
            val error = runCatching { api.verify(link()) }.exceptionOrNull()
            assertEquals(PrivateSyncError.INVALID_REPOSITORY, (error as PrivateSyncException).reason)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun gitBlobReadAndCompareAndSwapWrite() {
        val link = link()
        val sha = "a".repeat(40)
        val next = "b".repeat(40)
        val bytes = byteArrayOf(1, 2, 3)
        val encoded = Base64.getEncoder().encodeToString(bytes)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"private":true,"full_name":"test-user/Sonora-Sync","default_branch":"main"}"""))
            server.enqueue(MockResponse().setBody("""{"type":"file","sha":"$sha"}"""))
            server.enqueue(MockResponse().setBody("""{"sha":"$sha","encoding":"base64","content":"$encoded"}"""))
            server.enqueue(MockResponse().setBody("""{"content":{"sha":"$next"}}"""))
            val api = PrivateGitHubClient(base = server.url("/"))
            api.verify(link)
            assertArrayEquals(bytes, api.read(link)!!.bytes)
            assertEquals(next, api.write(link, bytes, sha))
            val requests = List(4) { server.takeRequest() }
            assertEquals("Bearer ${link.token}", requests[0].getHeader("Authorization"))
            assertEquals("/repos/test-user/Sonora-Sync/contents/library.enc?ref=main", requests[1].path)
            assertEquals("/repos/test-user/Sonora-Sync/git/blobs/$sha", requests[2].path)
            assertEquals("PUT", requests[3].method)
            val body = requests[3].body.readUtf8()
            assertTrue(body.contains(sha))
            assertTrue(body.contains(encoded))
            assertFalse(body.contains(link.token))
        }
    }

    @Test fun staleWriteIsAConflictNotAnUnconditionalRetry() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(409))
            val api = PrivateGitHubClient(base = server.url("/"))
            val error = runCatching { api.write(link(), byteArrayOf(1), "a".repeat(40)) }.exceptionOrNull()
            assertEquals(PrivateSyncError.CONFLICT, (error as PrivateSyncException).reason)
            assertEquals(1, server.requestCount)
        }
    }
}
