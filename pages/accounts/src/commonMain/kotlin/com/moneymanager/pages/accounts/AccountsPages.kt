package com.moneymanager.pages.accounts

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.Edit
import com.moneymanager.core.engine.EntityKind
import com.moneymanager.core.engine.ImportPreview
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.Setting
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.applyUnlessMore
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.engine.suggestions
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.AssetEntry
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.CheckQueries
import com.moneymanager.core.queries.DetailQueries
import com.moneymanager.core.queries.OrderQueries
import com.moneymanager.core.queries.PeriodLength
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.Preview
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn

/** One account to choose, as it is named. */
data class Choice(
    val id: Long,
    val name: String,
    /** What tells it from another of the same name. */
    val told: String = "",
    val ours: Boolean = false,
)

/** What a form offers to choose from. */
data class Choices(
    val people: List<Choice>,
    val accounts: List<Choice>,
    val locations: List<Choice>,
    val assets: List<Choice>,
)

/** Two accounts that would become one: the one that stays, the other, and the names it can be shown by. */
data class Merging(
    val survivor: Choice,
    val other: Choice,
)

/** The pages of Accounts. They read through `core/queries`, and hand the engine one request for each action. */
class AccountsPages(
    private val database: MoneyManagerDatabase,
    private val today: () -> LocalDate,
    private val stamp: () -> ChangeStamp,
) {
    private val accounts = AccountQueries(database)
    private val checks = CheckQueries(database)
    private val details = DetailQueries(database)
    private val transactions = TransactionQueries(database)
    private val orderQueries = OrderQueries(database)
    private val setup = SetupQueries(database)

    suspend fun list(people: Set<Long>): AccountList {
        val favourites =
            database.queriesQueries
                .everyPerson()
                .awaitAsList()
                .filter { it.favourite }
                .mapTo(mutableSetOf()) { it.id }
        return accountList(
            accounts.snapshot(),
            checks.statementBalances(),
            people,
            favourites,
            setup.defaults().currency,
            today(),
        )
    }

    /** Null if there is no such account. */
    suspend fun account(id: Long): AccountPage? {
        val entry = accounts.account(id) ?: return null
        val account = (entry.account.key as AccountKey.Linked).id
        val names =
            database.queriesQueries
                .allAccountNames()
                .awaitAsList()
                .associate { it.id to it.name }
        val same =
            database
                .suggestions()
                .accounts
                .filter { it.first == account || it.second == account }
                .mapNotNull { suggestion ->
                    names[if (suggestion.first == account) suggestion.second else suggestion.first]?.let { suggestion to it }
                }
        val setAside =
            database.accountPagesQueries
                .setAsideOfAccount(account)
                .awaitAsList()
                .map { it.record_id }
                .distinct()
                .size
        val read =
            AccountRead(
                entry,
                account,
                checks.statementBalances(account),
                checks.worth(account),
                same,
                if (entry.own) emptyList() else accounts.periods(entry.account.key, PeriodLength.MONTH),
                setAside,
                orderQueries.count(account),
            )
        return accountPage(read, setup.defaults().currency)
    }

    /** The newest [count] payments of an account, or of one that isn't known. */
    suspend fun payments(
        account: Long,
        filter: PaymentFilter,
        count: Int,
    ): Payments =
        payments(
            transactions,
            AccountKey.Linked(account),
            accounts.account(account)?.feeAccount?.key,
            checks.statementBalances(account),
            filter,
            count,
        )

    suspend fun unidentified(
        name: String,
        count: Int,
    ): Payments = payments(transactions, AccountKey.Named(name), null, emptyList(), PaymentFilter(), count)

    /** Null with fewer than two days to draw a line between. */
    suspend fun chart(
        account: Long,
        asset: AssetKey,
    ): BalanceChart? =
        balanceChart(
            accounts.periods(AccountKey.Linked(account), PeriodLength.DAY, asset),
            checks.statementBalances(account),
        )

    suspend fun about(account: Long): About? {
        val entry = accounts.account(account) ?: return null
        val about = details.entity(account) ?: return null
        return aboutPage(about, entry)
    }

    suspend fun orders(
        account: Long,
        choice: OrderChoice,
        count: Int,
    ): List<OrderRow> = orderQueries.orders(account, choice.states, count).map(::orderRow)

    suspend fun order(id: Long): OrderPage? = orderQueries.order(id)?.let(::orderPage)

    suspend fun choices(): Choices {
        val snapshot = accounts.snapshot()
        val calendars =
            database.settingsQueries
                .holidayCalendars()
                .awaitAsList()
        return Choices(
            snapshot.people.map { Choice(it.id, it.name) }.sortedBy { it.name.lowercase() },
            snapshot.accounts.mapNotNull { entry ->
                (entry.account.key as? AccountKey.Linked)?.let { Choice(it.id, entry.account.name, entry.account.told, entry.own) }
            },
            calendars.map { Choice(it.id, it.name) },
            setup.assets().map { entry: AssetEntry -> Choice(entry.id, entry.symbol) },
        )
    }

    /** The accounts that [account] can be merged with, ours first. */
    suspend fun others(account: Long): List<Choice> =
        choices().accounts.filter { it.id != account }.sortedWith(compareBy({ !it.ours }, { it.name.lowercase() }))

    /** Which of two stays: the one that is ours, else the one with more payments. */
    suspend fun merging(
        account: Long,
        with: Long,
    ): Merging? {
        val first = accounts.account(account) ?: return null
        val second = accounts.account(with) ?: return null
        val firstStays = if (first.own != second.own) first.own else first.payments >= second.payments
        val [survivor, other] = if (firstStays) first to second else second to first
        return Merging(
            Choice((survivor.account.key as AccountKey.Linked).id, survivor.account.name, survivor.account.told, survivor.own),
            Choice((other.account.key as AccountKey.Linked).id, other.account.name, other.account.told, other.own),
        )
    }

    /** Adds an account of ours, owned by [owner] or by somebody new. */
    suspend fun add(
        name: String,
        owner: Long?,
        newOwner: String,
    ): Outcome {
        val facts =
            listOfNotNull(
                owner?.let(TypedFact::Owner),
                newOwner.trim().takeIf { it.isNotEmpty() }?.let(TypedFact::NewOwner),
            )
        return save(Edit.Create(EntityKind.ACCOUNT, name.trim(), facts))
    }

    /** The account that has [name], to open what was just added. */
    suspend fun named(name: String): Long? =
        database.queriesQueries
            .allAccountNames()
            .awaitAsList()
            .lastOrNull { it.name == name.trim() }
            ?.id

    suspend fun rename(
        account: Long,
        name: String,
    ): Outcome {
        // A new name only changes how payments are written, so there is nothing to agree to.
        val report =
            withContext(ioDispatcher) {
                database.applyRequest(ImportRequest(time = stamp(), edits = listOf(Edit.Rename(account, name.trim()))))
            }
        return if (report.status == RequestStatus.SAVED) Outcome.Saved else Outcome.Refused(refusal(report))
    }

    suspend fun addFact(
        account: Long,
        fact: TypedFact,
    ): Outcome = save(Edit.AddFacts(account, listOf(fact)))

    suspend fun addPattern(
        account: Long,
        pattern: String,
    ): Outcome = save(Edit.Pattern(account, pattern.trim()))

    suspend fun addInstitutionName(
        account: Long,
        institution: String,
        name: String,
    ): Outcome = save(Edit.InstitutionName(account, institution.trim(), name.trim()))

    suspend fun set(
        account: Long,
        setting: Setting,
    ): Outcome = save(Edit.Set(account, setting))

    suspend fun remove(
        account: Long,
        removal: Removal,
    ): Outcome =
        when (removal) {
            is Removal.Fact -> save(Edit.RemoveFact(account, removal.fact))
            is Removal.Cleared -> save(Edit.Set(account, removal.setting))
            is Removal.Decision -> save(request(RequestDecision.Withdraw(removal.decision)))
            is Removal.Merged -> preview("Undo the merge", request(RequestDecision.Withdraw(removal.decision)))
        }

    /** Says what an account of ours is worth, such as a house. */
    suspend fun typeWorth(
        account: Long,
        asset: Long,
        amount: BigDecimal,
        on: LocalDate,
    ): Outcome = save(request(RequestDecision.TypeWorth(account, asset, amount, on.atStartOfDayIn(TimeZone.UTC))))

    suspend fun notSame(
        first: Long,
        second: Long,
    ): Outcome = save(Edit.NotSame(first, second))

    suspend fun delete(ids: List<Long>): Outcome =
        preview(
            if (ids.size == 1) "Delete it" else "Delete them",
            ImportRequest(time = stamp(), edits = ids.map { Edit.Delete(it) }),
            "Nothing refers to what is deleted. It can't be brought back.",
        )

    /** Merges [other] into [survivor], which is shown as [name] from then on. */
    suspend fun merge(
        survivor: Choice,
        other: Choice,
        name: String,
    ): Outcome {
        val edits =
            listOfNotNull(
                Edit.Merge(other.id, survivor.id),
                Edit.Rename(survivor.id, name).takeIf { name != survivor.name },
            )
        return preview("Merge", ImportRequest(time = stamp(), edits = edits), "This can be undone in About.")
    }

    private fun request(decision: RequestDecision) = ImportRequest(time = stamp(), decisions = listOf(decision))

    private suspend fun save(edit: Edit): Outcome = save(ImportRequest(time = stamp(), edits = listOf(edit)))

    /** Saves at once what changes no payment, and otherwise shows what it would do. */
    private suspend fun save(request: ImportRequest): Outcome =
        work {
            database.applyUnlessMore(request, emptySet())
        }

    private suspend fun preview(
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

    private fun refusal(report: ImportReport): String =
        when {
            report.metIn.isNotEmpty() -> {
                "They paid each other in ${counted(report.metIn.size.toLong(), "payment")}, so they can't be one."
            }

            report.problems.isNotEmpty() -> {
                report.problems.first()
            }

            else -> {
                "Something was saved meanwhile. Try again."
            }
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
