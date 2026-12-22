package com.moneymanager.screens.cli

import com.moneymanager.terminal.StderrRegion

/** What a person is told besides the result. It all goes to stderr, so stdout stays the result. */
internal class Console(
    private val stderr: StderrRegion,
    private val quiet: Boolean,
) {
    /** A message the person must see, even with `--quiet`. */
    fun error(message: String) = stderr.printAbove("$message\n")

    fun warn(message: String) {
        if (!quiet) error(message)
    }
}
