// The KMP Maven resolver (#1000): resolves MODULE.bazel's maven_kmp libraries for every platform from Gradle Module
// Metadata and writes the lockfile the `maven_kmp` module extension reads.
//
// rules_jvm_external reads POMs, but a Kotlin Multiplatform library's root POM names no platform's files: its `.module`
// file points each platform at another module (`-jvm` jar, `-linuxx64` klib, …). This follows those variants the way
// Gradle does, per platform, and records every file with its sha256.
//
// It builds against the libraries it pins (kotlinx-serialization, Ktor), at the versions the committed lockfile has:
// a stale lock still builds it. A lockfile Bazel can't read at all (a merge conflict) is restored from git first.
//
// Run it through `bazel run @maven_kmp//:pin`, which passes MODULE.bazel's `maven_kmp.install` settings.
package com.moneymanager.bazel.kmp.resolver

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.system.exitProcess

private val NON_IDENT = Regex("[^A-Za-z0-9_]")

@Suppress("TooGenericExceptionCaught") // The command's one handler: whatever failed is reported, and it exits 1.
fun main(args: Array<String>) {
    try {
        val parsed = Args(args)
        run(parsed, Fetcher(repositories(parsed.all("repository"))))
    } catch (e: Exception) {
        System.err.println("resolver: ${e.message}")
        exitProcess(1)
    }
    // Now: OkHttp's idle connections would hold the JVM open for another minute.
    exitProcess(0)
}

internal fun repositories(specs: List<String>): List<Repository> =
    specs.map { spec ->
        val groups = spec.substringAfter('=', "")
        Repository(spec.substringBefore('='), if (groups.isEmpty()) emptyList() else groups.split(',').map(::Regex))
    }

private fun forces(
    flag: String,
    specs: List<String>,
): Map<String, String> =
    specs.associate { spec ->
        val module = spec.substringBefore('=', "")
        val v = spec.substringAfter('=', "")
        require('=' in spec && v.isNotEmpty() && module.count { it == ':' } == 1) { "--$flag $spec: want group:artifact=version" }
        module to v
    }

