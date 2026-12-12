package com.moneymanager.bazel.kmp.dokka

import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.system.exitProcess

/**
 * Runs Dokka's CLI on a configuration dokka.bzl wrote: `DokkaRunner <config> <VERSION file>`.
 *
 * The configuration is the JSON the Gradle plugin writes (`dokka-configuration.json`), with two placeholders an
 * analysis-time rule can't fill: `@ROOT@`, the action's working directory (Dokka reads and writes absolute paths, as
 * Gradle gives it), and `@VERSION@`, the root VERSION file's contents (Gradle's `project.version`, which the pages
 * show).
 */
fun main(args: Array<String>) {
    require(args.size == 2) { "usage: DokkaRunner <config> <VERSION file>" }
    val root = Path.of("").toAbsolutePath().toString()
    val version = Files.readString(Path.of(args[1])).trim()
    val config =
        Files
            .readString(Path.of(args[0]))
            .replace("@ROOT@", jsonEscape(root))
            .replace("@VERSION@", jsonEscape(version))
    val resolved = Files.createTempFile("dokka-configuration", ".json")
    Files.writeString(resolved, config)
    // The Kotlin analysis leaves a non-daemon thread pool behind, which would keep the JVM up forever: exit
    // explicitly, on failure too, or a broken Dokka run hangs the build instead of failing it.
    try {
        // The CLI is a fat jar on the runtime classpath only, so it's called the way `java -jar` would.
        Class
            .forName("org.jetbrains.dokka.MainKt")
            .getMethod("main", Array<String>::class.java)
            .invoke(null, arrayOf(resolved.toString()))
    } catch (e: Throwable) {
        Logger.getLogger("DokkaRunner").log(Level.SEVERE, "Dokka failed", e)
        exitProcess(1)
    }
    exitProcess(0)
}

private fun jsonEscape(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")
