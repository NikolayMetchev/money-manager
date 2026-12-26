package com.moneymanager.pages.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.ImportPreview
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.applyUnlessMore
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.Preview
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import kotlinx.coroutines.withContext

/**
 * Hands the engine a request that changes accounts, people, assets or places, and says in words what it would do. A change
 * that alters no payment is saved at once, and any other says what it would do first.
 */
class Saving(
    private val database: MoneyManagerDatabase,
    private val metWords: (Int) -> String = { "They paid each other in ${counted(it.toLong(), "payment")}, so they can't be one." },
) {
    private val setup = SetupQueries(database)

    /** Saves at once what changes no payment, and otherwise shows what it would do. */
    suspend fun save(request: ImportRequest): Outcome =
        work {
            database.applyUnlessMore(request, emptySet())
        }

    /** Shows what [request] would do, and saves it after a yes. [note] is said under what changes. */
    suspend fun preview(
        title: String,
        request: ImportRequest,
        note: String = "",
    ): Outcome =
        work(title, note) {
            database.previewRequest(request)
        }

    // Working out what changes can take seconds, so it is never done on the thread that draws.
    private suspend fun work(
        title: String = "Save",
        note: String = "",
        run: suspend () -> ImportPreview,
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
        val assets = setup.assets().associateBy { it.id }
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
