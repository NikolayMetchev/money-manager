package com.moneymanager.bazel.kmp.resolver

import java.util.concurrent.ConcurrentHashMap

/** One compilation target, and how Gradle picks a library's variant for it. */
internal data class Platform(
    /** jvm, linuxX64, … */
    val name: String,
    /** konan's target name for a native platform, empty on the JVM. */
    val konan: String = "",
    /** The Kotlin/JS IR or Kotlin/Wasm platform type (`js`, `wasm`) of a browser platform, empty elsewhere. */
    val web: String = "",
    /** A `metadata` platform: the common metadata variant (Metadata.kt). */
    val common: Boolean = false,
    /**
     * The common metadata platform of modules that also compile for the browser (`metadataWeb`): the source sets its
     * consumers share include the web platforms'. `metadata` leaves them out, so a module without web targets keeps
     * seeing what JVM, Android and native share (kotlinx-coroutines' `concurrentMain`).
     */
    val seesWeb: Boolean = false,
    /** The KMP Android library target's compilation (#1021): a library's Android variant (an AAR), or its JVM one. */
    val android: Boolean = false,
) {
    /**
     * Whose libraries are klibs Gradle resolves by `kotlin-api` usage (no POM-only fallback): native and the browser.
     * Only the browser's also follow a `kotlin-runtime` variant.
     */
    val isKlib: Boolean get() = konan.isNotEmpty() || web.isNotEmpty()
}

internal val PLATFORMS: Map<String, Platform> =
    listOf(
        Platform("android", android = true),
        Platform("jvm"),
        Platform("linuxArm64", konan = "linux_arm64"),
        Platform("linuxX64", konan = "linux_x64"),
        Platform("macosArm64", konan = "macos_arm64"),
        Platform("mingwX64", konan = "mingw_x64"),
        Platform("wasmJs", web = "wasm"),
        Platform("js", web = "js"),
        Platform(METADATA_PLATFORM, common = true),
        Platform(METADATA_WEB, common = true, seesWeb = true),
    ).associateBy { it.name }

internal const val JVM_VERSION = 25

/** One downloaded file of a resolved library. */
internal data class LibraryFile(
    val name: String,
    val url: String,
    val sha256: String,
)

/** A library on one platform: its files and the libraries it depends on, by module. */
internal data class Resolved(
    val version: String,
    val files: List<LibraryFile>,
    /** api: on dependents' compile classpath too. */
    var deps: List<String> = emptyList(),
    /** Runtime only (JVM, web). */
    var runtime: List<String> = emptyList(),
    /**
     * Api dependencies its runtime variant leaves out (log4j-core's OSGi annotations): on dependents' compile
     * classpath only, as Gradle's runtime classpath follows the runtime variant (JVM).
     */
    var compileOnly: List<String> = emptyList(),
    /** The klib directories of a `metadata` jar our common code sees. */
    val sourceSets: List<String> = emptyList(),
    /** The npm packages a browser klib needs at runtime, by name: its `package.json` dependencies. */
    var npm: Map<String, String> = emptyMap(),
)

/** Modules that come from the Kotlin toolchain instead, at the compiler's own version, as KGP does. */
internal fun fromToolchain(module: String): Boolean =
    module.startsWith("org.jetbrains.kotlin:kotlin-stdlib") || module.startsWith("org.jetbrains.kotlin:kotlin-test")

/** A Gradle attribute's value as a string, if the attributes name it (a number as an integer, as Go read it). */
internal fun Map<String, Any?>?.attr(key: String): String? {
    if (this == null || !containsKey(key)) return null
    return when (val v = this[key]) {
        is String -> v
        is Double -> v.toInt().toString()
        is Int -> v.toString()
        null -> "<nil>"
        else -> v.toString()
    }
}

/**
 * Whether a variant fits the platform (and usage), and how well: 2 = it names the platform, 1 = it fits without
 * naming one (a plain Java library, or one that names no usage either), 0 = it doesn't fit. As in Gradle, an attribute
 * the variant leaves out is compatible: kotlin-stdlib-common's only variant names nothing but its category.
 */
