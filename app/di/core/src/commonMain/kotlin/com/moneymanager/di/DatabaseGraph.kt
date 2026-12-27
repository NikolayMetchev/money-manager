package com.moneymanager.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.database.Ledger
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AssetReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.database.CredentialsPages
import com.moneymanager.presenter.database.DatabasePages
import com.moneymanager.presenter.database.DatabasesPages
import com.moneymanager.presenter.history.ChangePages
import com.moneymanager.presenter.history.HistoryPages
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.ledger.LedgerPages
import com.moneymanager.presenter.overview.OverviewPages
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.search.SearchPages
import com.moneymanager.presenter.setup.CataloguePages
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.setup.SharingPages
import com.moneymanager.presenter.spending.SpendingPages
import com.moneymanager.presenter.strategy.EditorPages
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.presenter.todo.ToDoSaves
import com.moneymanager.presenter.transactions.TransactionList
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.presenter.wizard.WizardPages
import com.moneymanager.query.ChangeQueries
import com.moneymanager.query.CheckQueries
import com.moneymanager.query.DetailQueries
import com.moneymanager.query.HistoryQueries
import com.moneymanager.query.LikelyQueries
import com.moneymanager.query.OrderQueries
import com.moneymanager.query.PayQueries
import com.moneymanager.query.PdfQueries
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.SpendingQueries
import com.moneymanager.query.StatusQueries
import com.moneymanager.query.ToDoQueries
import com.moneymanager.query.TransactionQueries
import com.moneymanager.query.WhyQueries
import dev.zacsweers.metro.GraphExtension
import dev.zacsweers.metro.Provides

/** The pages, reads and services of one open database. */
@GraphExtension(DatabaseScope::class)
interface DatabaseGraph {
    val ledger: Ledger
    val params: DatabaseParams
    val vault: CredentialVault
    val accounts: AccountsPages
    val checks: ChecksPages
    val ownCheck: OwnCheck
    val memory: Memory
    val databasePages: DatabasePages
    val databases: DatabasesPages
    val credentials: CredentialsPages
    val history: HistoryPages
    val changes: ChangePages
    val folders: FolderSources
    val sources: SourcePages
    val runs: Runs
    val people: LedgerPages
    val overview: OverviewPages
    val pay: PayPages
    val search: SearchPages
    val catalogue: CataloguePages
    val sharing: SharingPages
    val setupPages: SetupPages
    val spending: SpendingPages
    val editor: EditorPages
    val toDo: ToDoPages
    val toDoSaves: ToDoSaves
    val payments: TransactionPages
    val transactions: TransactionList
    val why: WhyPages
    val wizard: WizardPages
    val accountRepository: AccountReadRepository
    val assets: AssetReadRepository
    val peopleRepository: PersonReadRepository
    val categories: CategoryReadRepository
    val changeQueries: ChangeQueries
    val checkQueries: CheckQueries
    val detailQueries: DetailQueries
    val historyQueries: HistoryQueries
    val likelyQueries: LikelyQueries
    val orderQueries: OrderQueries
    val payQueries: PayQueries
    val pdfQueries: PdfQueries
    val setupQueries: SetupQueries
    val sourceQueries: SourceQueries
    val spendingQueries: SpendingQueries
    val statusQueries: StatusQueries
    val toDoQueries: ToDoQueries
    val transactionQueries: TransactionQueries
    val whyQueries: WhyQueries

    @GraphExtension.Factory
    interface Factory {
        fun createDatabaseGraph(
            @Provides params: DatabaseParams,
        ): DatabaseGraph
    }
}
