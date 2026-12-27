package com.moneymanager.ui.foundation

import androidx.compose.runtime.staticCompositionLocalOf
import com.moneymanager.presenter.core.Place
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** How long a place reads nothing new before it counts as shown. */
private val QUIET = 500.milliseconds

/**
 * Goes through [places] as the app starts, for startup measurements and the AOT caches' training run. [shown] is told of
 * each place, with when the last thing on it was read, and [done] runs after the last one. Only a front end that was asked
 * to measure provides one, through [LocalStartupTour].
 */
class StartupTour(
    internal val places: List<Place>,
    private val shown: (Place, ComparableTimeMark) -> Unit,
    private val done: () -> Unit,
) {
    private val reads = MutableStateFlow(0)
    private var lastRead = TimeSource.Monotonic.markNow()

    /** A page has read something that it shows. */
    internal fun read() {
        lastRead = TimeSource.Monotonic.markNow()
        reads.value++
    }

    internal suspend fun run(goTo: (Place) -> Unit) {
        for (place in places) {
            var seen = reads.value
            goTo(place)
            reads.first { it > seen }
            do {
                seen = reads.value
            } while (withTimeoutOrNull(QUIET) { reads.first { it > seen } } != null)
            shown(place, lastRead)
        }
        done()
    }
}

val LocalStartupTour = staticCompositionLocalOf<StartupTour?> { null }