internal fun wants(
    p: Platform,
    usage: String,
    a: Map<String, Any?>?,
): Int {
    fun isOrAbsent(
        key: String,
        value: String,
    ): Boolean = a.attr(key).let { it == null || it == value }
    if (!isOrAbsent("org.gradle.usage", usage)) return 0
    if (!isOrAbsent("org.gradle.category", "library")) return 0
    val platform = a.attr("org.jetbrains.kotlin.platform.type")
    if (p.android) return wantsAndroid(a, platform)
    if (p.web.isNotEmpty()) return wantsWeb(p, a, platform.orEmpty())
    if (p.konan.isEmpty()) {
        if (platform != null && platform != "jvm") return 0
        if (!isOrAbsent("org.gradle.jvm.environment", "standard-jvm") || !isOrAbsent("org.gradle.libraryelements", "jar")) return 0
        a.attr("org.gradle.jvm.version")?.toIntOrNull()?.let { if (it > JVM_VERSION) return 0 }
        return if (platform != null && a.attr("org.gradle.usage") != null) 2 else 1
    }
    if (platform != "native") return 0
    if (a.attr("org.jetbrains.kotlin.native.target").orEmpty() != p.konan) return 0
    return 2
}

/** [wants] for a browser platform: Kotlin/Wasm's `js` target (not WASI), or Kotlin/JS's IR compiler (not the legacy one). */
private fun wantsWeb(
    p: Platform,
    a: Map<String, Any?>?,
    platform: String,
): Int {
    if (platform != p.web) return 0
    when (p.web) {
        "wasm" -> if (a.attr("org.jetbrains.kotlin.wasm.target").orEmpty() != "js") return 0
        "js" -> a.attr("org.jetbrains.kotlin.js.compiler")?.let { if (it != "ir") return 0 }
    }
    return 2
}

/**
 * [wants] for the Android target: KGP's androidJvm variant first (4), then a JVM one, as KGP's compatibility rule
 * lets an Android compilation take (2); among equals, AGP's `android` environment wins (Guava's android flavour over
 * its jre one). An AAR is as good as a jar: AGP transforms it to its classes.
 */
private fun wantsAndroid(
    a: Map<String, Any?>?,
    platform: String?,
): Int {
    var score =
        when (platform) {
            null -> 1
            "androidJvm" -> 4
            "jvm" -> 2
            else -> return 0
        }
    a.attr("org.gradle.libraryelements")?.let { if (it != "jar" && it != "aar") return 0 }
    a.attr("org.gradle.jvm.version")?.toIntOrNull()?.let { if (it > JVM_VERSION) return 0 }
    when (a.attr("org.gradle.jvm.environment").orEmpty()) {
        "android" -> score++
        "", "standard-jvm" -> {}
        else -> return 0
    }
    if (a.attr("org.gradle.usage") == null && score > 1) score = 1
    return score
}

internal fun pick(
    p: Platform,
    usage: String,
    variants: List<Variant>,
): Variant? {
    var best: Variant? = null
    var bestScore = 0
    for (v in variants) {
        val score = wants(p, usage, v.attributes)
        if (score > bestScore) {
            best = v
            bestScore = score
        }
    }
    return best
}

/** What one library version contributes on a platform, before versions are settled. */
internal data class Node(
    val files: List<LibraryFile> = emptyList(),
    val api: List<Coordinate> = emptyList(),
    val runtime: List<Coordinate> = emptyList(),
    val compileOnly: List<Coordinate> = emptyList(),
    val sourceSets: List<String> = emptyList(),
    /**
     * The BOMs it depends on (`platform(…)`), and [constraints] its own dependencyConstraints and, on a BOM, the
     * versions it aligns. Neither is a dependency: they only raise versions (resolve).
     */
    val platforms: List<Coordinate> = emptyList(),
    val constraints: List<Coordinate> = emptyList(),
    /** The version its files are, when a force on the platform module it redirects to differs from the root's. */
    val version: String = "",
)

