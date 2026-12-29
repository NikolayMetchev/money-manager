package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.LocalTerminalState
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.layout.onKeyEvent
import com.jakewharton.mosaic.layout.onPreviewKeyEvent
import com.jakewharton.mosaic.layout.size
import com.jakewharton.mosaic.modifier.Modifier
import com.jakewharton.mosaic.ui.Box
import com.jakewharton.mosaic.ui.Color
import com.jakewharton.mosaic.ui.Column
import com.jakewharton.mosaic.ui.Row
import com.jakewharton.mosaic.ui.Text
import com.jakewharton.mosaic.ui.TextStyle
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.files.expandTilde
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.accounts.OrderRef
import com.moneymanager.presenter.accounts.ThroughRef
import com.moneymanager.presenter.accounts.UnidentifiedRef
import com.moneymanager.presenter.checks.OwnCheckRef
import com.moneymanager.presenter.checks.UncheckedRef
import com.moneymanager.presenter.core.AccountQuestionsRef
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.core.ComparisonRef
import com.moneymanager.presenter.core.NotCountedRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.core.TypePayRef
import com.moneymanager.presenter.imports.FolderRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.rulesReport
import com.moneymanager.presenter.pay.CorrectPayslipRef
import com.moneymanager.presenter.pay.CorrectYearRef
import com.moneymanager.presenter.pay.FillPayslipRef
import com.moneymanager.presenter.pay.FillYearRef
import com.moneymanager.presenter.pay.MissingPayRef
import com.moneymanager.presenter.pay.NewPayslipRef
import com.moneymanager.presenter.pay.PaidWithoutRef
import com.moneymanager.presenter.pay.PayYearRef
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.pay.PensionRef
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.presenter.setup.ConnectionRef
import com.moneymanager.presenter.setup.LocationRef
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.setup.StrategyPageRef
import com.moneymanager.presenter.spending.SpendingCategoryRef
import com.moneymanager.presenter.spending.UncategorisedRef
import com.moneymanager.presenter.todo.QuestionPageRef
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.presenter.transactions.ListWindow
import com.moneymanager.presenter.transactions.TransactionListRef
import com.moneymanager.session.RulesReview
import com.moneymanager.terminal.fit
import kotlinx.coroutines.flow.MutableStateFlow

private val GLOBAL_KEYS =
    listOf(
        KeyBinding("Tab  →  ←", "Next / previous place"),
        KeyBinding("1 … 9  0", "Go to a place"),
        KeyBinding("↑  ↓  PgUp  PgDn", "Move through a list"),
        KeyBinding("Esc", "Back, or dismiss the message"),
        KeyBinding("o", "Open or create another database"),
        KeyBinding("?", "Show or hide this help"),
        KeyBinding("q  Ctrl-C", "Quit (Ctrl-C twice: quit at once)"),
    )

/** Runs the terminal full screen until the person quits. Throws [NotATerminalException] without a terminal. */
suspend fun runTerminal(controller: TerminalController): String? {
    var problem: String? = null
    runFullScreen(content = { TerminalApp(controller) }) { problem = controller.run() }
    return problem
}

/**
 * The frame of the terminal: a tab for each place, the page over it, a footer with the open database, and the overlays
 * that take every key while they are open (questions, the database chooser, a picker, help).
 */
