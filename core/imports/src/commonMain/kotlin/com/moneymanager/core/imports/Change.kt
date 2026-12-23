package com.moneymanager.core.imports

import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.onCopy
import com.moneymanager.core.db.write
import com.moneymanager.core.engine.ImportPreview
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.engine.staleReport
import com.moneymanager.coroutines.runCatchingCancellable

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
    onCopy { copy ->
        val recorded =
            copy.recording { database ->
                runCatchingCancellable { database.previewRequest(request) }.getOrElse {
                    if (it !is IllegalArgumentException) throw it
                    ImportPreview.refused(it)
                }
            }
        val report = recorded.result.report
        Change(report) {
            when {
                report.status != RequestStatus.READY -> report
                write(recorded.writes) -> report.copy(status = RequestStatus.SAVED)
                else -> staleReport()
            }
        }
    }
