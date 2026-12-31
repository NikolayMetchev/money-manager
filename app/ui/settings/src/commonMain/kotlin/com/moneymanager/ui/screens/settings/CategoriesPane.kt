package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.CategoryLine
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.presenter.setup.CategoryTree
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.components.forType
import com.moneymanager.ui.components.offered
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

private val INDENT = 22.dp

/** Room below the tree, where a category is dropped to become a top-level one. */
private val BELOW = 72.dp

/** What is being dragged, where the pointer is, and where each row is. */
private class Drag {
    var category by mutableStateOf<Long?>(null)
    var at by mutableStateOf(Offset.Zero)
    val rows = mutableStateMapOf<Long, Rect>()
    var below by mutableStateOf(Rect.Zero)

    /** The row under the pointer. */
    fun over(): Long? = rows.entries.firstOrNull { it.value.contains(at) }?.key

    fun drop(
        tree: CategoryTree,
        move: (Long, Long?) -> Unit,
    ) {
        val moved = category ?: return
        category = null
        val onto = over()
        if (onto != null) {
            if (tree.canMove(moved, onto)) move(moved, onto)
        } else if (below.contains(at) && tree.canMove(moved, null)) {
            move(moved, null)
        }
    }
}

@Composable
internal fun PaneScope.CategoriesPane(pages: SetupPages) {
    val result by readCached("settings.categories.tree", pages) { pages.categories.tree() }
    var adding by remember { mutableStateOf(false) }
    var closed by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    val asking = rememberAsking("categories")
    val drag = remember { Drag() }
    ReadContent(result) { tree ->
        PageColumn {
            PageHeading("Categories", actions = listOf(PageAction("Add a category", writes = true) { adding = true }), back = back)
            if (asking.busy) WorkingOut()
            if (tree.lines.isEmpty()) Empty("There are no categories yet")
            tree.shown(closed.toSet()).forEach { line ->
                CategoryRow(this@CategoriesPane, tree, line, line.id !in closed, drag, asking, pages) {
                    closed = if (line.id in closed) closed - line.id else closed + line.id
                }
            }
            drag.category?.let { moved ->
                Remark("Moving ${tree.line(moved)?.name.orEmpty()}: drop it on another, or below to make it top-level")
            }
            Box(Modifier.fillMaxWidth().height(BELOW).onGloballyPositioned { drag.below = it.boundsInRoot() })
        }
        if (adding) AddCategoryDialog(pages, tree, null, asking) { adding = false }
    }
}

@Composable
private fun CategoryRow(
    scope: PaneScope,
    tree: CategoryTree,
    line: CategoryLine,
    open: Boolean,
    drag: Drag,
    asking: Asking,
    pages: SetupPages,
    onToggle: () -> Unit,
) {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val movable = offered(writes = true)
    val target = drag.category?.let { moved -> drag.over() == line.id && tree.canMove(moved, line.id) } == true
    Row(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                coordinates = it
                drag.rows[line.id] = it.boundsInRoot()
            }.pointerInput(line.id, tree, movable) {
                if (!movable) return@pointerInput
                detectDragGestures(
                    onDragStart = { start ->
                        drag.category = line.id
                        drag.at = coordinates?.localToRoot(start) ?: Offset.Zero
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        // Where the pointer is, as the start of a drag is told only after it has moved.
                        drag.at = coordinates?.localToRoot(change.position) ?: drag.at
                    },
                    onDragEnd = {
                        drag.drop(tree) { moved, to ->
                            asking.ask { pages.categories.change(moved, tree.line(moved)?.name.orEmpty(), to) }
                        }
                    },
                    onDragCancel = { drag.category = null },
                )
            }.padding(start = INDENT * line.depth),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (line.holds) {
            val says = if (open) "Fold ${line.name}" else "Unfold ${line.name}"
            TextAction(
                PageAction(if (open) "▾" else "▸", run = onToggle),
                Modifier.width(INDENT.forType()).semantics { contentDescription = says },
            )
        } else {
            Box(Modifier.width(INDENT.forType()))
        }
        ListRow(
            line.name,
            Modifier.weight(1f),
            note = if (line.payments == 1) "1 payment" else "${line.payments} payments",
            chosen = target || scope.chosen == CategoryRef(line.id),
            onClick = { scope.open(CategoryRef(line.id)) },
        )
    }
}

@Composable
internal fun AddCategoryDialog(
    pages: SetupPages,
    tree: CategoryTree,
    parent: Long?,
    asking: Asking,
    onClose: () -> Unit,
) {
    TextDialog(
        if (parent == null) "Add a category" else "Add one inside ${tree.line(parent)?.name.orEmpty()}",
        "Name",
        "Add",
        onClose,
        taken = { name -> "There is one of this name already".takeIf { tree.taken(name, parent) } },
    ) { name -> asking.ask { pages.categories.add(name, parent) } }
}