@Composable
fun TerminalApp(controller: TerminalController) {
    val size = LocalTerminalState.current.size
    var help by remember { mutableStateOf(false) }
    val database = controller.database
    val session = database?.session
    val prompter = controller.prompter
    val choice = controller.choice
    val busy = controller.busy
    val width = size.columns
    val bodyHeight = (size.rows - 2).coerceAtLeast(0)
    var dismissedRules by remember(database) { mutableStateOf<RulesReview?>(null) }
    val pendingRules by (database?.opened?.databases?.rulesReview ?: NO_RULES_REVIEW).collectAsState()
    val rulesDismissed = dismissedRules != null && dismissedRules === pendingRules

    // Reads the state when the key arrives, not as the last composition saw it: keys that arrive together (fast typing,
    // a paste) are handled before the screen is drawn again.
    fun preview(event: KeyEvent): Boolean {
        val pending = controller.choice
        val picker = controller.database?.session?.picker
        return when {
            event.ctrl && event.key == "c" -> {
                controller.interrupt()
                true
            }

            prompter.handleKey(event) -> {
                true
            }

            help -> {
                if (event.key == "?" || event.key == "Escape" || event.key == "q") help = false
                true
            }

            pending != null -> {
                handleChoiceKey(controller, pending, event)
                true
            }

            picker != null -> {
                val done = !picker.handle(event, multiSelectRows(bodyHeight))
                // What was chosen may have opened the next list, which stays.
                val session = controller.database?.session
                if (done && session?.picker === picker) session.picker = null
                true
            }

            // Nothing to act on while a database opens or closes.
            controller.busy != null || controller.database == null -> {
                true
            }

            else -> {
                false
            }
        }
    }

    fun global(event: KeyEvent): Boolean {
        val current = controller.database?.session ?: return false
        val tab = event.key.toIntOrNull()?.let { if (it == 0) 10 else it }
        val at = PLACES.indexOf(current.place)
        when {
            event.key == "?" -> help = true

            // What waits to be agreed to is answered first.
            current.proposal != null -> return false

            event.key == "R" && rulesDismissed -> dismissedRules = null

            event.key == "q" -> controller.quit()

            event.key == "o" -> controller.chooseDatabase()

            event.key == "Escape" -> if (prompter.notice != null) prompter.notice = null else current.back()

            event.key == "Tab" || event.key == "ArrowRight" -> current.goTo(PLACES[(at + 1) % PLACES.size])

            event.key == "ArrowLeft" -> current.goTo(PLACES[(at - 1 + PLACES.size) % PLACES.size])

            tab != null && tab in 1..PLACES.size -> current.goTo(PLACES[tab - 1])

            else -> return false
        }
        return true
    }

    Box(
        modifier =
            Modifier
                .size(width, size.rows)
                .onPreviewKeyEvent(::preview)
                .onKeyEvent(::global),
    ) {
        Column {
            TabBar(session?.place, width)
            Box(modifier = Modifier.size(width, bodyHeight)) {
                if (database != null) {
                    Body(database, prompter, width, bodyHeight, pendingRules.takeUnless { rulesDismissed }) { dismissedRules = it }
                }
            }
            Footer(database, prompter, width, rulesDismissed)
        }
        val dialogWidth = (width - 4).coerceIn(1, MAX_DIALOG_WIDTH)
        val request = prompter.request
        val info = prompter.info
        val picker = session?.picker
        when {
            request != null -> PromptDialog(request, prompter.notice, dialogWidth)
            info != null -> InfoDialog(info, dialogWidth)
            help -> HelpOverlay(session, dialogWidth)
            busy != null -> Panel(dialogWidth) { Text(fit("$busy…", dialogWidth - PANEL_INSET)) }
            choice != null -> ChoiceDialog(choice, prompter.notice, dialogWidth)
            picker != null -> MultiSelectDialog(picker.select, width, size.rows)
        }
    }
}

@Composable
private fun Body(
    database: TerminalDatabase,
    prompter: DialogPrompter,
    width: Int,
    height: Int,
    pendingRules: RulesReview?,
    dismissRules: (RulesReview) -> Unit,
) {
    val session = database.session
    val ledger by database.opened.databases.current
        .collectAsState()
    val open = ledger ?: return
    val frames = rememberCoroutineScope()
    val locked by open.writeLocks.collectAsState()
    val pages = session.pages(open)
    // What a key starts runs where the frames do, and as work of the database, which closing waits for.
    val coroutines = remember(session) { session.work(frames.coroutineContext) }
    val scope = PlaceScope(session, pages, prompter, width, height, coroutines, locked != null)
    val review = pendingRules?.takeIf { it.ledger === open }
    CompositionLocalProvider(LocalDatabaseWork provides coroutines) {
        if (review == null) {
            Pages(scope)
        } else {
            key(review, open.externalWriteLock) {
                val blocked = open.externalWriteLock
                val report =
                    read(open, review, blocked) {
                        review.rulesReport(
                            blocked,
                            accept = { scope.act { database.opened.databases.acceptRules(review) } },
                            dismiss = { dismissRules(review) },
                        )
                    }
                val cursor = remember(review) { Cursor() }
                val view = report.value
                if (view == null) {
                    Page(
                        listOf(heading("Money Manager has improved"), note("Esc Not now")),
                        waitingLines(report),
                        cursor,
                        width,
                        height,
                    ) { event ->
                        if (event.key != "Escape") return@Page false
                        dismissRules(review)
                        true
                    }
                } else {
                    ReportPage(scope, view, cursor)
                }
            }
        }
    }
}