internal class Resolver(
    val fetch: Fetcher,
    private val forces: Map<String, String> = emptyMap(),
    excludes: List<String> = emptyList(),
    /** Apply on the JVM and to common metadata, not on native or the browser (Gradle's classpath substitutions). */
    private val classpathForces: Map<String, String> = emptyMap(),
    /**
     * Modules whose POM says jar but whose release also publishes an AAR, which Android takes (JNA's carries the
     * native dispatch library Android can't unpack from a jar).
     */
    internal val androidAars: Set<String> = emptySet(),
    /** The platforms common code is compiled for, whose variants decide what it sees. */
    internal val consumers: List<Platform> = emptyList(),
) {
    private val excludes = excludes.toSet()
    private val nodes = ConcurrentHashMap<String, Node>()

    private fun forced(
        p: Platform,
        module: String,
    ): String? = forces[module] ?: if (!p.isKlib) classpathForces[module] else null

    private fun excluded(module: String): Boolean = fromToolchain(module) || module in excludes

    fun node(
        p: Platform,
        c: Coordinate,
    ): Node {
        val key = p.name + "|" + c
        nodes[key]?.let { return it }
        return load(p, c).also { nodes[key] = it }
    }

    private fun load(
        p: Platform,
        c: Coordinate,
    ): Node {
        val dir = fetch.moduleDir(c)
        val module =
            try {
                fetch.gradleModule(dir, c)
            } catch (e: NotFoundException) {
                if (p.isKlib || p.common) throw NoVariantException("$c (it has no Gradle Module Metadata)")
                return loadPom(p, c, dir)
            }
        if (p.common) return loadMetadata(p, c, dir, module)
        val (compileUsage, runtimeUsage) =
            when {
                p.konan.isNotEmpty() -> "kotlin-api" to ""
                // A browser program links its runtime closure, which can name more than the api one: ktor's wasmJs
                // runtime variant alone brings kotlinx-browser, where Kotlin 2.4's wasm DOM declarations live.
                p.web.isNotEmpty() -> "kotlin-api" to "kotlin-runtime"
                else -> "java-api" to "java-runtime"
            }
        // Gradle's Java ecosystem takes a runtime variant for a compile classpath when there's no api one: the Compose
        // Gradle plugin publishes only its shadowed runtime jar.
        val api =
            pick(p, compileUsage, module.variants)
                ?: (if (runtimeUsage.isNotEmpty()) pick(p, runtimeUsage, module.variants) else null)
                ?: throw NoVariantException("$c")
        val runtime = if (runtimeUsage.isNotEmpty()) pick(p, runtimeUsage, module.variants) else null
        if (isStubs(api)) throw NoVariantException("$c (only stubs)")
        // A KMP library's root module points at a per-platform module (`kotlinx-coroutines-core-jvm`).
        api.availableAt?.let { at ->
            // The toolchain's own modules (the stdlib on the web) still redirect to their platform module.
            if (excluded("${at.group}:${at.module}") && !fromToolchain(c.module)) {
                // Excluding the module it points at leaves this one with nothing, as in Gradle.
                return Node()
            }
            val target = Coordinate(at.group, at.module, at.version)
            // As in Gradle, a force reaches the platform module too: a release that never published one platform's
            // module keeps that platform on an older one.
            val v = forced(p, target.module)
            if (v == null || v == target.version) return node(p, target)
            return node(p, target.copy(version = v)).copy(version = v)
        }
        val files = api.files.map { LibraryFile(it.name, "$dir/${it.url}", it.sha256) }
        var apiDeps = dependencies(api.dependencies)
        var platforms = platformDependencies(api.dependencies)
        var constraints = constraints(api.dependencyConstraints)
        val runtimeDeps = mutableListOf<Coordinate>()
        val compileOnly = mutableListOf<Coordinate>()
        if (runtime != null) {
            platforms = platforms + platformDependencies(runtime.dependencies)
            constraints = constraints + constraints(runtime.dependencyConstraints)
            val apiSet = apiDeps.map { it.module }.toSet()
            val runtimeSet = mutableSetOf<String>()
            for (d in dependencies(runtime.dependencies)) {
                runtimeSet += d.module
                if (d.module !in apiSet) runtimeDeps += d
            }
            // The variants are one when they're the same (a POM-only library, or the api variant Gradle falls back to).
            // A klib has no compile-only dependencies: a web program links what it compiled against.
            if (runtime !== api && !p.isKlib) {
                val (kept, only) = apiDeps.partition { it.module in runtimeSet }
                apiDeps = kept
                compileOnly += only
            }
        }
        return Node(files, apiDeps, runtimeDeps, compileOnly, platforms = platforms, constraints = constraints)
    }

    /** The BOMs among [deps]: resolve applies their constraints. */
    internal fun platformDependencies(deps: List<Dependency>): List<Coordinate> =
        deps.filter { isPlatform(it) && it.version.isNotEmpty() }.map { Coordinate(it.group, it.module, it.version) }

    internal fun constraints(deps: List<Dependency>): List<Coordinate> =
        deps.filter { !excluded("${it.group}:${it.module}") && it.version.isNotEmpty() }.map { Coordinate(it.group, it.module, it.version) }

    internal fun dependencies(deps: List<Dependency>): List<Coordinate> =
        // A platform/BOM dependency is no library: resolve applies its constraints (platformDependencies).
        deps
            .filter { !isPlatform(it) && !excluded("${it.group}:${it.module}") && it.version.isNotEmpty() }
            .map { Coordinate(it.group, it.module, it.version) }

    /** A BOM's constraints (every variant's: a BOM's variants all align the same modules). */
    private fun platform(c: Coordinate): List<Coordinate> {
        val key = "platform|$c"
        nodes[key]?.let { return it.constraints }
        val dir = fetch.moduleDir(c)
        val constraints =
            try {
                fetch.gradleModule(dir, c).variants.flatMap { constraints(it.dependencyConstraints) }
            } catch (e: NotFoundException) {
                // A POM BOM (kotlinx-serialization-bom) constrains what its dependencyManagement lists.
                fetch.effectivePom(c).managed.mapNotNull { (module, version) ->
                    val ga = module.split(':', limit = 2)
                    if (ga.size == 2 && !excluded(module) && version.isNotEmpty()) Coordinate(ga[0], ga[1], version) else null
                }
            }
        nodes[key] = Node(constraints = constraints)
        return constraints
    }

    private fun loadPom(
        p: Platform,
        c: Coordinate,
        dir: String,
    ): Node {
        val pom = fetch.effectivePom(c)
        val ext =
            when (pom.pom.packaging) {
                "", "jar", "bundle" -> if (p.android && c.module in androidAars) "aar" else "jar"
                // A POM-only Android library (Play services): Android only.
                "aar" -> if (p.android) "aar" else throw NoVariantException("$c (an AAR)")
                else -> ""
            }
        val files =
            if (ext.isEmpty()) {
                emptyList()
            } else {
                val url = "$dir/${c.artifact}-${c.version}.$ext"
                listOf(LibraryFile("${c.artifact}-${c.version}.$ext", url, fetch.sha256Of(url)))
            }
        val api = mutableListOf<Coordinate>()
        val runtime = mutableListOf<Coordinate>()
        for (d in pom.pom.dependencies) {
            val aar = p.android && d.type == "aar"
            if (d.optional == "true" || (d.type.isNotEmpty() && d.type != "jar" && !aar) || (d.scope.isNotEmpty() && d.scope != "compile" && d.scope != "runtime")) {
                continue
            }
            var dep = Coordinate(pom.expand(d.groupId), pom.expand(d.artifactId), pom.expand(d.version))
            if (dep.version.isEmpty()) dep = dep.copy(version = pom.managed[dep.module].orEmpty())
            if (excluded(dep.module)) continue
            if (dep.version.isEmpty() || "\${" in dep.version) {
                throw IllegalStateException("$c.pom: can't resolve the version of ${dep.module}")
            }
            dep =
                try {
                    dep.copy(version = pomVersion(dep.version))
                } catch (e: IllegalArgumentException) {
                    throw Wrapped("$c.pom: ${dep.module}", e)
                }
            when (d.scope) {
                "", "compile" -> api += dep
                "runtime" -> runtime += dep
            }
        }
        return Node(files, api, runtime)
    }

    /**
     * Resolves the roots and everything they need on one platform. As in Gradle, a module requested at several versions
     * gets the highest, unless it's forced (the substitutions Gradle applies). Roots with no variant for the platform (a
     * JVM-only library on native) are left out.
     */
    fun resolve(
        p: Platform,
        roots: List<Coordinate>,
    ): Pair<MutableMap<String, Resolved>, List<String>> {
        val version = mutableMapOf<String, String>()
        // Gradle's constraints (a node's dependencyConstraints, a BOM's alignment) join the highest-version rule for a
        // module something depends on, and never bring one in. A force still wins.
        val constraint = mutableMapOf<String, String>()

        fun request(requested: Coordinate): Boolean {
            var c = requested
            val forced = forced(p, c.module)
            if (forced != null) {
                c = c.copy(version = forced)
            } else {
                constraint[c.module]?.let { if (compareVersions(it, c.version) > 0) c = c.copy(version = it) }
            }
            version[c.module]?.let { if (compareVersions(c.version, it) <= 0) return false }
            version[c.module] = c.version
            return true
        }
        val queue = ArrayDeque<Coordinate>()

        // Records a constraint, and re-requests a module already in the graph at a lower version.
        fun constrain(c: Coordinate) {
            constraint[c.module]?.let { if (compareVersions(c.version, it) <= 0) return }
            constraint[c.module] = c.version
            if (c.module in version && request(c)) queue += c
        }
        val platformVersion = mutableMapOf<String, String>()

        fun applyPlatform(c: Coordinate) {
            // A BOM a substitution pins (the convention's kotlinx-coroutines-bom) loses the platform attribute the
            // request carried, so Gradle resolves it as a library and applies none of its constraints: Android's
            // classpath keeps play-services-auth's kotlinx-coroutines-play-services 1.8.0 beside coroutines 1.11.0.
            if (forced(p, c.module) != null) return
            platformVersion[c.module]?.let { if (compareVersions(c.version, it) <= 0) return }
            platformVersion[c.module] = c.version
            platform(c).forEach(::constrain)
        }
        val skipped = mutableListOf<String>()
        for (root in roots) {
            try {
                node(p, root)
            } catch (e: Exception) {
                if (e.isNoVariant()) {
                    skipped += root.module
                    continue
                }
                throw e
            }
            if (request(root)) queue += root
        }
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst().let { it.copy(version = version.getValue(it.module)) }
            val n =
                try {
                    node(p, c)
                } catch (e: Exception) {
                    // Gradle drops what only a superseded version asked for (kotlin-stdlib 1.6's POM wants
                    // kotlin-stdlib-common, which has no JVM variant since 1.9). The walk below fails if it's still reached.
                    if (e.isNoVariant()) continue
                    throw e
                }
            n.constraints.forEach(::constrain)
            n.platforms.forEach(::applyPlatform)
            for (d in n.api + n.runtime + n.compileOnly) {
                if (request(d)) queue += d
            }
        }

        // Keep only what the settled versions still reach.
        val out = mutableMapOf<String, Resolved>()

        fun walk(module: String) {
            if (module in out) return
            val ga = module.split(':', limit = 2)
            val c = Coordinate(ga[0], ga[1], version[module].orEmpty())
            val n = node(p, c)
            val res = Resolved(version = n.version.ifEmpty { c.version }, files = n.files, sourceSets = n.sourceSets)
            out[module] = res
            res.deps = n.api.map { it.module }.sorted().distinct()
            // A browser runtime can name a plain archive, not a klib (Compose's skiko-js-wasm-runtime: the program's own
            // JavaScript and wasm, which the app ships itself).
            res.runtime = n.runtime.filter { p.web.isEmpty() || hasKlib(p, it.module, version) }.map { it.module }.sorted().distinct()
            res.compileOnly = n.compileOnly.map { it.module }.sorted().distinct()
            for (d in res.deps + res.runtime + res.compileOnly) {
                try {
                    walk(d)
                } catch (e: Exception) {
                    throw Wrapped0("${e.message}\n  needed by $c", e)
                }
            }
        }
        for (root in roots) {
            if (root.module !in skipped) walk(root.module)
        }
        breakCycles(out, roots, skipped)
        return out to skipped
    }

    /** Whether [module], at its settled version, has a variant for the platform [p]. */
    private fun hasKlib(
        p: Platform,
        module: String,
        version: Map<String, String>,
    ): Boolean {
        val ga = module.split(':', limit = 2)
        return try {
            node(p, Coordinate(ga[0], ga[1], version[module].orEmpty()))
            true
        } catch (e: Exception) {
            !e.isNoVariant()
        }
    }
}

