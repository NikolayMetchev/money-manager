package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.frame.ChangeRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.sources.FolderRef
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.terminal.fit
import kotlinx.coroutines.flow.MutableStateFlow

private val GLOBAL_KEYS =
    listOf(
        KeyBinding("Tab  →  ←", "Next / previous place"),
        KeyBinding("1 … ${PLACES.size}", "Go to a place"),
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
                if (!picker.handle(event, multiSelectRows(bodyHeight))) controller.database?.session?.picker = null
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
        val tab = event.key.toIntOrNull()
        val at = PLACES.indexOf(current.place)
        when {
            event.key == "?" -> help = true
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
                if (database != null) Body(database, prompter, width, bodyHeight)
            }
            Footer(database, prompter, width)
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
) {
    val session = database.session
    val ledger by database.opened.databases.current
        .collectAsState()
    val open = ledger ?: return
    val coroutines = rememberCoroutineScope()
    val scope = PlaceScope(session, session.pages(open), prompter, width, height, coroutines)
    when (val shown = session.navigation.current) {
        is Shown.AtPlace -> {
            when (shown.place) {
                Place.ACCOUNTS -> AccountsPlace(scope)
                Place.TRANSACTIONS -> TransactionsPlace(scope)
                Place.SOURCES -> SourcesPlace(scope)
                Place.HISTORY -> HistoryPlace(scope)
                Place.SET_UP -> SetUpPlace(scope)
                else -> Unit
            }
        }

        is Shown.AtPage -> {
            when (val ref = shown.ref) {
                is AccountRef -> AccountPlace(scope, ref)
                is TransactionRef -> TransactionPlace(scope, ref.transaction, ref.change)
                is SourceRef -> SourcePlace(scope, ref.source)
                is ChangeRef -> ChangePlace(scope, ref.change)
                is FolderRef -> FolderPlacePage(scope, ref.folder)
                else -> Unit
            }
        }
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
    val labels =
        listOf(" Money Manager " to TextStyle.Bold) +
            PLACES.mapIndexed { index, place ->
                " ${index + 1} ${place.title} " to if (place == selected) TextStyle.Invert else TextStyle.Unspecified
            }
    // Cut where the terminal ends rather than wrapping or running off it.
    Row {
        var remaining = width
        for ([label, style] in labels) {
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
            listOfNotNull(ledger?.location, "editing locked".takeIf { locked != null }, vault).joinToString(" · ")
        }
    // The keys stay visible however long the path: it's the path that gets cut.
    val keys = " · ? help · q quit"
    val line = if (width > keys.length * 2) fit(status, width - keys.length) + keys else fit(status + keys, width)
    Text(line, textStyle = TextStyle.Dim)
}

private val NEVER_LOCKED = MutableStateFlow<String?>(null)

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
                    else -> SET_UP_KEYS
                }
            }

            is Shown.AtPage -> {
                when (shown.ref) {
                    is AccountRef -> ACCOUNT_KEYS
                    is TransactionRef -> TRANSACTION_KEYS
                    is ChangeRef -> CHANGE_KEYS
                    is FolderRef -> FOLDER_KEYS
                    else -> SOURCE_KEYS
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
