package com.moneymanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.namesWith
import com.moneymanager.presenter.parts.newName

private val WIDEST_DIALOG = 480.dp

private val TALLEST_LIST = 240.dp

/**
 * A question over the page: its [title], what it asks about, and [buttons] under it. Escape or a click outside it
 * calls [onDismiss].
 */
@Composable
fun AppDialog(
    title: String,
    onDismiss: () -> Unit,
    buttons: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = dialogProperties) {
        // Clear of the keyboard, so that the buttons stay in sight while something is typed.
        Box(Modifier.safeDrawingPadding()) { DialogSheet(title, buttons, content) }
    }
}

/** The dialog itself, apart from the window it is in. */
@Composable
internal fun DialogSheet(
    title: String,
    buttons: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .widthIn(max = WIDEST_DIALOG)
            .fillMaxWidth()
            .background(Theme.colours.sheet)
            .border(1.dp, Theme.colours.ink)
            .padding(20.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Words(title, Modifier.semantics { heading() }, Theme.type.heading)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp), content = content)
        buttons()
    }
}

/** The two ends of a dialog: what leaves it at the left, what it is for at the right. */
@Composable
internal fun DialogButtons(
    cancel: PageAction,
    confirm: PageAction?,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextAction(cancel)
        Column(Modifier.weight(1f)) {}
        if (confirm != null) PrimaryButton(confirm)
    }
}

/** Says what will happen, each of [lines] in turn, and asks whether it should: "Save" or "Don't save". */
@Composable
fun AskDialog(
    title: String,
    lines: List<String>,
    confirm: PageAction,
    cancel: PageAction,
) {
    AppDialog(title, onDismiss = cancel.run, buttons = { DialogButtons(cancel, confirm) }) {
        lines.forEach { Words(it) }
    }
}

/**
 * Opening one of a set of named things or naming a new one, such as a database where they are names in the app's own
 * folder. [existing] is null where only a new one is asked for; only those that end with [suffix] are offered, and a
 * new name gets it. [create] is null where only one that is there can be opened. [field] and [make] say what the name
 * is for, where it is not for a new one.
 */
@Composable
fun NameDialog(
    title: String,
    suffix: String,
    onResult: (String?) -> Unit,
    existing: List<String>? = null,
    create: String? = null,
    none: String = "None found",
    field: String = "Name of a new one",
    make: String = "Create",
) {
    var typed by remember { mutableStateOf(create.orEmpty()) }
    val named = newName(typed, suffix)
    val submit = { if (named != null) onResult(named) }
    val cancel = PageAction("Cancel") { onResult(null) }
    val confirm = create?.let { PageAction(make, enabled = named != null, run = submit) }
    AppDialog(title, onDismiss = cancel.run, buttons = { DialogButtons(cancel, confirm) }) {
        if (existing != null) {
            val names = namesWith(existing, suffix)
            if (names.isEmpty() && create == null) Words(none)
            Column(Modifier.heightIn(max = TALLEST_LIST).verticalScroll(rememberScrollState())) {
                names.forEach { name -> LinkRow(name, onClick = { onResult(name) }) }
            }
        }
        if (create != null) {
            TextInput(typed, { typed = it }, field, onSubmit = submit)
        }
    }
}