/** A message that already says what [cause] did, keeping [cause] for [isNoVariant] (Go's `%w` at the front). */
internal class Wrapped0(
    message: String,
    cause: Throwable,
) : Exception(message, cause)

/**
 * An AndroidX variant that only stands in for a platform the library doesn't support (Compose Foundation's
 * `jvmStubs`, `linuxx64Stubs`): its classes throw. Gradle would resolve it, but nothing here compiles against one (the
 * desktop app takes JetBrains' Compose instead), so the library has no variant on that platform, and Gazelle doesn't
 * mistake it for one that serves both.
 */
internal fun isStubs(v: Variant): Boolean = "Stubs" in v.name || v.availableAt?.module?.endsWith("stubs") == true

private fun isPlatform(d: Dependency): Boolean = d.attributes.attr("org.gradle.category").let { it == "platform" || it == "enforced-platform" }

/**
 * Drops each dependency that closes a cycle (AGP's gradle-api has a runtime dependency on gradle, which depends on
 * gradle-api). Gradle resolves a cycle as one graph; Bazel targets can't form one. Walking from the roots, the edge
 * back to a module still being walked goes, so everything the roots reached stays reached, though a dependent of a
 * later member no longer brings the earlier ones.
 */
internal fun breakCycles(
    out: MutableMap<String, Resolved>,
    roots: List<Coordinate>,
    skipped: List<String>,
) {
    val walking = 1
    val done = 2
    val state = mutableMapOf<String, Int>()

    fun visit(module: String) {
        state[module] = walking
        val res = out.getValue(module)
        fun keep(deps: List<String>): List<String> =
            deps.filter { d ->
                when (state[d]) {
                    walking -> false
                    null -> {
                        visit(d)
                        true
                    }
                    else -> true
                }
            }
        res.deps = keep(res.deps)
        res.runtime = keep(res.runtime)
        res.compileOnly = keep(res.compileOnly)
        state[module] = done
    }
    for (root in roots) {
        if (root.module !in skipped && state[root.module] == null) visit(root.module)
    }
}

