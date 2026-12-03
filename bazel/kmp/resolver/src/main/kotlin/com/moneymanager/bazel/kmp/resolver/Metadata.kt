package com.moneymanager.bazel.kmp.resolver

import java.io.File
import java.util.zip.ZipFile

/**
 * What a `commonMain` metadata compile sees (#1010): each library's common metadata variant, a jar of one klib
 * directory per source set (`commonMain/`, `concurrentMain/`, …), and of those only the source sets every one of our
 * targets' variants has, as Gradle's granular metadata picks them, with only the dependencies those source sets declare
 * (the variant lists every source set's: Ktor's Darwin engine too).
 */
internal const val METADATA_PLATFORM = "metadata"

/**
 * The same for modules that also compile for the browser: the source sets JVM, Android, native and the web platforms
 * all share (Platform.seesWeb).
 */
internal const val METADATA_WEB = "metadataWeb"

private const val STRUCTURE_METADATA = "META-INF/kotlin-project-structure-metadata.json"

/** Runs [read] over the zip [body], from its central directory as Go's archive/zip reads one (entry sizes included). */
internal fun <T> withZip(
    body: ByteArray,
    read: (ZipFile) -> T,
): T {
    val file = File.createTempFile("resolver", ".zip")
    try {
        file.writeBytes(body)
        return ZipFile(file).use(read)
    } finally {
        file.delete()
    }
}

internal fun Resolver.loadMetadata(
    p: Platform,
    c: Coordinate,
    dir: String,
    module: GradleModule,
): Node {
    val variant =
        module.variants.firstOrNull {
            it.attributes.attr("org.gradle.usage") == "kotlin-metadata" &&
                it.attributes.attr("org.jetbrains.kotlin.platform.type") == "common"
        } ?: noVariant("$c")
    variant.availableAt?.let { return node(p, Coordinate(it.group, it.module, it.version)) }
    check(variant.files.size == 1) { "$c: its common metadata variant has ${variant.files.size} files, want 1" }
    val f = variant.files[0]
    val file = LibraryFile(f.name, "$dir/${f.url}", f.sha256)
    val [sourceSets, needs] = visibleSourceSets(p, c, module, file)
    return Node(
        files = listOf(file),
        api = dependencies(variant.dependencies.filter { "${it.group}:${it.module}" in needs }),
        sourceSets = sourceSets,
        platforms = platformDependencies(variant.dependencies),
        constraints = constraints(variant.dependencyConstraints),
    )
}

/**
 * The library's source sets that every consumer target's variant includes, and the modules they depend on. The web
 * platforms are consumers only of `metadataWeb` (Platform.seesWeb).
 */
private fun Resolver.visibleSourceSets(
    p: Platform,
    c: Coordinate,
    module: GradleModule,
    file: LibraryFile,
): Pair<List<String>, Set<String>> {
    val body = failingAs(file.name) { fetch.get(file.url) }
    // A source set with no declarations of its own is listed but not published.
    val published = mutableSetOf<String>()
    var structure: ProjectStructureFile? = null
    withZip(body) { zip ->
        for (entry in zip.entries()) {
            val set = entry.name.removeSuffix("/default/manifest")
            if (set != entry.name && '/' !in set) published += set
            if (entry.name == STRUCTURE_METADATA) {
                structure =
                    failingAs("${file.name} $STRUCTURE_METADATA") {
                        reading.decodeFromString<ProjectStructureFile>(zip.getInputStream(entry).readBytes().decodeToString())
                    }
            }
        }
    }
    val projectStructure = (structure ?: error("${file.name}: no $STRUCTURE_METADATA (a pre-granular-metadata library)")).projectStructure
    val byVariant = projectStructure.variants.associate { it.name to it.sourceSet }
    var visible: Set<String>? = null
    for (consumer in consumers.filter { it.web.isEmpty() || p.seesWeb }) {
        // No module that uses the library targets a platform it doesn't publish (that compile couldn't resolve it), so
        // that platform doesn't narrow what they share: Compose's UI has no Linux or Windows variant. Nor does a variant
        // whose code is another module (JetBrains Compose's Android one is AndroidX's).
        val sets = consumerSourceSets(consumer, module, byVariant)
        if (sets.isNullOrEmpty()) continue
        val previous = visible
        visible = sets.filter { previous == null || it in previous }.toSet()
    }
    var shared = visible ?: noVariant("$c: no variant for any consumer platform in its project structure")
    // Android resolves a library's Android variant when it has one (the JVM one otherwise, counted above).
    for (name in listOf("androidReleaseApiElements", "androidApiElements")) {
        val sets = byVariant[name]
        if (!sets.isNullOrEmpty()) {
            shared = sets.filter { it in shared }.toSet()
            break
        }
    }
    // None (Ktor's engine defaults, only dependencies): the library is what it depends on.
    val out = shared.filter { it in published }.sorted()
    val needs =
        projectStructure.sourceSets
            .filter { it.name in shared }
            .flatMap { it.moduleDependency }
            .toSet()
    return out to needs
}

/**
 * The source sets of the variant [p] resolves: the variant Gradle picks, by name in the project structure (without
 * the root module's `-published`), or the stdlib's one merged native variant.
 */
internal fun consumerSourceSets(
    p: Platform,
    module: GradleModule,
    byVariant: Map<String, List<String>>,
): List<String>? {
    val usage = if (p.isKlib) "kotlin-api" else "java-api"
    val names = mutableListOf(p.name + "ApiElements")
    pick(p, usage, module.variants)?.let { names.add(0, it.name.removeSuffix("-published")) }
    if (p.konan.isNotEmpty()) names += "nativeApiElements"
    return names.firstNotNullOfOrNull { byVariant[it] }
}
