package com.moneymanager.screens.cli

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HistoryCommandTest {
    private suspend fun Fixture.history(vararg options: String): List<ChangeLineJson> = mm("history", *options).data()

    @Test
    fun `changes are listed newest first and only what I did when asked`() =
        withFixture {
            val all = history()
            assertEquals(all.map { it.id }.sortedDescending(), all.map { it.id })
            assertEquals("statement.csv was added", all.last().title)
            val mine = history("--mine")
            assertTrue(mine.isNotEmpty())
            assertTrue(mine.size < all.size)
            assertEquals(all.take(2).map { it.id }, history("--limit", "2").map { it.id })
            assertEquals(all.drop(2).map { it.id }, history("--cursor", all[1].id.toString()).map { it.id })
        }

    @Test
    fun `a change is printed with what it made`() =
        withFixture {
            val first = history().last()

            val change = mm("history", first.id.toString()).data<ChangeJson>()

            assertEquals(first.id, change.id)
            assertEquals("Undo", change.undo)
            assertTrue(change.made.isNotEmpty())
            assertEquals(change.madeCount.toInt(), change.made.size)
            assertNotNull(
                change.made
                    .first()
                    .amounts
                    .firstOrNull(),
            )
        }

    @Test
    fun `the list is narrowed to one account by its name`() =
        withFixture {
            assertTrue(history("--account", "wallet").size < history().size)
            val run = mm("history", "--account", "Nowhere")
            assertEquals(ExitCodes.USAGE, run.exitCode)
            assertContains(run.stderr, "Nowhere")
        }

    @Test
    fun `a number that no change has is a usage error`() =
        withFixture {
            assertEquals(ExitCodes.USAGE, mm("history", "999999").exitCode)
        }
}
