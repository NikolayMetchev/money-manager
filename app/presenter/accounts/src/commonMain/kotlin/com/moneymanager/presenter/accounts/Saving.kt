package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.importdirectory.Change
import com.moneymanager.importdirectory.applyUnlessMoreOnCopy
import com.moneymanager.importdirectory.previewOnCopy
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.presenter.parts.Outcome
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.figure
import kotlinx.coroutines.withContext

/**
 * Hands the engine a request that changes accounts, people, assets or places, and says in words what it would do. A change
 * that alters no payment is saved at once, and any other says what it would do first.
 */
class Saving(
    private val ledger: Ledger,
    private val metWords: (Int) -> String = { "They paid each other in ${counted(it.toLong(), "payment")}, so they can't be one." },
) {
    /** Saves at once what changes no payment, and otherwise shows what it would do. */
    suspend fun save(request: ImportRequest): Outcome =
        work {
            ledger.applyUnlessMoreOnCopy(request, emptySet())
        }

    /** Shows what [request] would do, and saves it after a yes. [note] is said under what changes. */
    suspend fun preview(
        title: String,
        request: ImportRequest,
        note: String = "",
    ): Outcome =
        work(title, note) {
            ledger.previewOnCopy(request)
        }

    // Working out what changes can take seconds, so it is never done on the thread that draws.
    private suspend fun work(
        title: String = "Save",
        note: String = "",
        run: suspend () -> Change,
    ): Outcome =
        withContext(ioDispatcher) {
            val preview =
                try {
                    run()
                } catch (refused: IllegalArgumentException) {
                    return@withContext Outcome.Refused(refused.message.orEmpty())
                }
            when (preview.report.status) {
                RequestStatus.SAVED -> {
                    Outcome.Saved
                }

                RequestStatus.READY -> {
                    Outcome.Ask(
                        Preview(title, consequences(preview.report) + listOfNotNull(note.ifEmpty { null })) {
                            val report = withContext(ioDispatcher) { preview.confirm() }
                            if (report.status == RequestStatus.SAVED) null else refusal(report)
                        },
                    )
                }

                else -> {
                    Outcome.Refused(refusal(preview.report))
                }
            }
        }

    /** Why a request wasn't saved, in words. */
    fun refusal(report: ImportReport): String =
        when {
            report.metIn.isNotEmpty() -> metWords(report.metIn.size)
            report.problems.isNotEmpty() -> report.problems.first()
            else -> "Something was saved meanwhile. Try again."
        }

    private suspend fun consequences(report: ImportReport): List<String> {
        val assets =
            ledger.database.repositories.assets
                .assets()
                .associateBy { it.id }
        val balances =
            report.balanceChanges.map { change ->
                val known = change.asset?.let(assets::get)

                fun held(value: BigDecimal) = figure(value, known?.symbol ?: change.symbol, known?.decimals?.toInt() ?: 0, Signs.BALANCE)
                "${change.name}: ${held(change.before)} becomes ${held(change.after)}"
            }

        fun payments(
            number: Int,
            what: String,
        ) = if (number == 0) null else "${counted(number.toLong(), "payment")} $what"
        return balances +
            report.accountsGone.map { "${it.name} is no longer listed" } +
            listOfNotNull(
                payments(report.transactionsMade.size, "will be added"),
                payments(report.transactionsChanged.size, "will change"),
                payments(report.transactionsRemoved.size, "will go"),
            )
    }
}
