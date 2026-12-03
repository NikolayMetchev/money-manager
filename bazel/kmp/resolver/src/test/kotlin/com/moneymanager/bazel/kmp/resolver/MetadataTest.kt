package com.moneymanager.bazel.kmp.resolver

import kotlin.test.Test
import kotlin.test.assertEquals

class MetadataTest {
    private fun library(
        jar: ByteArray,
        module: String,
    ): Fetcher =
        repository(
            mapOf(
                pom("g", "lib", "1", ""),
                "/g/lib/1/lib-1.module" to module.encodeToByteArray(),
                "/g/lib/1/lib-1.jar" to jar,
            ),
        )

    private fun jar(
        structure: String,
        vararg sourceSets: String,
    ): ByteArray =
        zip(
            sourceSets.associate { "$it/default/manifest" to ByteArray(0) } +
                ("META-INF/kotlin-project-structure-metadata.json" to structure.encodeToByteArray()),
        )

    @Test
    fun commonMetadataSeesSharedSourceSetsAndTheirDependencies() {
        // emptyMain is in both targets' variants but declares nothing, so the jar has no klib for it.
        val jar =
            jar(
                """{"projectStructure": {
                "variants": [
                    {"name": "jvmApiElements", "sourceSet": ["commonMain", "concurrentMain", "emptyMain"]},
                    {"name": "linuxX64ApiElements", "sourceSet": ["commonMain", "concurrentMain", "emptyMain", "nativeMain"]}
                ],
                "sourceSets": [
                    {"name": "commonMain", "moduleDependency": ["g:dep", "org.jetbrains.kotlin:kotlin-stdlib"]},
                    {"name": "concurrentMain", "moduleDependency": ["g:dep"]},
                    {"name": "nativeMain", "moduleDependency": ["g:native-only"]}
                ]}}""",
                "commonMain",
                "concurrentMain",
                "nativeMain",
            )
        val module =
            """{"variants": [
            {"name": "metadataApiElements",
             "attributes": {"org.gradle.usage": "kotlin-metadata", "org.jetbrains.kotlin.platform.type": "common"},
             "dependencies": [
                {"group": "g", "module": "dep", "version": {"requires": "1"}},
                {"group": "g", "module": "native-only", "version": {"requires": "1"}}],
             "files": [{"name": "lib-metadata-1.jar", "url": "lib-1.jar", "sha256": "x"}]},
            {"name": "jvmApiElements-published",
             "attributes": {"org.gradle.usage": "java-api", "org.jetbrains.kotlin.platform.type": "jvm"}},
            {"name": "linuxX64ApiElements-published",
             "attributes": {"org.gradle.usage": "kotlin-api", "org.jetbrains.kotlin.platform.type": "native",
                "org.jetbrains.kotlin.native.target": "linux_x64"}}]}"""
        val r = Resolver(library(jar, module), consumers = listOf(PLATFORMS.getValue("jvm"), PLATFORMS.getValue("linuxX64")))

        val n = r.node(PLATFORMS.getValue(METADATA_PLATFORM), Coordinate("g", "lib", "1"))

        assertEquals(listOf("commonMain", "concurrentMain"), n.sourceSets)
        assertEquals(listOf(Coordinate("g", "dep", "1")), n.api)
    }

