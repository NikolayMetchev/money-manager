package com.moneymanager.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StepsTest {
    @Test
    fun aCancelledRunStartsNoFurtherStep() =
        runTest {
            val ran = mutableListOf<String>()

            launch {
                step("first") {
                    ran += "first"
                    // As a database read: nothing after this notices by itself.
                    currentCoroutineContext().cancel()
                }
                assertFailsWith<CancellationException> { stepOf("item", 0, 1) }
                assertFailsWith<CancellationException> { step("second") { ran += "second" } }
            }.join()

            assertEquals(listOf("first"), ran)
        }
}
