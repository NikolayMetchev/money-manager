package com.moneymanager.bazel.kmp.resolver

import kotlin.test.Test
import kotlin.test.assertEquals

class NetrcTest {
    @Test
    fun readsEveryMachineEntryWhateverTheLayout() {
        val logins =
            netrcLogins(
                """
                machine maven.pkg.github.com
                  login octocat
                  password secret

                machine example.org login a password b
                """.trimIndent(),
            )

        assertEquals(mapOf("maven.pkg.github.com" to ("octocat" to "secret"), "example.org" to ("a" to "b")), logins)
    }

    @Test
    fun skipsAnEntryWithoutAPassword() {
        assertEquals(emptyMap(), netrcLogins("machine example.org login a"))
    }
}
