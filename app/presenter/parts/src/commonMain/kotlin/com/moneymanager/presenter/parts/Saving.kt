package com.moneymanager.presenter.parts

import com.moneymanager.importdirectory.Change
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.RequestStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

const val SAVE_STALE = "Something was saved meanwhile. Try again"

fun ImportReport.saveRefusal(afterConfirmation: Boolean = false): String =
    problems.joinToString(" ").ifEmpty {
        if (afterConfirmation || status == RequestStatus.STALE) SAVE_STALE else "It could not be done"
    }

fun <P> ImportReport.saveResult(): SaveOutcome<P> =
    if (status == RequestStatus.SAVED) SaveOutcome.Saved() else SaveOutcome.Refused(saveRefusal())

/** Show a preview only when the engine needs agreement. Keep the same change for confirmation. */
suspend fun <P> Change.saveOutcome(
    dispatcher: CoroutineDispatcher,
    preview: suspend (ImportReport) -> P,
    refusal: (ImportReport, Boolean) -> String = ImportReport::saveRefusal,
    saved: suspend (ImportReport) -> SaveOutcome<P> = { SaveOutcome.Saved() },
): SaveOutcome<P> =
    when (report.status) {
        RequestStatus.SAVED -> {
            saved(report)
        }

        RequestStatus.READY -> {
            SaveOutcome.Asks(preview(report)) {
                withContext(dispatcher) {
                    val confirmed = confirm()
                    if (confirmed.status == RequestStatus.SAVED) saved(confirmed) else SaveOutcome.Refused(refusal(confirmed, true))
                }
            }
        }

        else -> {
            SaveOutcome.Refused(refusal(report, false))
        }
    }
