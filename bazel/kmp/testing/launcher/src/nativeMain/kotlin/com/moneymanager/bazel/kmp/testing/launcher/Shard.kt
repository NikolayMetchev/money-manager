package com.moneymanager.bazel.kmp.testing.launcher

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.posix.getenv

/** Which of Bazel's [total] shards of a test (`shard_count`) this process is, counting from 0. */
class Shard(
    private val index: Int,
    private val total: Int,
) {
    /** Deals the tests out in turn, so a slow suite's tests land on different shards. */
    fun of(tests: List<String>): List<String> = tests.filterIndexed { i, _ -> i % total == index }
}

/**
 * The shard Bazel asks for, or null when the test isn't sharded. Creating the status file is how a runner tells
 * Bazel it shards: without it Bazel fails the test, since every shard might have run every case.
 */
@OptIn(ExperimentalForeignApi::class)
fun shardFromEnvironment(): Shard? {
    val total = getenv("TEST_TOTAL_SHARDS")?.toKString()?.toInt() ?: return null
    val index = getenv("TEST_SHARD_INDEX")?.toKString()?.toInt() ?: error("TEST_SHARD_INDEX isn't set")
    getenv("TEST_SHARD_STATUS_FILE")?.toKString()?.let { writeFile(it, "") }
    return Shard(index, total)
}

/**
 * The `Class.method` names of a test executable's cases, from `--ktest_list_tests`: a suite's name ending in `.` on
 * a line of its own, then each of its cases indented under it.
 */
fun listTests(executable: String): List<String> {
    val tests = mutableListOf<String>()
    var suite = ""
    val exit =
        runMergingOutput(listOf(executable, "--ktest_list_tests")) { line ->
            if (line.startsWith("  ")) {
                tests += suite + line.trim()
            } else if (line.endsWith(".")) {
                suite = line
            }
        }
    check(exit == 0 && tests.isNotEmpty()) { "Couldn't list the tests of $executable (exit $exit)" }
    return tests
}
