package com.moneymanager.test.comparison

import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.importFiles
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.test.reimportoracle.OracleCorpus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class TransferSliceTest {
    @Test
    fun `the transfer detail opens both source rows and marks the amount cells`() =
        runTest {
            val files = assertNotNull(OracleCorpus.MONZO_MARCUS.gift().readFiles())
            val [monzo, marcus] = files
            withInMemoryLedger { database ->
                database.importFiles(ImportRequest(files, FILE_TIME))
                val pages = LedgerPages(database)
                val transaction = pages.transactions("Marcus").single()
                val leg = pages.legs(transaction.id).single { it.account == "Marcus" }
                val evidence = pages.why(leg.id)
                assertEquals(
                    mapOf(monzo.fileName to (7L to "-25.00"), marcus.fileName to (2L to "25.00")),
                    evidence.associate { line ->
                        val row = line.rows.single()
                        assertEquals(1L, row.row)
                        val cell = row.cells.single { it.marked }
                        line.file to (cell.column to cell.value)
                    },
                )
            }
        }
}
