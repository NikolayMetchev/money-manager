package com.moneymanager.bazel.kmp.resolver

import kotlinx.serialization.Serializable

/** Where a browser klib's npm packages come from, as KGP's Yarn setup fetches them. */
internal const val NPM_REGISTRY = "https://registry.npmjs.org"

/**
 * One npm package a browser klib needs at runtime (kotlinx-datetime's `@js-joda/core`), pinned by the registry's
 * tarball and its SRI integrity.
 */
@Serializable
internal data class NpmPackage(
    val name: String,
    val version: String,
    val url: String,
    val integrity: String,
    val deps: Map<String, String> = emptyMap(),
)

internal fun npmKey(
    name: String,
    version: String,
): String = "$name@$version"

/** The npm dependencies a browser klib declares in its `package.json`, which KGP installs with Yarn. */
internal fun Fetcher.npmDepsOf(file: LibraryFile): Map<String, String> {
    val body = failingAs(file.name) { get(file.url) }
    return withZip(body) { zip ->
        val entry = zip.getEntry("package.json") ?: return@withZip emptyMap()
        failingAs("${file.name} package.json") {
            reading.decodeFromString<PackageJson>(zip.getInputStream(entry).readBytes().decodeToString()).dependencies
        }
    }
}

// An exact semver version, a pre-release tag included (@sqlite.org/sqlite-wasm publishes `3.54.1-build1`).
private val EXACT_VERSION = Regex("""^\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?$""")

/** Pins npm packages and everything they need into [into], by name@version. */
internal class NpmResolver(
    private val fetch: Fetcher,
    private val registry: String,
    val forces: MutableMap<String, String> = mutableMapOf(),
    val into: MutableMap<String, NpmPackage> = mutableMapOf(),
) {
    /** [deps] with the forced versions. */
    fun pinned(deps: Map<String, String>): Map<String, String> = deps.mapValues { (name, version) -> forces[name] ?: version }

    /**
     * Pins [deps] (already pinned) and every package they depend on, required peers included, as npm 7 installs them.
     * A klib names exact versions, and a package asking for a range needs a force: npm's version resolution is left
     * out rather than guessed at.
     */
    fun closure(deps: Map<String, String>) {
        for ((name, version) in deps) {
            require(EXACT_VERSION.matches(version)) { "npm $name@$version: only exact versions are supported; force one with npm_forces" }
            val key = npmKey(name, version)
            if (key in into) continue
            val meta = failingAs("npm $key") { reading.decodeFromString<NpmMeta>(fetch.get("$registry/$name/$version").decodeToString()) }
            check(meta.dist.integrity.startsWith("sha512-")) { "npm $key: no sha512 integrity" }
            val needs = meta.peerDependencies.filterKeys { meta.peerDependenciesMeta[it]?.optional != true } + meta.dependencies
            val pinned = pinned(needs)
            into[key] = NpmPackage(name, version, meta.dist.tarball, meta.dist.integrity, pinned)
            closure(pinned)
        }
    }
}
