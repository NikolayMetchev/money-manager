package com.moneymanager.screens.terminal

import com.jakewharton.mosaic.terminal.AnsiLevel
import com.jakewharton.mosaic.testing.TestMosaic
import com.moneymanager.core.cloud.CloudAccount
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

// Drives the terminal as a person does: by moving the chosen line to the words and pressing keys.

private val NOW = Instant.parse("2026-12-01T00:00:00Z")

private val INVERSE = Regex("\u001b\\[(?:[0-9]+;)*7(?:;[0-9]+)*m")
private const val STILL = 3
private val STYLE = Regex("\u001b\\[[0-9;:]*m")

/** A terminal on a database with sample data, with what the test needs of it. */
internal class Driver(
    val mosaic: TestMosaic<String>,
    val host: FakeHost,
    val controller: TerminalController,
) {
    val session get() = checkNotNull(controller.database).session
    val ledger get() = checkNotNull(controller.database).ledger
    val database get() = ledger.database
    val pages get() = session.pages(ledger)

    fun text(): String = mosaic.draw().render(AnsiLevel.TRUECOLOR, false).replace(STYLE, "")

    /** The line that is chosen, under the tabs. */
    fun chosen(): String =
        mosaic
            .draw()
            .render(AnsiLevel.TRUECOLOR, false)
            .split('\n')
            .drop(1)
            .firstOrNull { INVERSE.containsMatchIn(it) }
            ?.replace(STYLE, "")
            .orEmpty()

    suspend fun settle() {
        mosaic.screen()
    }

    /** Waits until [done], drawing as it goes; fails with the screen after a while. */
    suspend fun until(
        what: String,
        done: suspend () -> Boolean,
    ) {
        val deadline = TimeSource.Monotonic.markNow() + 30.seconds
        while (!done()) {
            check(deadline.hasNotPassedNow()) { "Timed out waiting for $what. The screen shows:\n${text()}" }
            delay(50.milliseconds)
            settle()
        }
    }

    suspend fun see(words: String) = until("'$words'") { words in text() }

    /** Goes to [ref], or to [place], and waits for [words] on it. */
    suspend fun go(
        ref: PageRef,
        words: String = "",
        place: Place = Place.OVERVIEW,
    ) {
        session.goTo(place)
        session.open(ref)
        settle()
        see(words)
    }

    suspend fun go(
        place: Place,
        words: String = "",
    ) {
        session.goTo(place)
        settle()
        see(words)
    }

    /** Moves to the first line from the top that says [words]. */
    suspend fun choose(words: String) {
        until("a line with '$words'") {
            mosaic.press("Home")
            var before = ""
            var now = chosen()
            var still = 0
            // A frame may be the one before the key took hold, so only several alike are the end of the list.
            while (words !in now && still < STILL) {
                mosaic.press("ArrowDown")
                before = now
                now = chosen()
                still = if (now == before) still + 1 else 0
            }
            words in now
        }
    }

    suspend fun enter(words: String) {
        choose(words)
        mosaic.press("Enter")
    }

    suspend fun key(key: String) = mosaic.press(key)

    /** Answers the question that is open, in place of what it starts with. */
    suspend fun answer(
        typed: String,
        to: String = "",
    ) {
        until("a question '$to'") {
            controller.prompter.request
                ?.label
                ?.contains(to) == true
        }
        mosaic.pressCtrl('u')
        mosaic.type(typed)
        mosaic.press("Enter")
    }

    suspend fun yes(to: String = "") {
        until("a yes or no about '$to'") {
            controller.prompter.request
                ?.label
                ?.contains(to) == true
        }
        mosaic.press("y")
    }

    /** Waits until [done], agreeing to what is shown before it is saved. */
    suspend fun saved(
        what: String,
        done: suspend () -> Boolean,
    ) {
        until(what) {
            if (session.proposal != null) mosaic.press("y")
            done()
        }
        sayNoError()
    }

    /** Reads what is told in a dialog, and closes it. */
    suspend fun read() {
        until("something told") { controller.prompter.info != null }
        mosaic.press("Enter")
    }

    /** Takes [option] in the list that is open, narrowing to it first. */
    suspend fun pick(
        option: String,
        title: String = "",
        down: Int = 0,
    ) {
        until("a list '$title'") {
            session.picker
                ?.select
                ?.title
                ?.contains(title) == true
        }
        mosaic.type(option)
        repeat(down) { mosaic.press("ArrowDown") }
        mosaic.press("Enter")
    }

    /** Agrees to what is shown before it is saved. */
    suspend fun agree() {
        until("something to agree to") { session.proposal != null }
        settle()
        mosaic.press("y")
    }

    /** Nothing was refused, and nothing is waiting. */
    fun sayNoError() {
        val notice = controller.prompter.notice
        check(notice?.error != true) { "It said: ${notice?.message}" }
    }
}

/** A terminal on a sample database. */
internal fun driven(
    startsAt: Place = Place.OVERVIEW,
    seed: Boolean = true,
    account: CloudAccount? = null,
    published: HttpTransport? = null,
    test: suspend Driver.() -> Unit,
) = withLedger({ if (seed) generateSampleData(it, SampleSize.SMALL, seed = 1, now = NOW) }) { ledgers ->
    terminal(ledgers, startsAt = startsAt, account = account, published = published) { host, controller ->
        screen { it.contains("0 Set-up") }
        val driver = Driver(this, host, controller)
        driver.test()
        driver.sayNoError()
    }
}
