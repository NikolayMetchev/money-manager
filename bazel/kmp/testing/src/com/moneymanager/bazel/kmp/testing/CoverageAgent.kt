package com.moneymanager.bazel.kmp.testing

import java.lang.instrument.Instrumentation
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile

/**
 * Starts Kover's JVM agent (the IntelliJ coverage engine) in a JVM test, under `--config=coverage`.
 *
 * Kover's agent reads its settings from a file, which can't name a path per test, so this writes one that sends the
 * binary report to `$TEST_UNDECLARED_OUTPUTS_DIR/coverage.ic`, where Bazel keeps it with the test's results (and
 * caches it with them). The agent's argument is the Kover agent jar. Its manifest puts the jar on the boot class path
 * by its Maven file name, which a runfiles path doesn't keep, so this adds it there itself: the instrumented classes
 * call into the agent's runtime from every class loader.
 *
 * The JVM calls [premain] through the jar's `Premain-Class`, which no code references.
 *
 * The agent's jar joins the system class path ahead of the test's own, so it carries no Kotlin stdlib: this compiles
 * without the null checks that would call one (BUILD.bazel's `:agent_kotlinc_options`) and calls only the JDK.
 */
object CoverageAgent {
    @JvmStatic
    fun premain(
        koverAgentJar: String,
        instrumentation: Instrumentation,
    ) {
        val settings = Files.createTempFile(Path.of(System.getenv("TEST_TMPDIR")), "kover", ".args")
        Files.writeString(
            settings,
            "report.file=" + Path.of(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR"), "coverage.ic") + "\n" +
                // Test classes share their module's packages; the report keeps only the production jars' classes.
                "include=com.moneymanager.*\n",
        )
        instrumentation.appendToBootstrapClassLoaderSearch(JarFile(koverAgentJar))
        Class
            .forName("kotlinx.kover.jvmagent.KoverJvmAgentPremain", true, null)
            .getMethod("premain", String::class.java, Instrumentation::class.java)
            .invoke(null, "file:$settings", instrumentation)
    }
}
