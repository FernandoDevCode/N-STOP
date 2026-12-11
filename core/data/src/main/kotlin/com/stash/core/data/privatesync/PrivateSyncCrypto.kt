package com.stash.core.data.privatesync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

enum class PrivateSyncError {
    INVALID_CODE, INVALID_REPOSITORY, AUTH, NETWORK, CONFLICT, NO_SNAPSHOT,
    TOO_LARGE, INVALID_SNAPSHOT, STORAGE, WRONG_ROLE, UNKNOWN
}

class PrivateSyncException(val reason: PrivateSyncError) : Exception(reason.name)

@Serializable
internal data class PrivateSyncLink(
    val owner: String,
    val branch: String,
    val token: String,
    val key: String,
) {
    override fun toString() = "PrivateSyncLink(redacted)"
    fun validate() {
        if (owner != OWNER || branch != BRANCH || (token.isNotEmpty() && !validToken(token))) {
            throw PrivateSyncException(PrivateSyncError.INVALID_CODE)
        }
        val bytes = try { PrivateSyncCrypto.unbase64Url(key) } catch (_: Exception) {
            throw PrivateSyncException(PrivateSyncError.INVALID_CODE)
        }
        if (bytes.size != 32) throw PrivateSyncException(PrivateSyncError.INVALID_CODE)
    }

    companion object {
        const val OWNER = "FernandoDevCode"
        const val BRANCH = "sonora-sync"
        fun validToken(s: String) = Regex("^github_pat_[A-Za-z0-9_]{20,300}$").matches(s)
    }
}

@Serializable
internal data class PrivateSyncConfig(
    val link: PrivateSyncLink,
    val publisher: Boolean,
    val lastSha: String? = null,
) {
    override fun toString() = "PrivateSyncConfig(redacted)"
}

internal object PrivateSyncCrypto {
    const val MAX_CIPHERTEXT = 8 * 1024 * 1024
    const val MAX_PLAINTEXT = 32 * 1024 * 1024
    private const val PREFIX = "SONORA1."
    private val magic = byteArrayOf(83, 78, 82, 1)
    private val random = SecureRandom()
    val json = Json { encodeDefaults = true }

    fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun unbase64Url(s: String): ByteArray = Base64.getUrlDecoder().decode(s)
    fun newKey(): String = base64Url(ByteArray(32).also(random::nextBytes))

    fun linkCode(link: PrivateSyncLink): String {
        link.validate()
        return PREFIX + link.key
    }

    fun parseCode(text: String): PrivateSyncLink {
        val code = text.trim()
        if (!code.startsWith(PREFIX) || code.length > 4096) throw PrivateSyncException(PrivateSyncError.INVALID_CODE)
        return try {
            PrivateSyncLink(PrivateSyncLink.OWNER, PrivateSyncLink.BRANCH, "", code.removePrefix(PREFIX))
                .also { it.validate() }
        } catch (_: Exception) {
            throw PrivateSyncException(PrivateSyncError.INVALID_CODE)
        }
    }

    // Frozen v1 protocol domain: keep the historical slug even after a GitHub rename.
    // Changing it would invalidate every existing encrypted library and linking code.
    private fun aad(link: PrivateSyncLink) = ("sonora-library-v1|" + link.owner.lowercase() +
        "/n-stop|" + link.branch).encodeToByteArray()

    fun encode(snapshot: PrivateLibrarySnapshot): ByteArray {
        snapshot.validate()
        val bytes = json.encodeToString(PrivateLibrarySnapshot.serializer(), snapshot).encodeToByteArray()
        if (bytes.size > MAX_PLAINTEXT) throw PrivateSyncException(PrivateSyncError.TOO_LARGE)
        return bytes
    }

    fun seal(bytes: ByteArray, link: PrivateSyncLink): ByteArray {
        if (bytes.size > MAX_PLAINTEXT) throw PrivateSyncException(PrivateSyncError.TOO_LARGE)
        val compressed = ByteArrayOutputStream().also { output ->
            GZIPOutputStream(output).use { it.write(bytes) }
        }.toByteArray()
        if (compressed.size > MAX_CIPHERTEXT - 32) throw PrivateSyncException(PrivateSyncError.TOO_LARGE)
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(unbase64Url(link.key), "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad(link))
        return magic + nonce + cipher.doFinal(compressed)
    }

    fun open(bytes: ByteArray, link: PrivateSyncLink): ByteArray {
        if (bytes.size > MAX_CIPHERTEXT) throw PrivateSyncException(PrivateSyncError.TOO_LARGE)
        return try {
            require(bytes.size >= 32 && bytes.copyOfRange(0, 4).contentEquals(magic))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(unbase64Url(link.key), "AES"),
                GCMParameterSpec(128, bytes.copyOfRange(4, 16)))
            cipher.updateAAD(aad(link))
            val compressed = cipher.doFinal(bytes, 16, bytes.size - 16)
            GZIPInputStream(compressed.inputStream()).use { readBounded(it, MAX_PLAINTEXT) }
        } catch (e: PrivateSyncException) {
            throw e
        } catch (_: Exception) {
            throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT)
        }
    }

    fun decode(bytes: ByteArray): PrivateLibrarySnapshot = try {
        json.decodeFromString(PrivateLibrarySnapshot.serializer(), bytes.decodeToString()).also { it.validate() }
    } catch (_: Exception) {
        throw PrivateSyncException(PrivateSyncError.INVALID_SNAPSHOT)
    }

    fun readBounded(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n > limit - output.size()) throw PrivateSyncException(PrivateSyncError.TOO_LARGE)
            output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }
}

/** Device-only encrypted configuration, excluded from Android and manual backups. */
@Singleton
internal class PrivateSyncVault @Inject constructor(@ApplicationContext context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "sonora-private-sync-v1"))
    private val alias = "sonora.private.sync.v1"

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) throw PrivateSyncException(PrivateSyncError.STORAGE)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }

    fun load(): PrivateSyncConfig? {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        return try {
            val bytes = file.openRead().use { PrivateSyncCrypto.readBounded(it, 16 * 1024) }
            require(bytes.size >= 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            val plaintext = cipher.doFinal(bytes, 12, bytes.size - 12)
            PrivateSyncCrypto.json.decodeFromString(PrivateSyncConfig.serializer(), plaintext.decodeToString())
                .also { it.link.validate() }
        } catch (_: Exception) {
            throw PrivateSyncException(PrivateSyncError.STORAGE)
        }
    }

    fun save(config: PrivateSyncConfig) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            val bytes = cipher.iv + cipher.doFinal(
                PrivateSyncCrypto.json.encodeToString(PrivateSyncConfig.serializer(), config).encodeToByteArray()
            )
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        } catch (_: Exception) {
            throw PrivateSyncException(PrivateSyncError.STORAGE)
        }
    }

    fun clear() {
        file.delete()
    }
}
