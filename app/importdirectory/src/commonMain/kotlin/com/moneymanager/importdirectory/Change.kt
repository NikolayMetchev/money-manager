package com.moneymanager.importdirectory

import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerLockedException
import com.moneymanager.database.onCopy
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.database.write
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.staleReport
import com.moneymanager.importer.ImportPreview
import com.moneymanager.importer.applyUnlessMore
import com.moneymanager.importer.previewRequest

/** What a request of a person's own would do, such as removing a source, and doing it. */
class Change internal constructor(
    val report: ImportReport,
    private val save: suspend () -> ImportReport,
) {
    /** Writes what was previewed. Nothing is written if something was saved since: the report then says so. */
    suspend fun confirm(): ImportReport = save()
}

/** Works out [request] on a copy of the ledger, so that pages go on showing what is saved meanwhile. */
suspend fun Ledger.previewOnCopy(request: ImportRequest): Change =
    changeOnCopy {
        runCatchingCancellable { it.previewRequest(request) }.getOrElse { failed ->
            if (failed !is IllegalArgumentException) throw failed
            ImportPreview.refused(failed)
        }
    }

/**
 * As [previewOnCopy], but what changes no transaction except those of [known] is saved at once, which the report then says.
 * The work is done once, and again if something else was saved while it was done: nobody has been asked anything yet.
 */
suspend fun Ledger.applyUnlessMoreOnCopy(
    request: ImportRequest,
    known: Set<Long>,
): Change = untilCurrent { changeOnCopy { it.applyUnlessMore(request, known) } }

internal suspend fun untilCurrent(work: suspend () -> Change): Change {
    var change = work()
    var tries = 1
    while (change.report.status == RequestStatus.STALE && tries++ < TRIES) {
        change = work()
    }
    return change
}

private const val TRIES = 3

/** Works out [work] on a copy of the ledger, for what makes its request from what the database holds. */
suspend fun Ledger.changeOnCopy(work: suspend (MoneyManagerDatabase) -> ImportPreview): Change {
    // The copy has no lock, so it is asked here.
    writeLock?.let {
        val refused = ImportPreview.refused(LedgerLockedException(it)).report
        return Change(refused) { refused }
    }
    return onCopy { copy ->
        val recorded = copy.recording(work)
        val report = recorded.result.report

        suspend fun save(): ImportReport = if (write(recorded.writes)) report.copy(status = RequestStatus.SAVED) else staleReport()
        when (report.status) {
            RequestStatus.READY -> {
                Change(report) { save() }
            }

            // Saved in the copy, so the ledger is still to be written.
            RequestStatus.SAVED -> {
                val saved = save()
                Change(saved) { saved }
            }

            else -> {
                Change(report) { report }
            }
        }
    }
}
