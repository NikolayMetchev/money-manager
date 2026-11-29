package com.moneymanager.bazel.kmp.resolver

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

// What the resolver reads (Gradle Module Metadata, a metadata jar's project structure, a klib's package.json, the npm
// registry) and writes (the lockfile).

/** Reads only the fields here, and a null or missing one as its default. */
internal val reading =
    Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

/**
 * Writes the lockfile as the Go resolver did, so a re-pin with nothing changed rewrites the same bytes: two-space
 * indents, fields in their order, a field at its default (empty) left out, and the maps sorted ([sorted]).
 */
@OptIn(ExperimentalSerializationApi::class)
internal val writing =
    Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = false
    }

/** Gradle Module Metadata (the `.module` file): the part we read. */
@Serializable
internal class GradleModule(
    val variants: List<Variant> = emptyList(),
)

@Serializable
internal class Variant(
    val name: String = "",
    val attributes: Map<String, JsonElement>? = null,
    @SerialName("available-at") val availableAt: AvailableAt? = null,
    val dependencies: List<Dependency> = emptyList(),
    /** Raise a module's version when something else brings it in; they never add it. */
    val dependencyConstraints: List<Dependency> = emptyList(),
    val files: List<ModuleFile> = emptyList(),
)

@Serializable
internal class AvailableAt(
    val group: String = "",
    val module: String = "",
    val version: String = "",
)

@Serializable
internal class ModuleFile(
    val name: String = "",
    val url: String = "",
    val sha256: String = "",
)

@Serializable
internal class Dependency(
    val group: String = "",
    val module: String = "",
    @SerialName("version") private val versions: Versions = Versions(),
    val attributes: Map<String, JsonElement>? = null,
) {
    /** The version it asks for: strictly, else requires, else prefers. */
    val version: String get() = listOf(versions.strictly, versions.requires, versions.prefers).firstOrNull { it.isNotEmpty() }.orEmpty()
}

@Serializable
internal class Versions(
    val requires: String = "",
    val strictly: String = "",
    val prefers: String = "",
)

/** A Gradle attribute's value as a string, if the attributes name it: a number as an integer, as Go read it. */
internal fun Map<String, JsonElement>?.attr(key: String): String? {
    val value = this?.get(key) ?: return null
    return when {
        value is JsonNull -> {
            "<nil>"
        }

        value is JsonPrimitive && value.isString -> {
            value.content
        }

        value is JsonPrimitive -> {
            value.content
                .toDoubleOrNull()
                ?.toLong()
                ?.toString() ?: value.content
        }

        else -> {
            value.toString()
        }
    }
}

/** A metadata jar's `META-INF/kotlin-project-structure-metadata.json`. */
@Serializable
internal class ProjectStructureFile(
    val projectStructure: ProjectStructure = ProjectStructure(),
)

@Serializable
internal class ProjectStructure(
    val variants: List<StructureVariant> = emptyList(),
    val sourceSets: List<StructureSourceSet> = emptyList(),
)

@Serializable
internal class StructureVariant(
    val name: String = "",
    val sourceSet: List<String> = emptyList(),
)

@Serializable
internal class StructureSourceSet(
    val name: String = "",
    val moduleDependency: List<String> = emptyList(),
)

/** A browser klib's `package.json`: the npm packages KGP installs for it. */
@Serializable
internal class PackageJson(
    val dependencies: Map<String, String> = emptyMap(),
)

/** One version's metadata on the npm registry. */
@Serializable
internal class NpmMeta(
    val dependencies: Map<String, String> = emptyMap(),
    val peerDependencies: Map<String, String> = emptyMap(),
    val peerDependenciesMeta: Map<String, PeerMeta> = emptyMap(),
    val dist: Dist = Dist(),
)

@Serializable
internal class PeerMeta(
    val optional: Boolean = false,
)

@Serializable
internal class Dist(
    val tarball: String = "",
    val integrity: String = "",
)

/** The lockfile. */
@Serializable
internal class Lock(
    val version: Int,
    /** What the lock was resolved from; the module extension compares them with MODULE.bazel to say when a re-pin is due. */
    val inputs: Inputs,
    /**
     * The Bazel target names, without the platform suffix: a library by its alias (kotlinx-coroutines-core →
     * kotlinx_coroutines_core), anything else by its coordinate.
     */
    val names: Map<String, String>,
    /** What each module's files declare, for Gazelle's import resolution; null when they declare nothing. */
    val packages: Map<String, List<String>?>,
    /** Libraries with no variant for a platform (JVM-only libraries on native). */
    val skipped: Map<String, List<String>> = emptyMap(),
    /** Module → platform → resolution. */
    val artifacts: Map<String, Map<String, LockedArtifact>>,
    /** The npm packages the browser klibs and Inputs.npm need, and theirs, by name@version. */
    val npm: Map<String, NpmPackage> = emptyMap(),
    /** Inputs.npm's packages as [npm] names them, with the forces applied: alias → name@version. */
    @SerialName("npm_libraries") val npmLibraries: Map<String, String> = emptyMap(),
)

@Serializable
internal class Inputs(
    /** Alias → group:artifact:version. */
    val libraries: Map<String, String>,
    /** Module → version, on every platform. */
    val forces: Map<String, String>,
    /**
     * Only on the JVM and in common metadata, as Gradle's classpath substitutions only match
     * `*CompileClasspath`/`*RuntimeClasspath`/`*DependenciesMetadata`, not native klibraries.
     */
    @SerialName("classpath_forces") val classpathForces: Map<String, String> = emptyMap(),
    val platforms: List<String>?,
    /**
     * Limit a library to some platforms (alias → platforms), as Gradle only resolves a library for the source sets that
     * declare it: the desktop Compose jars are no Android library.
     */
    @SerialName("library_platforms") val libraryPlatforms: Map<String, List<String>> = emptyMap(),
    val excludes: List<String>,
    @SerialName("android_aars") val androidAars: List<String> = emptyList(),
    /** npm packages our own code imports (`@JsModule`): alias → name@version. */
    val npm: Map<String, String> = emptyMap(),
    /** Pin an npm package's version whoever asks for it, as a Yarn `resolutions` entry does. */
    @SerialName("npm_forces") val npmForces: Map<String, String> = emptyMap(),
)

/** A library on one platform, as the lockfile records it ([Resolved]). */
@Serializable
internal class LockedArtifact(
    val version: String,
    /** Null for a variant with no files (the Go resolver's nil slice). */
    val files: List<LibraryFile>?,
    val deps: List<String> = emptyList(),
    @SerialName("runtime_deps") val runtime: List<String> = emptyList(),
    @SerialName("compile_only_deps") val compileOnly: List<String> = emptyList(),
    @SerialName("source_sets") val sourceSets: List<String> = emptyList(),
    val npm: Map<String, String> = emptyMap(),
)

/** [this] with its keys in order, as the Go resolver wrote every map. */
internal fun <V> Map<String, V>.sorted(): Map<String, V> = toSortedMap()