/** The page that is shown, with what waits to be agreed to over it. */
@Composable
private fun Pages(scope: PlaceScope) {
    val session = scope.session
    val pages = scope.pages
    SaveWatch(scope, pages.payments.saves, "This changes more than this payment") { it }
    SaveWatch(scope, pages.spending.saves, "This changes more than these payments") { emptyList() }
    val proposal = session.proposal
    if (proposal != null) {
        ProposalPage(scope, proposal)
        return
    }
    when (val shown = session.navigation.current) {
        is Shown.AtPlace -> PlaceBody(scope, shown.place)
        is Shown.AtPage -> PageBody(scope, shown.ref)
    }
}

@Composable
private fun PlaceBody(
    scope: PlaceScope,
    place: Place,
) {
    when (place) {
        Place.OVERVIEW -> OverviewPlace(scope)
        Place.ACCOUNTS -> AccountsPlace(scope)
        Place.TRANSACTIONS -> TransactionsPlace(scope)
        Place.PAY -> PayPlace(scope)
        Place.SPENDING -> SpendingPlace(scope)
        Place.TO_DO -> ToDoPlace(scope, account = null)
        Place.SOURCES -> SourcesPlace(scope)
        Place.CHECKS -> ChecksPlace(scope)
        Place.HISTORY -> HistoryPlace(scope)
        Place.SET_UP -> SetUpPlace(scope)
    }
}

@Composable
private fun PageBody(
    scope: PlaceScope,
    ref: PageRef,
) {
    when (ref) {
        is AccountRef -> {
            AccountPlace(scope, ref)
        }

        is TransactionRef -> {
            TransactionPlace(scope, ref.transaction, ref.change)
        }

        is SourceRef -> {
            SourcePlace(scope, ref.source)
        }

        is ChangeRef -> {
            ChangePlace(scope, ref.change)
        }

        is FolderRef -> {
            FolderPlacePage(scope, ref.folder)
        }

        is QuestionPageRef -> {
            QuestionPlace(scope, ref)
        }

        is NotCountedRef -> {
            NotCountedPlace(scope, ref)
        }

        is AccountQuestionsRef -> {
            ToDoPlace(scope, ref.account)
        }

        is AboutRef -> {
            AboutPlace(scope, ref)
        }

        is SetupRef -> {
            SetupPagePlace(scope, ref)
        }

        is PersonRef -> {
            PersonPlace(scope, ref)
        }

        is AssetPageRef -> {
            AssetPlace(scope, ref)
        }

        is CategoryRef -> {
            CategoryPlace(scope, ref)
        }

        is LocationRef -> {
            LocationPlace(scope, ref)
        }

        is StrategyPageRef -> {
            StrategyPlace(scope, ref)
        }

        is ConnectionRef -> {
            ConnectionPlace(scope, ref)
        }

        WizardRef -> {
            WizardPlace(scope)
        }

        is PayslipRef -> {
            PayslipPlace(scope, ref)
        }

        is PayYearRef -> {
            PayYearPlace(scope, ref)
        }

        is PensionRef -> {
            PensionPlace(scope, ref)
        }

        is MissingPayRef, is PaidWithoutRef -> {
            MissingPayPlace(scope, ref)
        }

        is FillPayslipRef, NewPayslipRef, is FillYearRef, is CorrectPayslipRef, is CorrectYearRef, is TypePayRef -> {
            PayFormPlace(scope, ref)
        }

        is BalanceCheckRef -> {
            BalancePlace(scope, ref)
        }

        is ComparisonRef -> {
            ComparisonPlace(scope, ref)
        }

        is ComparedEventRef -> {
            EventPlace(scope, ref)
        }

        UncheckedRef -> {
            UncheckedPlace(scope)
        }

        OwnCheckRef -> {
            OwnCheckPlace(scope)
        }

        is SpendingCategoryRef -> {
            SpendingCategoryPlace(scope, ref)
        }

        is UncategorisedRef -> {
            UncategorisedPlace(scope, ref)
        }

        is PaymentFormRef -> {
            PaymentFormPlace(scope, ref)
        }

        is AddPaymentRef -> {
            PaymentFormPlace(scope, ref)
        }

        is JoinRef -> {
            JoinPlace(scope, ref)
        }

        is TransactionListRef -> {
            TransactionsPlace(
                scope,
                scope.session.transactionLists.getOrPut(ref) {
                    TransactionsState().apply {
                        narrow(ref.filter)
                        window = ListWindow(at = ref.at)
                    }
                },
            )
        }

        is MergeRef -> {
            MergePlace(scope, ref)
        }

        is OrdersRef -> {
            OrdersPlace(scope, ref)
        }

        is OrderRef -> {
            OrderPlace(scope, ref)
        }

        is ThroughRef -> {
            ThroughPlace(scope, ref)
        }

        is UnidentifiedRef -> {
            UnidentifiedPlace(scope, ref)
        }

        else -> {}
    }
}

