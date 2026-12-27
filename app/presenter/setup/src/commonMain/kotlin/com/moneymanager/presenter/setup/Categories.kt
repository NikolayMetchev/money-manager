package com.moneymanager.presenter.setup

import com.moneymanager.domain.model.setup.CategoryEntry
import com.moneymanager.presenter.parts.matchesQuery

/** A category as a line of the tree. */
data class CategoryLine(
    val id: Long,
    val name: String,
    val parent: Long?,
    val depth: Int,
    val payments: Int,
    val holds: Boolean,
)

data class CategoryTree(
    /** Every category, each followed by those inside it. */
    val lines: List<CategoryLine>,
) {
    /** The lines in sight when those [closed] hide what is inside them. */
    fun shown(closed: Set<Long>): List<CategoryLine> {
        val hidden = mutableSetOf<Long>()
        return lines.filter { line ->
            val out = line.parent != null && (line.parent in closed || line.parent in hidden)
            if (out) hidden += line.id
            !out
        }
    }

    fun line(category: Long): CategoryLine? = lines.firstOrNull { it.id == category }

    /** `Spending › Food`, for what is inside which. */
    fun path(category: Long): String {
        val line = line(category) ?: return ""
        val above = line.parent?.let { path(it) }.orEmpty()
        return if (above.isEmpty()) line.name else "$above › ${line.name}"
    }

    /** The places that [category] can be moved to: none inside itself, and not where it is. */
    fun places(category: Long): List<CategoryLine> {
        val inside = mutableSetOf(category)
        for (line in lines) if (line.parent in inside) inside += line.id
        val here = line(category)?.parent
        return lines.filter { it.id !in inside && it.id != here }
    }

    fun canMove(
        category: Long,
        to: Long?,
    ): Boolean {
        val moved = line(category) ?: return false
        if (to == moved.parent) return false
        if (to != null && places(category).none { it.id == to }) return false
        return !taken(moved.name, to, category)
    }

    /** Two inside the same one can't share a name. */
    fun taken(
        name: String,
        parent: Long?,
        except: Long? = null,
    ): Boolean = lines.any { it.parent == parent && it.id != except && it.name.equals(name.trim(), ignoreCase = true) }

    fun search(query: String): List<CategoryLine> = lines.filter { matchesQuery(query, it.name) }
}

internal fun categoryTree(entries: List<CategoryEntry>): CategoryTree {
    val inside = entries.groupBy { it.parent }
    val lines = mutableListOf<CategoryLine>()

    fun add(
        entry: CategoryEntry,
        depth: Int,
    ) {
        lines += CategoryLine(entry.id, entry.name, entry.parent, depth, entry.payments, inside[entry.id] != null)
        inside[entry.id].orEmpty().forEach { add(it, depth + 1) }
    }
    inside[null].orEmpty().forEach { add(it, 0) }
    return CategoryTree(lines)
}
