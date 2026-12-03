package com.moneymanager.bazel.kmp.resolver

import java.io.File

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
        val rest = args.iterator()
        while (rest.hasNext()) {
            val arg = rest.next()
            require(arg.startsWith("-")) { "unexpected argument $arg" }
            val flag = arg.trimStart('-')
            val [name, value] =
                if ('=' in flag) {
                    flag.substringBefore('=') to flag.substringAfter('=')
                } else {
                    require(rest.hasNext()) { "$arg needs a value" }
                    flag to rest.next()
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
