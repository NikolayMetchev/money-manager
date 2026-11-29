package com.moneymanager.bazel.kmp.resolver

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NpmTest {
    private fun npmMeta(
        deps: String,
        peers: String,
        peerMeta: String,
    ): ByteArray =
        """{"dependencies":$deps,"peerDependencies":$peers,"peerDependenciesMeta":$peerMeta,"dist":{"tarball":"https://registry.example/t.tgz","integrity":"sha512-abc"}}"""
            .encodeToByteArray()

    private fun npm(
        files: Map<String, ByteArray>,
        forces: Map<String, String> = emptyMap(),
    ): NpmResolver = NpmResolver(Fetcher(emptyList(), transport(files), retryDelayMillis = 0), REPO, forces.toMutableMap())

    @Test
    fun npmDepsOfReadsTheKlibPackageJson() {
        val klib = zip(mapOf("package.json" to """{"name":"x","dependencies":{"@js-joda/core":"3.2.0"}}""".encodeToByteArray()))
        val fetcher = Fetcher(emptyList(), transport(mapOf("/x.klib" to klib)), retryDelayMillis = 0)

        assertEquals(mapOf("@js-joda/core" to "3.2.0"), fetcher.npmDepsOf(LibraryFile("x.klib", "$REPO/x.klib", "")))
    }

    @Test
    fun closureForcesVersionsAndInstallsRequiredPeers() {
        val r =
            npm(
                mapOf(
                    "/@js-joda/timezone/3.1.0" to
                        npmMeta(
                            "{}",
                            """{"@js-joda/core":">=5.7.0","optional-peer":"^1.0.0"}""",
                            """{"optional-peer":{"optional":true}}""",
                        ),
                    "/@js-joda/core/6.3.0" to npmMeta("{}", "{}", "{}"),
                ),
                forces = mapOf("@js-joda/core" to "6.3.0"),
            )

        r.closure(r.pinned(mapOf("@js-joda/timezone" to "3.1.0")))

        assertEquals(setOf("@js-joda/timezone@3.1.0", "@js-joda/core@6.3.0"), r.into.keys)
        assertEquals(mapOf("@js-joda/core" to "6.3.0"), r.into.getValue("@js-joda/timezone@3.1.0").deps)
    }

    @Test
    fun closureRejectsARange() {
        val r = npm(mapOf("/a/1.0.0" to npmMeta("""{"b":"^2.0.0"}""", "{}", "{}")))

        val e = assertFailsWith<IllegalArgumentException> { r.closure(mapOf("a" to "1.0.0")) }
        assertTrue("b@^2.0.0" in e.message.orEmpty(), e.message)
    }

    @Test
    fun closureAcceptsAPreReleaseVersion() {
        val r = npm(mapOf("/a/3.54.1-build1" to npmMeta("{}", "{}", "{}")))

        r.closure(mapOf("a" to "3.54.1-build1"))

        assertTrue("a@3.54.1-build1" in r.into)
    }
}