internal fun run(
    args: Args,
    fetcher: Fetcher,
    registry: String = NPM_REGISTRY,
) {
    val kotlin = args.one("kotlin")
    require(kotlin.isNotEmpty()) { "--kotlin is required" }
    val out = args.one("lock", "bazel/kmp/deps/maven_kmp.lock.json")
    val forced = forces("force", args.all("force"))
    val classpathForced = forces("classpath-force", args.all("classpath-force"))
    val platformNames = args.all("platform")
    val excludes = args.all("exclude")

    val only = mutableMapOf<String, Set<String>>()
    val libraryPlatforms = mutableMapOf<String, List<String>>()
    for (spec in args.all("library-platforms")) {
        val alias = spec.substringBefore('=', "")
        val names = spec.substringAfter('=', "")
        require('=' in spec && names.isNotEmpty()) { "--library-platforms $spec: want alias=platform,…" }
        for (name in names.split(',')) require(name in PLATFORMS) { "--library-platforms $spec: unknown platform $name" }
        only[alias] = names.split(',').toSet()
        libraryPlatforms[alias] = names.split(',')
    }
    val roots = mutableListOf<Coordinate>()
    val rootAliases = mutableListOf<String>()
    val libraries = mutableMapOf<String, String>()
    val names = mutableMapOf<String, String>()
    for (spec in args.all("library")) {
        require('=' in spec) { "--library $spec: want alias=group:artifact:version" }
        val alias = spec.substringBefore('=')
        val c = failingAs("--library $spec") { Coordinate.parse(spec.substringAfter('=')) }
        roots += c
        rootAliases += alias
        libraries[alias] = c.toString()
        names[c.module] = NON_IDENT.replace(alias, "_")
    }
    val androidAars = args.all("android-aar")
    for (module in androidAars) require(module.count { it == ':' } == 1) { "--android-aar $module: want group:artifact" }
    for (name in platformNames) require(name in PLATFORMS) { "--platform $name: unknown" }

    val resolver =
        Resolver(
            fetcher,
            forced,
            excludes,
            classpathForces = classpathForced,
            androidAars = androidAars.toSet(),
            consumers = platformNames.mapNotNull { PLATFORMS[it] }.filter { !it.common },
        )
    // The JVM's and Kotlin/Native's stdlib and kotlin-test come from the toolchain. Common code compiles against their
    // metadata jars, and the browser platforms against their klibs, at the toolchain's version.
    val toolchain =
        listOf(
            Coordinate("org.jetbrains.kotlin", "kotlin-stdlib", kotlin),
            Coordinate("org.jetbrains.kotlin", "kotlin-test", kotlin),
        )
    val pool = Executors.newFixedThreadPool(maxOf(1, platformNames.size))
    val results =
        try {
            platformNames
                .map { name ->
                    val p = PLATFORMS.getValue(name)
                    val platformRoots = roots.filterIndexed { j, _ -> only[rootAliases[j]]?.contains(name) ?: true }.toMutableList()
                    if (p.common || p.web.isNotEmpty()) platformRoots += toolchain
                    pool.submit(Callable { resolver.resolve(p, platformRoots) })
                }.mapIndexed { i, future ->
                    try {
                        future.get()
                    } catch (e: ExecutionException) {
                        val cause = e.cause ?: e
                        throw Wrapped("${platformNames[i]}: ${cause.message}", cause)
                    }
                }
        } finally {
            pool.shutdownNow()
        }

    val artifacts = mutableMapOf<String, MutableMap<String, Resolved>>()
    val skipped = mutableMapOf<String, List<String>>()
    results.forEachIndexed { i, [resolved, skippedHere] ->
        val platform = platformNames[i]
        for ([module, res] in resolved) {
            artifacts.getOrPut(module) { mutableMapOf() }[platform] = res
            names.putIfAbsent(module, NON_IDENT.replace(module, "_"))
        }
        if (skippedHere.isNotEmpty()) skipped[platform] = skippedHere.sorted()
    }
    val fromToolchain = toolchain.map { it.module }.toSet()
    val packages = collectPackages(artifacts, fromToolchain, fetcher)

    val npm = NpmResolver(fetcher, registry)
    for (spec in args.all("npm-force")) {
        val name = spec.substringBefore('=', "")
        val v = spec.substringAfter('=', "")
        require(name.isNotEmpty() && v.isNotEmpty()) { "--npm-force $spec: want name=version" }
        npm.forces[name] = v
    }
    val inputsNpm = mutableMapOf<String, String>()
    val npmLibraries = mutableMapOf<String, String>()
    for (spec in args.all("npm")) {
        val pkg = spec.substringAfter('=', "")
        val at = pkg.lastIndexOf('@')
        require('=' in spec && at > 0) { "--npm $spec: want alias=name@version" }
        val alias = spec.substringBefore('=')
        inputsNpm[alias] = pkg
        val deps = npm.pinned(mapOf(pkg.substring(0, at) to pkg.substring(at + 1)))
        npm.closure(deps)
        npmLibraries[alias] = npmKey(pkg.substring(0, at), deps.getValue(pkg.substring(0, at)))
    }
    for (byPlatform in artifacts.values) {
        for ([name, res] in byPlatform) {
            if (PLATFORMS.getValue(name).web.isEmpty()) continue
            for (file in res.files) {
                val deps = npm.pinned(fetcher.npmDepsOf(file))
                if (deps.isNotEmpty()) res.npm = deps
                npm.closure(deps)
            }
        }
    }
    checkNames(names)

    val lock =
        Lock(
            version = 1,
            inputs =
                Inputs(
                    libraries = libraries.sorted(),
                    forces = forced.sorted(),
                    classpathForces = classpathForced.sorted(),
                    // The Go resolver's nil slice when there were none.
                    platforms = platformNames.ifEmpty { null },
                    libraryPlatforms = libraryPlatforms.sorted(),
                    excludes = excludes,
                    androidAars = androidAars,
                    npm = inputsNpm.sorted(),
                    npmForces = npm.forces.sorted(),
                ),
            names = names.sorted(),
            packages = packages.sorted(),
            skipped = skipped.sorted(),
            artifacts = artifacts.mapValues { [_, byPlatform] -> byPlatform.mapValues { [_, res] -> locked(res) }.sorted() }.sorted(),
            npm = npm.into.mapValues { [_, pkg] -> pkg.copy(deps = pkg.deps.sorted()) }.sorted(),
            npmLibraries = npmLibraries.sorted(),
        )
    File(out).writeText(writing.encodeToString(lock) + "\n")
    println("Resolved ${roots.size} libraries (${artifacts.size} modules) for ${platformNames.joinToString(", ")} into $out")
}

private fun collectPackages(
    artifacts: Map<String, Map<String, Resolved>>,
    fromToolchain: Set<String>,
    fetcher: Fetcher,
): Map<String, List<String>?> {
    val packages = mutableMapOf<String, List<String>?>()
    for ([module, byPlatform] in artifacts) {
        // A metadata jar declares what the module's platform files do, and the stdlib is no import's library.
        val set = sortedSetOf<String>()
        for ([name, res] in byPlatform) {
            if (PLATFORMS.getValue(name).common || module in fromToolchain) continue
            for (file in res.files) set += fetcher.packagesOf(file)
        }
        // Go wrote a module with no packages as null.
        packages[module] = set.toList().ifEmpty { null }
    }
    return packages
}

internal fun locked(res: Resolved): LockedArtifact =
    LockedArtifact(
        version = res.version,
        // The Go resolver's nil slice: a variant with no files.
        files = res.files.ifEmpty { null },
        deps = res.deps,
        runtime = res.runtime,
        compileOnly = res.compileOnly,
        sourceSets = res.sourceSets,
        npm = res.npm.sorted(),
    )

private fun checkNames(names: Map<String, String>) {
    val seen = mutableMapOf<String, String>()
    for ([module, name] in names) {
        seen[name]?.let { throw IllegalStateException("$module and $it would both be named $name") }
        seen[name] = module
    }
}
