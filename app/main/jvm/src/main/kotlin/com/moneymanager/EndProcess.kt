package com.moneymanager

import co.touchlab.kermit.Logger
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.seconds

private val logger = Logger.withTag("EndProcess")

private val SETTLE = 1.seconds
private val GRACE = 10.seconds

/**
 * Ends the process, once nothing is left to save. Returning from `main` isn't enough: the JVM stays up for any thread
 * that isn't a daemon (OkHttp keeps one for a minute after a request) and AWT for any window never disposed of.
 *
 * Not at once: exit runs at a safepoint, and libGLX's unload hook then waits for the X display lock, which AWT's X
 * thread can be holding, in its error handler for the window just destroyed, while it waits for that safepoint.
 */
internal fun endProcess(): Nothing {
    Thread.sleep(SETTLE.inWholeMilliseconds)
    exitProcess(0)
}

/** Ends the process if what has to finish after the window closed, which [endProcess] follows, gets stuck. */
internal fun endProcessIfStuck() {
    thread(name = "exit-watchdog", isDaemon = true) {
        Thread.sleep(GRACE.inWholeMilliseconds)
        logger.w { "Still running $GRACE after the window closed; exiting. ${whatIsStillRunning()}" }
        exitProcess(0)
    }
}

/** The threads that keep the JVM up, and `main`, where cleanup that is stuck is waiting, each with where it is. */
private fun whatIsStillRunning(): String =
    buildString {
        append("Still alive:")
        Thread
            .getAllStackTraces()
            .filterKeys { it.isAlive && (!it.isDaemon || it.name == "main") }
            .forEach { [thread, stack] ->
                appendLine()
                append('"').append(thread.name).append("\" ").append(thread.state)
                stack.forEach { frame ->
                    appendLine()
                    append("    at ").append(frame)
                }
            }
    }
