package com.moneymanager.screens.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.core.queries.CategoryFilter
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.pages.setup.CategoryLine
import com.moneymanager.pages.setup.CategoryRef
import com.moneymanager.pages.setup.CategoryTree
import com.moneymanager.pages.setup.Option
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.pages.spending.SpendingCategoryRef
import com.moneymanager.pages.transactions.TransactionListRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.Asking
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.WorkingOut
import com.moneymanager.screens.parts.rememberAsking

private enum class CategoryDialog { RENAME, MOVE, ADD, REMOVE }

@Composable
internal fun PaneScope.CategoryPane(
    pages: SetupPages,
    ref: CategoryRef,
) {
    val result by read(pages, ref) { pages.categories.tree() }
    val asking = rememberAsking(ref)
    var dialog by remember(ref) { mutableStateOf<CategoryDialog?>(null) }
    ReadContent(result) { tree ->
        val line = tree.line(ref.category)
        if (line == null) {
            Empty("There is no such category any more")
            return@ReadContent
        }
        PageColumn {
            PageHeading(line.name, back = back)
            if (asking.busy) WorkingOut()
            line.parent?.let { parent -> LinkRow("In ${tree.path(parent)}", onClick = { open(CategoryRef(parent)) }) }
            LinkRow(
                if (line.payments == 1) "1 payment" else "${line.payments} payments",
                onClick = { open(TransactionListRef(TransactionFilter(category = CategoryFilter.Of(line.id)))) },
            )
            LinkRow("What was spent", onClick = { open(SpendingCategoryRef(line.id)) })
            LinkRow("Rename", onClick = { dialog = CategoryDialog.RENAME }, writes = true)
            LinkRow("Move to…", onClick = { dialog = CategoryDialog.MOVE }, writes = true)
            LinkRow("Add one inside", onClick = { dialog = CategoryDialog.ADD }, writes = true)
            LinkRow("Remove", onClick = { dialog = CategoryDialog.REMOVE }, writes = true)
        }
        dialog?.let { CategoryDialogs(pages, tree, line, it, asking) { dialog = null } }
    }
}

@Composable
private fun PaneScope.CategoryDialogs(
    pages: SetupPages,
    tree: CategoryTree,
    line: CategoryLine,
    dialog: CategoryDialog,
    asking: Asking,
    onClose: () -> Unit,
) {
    when (dialog) {
        CategoryDialog.RENAME -> {
            TextDialog(
                "Rename",
                "Name",
                "Rename",
                onClose,
                line.name,
                taken = { name -> "There is one of this name already".takeIf { tree.taken(name, line.parent, line.id) } },
            ) { name -> asking.ask { pages.categories.change(line.id, name, line.parent) } }
        }

        CategoryDialog.MOVE -> {
            val places =
                tree
                    .places(line.id)
                    .filter { tree.canMove(line.id, it.id) }
                    .map { Option(it.id, tree.path(it.id)) }
            ChooseDialog(
                "Move ${line.name}",
                "Into",
                "Move",
                places,
                onClose,
                none = "The top level".takeIf { tree.canMove(line.id, null) },
            ) { place -> asking.ask { pages.categories.change(line.id, line.name, place?.id) } }
        }

        CategoryDialog.ADD -> {
            AddCategoryDialog(pages, tree, line.id, asking, onClose)
        }

        CategoryDialog.REMOVE -> {
            val others = tree.lines.filter { it.id != line.id }.map { Option(it.id, tree.path(it.id)) }
            ChooseDialog("Remove ${line.name}", "Its payments become", "Remove", others, onClose, none = "No category") { other ->
                asking.ask(onSaved = ::close) { pages.categories.remove(line.id, other?.id) }
            }
        }
    }
}
