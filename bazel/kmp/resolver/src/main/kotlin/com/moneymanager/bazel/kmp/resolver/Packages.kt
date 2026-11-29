package com.moneymanager.bazel.kmp.resolver

import java.util.zip.ZipInputStream

// A package fragment with no declarations: its header and name, nothing else.
private const val EMPTY_FRAGMENT = 64

private const val LINKDATA = "/linkdata/package_"

/**
 * The Kotlin/Java packages a jar or klib declares, so Gazelle (#1004) can map an import to the library that provides
 * it: a jar's class directories, a klib's `default/linkdata/package_<name>` entries.
 */
internal fun Fetcher.packagesOf(file: LibraryFile): List<String> {
    val body = failingAs(file.name) { get(file.url) }
    return withZip(body) { zip ->
        val names = zip.entries().toList()
        // An AAR's classes are its classes.jar (and any libs/*.jar), which is what an Android compile sees.
        if (file.name.endsWith(".aar")) {
            return@withZip names
                .filter { it.name == "classes.jar" || (it.name.startsWith("libs/") && it.name.endsWith(".jar")) }
                .flatMap { jar ->
                    classPackages(
                        ZipInputStream(zip.getInputStream(jar)).use {
                            generateSequence { it.nextEntry }
                                .map { e ->
                                    e.name
                                }.toList()
                        },
                    )
                }.toSortedSet()
                .toList()
        }
        val set = classPackages(names.map { it.name }).toMutableSet()
        // cinterop writes a near-empty fragment for every package enclosing its own (`dev`, `dev.whyoleg`, …); they
        // declare nothing, and listing them would map another library's package to this klib.
        val klibBytes = mutableMapOf<String, Long>()
        for (entry in names) {
            val at = entry.name.indexOf(LINKDATA)
            if (entry.name.endsWith(".class") || at < 0) continue
            val pkg = entry.name.substring(at + LINKDATA.length).substringBefore('/')
            if (pkg.isNotEmpty()) {
                set += pkg
                klibBytes[pkg] = (klibBytes[pkg] ?: 0) + entry.size
            }
        }
        for ((pkg, size) in klibBytes) {
            if (size < EMPTY_FRAGMENT && set.any { it.startsWith("$pkg.") }) set -= pkg
        }
        set.sorted()
    }
}

private fun classPackages(names: List<String>): Set<String> =
    names
        .filter { it.endsWith(".class") && !it.startsWith("META-INF/") && '/' in it }
        .map { it.substringBeforeLast('/').replace('/', '.') }
        .toSet()
