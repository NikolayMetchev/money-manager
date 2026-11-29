// The KMP Maven resolver (#1000): resolves MODULE.bazel's maven_kmp libraries for every platform from Gradle Module
// Metadata and writes the lockfile the `maven_kmp` module extension reads.
//
// rules_jvm_external reads POMs, but a Kotlin Multiplatform library's root POM names no platform's files: its `.module`
// file points each platform at another module (`-jvm` jar, `-linuxx64` klib, …). This follows those variants the way
// Gradle does, per platform, and records every file with its sha256.
//
// It uses the JDK alone: it's what pins the Maven libraries, so it can't depend on any of them.
//
// Run it through `bazel run @maven_kmp//:pin`, which passes MODULE.bazel's `maven_kmp.install` settings.
package com.moneymanager.bazel.kmp.resolver

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.system.exitProcess

/**
 * The command line: `--name=value` or `--name value`, each repeatable flag in order. An `@file` argument is the file's
 * lines (`pin` passes them so: too many for a Windows command line).
 */
internal class Args(
    commandLine: Array<String>,
) {
    private val values = mutableMapOf<String, MutableList<String>>()

    init {
        val args =
            commandLine.flatMap { arg ->
                if (arg.startsWith("@")) File(arg.substring(1)).readLines().filter { it.isNotEmpty() } else listOf(arg)
            }
        var i = 0
        while (i < args.size) {
            val arg = args[i++]
            require(arg.startsWith("-")) { "unexpected argument $arg" }
            val flag = arg.trimStart('-')
            val (name, value) =
                if ('=' in flag) {
                    flag.substringBefore('=') to flag.substringAfter('=')
                } else {
                    require(i < args.size) { "$arg needs a value" }
                    flag to args[i++]
                }
            values.getOrPut(name) { mutableListOf() } += value
        }
    }

    fun all(name: String): List<String> = values[name].orEmpty()

    fun one(
        name: String,
        default: String = "",
    ): String = values[name]?.last() ?: default
}

private val NON_IDENT = Regex("[^A-Za-z0-9_]")

fun main(args: Array<String>) {
    try {
        val parsed = Args(args)
        run(parsed, Fetcher(repositories(parsed.all("repository"))))
    } catch (e: Exception) {
        System.err.println("resolver: ${e.message}")
        exitProcess(1)
    }
}

internal fun repositories(specs: List<String>): List<Repository> =
    specs.map { spec ->
        val groups = spec.substringAfter('=', "")
        Repository(spec.substringBefore('='), if (groups.isEmpty()) emptyList() else groups.split(',').map { Regex("^(?:$it)$") })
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
        val c =
            try {
                Coordinate.parse(spec.substringAfter('='))
            } catch (e: IllegalArgumentException) {
                throw Wrapped("--library $spec", e)
            }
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
                    } catch (e: java.util.concurrent.ExecutionException) {
                        throw Wrapped(platformNames[i], e.cause ?: e)
                    }
                }
        } finally {
            pool.shutdownNow()
        }

    val artifacts = mutableMapOf<String, MutableMap<String, Resolved>>()
    val skipped = mutableMapOf<String, List<String>>()
    results.forEachIndexed { i, (resolved, skippedHere) ->
        val platform = platformNames[i]
        for ((module, res) in resolved) {
            artifacts.getOrPut(module) { mutableMapOf() }[platform] = res
            names.putIfAbsent(module, NON_IDENT.replace(module, "_"))
        }
        if (skippedHere.isNotEmpty()) skipped[platform] = skippedHere.sorted()
    }
    val fromToolchain = toolchain.map { it.module }.toSet()
    val packages = mutableMapOf<String, List<String>?>()
    for ((module, byPlatform) in artifacts) {
        // A metadata jar declares what the module's platform files do, and the stdlib is no import's library.
        val set = sortedSetOf<String>()
        for ((name, res) in byPlatform) {
            if (PLATFORMS.getValue(name).common || module in fromToolchain) continue
            for (file in res.files) set += fetcher.packagesOf(file)
        }
        // Go wrote a module with no packages as null.
        packages[module] = set.toList().ifEmpty { null }
    }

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
        for ((name, res) in byPlatform) {
            if (PLATFORMS.getValue(name).web.isEmpty()) continue
            for (file in res.files) {
                val deps = npm.pinned(fetcher.npmDepsOf(file))
                if (deps.isNotEmpty()) res.npm = deps
                npm.closure(deps)
            }
        }
    }
    checkNames(names)

    val inputs =
        JsonObject(
            listOfNotNull(
                "libraries" to libraries,
                "forces" to forced,
                classpathForced.ifEmpty { null }?.let { "classpath_forces" to it },
                "platforms" to platformNames.ifEmpty { null },
                libraryPlatforms.ifEmpty { null }?.let { "library_platforms" to it },
                "excludes" to excludes,
                androidAars.ifEmpty { null }?.let { "android_aars" to it },
                inputsNpm.ifEmpty { null }?.let { "npm" to it },
                npm.forces.ifEmpty { null }?.let { "npm_forces" to it },
            ),
        )
    val lock =
        JsonObject(
            listOfNotNull(
                "version" to 1,
                "inputs" to inputs,
                "names" to names,
                "packages" to packages,
                skipped.ifEmpty { null }?.let { "skipped" to it },
                "artifacts" to artifacts.mapValues { (_, byPlatform) -> byPlatform.mapValues { (_, res) -> json(res) } },
                npm.into.ifEmpty { null }?.let { "npm" to it.mapValues { (_, pkg) -> json(pkg) } },
                npmLibraries.ifEmpty { null }?.let { "npm_libraries" to it },
            ),
        )
    File(out).writeText(writeJson(lock) + "\n")
    println("Resolved ${roots.size} libraries (${artifacts.size} modules) for ${platformNames.joinToString(", ")} into $out")
}

private fun json(res: Resolved): JsonObject =
    JsonObject(
        listOfNotNull(
            "version" to res.version,
            // Go wrote a nil slice, a variant with no files, as null.
            "files" to res.files.ifEmpty { null }?.map { JsonObject(listOf("name" to it.name, "url" to it.url, "sha256" to it.sha256)) },
            res.deps.ifEmpty { null }?.let { "deps" to it },
            res.runtime.ifEmpty { null }?.let { "runtime_deps" to it },
            res.compileOnly.ifEmpty { null }?.let { "compile_only_deps" to it },
            res.sourceSets.ifEmpty { null }?.let { "source_sets" to it },
            res.npm.ifEmpty { null }?.let { "npm" to it },
        ),
    )

private fun json(pkg: NpmPackage): JsonObject =
    JsonObject(
        listOfNotNull(
            "name" to pkg.name,
            "version" to pkg.version,
            "url" to pkg.url,
            "integrity" to pkg.integrity,
            pkg.deps.ifEmpty { null }?.let { "deps" to it },
        ),
    )

private fun checkNames(names: Map<String, String>) {
    val seen = mutableMapOf<String, String>()
    for ((module, name) in names) {
        seen[name]?.let { throw IllegalStateException("$module and $it would both be named $name") }
        seen[name] = module
    }
}
