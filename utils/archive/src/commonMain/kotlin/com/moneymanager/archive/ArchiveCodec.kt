package com.moneymanager.archive

import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.operations.IvAuthenticatedCipher
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlin.coroutines.cancellation.CancellationException

/** Thrown when an archive can't be decrypted (wrong password) or is tampered with / corrupted. */
class ArchiveDecryptionException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Compresses then encrypts a byte payload (and the inverse). Pure commonMain so every remote-storage
 * backend reuses the same shrink/encrypt pipeline (issue #86, point 7).
 *
 * Layout: `MAGIC | VERSION | salt[16] | AES-GCM(deflate(plain))`. The AES-GCM ciphertext produced by
 * cryptography-kotlin already embeds the random 12-byte IV and the authentication tag, so a wrong
 * password or tampering surfaces as an authentication failure during [unpack].
 */
object ArchiveCodec {
    private val MAGIC = byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 'A'.code.toByte(), 'R'.code.toByte())

    /**
     * zlib's fastest (1) to smallest (9). On a 380 MB database level 9 took ~75 s against ~5 s for level 1, for an
     * archive only ~3% smaller, so the default is the fastest.
     */
    const val MIN_COMPRESSION_LEVEL = 1
    const val MAX_COMPRESSION_LEVEL = 9
    const val DEFAULT_COMPRESSION_LEVEL = 1
    private const val VERSION: Byte = 1
    private const val SALT_LENGTH = 16
    private const val KEY_LENGTH = 32
    private const val PBKDF2_ITERATIONS = 210_000
    private val headerLength = MAGIC.size + 1 + SALT_LENGTH

    suspend fun pack(
        plain: ByteArray,
        password: String,
        compressionLevel: Int = DEFAULT_COMPRESSION_LEVEL,
    ): ByteArray {
        require(password.isNotEmpty()) { "Password must not be empty" }
        require(compressionLevel in MIN_COMPRESSION_LEVEL..MAX_COMPRESSION_LEVEL) {
            "Compression level must be $MIN_COMPRESSION_LEVEL..$MAX_COMPRESSION_LEVEL, was $compressionLevel"
        }
        val compressed = deflate(plain, compressionLevel)
        val salt = CryptographyRandom.nextBytes(SALT_LENGTH)
        val ciphertext = cipherFor(password, salt).encrypt(compressed)
        return MAGIC + byteArrayOf(VERSION) + salt + ciphertext
    }

    suspend fun unpack(
        packed: ByteArray,
        password: String,
    ): ByteArray {
        require(password.isNotEmpty()) { "Password must not be empty" }
        val [salt, ciphertext] = splitArchive(packed)
        // Both decrypt and inflate can fail on a wrong password or corrupted/truncated archive; surface
        // either as ArchiveDecryptionException (the contract verify()/hydrate() rely on) while letting
        // coroutine cancellation propagate untouched.
        val compressed = asArchiveFailure { cipherFor(password, salt).decrypt(ciphertext) }
        return asArchiveFailure { inflate(compressed) }
    }

    private inline fun <T> asArchiveFailure(block: () -> T): T =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (expected: Throwable) {
            // Throwable, not Exception: in the browser, WebCrypto's and the streams' failures are JavaScript errors.
            throw ArchiveDecryptionException("Wrong password or corrupted archive", expected)
        }

    /** Validates the header and returns the (salt, ciphertext) sections, or throws if malformed. */
    private fun splitArchive(packed: ByteArray): Pair<ByteArray, ByteArray> {
        if (packed.size < headerLength || !packed.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw ArchiveDecryptionException("Not a Money Manager archive")
        }
        val version = packed[MAGIC.size]
        if (version != VERSION) {
            throw ArchiveDecryptionException("Unsupported archive version: $version")
        }
        return packed.copyOfRange(MAGIC.size + 1, headerLength) to packed.copyOfRange(headerLength, packed.size)
    }

    private suspend fun cipherFor(
        password: String,
        salt: ByteArray,
    ): IvAuthenticatedCipher {
        val provider = CryptographyProvider.Default
        val derivation =
            provider.get(PBKDF2).secretDerivation(
                digest = SHA256,
                iterations = PBKDF2_ITERATIONS,
                outputSize = KEY_LENGTH.bytes,
                salt = salt,
            )
        val keyBytes = derivation.deriveSecretToByteArray(password.encodeToByteArray())
        val key = provider.get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, keyBytes)
        return key.cipher()
    }
}