private fun handleChoiceKey(
    controller: TerminalController,
    choice: DatabaseChoice,
    event: KeyEvent,
) {
    when (event.key) {
        "Enter" -> {
            choice.editor.text
                .trim()
                .takeIf { it.isNotEmpty() }
                ?.let { controller.open(expandTilde(it)) }
        }

        "Escape" -> {
            if (choice.cancellable) controller.cancelChoice() else controller.prompter.notice = null
        }

        else -> {
            val _ = choice.editor.handle(event)
        }
    }
}

@Composable
private fun TabBar(
    selected: Place?,
    width: Int,
) {
    fun labels(titled: (Place) -> Boolean) =
        PLACES.mapIndexed { index, place ->
            val number = (index + 1) % PLACES.size
            val label = if (titled(place)) " $number ${place.title} " else " $number "
            label to if (place == selected) TextStyle.Invert else TextStyle.Unspecified
        }
    val full = listOf(" Money Manager " to TextStyle.Bold) + labels { true }
    // A narrow terminal names only the place that is open.
    val shownLabels = if (full.sumOf { it.first.length } <= width) full else labels { it == selected }
    // Cut where the terminal ends rather than wrapping or running off it.
    Row {
        var remaining = width
        for ([label, style] in shownLabels) {
            if (remaining <= 0) break
            val shown = fit(label, remaining)
            Text(shown, textStyle = style)
            remaining -= shown.length
        }
    }
}

@Composable
private fun Footer(
    database: TerminalDatabase?,
    prompter: DialogPrompter,
    width: Int,
    rulesDismissed: Boolean,
) {
    val notice = prompter.notice
    if (notice != null) {
        Text(fit(notice.message, width), color = if (notice.error) Color.Red else Color.Yellow)
        return
    }
    val status =
        if (database == null) {
            "No database open"
        } else {
            val ledger by database.opened.databases.current
                .collectAsState()
            val locked by remember(ledger) { ledger?.writeLocks ?: NEVER_LOCKED }.collectAsState()
            val vaultState by database.opened.vault.state
                .collectAsState()
            val vault =
                when (vaultState) {
                    VaultState.Unbound, is VaultState.NoFile -> "no credentials file"
                    is VaultState.Locked -> "credentials locked"
                    is VaultState.Unlocked -> "credentials unlocked"
                }
            val reason = locked?.takeIf { ledger?.externalWriteLock == null }
            if (reason != null) {
                reason
            } else {
                listOfNotNull(ledger?.location, "editing locked".takeIf { locked != null }, vault).joinToString(" · ")
            }
        }
    // The keys stay visible however long the path: it's the path that gets cut.
    val keys = if (rulesDismissed) " · R review rules · q quit" else " · ? help · q quit"
    val line = if (width > keys.length * 2) fit(status, width - keys.length) + keys else fit(status + keys, width)
    Text(line, textStyle = TextStyle.Dim)
}

private val NEVER_LOCKED = MutableStateFlow<String?>(null)
private val NO_RULES_REVIEW = MutableStateFlow<RulesReview?>(null)