/**
 * Orders versions the way Gradle does, closely enough for library versions: numeric parts numerically, a release above
 * its own pre-releases (1.0 > 1.0-rc1), and dev < alpha < beta < milestone < rc.
 */
internal fun compareVersions(
    a: String,
    b: String,
): Int {
    val pa = versionParts(a)
    val pb = versionParts(b)
    var i = 0
    while (i < pa.size || i < pb.size) {
        if (i >= pa.size) return -tail(pb[i])
        if (i >= pb.size) return tail(pa[i])
        val c = comparePart(pa[i], pb[i])
        if (c != 0) return c
        i++
    }
    return 0
}

/**
 * How an extra trailing part compares with nothing: a number or release qualifier makes the version higher
 * (1.0.1 > 1.0, 1.0-final > 1.0), a pre-release qualifier lower (1.0-rc < 1.0).
 */
private fun tail(part: String): Int = if (part.toLongOrNull() != null || qualifierRank(part) > qualifierRank("")) 1 else -1

private val QUALIFIERS =
    mapOf(
        "dev" to 0, "alpha" to 1, "a" to 1, "beta" to 2, "b" to 2, "milestone" to 3, "m" to 3, "rc" to 4, "cr" to 4,
        "snapshot" to 5, "" to 6, "final" to 7, "ga" to 7, "release" to 7, "sp" to 8,
    )

