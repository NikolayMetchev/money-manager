package com.moneymanager.bazel.kmp.constants

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// The generator's cases (ported from the Gradle build's GenerateKotlinConstantsTaskTest).
class KotlinConstantsGeneratorTest {
    @Test
    fun shortValuesRenderAsConstValsWithEscapes() {
        val source = render("a.b", "Gen", ":m:gen", mapOf("V" to "x\t\"$\\\né"), emptyMap())

        for (want in listOf("const val V: String = \"x\\t\\\"$\\\\\\n\\u00e9\"", "package a.b", "internal object Gen {")) {
            assertTrue(want in source, "no $want in\n$source")
        }
        assertFalse("decode" in source, source)
    }

    @Test
    fun dollarIsEscapedOnlyWhereItWouldStartATemplate() {
        // `$$"…"`: a lone `$` is a plain dollar.
        assertEquals($$"\"a\\$b \\${c} $1 $\"", kotlinStringLiteral($$"a$b ${c} $1 $"))
    }

    @Test
    fun longValuesAreSplitIntoLiteralsThatJoinBackToTheValue() {
        val value = "a".repeat(MAX_LITERAL_CHARS - 1) + "😀" + "b".repeat(MAX_LITERAL_CHARS)

        val chunks = chunkLiteral(value)

        chunks.forEach { assertTrue(it.length <= MAX_LITERAL_CHARS, "chunk of ${it.length}") }
        assertEquals(value, chunks.joinToString(""))
        assertFalse(chunks[0].last().isHighSurrogate(), "a surrogate pair was split")
        val source = render("a", "Gen", ":gen", mapOf("BIG" to value), emptyMap())
        assertTrue("val BIG: String =\n        listOf(" in source, source.take(200))
    }

    @Test
    fun obfuscatedValuesDecodeBackAndNeverContainThePlaintext() {
        val secret = "GOCSPX-secret"
        // The obfuscation google_oauth.bzl does in Starlark.
        val hex =
            secret
                .mapIndexed { i, c -> (c.code xor ((XOR_BASE + i) and 0xFFFF)).toString(16).padStart(4, '0') }
                .joinToString("")

        val source = render("a", "Gen", ":gen", emptyMap(), mapOf("SECRET" to hex))

        assertFalse("GOCSPX" in source, source)
        assertTrue("val SECRET: String = decode(intArrayOf(" in source, source)
        // Mirrors the generated decode().
        val decoded =
            hex.chunked(4).mapIndexed { i, code -> (code.toInt(16) xor ((XOR_BASE + i) and 0xFFFF)).toChar() }
        assertEquals(secret, decoded.joinToString(""))
    }

    @Test
    fun binaryValuesRenderAsBase64InPiecesThatDecodeToTheBytes() {
        val bytes = ByteArray(MAX_LITERAL_CHARS * 2) { (it % 251).toByte() }

        val source = render("a", "Gen", ":gen", emptyMap(), emptyMap(), mapOf("FONT" to bytes))

        assertTrue("import kotlin.io.encoding.Base64" in source, source.take(200))
        assertTrue("val FONT: ByteArray" in source, source.take(200))
        val pieces = Regex("^ {20}\"(.*)\",$", RegexOption.MULTILINE).findAll(source).map { it.groupValues[1] }.toList()
        assertTrue(pieces.size > 1)
        assertTrue(bytes.contentEquals(Base64.decode(pieces.joinToString(""))))
    }
}
