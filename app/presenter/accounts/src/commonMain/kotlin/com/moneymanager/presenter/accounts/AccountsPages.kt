package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.PeriodLength
import com.moneymanager.domain.model.setup.AssetEntry
import com.moneymanager.importdirectory.Change
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.suggestions
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.presenter.transactions.newPayment
import com.moneymanager.query.AccountsQueries
import com.moneymanager.query.CheckQueries
import com.moneymanager.query.DetailQueries
import com.moneymanager.query.OrderQueries
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.TransactionQueries
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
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

/** The pages of Accounts. They read through `app/query`, and hand the engine one request for each action. */
class AccountsPages(
    ledger: Ledger,
    internal val today: () -> LocalDate,
    internal val stamp: () -> ChangeStamp,
    internal val zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
) {
    val database = ledger.database
    internal val accounts = database.repositories.accounts
    internal val accountReads = AccountsQueries(database)
    private val checks = CheckQueries(database)
    internal val details = DetailQueries(database)
    internal val transactions = TransactionQueries(database)
    private val orderQueries = OrderQueries(database)
    internal val setup = SetupQueries(database)
    internal val saving = Saving(ledger)
    internal val toDo = ToDoPages(ledger, today, stamp)

    suspend fun list(people: Set<Long>): AccountList {
        val favourites =
            setup.favouritePeople()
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
            accountReads
                .accountNames()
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
            accountReads.setAsideCount(account)
        val before = named(BEFORE_FIRST_FILE)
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
                before,
                if (before == null || before == account) emptyList() else typedOpenings(account, before),
            )
        return accountPage(read, setup.defaults().currency)
    }

    /** The payments of an account in [window]. */
    suspend fun payments(
        account: Long,
        filter: PaymentFilter,
        window: PaymentWindow = PaymentWindow(),
    ): Payments =
        payments(
            transactions,
            AccountKey.Linked(account),
            accounts.account(account)?.feeAccount?.key,
            checks.statementBalances(account),
            filter,
            window,
        )

    /** The payments to or from one that isn't known. */
    suspend fun unidentified(
        name: String,
        window: PaymentWindow = PaymentWindow(),
    ): Payments = payments(transactions, AccountKey.Named(name), null, emptyList(), PaymentFilter(), window)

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
        return aboutPage(about, entry, throughCount(about.id))
    }

    suspend fun orders(
        account: Long,
        choice: OrderChoice,
        count: Int,
    ): List<OrderRow> = orderQueries.orders(account, choice.states, count).map(::orderRow)

    suspend fun order(id: Long): OrderPage? {
        val detail = orderQueries.order(id) ?: return null
        return orderPage(
            detail,
            database.repositories.assets
                .assets()
                .associate { it.symbol to (it.decimals?.toInt() ?: 0) },
        )
    }

    suspend fun choices(): Choices {
        val snapshot = accounts.snapshot()
        val calendars =
            setup.holidayCalendars()
        return Choices(
            snapshot.people.map { Choice(it.id, it.name) }.sortedBy { it.name.lowercase() },
            snapshot.accounts.mapNotNull { entry ->
                (entry.account.key as? AccountKey.Linked)?.let { Choice(it.id, entry.account.name, entry.account.told, entry.own) }
            },
            calendars.map { Choice(it.id, it.name) },
            database.repositories.assets
                .assets()
                .map { entry: AssetEntry -> Choice(entry.id, entry.symbol) },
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
        // Once merged, both lead to the one that stayed.
        if (first.account.key == second.account.key) return null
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
    ): SaveOutcome<Preview> {
        val facts =
            listOfNotNull(
                owner?.let(TypedFact::Owner),
                newOwner.trim().takeIf { it.isNotEmpty() }?.let(TypedFact::NewOwner),
            )
        return save(Edit.Create(EntityKind.ACCOUNT, name.trim(), facts))
    }

    /** The account that has [name], to open what was just added. */
    suspend fun named(name: String): Long? =
        accountReads
            .accountNames()
            .lastOrNull { it.name == name.trim() }
            ?.id

    suspend fun rename(
        account: Long,
        name: String,
    ): SaveOutcome<Preview> {
        // A new name only changes how payments are written, so there is nothing to agree to.
        val report =
            withContext(ioDispatcher) {
                database.applyRequest(ImportRequest(time = stamp(), edits = listOf(Edit.Rename(account, name.trim()))))
            }
        return if (report.status == RequestStatus.SAVED) SaveOutcome.Saved() else SaveOutcome.Refused(saving.refusal(report))
    }

    suspend fun addFact(
        account: Long,
        fact: TypedFact,
    ): SaveOutcome<Preview> = save(Edit.AddFacts(account, listOf(fact)))

    suspend fun addPattern(
        account: Long,
        pattern: String,
    ): SaveOutcome<Preview> = save(Edit.Pattern(account, pattern.trim()))

    suspend fun addInstitutionName(
        account: Long,
        institution: String,
        name: String,
    ): SaveOutcome<Preview> = save(Edit.InstitutionName(account, institution.trim(), name.trim()))

    suspend fun set(
        account: Long,
        setting: Setting,
    ): SaveOutcome<Preview> = save(Edit.Set(account, setting))

    suspend fun remove(
        account: Long,
        removal: Removal,
    ): SaveOutcome<Preview> =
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
    ): SaveOutcome<Preview> = save(request(RequestDecision.TypeWorth(account, asset, amount, on.atStartOfDayIn(TimeZone.UTC))))

    suspend fun notSame(
        first: Long,
        second: Long,
    ): SaveOutcome<Preview> = save(Edit.NotSame(first, second))

    suspend fun delete(ids: List<Long>): SaveOutcome<Preview> =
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
    ): SaveOutcome<Preview> {
        val edits =
            listOfNotNull(
                Edit.Merge(other.id, survivor.id),
                Edit.Rename(survivor.id, name).takeIf { name != survivor.name },
            )
        return preview("Merge", ImportRequest(time = stamp(), edits = edits), "This can be undone in About.")
    }

    private fun request(decision: RequestDecision) = ImportRequest(time = stamp(), decisions = listOf(decision))

    private suspend fun save(edit: Edit): SaveOutcome<Preview> = save(ImportRequest(time = stamp(), edits = listOf(edit)))

    private suspend fun save(request: ImportRequest): SaveOutcome<Preview> = saving.save(request)

    internal suspend fun preview(
        title: String,
        request: ImportRequest,
        note: String = "",
    ): SaveOutcome<Preview> = saving.preview(title, request, note)
}

/** Prepares an ownership change for the report without saving it. */
suspend fun AccountsPages.reviewOwner(
    account: Long,
    fact: TypedFact,
): Change = saving.review(ImportRequest(time = stamp(), edits = listOf(Edit.AddFacts(account, listOf(fact)))))

/**
 * Prepares the payment that [account] is offered for what it held of [asset] before its first file, for the report. What
 * is offered is read again each time, so a report that went stale never adds it twice.
 */
suspend fun AccountsPages.reviewOpening(
    account: Long,
    asset: Long?,
): Change {
    val offered =
        account(account)
            ?.verdict
            .orEmpty()
            .flatMap { it.remedies }
            .filterIsInstance<Remedy.AddOpening>()
            .firstOrNull { it.form.asset == asset }
    val request = offered?.let { newPayment(it.form, today(), zone, stamp()) } ?: ImportRequest(time = stamp())
    return saving.review(request)
}
