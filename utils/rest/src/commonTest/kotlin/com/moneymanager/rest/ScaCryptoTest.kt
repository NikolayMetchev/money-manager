package com.moneymanager.rest

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.RSA
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScaCryptoTest {
    @Test
    fun generatedKeysArePkcs8AndSpkiPem() =
        runTest {
            val pair = generateScaKeyPair()

            assertTrue(pair.privateKeyPem.startsWith("-----BEGIN PRIVATE KEY-----"))
            assertTrue(pair.publicKeyPem.startsWith("-----BEGIN PUBLIC KEY-----"))
            assertFalse("PRIVATE KEY" in pair.toString())
        }

    @Test
    fun generatedKeySignaturesVerifyWithItsPublicKey() =
        runTest {
            val pair = generateScaKeyPair()
            val rsa = CryptographyProvider.Default.get(RSA.PKCS1)
            val message = "one-time-token-1234".encodeToByteArray()
            val signature =
                rsa
                    .privateKeyDecoder(SHA256)
                    .decodeFromByteArray(RSA.PrivateKey.Format.PEM.Generic, pair.privateKeyPem.encodeToByteArray())
                    .signatureGenerator()
                    .generateSignature(message)
            val publicKey =
                rsa
                    .publicKeyDecoder(SHA256)
                    .decodeFromByteArray(RSA.PublicKey.Format.PEM.Generic, pair.publicKeyPem.encodeToByteArray())

            assertTrue(publicKey.signatureVerifier().tryVerifySignature(message, signature))
        }
}
