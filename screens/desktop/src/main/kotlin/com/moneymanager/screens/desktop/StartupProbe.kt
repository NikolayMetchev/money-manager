package com.moneymanager.screens.desktop

import co.touchlab.kermit.Logger
import com.moneymanager.files.writeText
import com.moneymanager.pages.frame.Place
import com.moneymanager.screens.frame.StartupTour
import kotlinx.io.files.Path
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

private val logger = Logger.withTag("StartupProbe")

/**
 * The startup measurement, on when `MM_STARTUP_PROBE` names a file: the app shows Accounts and then Transactions, writes
 * how long after the process's start each was ready, as JSON, and closes through [onDone]. The startup benchmark
 * (`bazel/perf`) and the AOT caches' training run drive the app this way.
 */
internal class StartupProbe(
    private val output: Path,
    private val onDone: () -> Unit,
) {
    private val start = processStart()
    private val reached = linkedMapOf<String, Long>()

    val tour =
        StartupTour(
            places = listOf(Place.ACCOUNTS, Place.TRANSACTIONS),
            shown = { place, at -> reached("${place.name.lowercase()}-ready", at) },
            done = {
                writeText(output, reached.entries.joinToString(",", "{", "}\n") { [name, millis] -> "\"$name\":$millis" })
                onDone()
            },
        )

    fun reached(
        milestone: String,
        at: ComparableTimeMark = TimeSource.Monotonic.markNow(),
    ) {
        if (milestone in reached) return
        val millis = (at - start).inWholeMilliseconds
        reached[milestone] = millis
        logger.i { "Startup: $milestone after ${millis}ms" }
    }

    private fun processStart(): ComparableTimeMark {
        val age =
            ProcessHandle
                .current()
                .info()
                .startInstant()
                .map { System.currentTimeMillis() - it.toEpochMilli() }
                .orElse(0L)
        return TimeSource.Monotonic.markNow() - age.milliseconds
    }

    companion object {
        /** The probe that the environment asks for, or null for a normal start. */
        fun fromEnvironment(onDone: () -> Unit): StartupProbe? {
            val output = System.getenv("MM_STARTUP_PROBE")?.takeIf { it.isNotBlank() } ?: return null
            return StartupProbe(Path(output), onDone)
        }
    }
}
