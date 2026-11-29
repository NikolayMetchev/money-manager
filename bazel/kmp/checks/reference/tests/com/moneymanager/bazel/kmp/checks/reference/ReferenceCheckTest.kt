package com.moneymanager.bazel.kmp.checks.reference

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ReferenceCheckTest {
    @Test
    fun scanSkipsCommentsAndReportsLines() {
        val file = File.createTempFile("Source", ".kt")
        file.writeText(
            "package a\n" +
                "// FooWriteRepository in a line comment\n" +
                "/** KDoc naming FooWriteRepository */\n" +
                " * FooWriteRepository in a block comment\n" +
                "class A(private val repo: FooWriteRepository)\n" +
                "val notOne = FooWriteRepositoryX\n",
        )

        val found = scan(file, Regex("\\b[A-Za-z]+WriteRepository\\b"))

        assertEquals(listOf("5  class A(private val repo: FooWriteRepository)"), found)
    }
}
