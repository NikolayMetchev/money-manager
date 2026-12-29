package com.moneymanager.tui

import com.jakewharton.mosaic.terminal.Terminal
import com.jakewharton.mosaic.testing.runMosaicTest
import com.moneymanager.test.database.testLedgers
import com.moneymanager.test.di.seedRulesReview
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The Accounts place of a database that was opened. */
internal fun databaseOpen(screen: String) = screen.contains("no credentials file")

class TerminalAppTest {
    @Test
    fun reviewsAndAcceptsUpdatedMatchingRules() =
        withLedger(seed = { it.seedRulesReview() }) { ledgers ->
            terminal(ledgers, setUp = false) { _, controller ->
                screen { it.contains("y Accept") }
                press("Escape")
                screen { it.contains("R review rules") }
                press("R")
                screen { it.contains("y Accept") }
                press("y")
                screen(::databaseOpen)
                assertEquals(
                    null,
                    controller.database
                        ?.opened
                        ?.databases
                        ?.current
                        ?.value
                        ?.writeLock,
                )
            }
        }

    @Test
    fun opensTheStartupDatabaseWithTabsAndAFooter() =
        withLedger { ledgers ->
            terminal(ledgers) { _, _ ->
                val screen = screen(::databaseOpen)

                assertContains(screen, "2 Accounts")
                assertContains(screen, "0 Set-up")
                assertContains(screen, ledgers.location)
                assertContains(screen, "? help · q quit")
            }
        }

    @Test
    fun switchesTabsAndTogglesTheHelpOverlay() =
        withLedger { ledgers ->
            terminal(ledgers) { _, _ ->
                screen(::databaseOpen)

                press("3")
                screen { it.contains("0 transactions") }
                press("6")
                press("Tab")
                screen { it.contains("No sources.") }

                press("?")
                val help = screen { it.contains("Keys") }
                assertContains(help, "Go to a place")
                assertContains(help, "Open or create another database")
                press("Escape")
                assertFalse(screen { !it.contains("Go to a place") }.contains("Go to a place"))
            }
        }

    @Test
    fun withNoDatabaseToOpenTheChooserOpensTheTypedPath() {
        val ledgers = testLedgers()
        try {
            terminal(startup = null) { host, controller ->
                assertContains(screen { it.contains("Open a database") }, "Ctrl-C to quit")

                type(ledgers.location)
                press("Enter")

                assertContains(screen(::databaseOpen), ledgers.location)
                assertTrue(controller.database != null)
                assertTrue(host.closed.isEmpty())
            }
        } finally {
            runBlocking { ledgers.delete() }
        }
    }

    @Test
    fun quittingClosesTheOpenDatabaseAndEndsTheRun() =
        withLedger { ledgers ->
            runBlocking {
                val scope = this
                val host = FakeHost(ledgers)
                val controller = TerminalController(host)
                runMosaicTest {
                    // Wide enough for the footer to say all it says after a long temporary path, as Windows has.
                    state.size.value = Terminal.Size(columns = 240, rows = 24)
                    val running = scope.launch { controller.run() }
                    setContentAndSnapshot { TerminalApp(controller) }
                    screen(::databaseOpen)

                    press("q")

                    withTimeout(30.seconds) { running.join() }
                    assertEquals(listOf(ledgers.location), host.closed)
                }
            }
        }

    @Test
    fun aCloseThatFailedWhileSwitchingFailsTheRunAfterTheLastClose() =
        withLedger { first ->
            val second = testLedgers()
            try {
                runBlocking {
                    val host = FakeHost(first, refuseClosing = first.location)
                    val controller = TerminalController(host)
                    val running = async { controller.run() }

                    suspend fun opened(location: String) =
                        withTimeout(30.seconds) {
                            while (controller.database?.location != location) delay(10.milliseconds)
                        }
                    opened(first.location)

                    controller.open(second.location)
                    opened(second.location)
                    controller.quit()

                    // The last close succeeded, yet the run still ends with the switch's refused upload.
                    assertEquals("Didn't upload", withTimeout(30.seconds) { running.await() })
                    assertEquals(listOf(first.location, second.location), host.closed)
                }
            } finally {
                runBlocking { second.delete() }
            }
        }

    @Test
    fun aNarrowTerminalStillFitsEveryLine() =
        withLedger { ledgers ->
            terminal(ledgers) { _, _ ->
                screen(::databaseOpen)

                state.size.value = Terminal.Size(columns = 30, rows = 10)
                val narrow = screen { it.lines().size <= 10 }

                assertTrue(narrow.lines().all { it.length <= 30 }, narrow)
                press("?")
                val help = screen { it.contains("Keys") }
                assertTrue(help.lines().all { it.length <= 30 }, help)
            }
        }
}
