package com.moneymanager.bazel.kmp.resolver

import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResolveTest {
    @Test
    fun compareVersions() {
        val ordered = listOf("1.0-dev1", "1.0-alpha01", "1.0-beta2", "1.0-rc1", "1.0", "1.0.1", "1.2", "1.10", "2.0.0-RC", "2.0.0")
        for ([a, b] in ordered.zipWithNext()) {
            assertTrue(compareVersions(a, b) < 0, "$a < $b")
            assertTrue(compareVersions(b, a) > 0, "$b > $a")
        }
        assertEquals(0, compareVersions("1.11.0", "1.11.0"))
    }

    @Test
    fun pickVariant() {
        val variants =
            listOf(
                variant("metadataApiElements", "org.gradle.usage" to "kotlin-metadata", "org.jetbrains.kotlin.platform.type" to "common"),
                variant(
                    "jvmApiElements-published",
                    "org.gradle.usage" to "java-api",
                    "org.gradle.category" to "library",
                    "org.jetbrains.kotlin.platform.type" to "jvm",
                    "org.gradle.jvm.environment" to "standard-jvm",
                ),
                variant(
                    "jvmRuntimeElements-published",
                    "org.gradle.usage" to "java-runtime",
                    "org.gradle.category" to "library",
                    "org.jetbrains.kotlin.platform.type" to "jvm",
                ),
                variant(
                    "androidReleaseApiElements",
                    "org.gradle.usage" to "java-api",
                    "org.gradle.category" to "library",
                    "org.jetbrains.kotlin.platform.type" to "androidJvm",
                ),
                variant(
                    "linuxX64ApiElements-published",
                    "org.gradle.usage" to "kotlin-api",
                    "org.gradle.category" to "library",
                    "org.jetbrains.kotlin.platform.type" to "native",
                    "org.jetbrains.kotlin.native.target" to "linux_x64",
                ),
                variant(
                    "wasmWasiApiElements-published",
                    "org.gradle.usage" to "kotlin-api",
                    "org.gradle.category" to "library",
                    "org.jetbrains.kotlin.platform.type" to "wasm",
                    "org.jetbrains.kotlin.wasm.target" to "wasi",
                ),
                variant(
                    "wasmJsApiElements-published",
                    "org.gradle.usage" to "kotlin-api",
                    "org.gradle.category" to "library",
                    "org.jetbrains.kotlin.platform.type" to "wasm",
                    "org.jetbrains.kotlin.wasm.target" to "js",
                ),
                variant(
                    "jsLegacyApiElements",
                    "org.gradle.usage" to "kotlin-api",
                    "org.gradle.category" to "library",
                    "org.jetbrains.kotlin.platform.type" to "js",
                    "org.jetbrains.kotlin.js.compiler" to "legacy",
                ),
                variant(
                    "jsApiElements-published",
                    "org.gradle.usage" to "kotlin-api",
                    "org.gradle.category" to "library",
                    "org.jetbrains.kotlin.platform.type" to "js",
                    "org.jetbrains.kotlin.js.compiler" to "ir",
                ),
                variant(
                    "linuxX64SourcesElements",
                    "org.gradle.usage" to "kotlin-runtime",
                    "org.gradle.category" to "documentation",
                    "org.jetbrains.kotlin.platform.type" to "native",
                    "org.jetbrains.kotlin.native.target" to "linux_x64",
                ),
            )
        val cases =
            listOf(
                Triple("jvm", "java-api", "jvmApiElements-published"),
                Triple("jvm", "java-runtime", "jvmRuntimeElements-published"),
                Triple("linuxX64", "kotlin-api", "linuxX64ApiElements-published"),
                Triple("mingwX64", "kotlin-api", null),
                Triple("wasmJs", "kotlin-api", "wasmJsApiElements-published"),
                Triple("js", "kotlin-api", "jsApiElements-published"),
            )
        for ([platform, usage, want] in cases) {
            assertEquals(want, pick(PLATFORMS.getValue(platform), usage, variants)?.name, "pick($platform, $usage)")
        }
    }

    @Test
    fun pickVariantRejectsNewerJvm() {
        val variants =
            listOf(
                Variant(
                    "jdk99",
                    mapOf(
                        "org.gradle.usage" to JsonPrimitive("java-api"),
                        "org.gradle.jvm.version" to JsonPrimitive(99),
                    ),
                ),
            )
        assertNull(pick(PLATFORMS.getValue("jvm"), "java-api", variants))
    }

    @Test
    fun parseCoordinate() {
        val c = Coordinate.parse("org.jetbrains.kotlinx:kotlinx-io-core:0.9.1")
        assertEquals("org.jetbrains.kotlinx:kotlinx-io-core", c.module)
        assertEquals("0.9.1", c.version)
        for (bad in listOf("g:a", "g::1", "g:a:1:x", ":a:1")) {
            assertFailsWith<IllegalArgumentException>(bad) { Coordinate.parse(bad) }
        }
    }

    // A BOM's constraints and a library's own dependencyConstraints raise the versions of what is depended on, as
    // Gradle's do, but neither brings a module in, and the BOM is no library.
    @Test
    fun constraintsRaiseVersionsButAddNothing() {
        val files = mutableMapOf<String, ByteArray>()

        fun library(
            artifact: String,
            version: String,
            variant: String,
        ) {
            files += pom("g", artifact, version, "")
            files["/g/$artifact/$version/$artifact-$version.module"] = """{"variants": [$variant]}""".encodeToByteArray()
        }

        fun jvm(
            deps: String,
            constraints: String,
        ) = """{"name": "jvmApiElements", "attributes": {"org.gradle.usage": "java-api", "org.jetbrains.kotlin.platform.type": "jvm"},
            "dependencies": [$deps], "dependencyConstraints": [$constraints], "files": []}"""
        library(
            "lib",
            "1",
            jvm(
                """{"group": "g", "module": "dep", "version": {"requires": "1"}},
                {"group": "g", "module": "other", "version": {"requires": "1"}},
                {"group": "g", "module": "bom", "version": {"requires": "1"}, "attributes": {"org.gradle.category": "platform"}}""",
                """{"group": "g", "module": "other", "version": {"requires": "3"}}, {"group": "g", "module": "absent", "version": {"requires": "1"}}""",
            ),
        )
        library(
            "bom",
            "1",
            """{"name": "apiElements", "attributes": {"org.gradle.category": "platform"},
            "dependencyConstraints": [{"group": "g", "module": "dep", "version": {"requires": "2"}},
                {"group": "g", "module": "unused", "version": {"requires": "9"}}]}""",
        )
        for (v in listOf("1", "2")) library("dep", v, jvm("", ""))
        for (v in listOf("1", "3")) library("other", v, jvm("", ""))
        val r = Resolver(repository(files))

        val [got, _] = r.resolve(PLATFORMS.getValue("jvm"), listOf(Coordinate("g", "lib", "1")))

        assertEquals(mapOf("g:lib" to "1", "g:dep" to "2", "g:other" to "3"), got.mapValues { it.value.version })
    }

    @Test
    fun pomBomConstrainsItsManagedVersions() {
        val files = mutableMapOf<String, ByteArray>()
        files +=
            pom(
                "g",
                "bom",
                "1",
                "<packaging>pom</packaging>" +
                    managed("<dependency><groupId>g</groupId><artifactId>dep</artifactId><version>2</version></dependency>"),
            )
        files += pom("g", "lib", "1", "")
        files["/g/lib/1/lib-1.module"] =
            """{"variants": [{"name": "jvmApiElements",
            "attributes": {"org.gradle.usage": "java-api", "org.jetbrains.kotlin.platform.type": "jvm"},
            "dependencies": [{"group": "g", "module": "dep", "version": {"requires": "1"}},
                {"group": "g", "module": "bom", "version": {"requires": "1"},
                    "attributes": {"org.gradle.category": "platform"}}]}]}""".encodeToByteArray()
        for (v in listOf("1", "2")) {
            files += pom("g", "dep", v, "")
            files["/g/dep/$v/dep-$v.jar"] = "jar".encodeToByteArray()
        }
        val r = Resolver(repository(files))

        val [got, _] = r.resolve(PLATFORMS.getValue("jvm"), listOf(Coordinate("g", "lib", "1")))

        assertEquals("2", got["g:dep"]?.version)
    }

    @Test
    fun pickVariantAcceptsOneNamingNoUsage() {
        // kotlin-stdlib-common's only variant: no files, a dependency on kotlin-stdlib.
        val common = listOf(variant("stdlibCommonElements", "org.gradle.category" to "library"))
        assertNotNull(pick(PLATFORMS.getValue("jvm"), "java-runtime", common))
        val withJvm =
            listOf(variant("jvmRuntimeElements", "org.gradle.usage" to "java-runtime", "org.jetbrains.kotlin.platform.type" to "jvm")) +
                common
        assertEquals("jvmRuntimeElements", pick(PLATFORMS.getValue("jvm"), "java-runtime", withJvm)?.name)
    }

    @Test
    fun forceReachesThePlatformModule() {
        // bignum 0.4.0's root module points mingwX64 at a bignum-mingwx64 0.4.0 that was never published.
        val files =
            mutableMapOf(
                "/g/lib/2/lib-2.module" to
                    """{"variants": [{"name": "jvmApiElements-published",
                    "attributes": {"org.gradle.usage": "java-api", "org.jetbrains.kotlin.platform.type": "jvm"},
                    "available-at": {"url": "../../lib-jvm/2/lib-jvm-2.module",
                        "group": "g", "module": "lib-jvm", "version": "2"}}]}""".encodeToByteArray(),
                "/g/lib-jvm/1/lib-jvm-1.module" to
                    """{"variants": [{"name": "jvmApiElements",
                    "attributes": {"org.gradle.usage": "java-api", "org.jetbrains.kotlin.platform.type": "jvm"},
                    "files": [{"name": "lib-jvm-1.jar", "url": "lib-jvm-1.jar"}]}]}""".encodeToByteArray(),
                "/g/lib-jvm/1/lib-jvm-1.jar" to "jar".encodeToByteArray(),
            )
        files += pom("g", "lib", "2", "")
        files += pom("g", "lib-jvm", "1", "")
        val r = Resolver(repository(files), forces = mapOf("g:lib-jvm" to "1"))

        val [got, _] = r.resolve(PLATFORMS.getValue("jvm"), listOf(Coordinate("g", "lib", "2")))

        val lib = got.getValue("g:lib")
        assertEquals("1", lib.version)
        assertEquals(listOf("lib-jvm-1.jar"), lib.files.map { it.name })
    }

    @Test
    fun runtimeOnlyLibraryResolvesOnTheJvm() {
        // The Compose Gradle plugin publishes only a shadowed runtime jar; Gradle compiles against it too.
        val files =
            mutableMapOf(
                "/g/plugin/1/plugin-1.module" to
                    """{"variants": [{"name": "shadowRuntimeElements",
                    "attributes": {"org.gradle.category": "library", "org.gradle.dependency.bundling": "shadowed",
                        "org.gradle.libraryelements": "jar", "org.gradle.usage": "java-runtime"},
                    "files": [{"name": "plugin-1.jar", "url": "plugin-1.jar"}]}]}""".encodeToByteArray(),
                "/g/plugin/1/plugin-1.jar" to "jar".encodeToByteArray(),
            )
        files += pom("g", "plugin", "1", "")

        val [got, _] = Resolver(repository(files)).resolve(PLATFORMS.getValue("jvm"), listOf(Coordinate("g", "plugin", "1")))

        assertEquals(listOf("plugin-1.jar"), got["g:plugin"]?.files?.map { it.name })
    }

    @Test
    fun androidTakesAnAarTheJarPomAlsoPublishes() {
        // JNA: a jar POM, and an AAR beside the jar carrying Android's native libraries.
        val files = mutableMapOf("/g/jna/1/jna-1.jar" to "jar".encodeToByteArray(), "/g/jna/1/jna-1.aar" to "aar".encodeToByteArray())
        files += pom("g", "jna", "1", "")
        val r = Resolver(repository(files), androidAars = setOf("g:jna"))

        for ([platform, want] in mapOf("android" to "jna-1.aar", "jvm" to "jna-1.jar")) {
            val [got, _] = r.resolve(PLATFORMS.getValue(platform), listOf(Coordinate("g", "jna", "1")))
            assertEquals(listOf(want), got["g:jna"]?.files?.map { it.name }, platform)
        }
    }

    @Test
    fun apiOnlyDependencyIsCompileOnly() {
        // log4j-core's api variant names OSGi annotations its runtime variant leaves out.
        val files =
            mutableMapOf(
                "/g/lib/1/lib-1.module" to
                    """{"variants": [
                    {"name": "apiElements", "attributes": {"org.gradle.usage": "java-api", "org.gradle.category": "library"},
                        "dependencies": [{"group": "g", "module": "api", "version": {"requires": "1"}},
                            {"group": "g", "module": "annotations", "version": {"requires": "1"}}]},
                    {"name": "runtimeElements", "attributes": {"org.gradle.usage": "java-runtime", "org.gradle.category": "library"},
                        "dependencies": [{"group": "g", "module": "api", "version": {"requires": "1"}}]}]}""".encodeToByteArray(),
            )
        for (m in listOf("lib", "api", "annotations")) {
            files += pom("g", m, "1", "")
            files["/g/$m/1/$m-1.jar"] = "jar".encodeToByteArray()
        }

        val [got, _] = Resolver(repository(files)).resolve(PLATFORMS.getValue("jvm"), listOf(Coordinate("g", "lib", "1")))

        val lib = got.getValue("g:lib")
        assertEquals(listOf("g:api"), lib.deps)
        assertEquals(listOf("g:annotations"), lib.compileOnly)
        assertTrue("g:annotations" in got, "the compile-only dependency is resolved")
    }

    @Test
    fun pomVersionTakesAnExactVersionOnly() {
        assertEquals("1.2", pomVersion("1.2"))
        assertEquals("0.150.2", pomVersion("[0.150.2]"))
        for (range in listOf("[1,2)", "(,1]", "[1.0,]")) {
            assertFailsWith<IllegalArgumentException>(range) { pomVersion(range) }
        }
    }

    @Test
    fun pickVariantOnAndroid() {
        val jvm =
            variant(
                "jvmApiElements-published",
                "org.gradle.usage" to "java-api",
                "org.gradle.category" to "library",
                "org.jetbrains.kotlin.platform.type" to "jvm",
                "org.gradle.jvm.environment" to "standard-jvm",
            )
        val android =
            variant(
                "androidApiElements-published",
                "org.gradle.usage" to "java-api",
                "org.gradle.category" to "library",
                "org.jetbrains.kotlin.platform.type" to "androidJvm",
                "org.gradle.libraryelements" to "aar",
            )
        val native =
            variant(
                "linuxX64ApiElements-published",
                "org.gradle.usage" to "kotlin-api",
                "org.gradle.category" to "library",
                "org.jetbrains.kotlin.platform.type" to "native",
            )
        val onAndroid = PLATFORMS.getValue("android")
        // KGP's androidJvm variant first, an AAR included.
        assertEquals(android.name, pick(onAndroid, "java-api", listOf(jvm, android, native))?.name)
        // Then a JVM one, which an Android compilation may take.
        assertEquals(jvm.name, pick(onAndroid, "java-api", listOf(jvm, native))?.name)
        // Guava: AGP's android environment over the jre one.
        val jre = variant("jreApiElements", "org.gradle.usage" to "java-api", "org.gradle.jvm.environment" to "standard-jvm")
        val flavour = variant("androidApiElements", "org.gradle.usage" to "java-api", "org.gradle.jvm.environment" to "android")
        assertEquals(flavour.name, pick(onAndroid, "java-api", listOf(jre, flavour))?.name)
        // The JVM never takes the Android variant.
        assertNull(pick(PLATFORMS.getValue("jvm"), "java-api", listOf(android)))
    }

    @Test
    fun stubVariantsAreNoVariant() {
        assertTrue(isStubs(variant("jvmStubsApiElements-published")))
        assertTrue(isStubs(Variant("linuxx64ApiElements", availableAt = AvailableAt(module = "foundation-linuxx64stubs"))))
        assertTrue(!isStubs(variant("jvmApiElements-published")))
    }

    @Test
    fun breakCyclesDropsOnlyTheEdgeBack() {
        val out =
            mutableMapOf(
                "g:plugin" to Resolved("1", emptyList(), deps = listOf("g:api", "g:builder")),
                "g:api" to Resolved("1", emptyList(), deps = listOf("g:common"), runtime = listOf("g:plugin")),
                "g:builder" to Resolved("1", emptyList(), runtime = listOf("g:common")),
                "g:common" to Resolved("1", emptyList()),
            )

        breakCycles(out, listOf(Coordinate("g", "plugin", "1")), emptyList())

        assertEquals(emptyList(), out.getValue("g:api").runtime)
        assertEquals(listOf("g:api", "g:builder"), out.getValue("g:plugin").deps)
        assertEquals(listOf("g:common"), out.getValue("g:builder").runtime, "a shared dependency that closes no cycle stays")
    }
}
