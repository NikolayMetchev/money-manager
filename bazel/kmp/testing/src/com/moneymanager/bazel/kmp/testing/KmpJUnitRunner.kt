package com.moneymanager.bazel.kmp.testing

import com.moneymanager.bazel.kmp.testing.launcher.JUnitXml
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.manipulation.Filter
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener
import java.io.File
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.system.exitProcess

private const val NANOS_PER_MILLI = 1_000_000

/**
 * Runs every JUnit 4 test class in one test jar, for `kmp_test`.
 *
 * Bazel's own runner needs a single `test_class`, and KMP source layouts don't give us one. The jar is named by
 * `-Dkmp.test.jar` and found on the classpath. `kotlin.test.Test` is a typealias for [Test] under kotlin-test-junit,
 * so a class is a test class when it is concrete and has a method annotated with it. Results go to
 * `$XML_OUTPUT_FILE` as JUnit XML, and `--test_filter` (`TESTBRIDGE_TEST_ONLY`) is a substring of `Class#method`.
 * Under `shard_count`, each shard runs its own share of those cases (see [shard]).
 */
fun main() {
    val jar = findTestJar(System.getProperty("kmp.test.jar"))
    val classes = testClasses(jar)
    if (classes.isEmpty()) {
        System.err.println("No test classes in $jar")
        exitProcess(1)
    }

    var request = Request.classes(*classes.toTypedArray())
    val only = System.getenv("TESTBRIDGE_TEST_ONLY")
    if (!only.isNullOrEmpty()) {
        request = request.filterWith(SubstringFilter(only))
    }

    val sharded = System.getenv("TEST_TOTAL_SHARDS")?.toInt() ?: 1
    if (sharded > 1) {
        // Bazel fails a sharded test whose runner doesn't touch this file, as one that ran everything in every shard.
        System.getenv("TEST_SHARD_STATUS_FILE")?.let { File(it).createNewFile() }
        val share = shard(request.runner.description, sharded, System.getenv("TEST_SHARD_INDEX").toInt())
        // A shard with nothing to run passes; JUnit would report the empty request as a failure.
        if (share.isEmpty()) {
            System.getenv("XML_OUTPUT_FILE")?.let { Files.writeString(Path.of(it), JUnitXml().render()) }
            System.err.println("0 tests in this shard")
            exitProcess(0)
        }
        request = request.filterWith(ShardFilter(share))
    }

    val core = JUnitCore()
    val xml = XmlListener()
    core.addListener(xml)
    core.addListener(ConsoleListener())
    val result = core.run(request)

    System.getenv("XML_OUTPUT_FILE")?.let { Files.writeString(Path.of(it), xml.report.render()) }
    System.err.println("${result.runCount} tests, ${result.failureCount} failed, ${result.ignoreCount} ignored")
    exitProcess(if (result.wasSuccessful() && result.runCount > 0) 0 else 1)
}

private fun findTestJar(name: String?): File {
    checkNotNull(name) { "-Dkmp.test.jar is not set" }
    return System
        .getProperty("java.class.path")
        .split(File.pathSeparator)
        .map(::File)
        .firstOrNull { it.name == name }
        ?: error("$name is not on the classpath")
}

private fun testClasses(jar: File): List<Class<*>> {
    val loader = XmlListener::class.java.classLoader
    return JarFile(jar).use { file ->
        file
            .entries()
            .asSequence()
            .map { it.name }
            .filter { it.endsWith(".class") && !it.startsWith("META-INF/") }
            .map { Class.forName(it.removeSuffix(".class").replace('/', '.'), false, loader) }
            .filter(::isTestClass)
            .sortedBy { it.name }
            .toList()
    }
}

private fun isTestClass(type: Class<*>): Boolean {
    val modifiers = type.modifiers
    if (Modifier.isAbstract(modifiers) || !Modifier.isPublic(modifiers) || type.isSynthetic) {
        return false
    }
    // Nested test classes count, but JUnit 4 can only construct static ones.
    if (type.isAnonymousClass || type.isLocalClass || (type.isMemberClass && !Modifier.isStatic(modifiers))) {
        return false
    }
    return type.methods.any { it.isAnnotationPresent(Test::class.java) }
}

private class SubstringFilter(
    private val text: String,
) : Filter() {
    override fun shouldRun(description: Description): Boolean =
        if (description.methodName == null) {
            description.children.any(::shouldRun)
        } else {
            "${description.className}#${description.methodName}".contains(text)
        }

    override fun describe(): String = "contains $text"
}

/**
 * The cases shard [index] of [total] runs: every [total]th one by name, so each case runs in exactly one shard and a
 * class's slow cases are spread over several.
 */
private fun shard(
    suite: Description,
    total: Int,
    index: Int,
): Set<Description> =
    cases(suite)
        .sortedBy { it.displayName }
        .filterIndexed { position, _ -> position % total == index }
        .toSet()

private fun cases(description: Description): List<Description> =
    if (description.children.isEmpty()) listOf(description) else description.children.flatMap(::cases)

private class ShardFilter(
    private val share: Set<Description>,
) : Filter() {
    override fun shouldRun(description: Description): Boolean =
        if (description.children.isEmpty()) description in share else description.children.any(::shouldRun)

    override fun describe(): String = "one shard"
}

private class ConsoleListener : RunListener() {
    override fun testFailure(failure: Failure) {
        System.err.println("FAILED ${failure.description.displayName}")
        System.err.println(failure.trace)
    }
}

/** Records each case into the shared [JUnitXml] report. */
private class XmlListener : RunListener() {
    val report = JUnitXml()
    private val startNanos = HashMap<JUnitXml.Case, Long>()

    // A @BeforeClass/@AfterClass failure is reported on the class itself, with no method name. Gradle's reports call
    // that case "classMethod".
    private fun caseFor(description: Description): JUnitXml.Case =
        report.caseFor(description.className, description.methodName ?: "classMethod")

    override fun testStarted(description: Description) {
        startNanos[caseFor(description)] = System.nanoTime()
    }

    override fun testFinished(description: Description) {
        val case = caseFor(description)
        val now = System.nanoTime()
        case.millis = (now - startNanos.getOrDefault(case, now)) / NANOS_PER_MILLI
    }

    override fun testFailure(failure: Failure) {
        val case = caseFor(failure.description)
        case.failureMessage = failure.message
        case.failureDetails = failure.trace
    }

    override fun testAssumptionFailure(failure: Failure) {
        caseFor(failure.description).skipped = true
    }

    override fun testIgnored(description: Description) {
        caseFor(description).skipped = true
    }
}
