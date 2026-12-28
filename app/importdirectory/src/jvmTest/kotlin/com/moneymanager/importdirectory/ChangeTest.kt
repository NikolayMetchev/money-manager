package com.moneymanager.importdirectory

import com.moneymanager.database.writer.write
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyUnlessMore
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val REQUEST =
    ImportRequest(
        time = Instant.parse("2026-12-20T00:00:00Z").onTestDevice(),
        edits = listOf(Edit.Create(EntityKind.ACCOUNT, "Pot")),
    )

class ChangeTest {
    @Test
    fun `a change saved at once is worked out again when something else was saved meanwhile`() =
        runTest {
            withTestLedger { ledger ->
                var worked = 0
                val change =
                    untilCurrent {
                        ledger.changeOnCopy { copy ->
                            if (++worked == 1) {
                                ledger.database.write.ledgerQueries
                                    .renewMark()
                            }
                            copy.applyUnlessMore(REQUEST, emptySet())
                        }
                    }

                assertEquals(RequestStatus.SAVED, change.report.status)
                assertEquals(2, worked)
            }
        }

    @Test
    fun `a locked database refuses a change and says why`() =
        runTest {
            withTestLedger { ledger ->
                ledger.lockWrites("The copy in the cloud is newer")

                val previewed = ledger.previewOnCopy(REQUEST)

                assertEquals(RequestStatus.REFUSED, previewed.report.status)
                assertEquals(listOf("The copy in the cloud is newer"), previewed.report.problems)
                assertEquals(RequestStatus.REFUSED, ledger.applyUnlessMoreOnCopy(REQUEST, emptySet()).report.status)
            }
        }
}