// An unknown qualifier sorts like a snapshot: below the release.
private fun qualifierRank(q: String): Int = QUALIFIERS[q.lowercase()] ?: 5

private fun comparePart(
    a: String,
    b: String,
): Int {
    // Go's strconv.Atoi: a 64-bit int.
    val na = a.toLongOrNull()
    val nb = b.toLongOrNull()
    return when {
        na != null && nb != null -> na.compareTo(nb)
        na != null -> 1
        nb != null -> -1
        qualifierRank(a) != qualifierRank(b) -> qualifierRank(a).compareTo(qualifierRank(b))
        else -> a.compareTo(b).coerceIn(-1, 1)
    }
}

private fun versionParts(v: String): List<String> {
    val parts = mutableListOf<String>()
    val cur = StringBuilder()
    var digit = false
    for (ch in v) {
        if (ch == '.' || ch == '-' || ch == '_' || ch == '+') {
            if (cur.isNotEmpty()) parts += cur.toString()
            cur.clear()
            continue
        }
        val isDigit = ch in '0'..'9'
        if (cur.isNotEmpty() && isDigit != digit) {
            parts += cur.toString()
            cur.clear()
        }
        cur.append(ch)
        digit = isDigit
    }
    if (cur.isNotEmpty()) parts += cur.toString()
    return parts
}

/**
 * A POM dependency's version: a plain one, or a hard requirement `[1.2]` (skiko-awt-runtime's skiko-awt), which is
 * that version. A real range would need the repository's version listing, as Gradle reads.
 */
internal fun pomVersion(v: String): String {
    if (v.none { it in "[](),"}) return v
    if (v.startsWith("[") && v.endsWith("]") && ',' !in v) return v.substring(1, v.length - 1)
    throw IllegalArgumentException("version range $v isn't supported, only an exact [version]")
}
