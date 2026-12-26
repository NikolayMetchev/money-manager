package com.moneymanager.core.imports

import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.strategy.FolderScan

/**
 * Adds what [adding] has from folders and connections that are added without asking, and returns the rest, which is shown
 * before it is added: what was asked for, the questions, and what would do more than add. Preview and confirm what is
 * returned, also when there is nothing to save in it.
 */
suspend fun ImportRun.addUnasked(adding: Adding): Adding {
    val wanted = adding.sources() intersect adding.unasked
    if (wanted.isEmpty()) return adding

    suspend fun quietly(scan: FolderScan): Previewed? {
        val previewed = preview(Adding(scan, adding.origins, downloads = adding.downloads), Replaced.ASK)
        return previewed.takeIf { it.doesNoMoreThanAdd() }
    }
    val all = adding.found.only(wanted)
    var accepted = quietly(all)
    if (accepted == null) {
        var taken = adding.found.only(emptySet())
        for (item in all.itemByItem()) {
            quietly(taken + item)?.let {
                taken += item
                accepted = it
            }
        }
    }
    val previewed = accepted ?: return adding
    // A refused save, as after another write, leaves everything to be shown.
    val status = confirm(previewed)?.status
    if (status != null && status != RequestStatus.SAVED) return adding
    var rest = adding.found
    previewed.adding.sources().forEach { rest = rest.leaving(it) }
    return adding.with(found = rest)
}

/** Whether nothing disappears, no decision loses its record, and no file that could be read before now can't. */
private suspend fun Previewed.doesNoMoreThanAdd(): Boolean {
    val report = report ?: return false
    if (held.isNotEmpty() || refused.isNotEmpty() || report.status != RequestStatus.READY) return false
    if (report.transactionsRemoved.isNotEmpty() || report.decisionsForReview.isNotEmpty()) return false
    val replaced = adding.found.replacements()
    val gone =
        report.sources
            .filter { it.gone > 0 }
            .map { it.source }
            .toSet()
    return replaced.none { it.previous in gone }
}