@Composable
private fun ChoiceDialog(
    choice: DatabaseChoice,
    notice: Notice?,
    width: Int,
) {
    val inner = width - PANEL_INSET
    Panel(width) {
        NoticeLine(notice, inner)
        Text(fit("Open a database", inner), textStyle = TextStyle.Bold)
        LineField(choice.editor, inner)
        Text(fit("A new database is made when there is no file at this path.", inner), textStyle = TextStyle.Dim)
        // q is a letter of the path here, so only Ctrl-C quits.
        val escape = if (choice.cancellable) "Esc to go back" else "Ctrl-C to quit"
        Text(fit("Enter to open · $escape", inner), textStyle = TextStyle.Dim)
    }
}

@Composable
private fun HelpOverlay(
    session: Session?,
    width: Int,
) {
    val inner = width - PANEL_INSET
    val own =
        when (val shown = session?.navigation?.current) {
            is Shown.AtPlace -> {
                when (shown.place) {
                    Place.ACCOUNTS -> ACCOUNTS_KEYS
                    Place.TRANSACTIONS -> TRANSACTIONS_KEYS
                    Place.SOURCES -> SOURCES_KEYS
                    Place.HISTORY -> HISTORY_KEYS
                    Place.OVERVIEW -> OVERVIEW_KEYS
                    Place.PAY -> PAY_KEYS
                    Place.SPENDING -> SPENDING_KEYS
                    Place.TO_DO -> TODO_KEYS
                    Place.CHECKS -> CHECKS_KEYS
                    Place.SET_UP -> SET_UP_KEYS
                }
            }

            is Shown.AtPage -> {
                when (shown.ref) {
                    is AccountRef -> ACCOUNT_KEYS
                    is TransactionRef -> TRANSACTION_KEYS
                    is ChangeRef -> CHANGE_KEYS
                    is FolderRef -> FOLDER_KEYS
                    is SourceRef -> SOURCE_KEYS
                    is QuestionPageRef -> QUESTION_KEYS
                    is PaymentFormRef, is AddPaymentRef -> PAYMENT_FORM_KEYS
                    else -> emptyList()
                }
            }

            null -> {
                emptyList()
            }
        }
    val keysWidth = (GLOBAL_KEYS + own).maxOf { it.keys.length } + 2

    fun bindings(bindings: List<KeyBinding>) = bindings.map { fit(it.keys.padEnd(keysWidth) + it.description, inner) to false }

    val lines =
        buildList {
            add("Keys" to true)
            addAll(bindings(GLOBAL_KEYS))
            if (own.isNotEmpty()) {
                add("This page" to true)
                addAll(bindings(own))
            }
        }
    // The border takes two rows and the closing hint one; a short terminal cuts the list rather than the panel.
    val rows = (LocalTerminalState.current.size.rows - 3).coerceAtLeast(0)
    Panel(width) {
        val shown = if (lines.size > rows) lines.take((rows - 1).coerceAtLeast(0)) + ("…" to false) else lines
        for ([line, title] in shown.take(rows)) {
            Text(fit(line, inner), textStyle = if (title) TextStyle.Bold else TextStyle.Unspecified)
        }
        Text(fit("? or Esc to close", inner), textStyle = TextStyle.Dim)
    }
}

@Composable
private fun SetupPagePlace(
    scope: PlaceScope,
    ref: SetupRef,
) {
    when (ref.page) {
        SetupPage.PEOPLE -> PeoplePlace(scope, ref)
        SetupPage.ASSETS -> AssetsPlace(scope, ref)
        SetupPage.CATEGORIES -> CategoriesPlace(scope, ref)
        SetupPage.STRATEGIES -> StrategiesPlace(scope, ref)
        SetupPage.CONNECTIONS -> ConnectionsPlace(scope, ref)
        SetupPage.FOLDERS -> FoldersPlace(scope, ref)
        SetupPage.LOCATIONS -> LocationsPlace(scope, ref)
        SetupPage.DEFAULTS -> DefaultsPlace(scope, ref)
        SetupPage.DATABASE -> DatabasePlace(scope, ref)
        SetupPage.DATABASES -> DatabasesPlace(scope, ref)
        SetupPage.CREDENTIALS -> CredentialsPlace(scope, ref)
        SetupPage.APP -> AppPlace(scope, ref)
        SetupPage.CATALOGUE -> CataloguePlace(scope, ref)
    }
}