    // The web platforms only narrow what `metadataWeb` sees: a module without web targets keeps concurrentMain.
    @Test
    fun onlyWebMetadataExcludesWhatTheBrowserLacks() {
        val jar =
            jar(
                """{"projectStructure": {
                "variants": [
                    {"name": "jvmApiElements", "sourceSet": ["commonMain", "concurrentMain"]},
                    {"name": "wasmJsApiElements", "sourceSet": ["commonMain", "webMain"]}
                ],
                "sourceSets": [{"name": "commonMain"}, {"name": "concurrentMain"}]}}""",
                "commonMain",
                "concurrentMain",
            )
        val module =
            """{"variants": [
            {"name": "metadataApiElements",
             "attributes": {"org.gradle.usage": "kotlin-metadata", "org.jetbrains.kotlin.platform.type": "common"},
             "files": [{"name": "lib-metadata-1.jar", "url": "lib-1.jar", "sha256": "x"}]},
            {"name": "jvmApiElements-published",
             "attributes": {"org.gradle.usage": "java-api", "org.jetbrains.kotlin.platform.type": "jvm"}},
            {"name": "wasmJsApiElements-published",
             "attributes": {"org.gradle.usage": "kotlin-api", "org.jetbrains.kotlin.platform.type": "wasm",
                "org.jetbrains.kotlin.wasm.target": "js"}}]}"""
        val r = Resolver(library(jar, module), consumers = listOf(PLATFORMS.getValue("jvm"), PLATFORMS.getValue("wasmJs")))

        for ([platform, want] in mapOf(METADATA_PLATFORM to listOf("commonMain", "concurrentMain"), METADATA_WEB to listOf("commonMain"))) {
            assertEquals(want, r.node(PLATFORMS.getValue(platform), Coordinate("g", "lib", "1")).sourceSets, platform)
        }
    }

    // A platform the library doesn't publish (Compose on Linux), or publishes as another module (its Android variant is
    // AndroidX's), leaves the shared source sets to the platforms it does.
    @Test
    fun aPlatformWithoutAVariantDoesNotNarrowCommonMetadata() {
        val jar =
            jar(
                """{"projectStructure": {
                "variants": [
                    {"name": "androidApiElements", "sourceSet": []},
                    {"name": "desktopApiElements", "sourceSet": ["commonMain", "skikoMain"]},
                    {"name": "wasmJsApiElements", "sourceSet": ["commonMain", "skikoMain", "webMain"]}
                ],
                "sourceSets": [{"name": "commonMain"}, {"name": "skikoMain"}]}}""",
                "commonMain",
                "skikoMain",
            )
        val module =
            """{"variants": [
            {"name": "metadataApiElements",
             "attributes": {"org.gradle.usage": "kotlin-metadata", "org.jetbrains.kotlin.platform.type": "common"},
             "files": [{"name": "lib-metadata-1.jar", "url": "lib-1.jar", "sha256": "x"}]},
            {"name": "desktopApiElements-published",
             "attributes": {"org.gradle.usage": "java-api", "org.jetbrains.kotlin.platform.type": "jvm"}},
            {"name": "wasmJsApiElements-published",
             "attributes": {"org.gradle.usage": "kotlin-api", "org.jetbrains.kotlin.platform.type": "wasm",
                "org.jetbrains.kotlin.wasm.target": "js"}}]}"""
        val consumers = listOf("android", "jvm", "linuxX64", "wasmJs").map { PLATFORMS.getValue(it) }
        val r = Resolver(library(jar, module), consumers = consumers)

        assertEquals(listOf("commonMain", "skikoMain"), r.node(PLATFORMS.getValue(METADATA_WEB), Coordinate("g", "lib", "1")).sourceSets)
    }

    @Test
    fun excludingWhereAVariantPointsLeavesItEmpty() {
        val module =
            """{"variants": [
            {"name": "jvmApiElements-published",
             "attributes": {"org.gradle.usage": "java-api", "org.jetbrains.kotlin.platform.type": "jvm"},
             "available-at": {"url": "../../lib-desktop/1/lib-desktop-1.module", "group": "g", "module": "lib-desktop", "version": "1"}}]}"""
        val fetcher = repository(mapOf(pom("g", "lib", "1", ""), "/g/lib/1/lib-1.module" to module.encodeToByteArray()))
        val r = Resolver(fetcher, excludes = listOf("g:lib-desktop"))

        val n = r.node(PLATFORMS.getValue("jvm"), Coordinate("g", "lib", "1"))

        assertEquals(Node(), n)
    }
}
