package com.moneymanager.bazel.kmp.testing.launcher

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.FILE
import platform.posix.pclose
import platform.posix.popen

private const val SIGNAL_MASK = 0x7f
private const val EXIT_STATUS_SHIFT = 8
private const val EXIT_STATUS_MASK = 0xff
private const val SIGNAL_EXIT_BASE = 128

// The same on Linux and macOS: /bin/sh's quoting and a wait status.

@OptIn(ExperimentalForeignApi::class)
actual fun openShell(command: List<String>): CPointer<FILE>? =
    popen(command.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" } + " 2>&1", "r")

@OptIn(ExperimentalForeignApi::class)
actual fun closeShell(pipe: CPointer<FILE>): Int {
    val status = pclose(pipe)
    return when {
        status == -1 -> 1

        // The exit code, or the signal that ended it as a shell reports one.
        (status and SIGNAL_MASK) == 0 -> (status shr EXIT_STATUS_SHIFT) and EXIT_STATUS_MASK

        else -> SIGNAL_EXIT_BASE + (status and SIGNAL_MASK)
    }
}
