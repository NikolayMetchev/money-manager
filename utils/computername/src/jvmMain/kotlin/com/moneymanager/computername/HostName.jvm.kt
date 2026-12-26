package com.moneymanager.computername

import java.util.concurrent.TimeUnit

private const val TIMEOUT_SECONDS = 5L

/**
 * Asks the system, not `InetAddress.getLocalHost()`: that looks the name up on the network, which on a computer whose name
 * can't be found there holds the app up for half a minute.
 */
internal actual fun hostName(): String? = System.getenv("COMPUTERNAME") ?: runHostname()

private fun runHostname(): String? {
    val process = ProcessBuilder("hostname").redirectErrorStream(true).start()
    process.outputStream.close()
    val finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
    if (!finished) process.destroyForcibly()
    return if (finished && process.exitValue() == 0) process.inputStream.bufferedReader().use { it.readText() } else null
}
