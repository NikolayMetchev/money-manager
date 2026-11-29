package com.moneymanager.bazel.kmp.checks.unuseddeps

import kotlin.test.Test
import kotlin.test.assertEquals

class UnusedDepsTest {
    // One jdeps Dependency entry: path = 1, kind = 2.
    private fun dependency(
        path: String,
        kind: Int,
    ): ByteArray {
        val inner = byteArrayOf(0x0a, path.length.toByte()) + path.encodeToByteArray() + byteArrayOf(0x10, kind.toByte())
        return byteArrayOf(0x0a, inner.size.toByte()) + inner
    }

    @Test
    fun unusedDepsCountOnlyTheirOwnJars() {
        val data =
            dependency("bin/core.abi.jar", 0) +
                dependency("bin/bigdecimal.abi.jar", KIND_UNUSED.toInt()) +
                dependency("ext/json.jar", 1) +
                // rule_label, success
                byteArrayOf(0x12, 3, '/'.code.toByte(), '/'.code.toByte(), 'a'.code.toByte(), 0x18, 1)

        val used = usedJars(data)
        val declared =
            listOf(
                Dep("//app/model/core", listOf("bin/core.abi.jar")),
                Dep("//utils/bigdecimal", listOf("bin/bigdecimal.abi.jar")),
                Dep("@maven_kmp//:json", listOf("ext/json.jar")),
                Dep("//utils/files", listOf("bin/files.abi.jar")),
            )

        assertEquals(listOf("//utils/bigdecimal", "//utils/files"), unusedDeps(declared, used))
    }
}
