package com.moneymanager.screens.cli

import com.moneymanager.terminal.INTERRUPTED_EXIT_CODE

/** The process exit codes `mm` documents. */
internal object ExitCodes {
    const val OK = 0
    const val ERROR = 1
    const val USAGE = 2

    /** Some of the work failed, or something needs a person. */
    const val NEEDS_ATTENTION = 3

    /** Ctrl-C stopped the running tasks. */
    const val INTERRUPTED = INTERRUPTED_EXIT_CODE
}
