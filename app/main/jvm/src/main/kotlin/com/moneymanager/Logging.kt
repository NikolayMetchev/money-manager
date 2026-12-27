package com.moneymanager

import co.touchlab.kermit.Logger

private val logger = Logger.withTag("Uncaught")

/**
 * Sends Kermit, and whatever any thread fails to catch, to the console and `~/.moneymanager/logs/money-manager2.log`
 * (`log4j2.xml`). A person who started the app from an icon has only the file to read.
 */
internal fun installLogging() {
    Logger.setLogWriters(Slf4jLogWriter())
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    // AWT's event thread, Compose's rethrown window errors and coroutines with no handler of their own all end up here.
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        logger.e(throwable) { "Uncaught exception on thread ${thread.name}" }
        previous?.uncaughtException(thread, throwable)
    }
}
