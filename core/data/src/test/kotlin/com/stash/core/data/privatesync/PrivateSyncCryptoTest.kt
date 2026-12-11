package com.stash.core.data.privatesync

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.Base64

class PrivateSyncCryptoTest {
    private fun link() = PrivateSyncLink(PrivateSyncLink.OWNER, PrivateSyncLink.BRANCH, "github_pat_" + "x".repeat(60), PrivateSyncCrypto.newKey())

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
        assertEquals(link.copy(token = ""), PrivateSyncCrypto.parseCode(code))
        assertFalse(code.contains(link.token))
        assertEquals("SONORA1." + link.key, code)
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

    private fun MockWebServer.legacyRepo() {
        enqueue(MockResponse().setResponseCode(404))
        enqueue(MockResponse().setBody("""{"id":1420013032,"full_name":"FernandoDevCode/N-STOP"}"""))
    }

    @Test fun refusesUnexpectedBranchAndNeverWrites() {
        MockWebServer().use { server ->
            server.legacyRepo()
            server.enqueue(MockResponse().setBody("""{"name":"nonstop"}"""))
            val api = PrivateGitHubClient(base = server.url("/"))
            val error = runCatching { api.verify(link()) }.exceptionOrNull()
            assertEquals(PrivateSyncError.INVALID_REPOSITORY, (error as PrivateSyncException).reason)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun gitBlobReadAndCompareAndSwapWrite() {
        val link = link()
        val sha = "a".repeat(40)
        val next = "b".repeat(40)
        val bytes = byteArrayOf(1, 2, 3)
        val encoded = Base64.getEncoder().encodeToString(bytes)
        MockWebServer().use { server ->
            server.legacyRepo()
            server.enqueue(MockResponse().setBody("""{"name":"sonora-sync"}"""))
            server.enqueue(MockResponse().setBody("""{"type":"file","sha":"$sha"}"""))
            server.enqueue(MockResponse().setBody("""{"sha":"$sha","encoding":"base64","content":"$encoded"}"""))
            server.enqueue(MockResponse().setBody("""{"content":{"sha":"$next"}}"""))
            val api = PrivateGitHubClient(base = server.url("/"))
            api.verify(link)
            assertArrayEquals(bytes, api.read(link)!!.bytes)
            assertEquals(next, api.write(link, bytes, sha))
            val requests = List(6) { server.takeRequest() }.drop(2)
            assertEquals("Bearer ${link.token}", requests[0].getHeader("Authorization"))
            assertEquals("/repos/FernandoDevCode/N-STOP/contents/library.enc?ref=sonora-sync", requests[1].path)
            assertEquals("/repos/FernandoDevCode/N-STOP/git/blobs/$sha", requests[2].path)
            assertEquals("PUT", requests[3].method)
            assertEquals("/repos/FernandoDevCode/N-STOP/branches/sonora-sync", requests[0].path)
            val body = requests[3].body.readUtf8()
            assertTrue(body.contains(sha))
            assertTrue(body.contains(encoded))
            assertFalse(body.contains(link.token))
        }
    }

    @Test fun renamedRepositoryReadsExistingV1Ciphertext() {
        val link = link().copy(token = "")
        val sha = "a".repeat(40)
        val plain = PrivateSyncCrypto.encode(PrivateLibrarySnapshot(tracks = emptyList(), playlists = emptyList()))
        val encoded = Base64.getEncoder().encodeToString(PrivateSyncCrypto.seal(plain, link))
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"id":1420013032,"full_name":"FernandoDevCode/Sonora"}"""))
            server.enqueue(MockResponse().setBody("""{"name":"sonora-sync"}"""))
            server.enqueue(MockResponse().setBody("""{"type":"file","sha":"$sha"}"""))
            server.enqueue(MockResponse().setBody("""{"sha":"$sha","encoding":"base64","content":"$encoded"}"""))
            val api = PrivateGitHubClient(base = server.url("/"))
            api.verify(link)
            assertArrayEquals(plain, PrivateSyncCrypto.open(api.read(link)!!.bytes, link))
            repeat(4) {
                val request = server.takeRequest()
                assertTrue(request.path!!.startsWith("/repos/FernandoDevCode/Sonora"))
                assertNull(request.getHeader("Authorization"))
            }
        }
    }

    @Test fun refusesReplacementRepositoryAndDoesNotWrite() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"id":99,"full_name":"FernandoDevCode/Sonora"}"""))
            val api = PrivateGitHubClient(base = server.url("/"))
            val error = runCatching { api.verify(link()) }.exceptionOrNull()
            assertEquals(PrivateSyncError.INVALID_REPOSITORY, (error as PrivateSyncException).reason)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun receiverReadsWithoutTokenAndCannotWrite() {
        val link = link().copy(token = "")
        val sha = "a".repeat(40)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"type":"file","sha":"$sha"}"""))
            server.enqueue(MockResponse().setBody("""{"sha":"$sha","encoding":"base64","content":"AQID"}"""))
            val api = PrivateGitHubClient(base = server.url("/"))
            assertArrayEquals(byteArrayOf(1, 2, 3), api.read(link)!!.bytes)
            repeat(2) { assertNull(server.takeRequest().getHeader("Authorization")) }
            val failure = runCatching { api.write(link, byteArrayOf(1), sha) }.exceptionOrNull()
            assertEquals(PrivateSyncError.WRONG_ROLE, (failure as PrivateSyncException).reason)
            assertEquals(2, server.requestCount)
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
