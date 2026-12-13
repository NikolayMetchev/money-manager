package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.reconciliation.LegMatch
import com.moneymanager.reconciliation.ReconciliationResult
import com.moneymanager.reconciliation.UnmatchedSourceLeg
import kotlinx.serialization.Serializable

@Serializable
internal enum class ResultTab(
    val label: String,
) {
    UNMATCHED("Unmatched"),
    MATCHED("Matched"),
}

/** What the rows and headers of the result tabs can do. */
internal class ResultActions(
    val accept: (LegMatch) -> Unit,
    val acceptAll: (List<LegMatch>) -> Unit,
    val unmatch: (matchId: Long) -> Unit,
    val setIgnored: (List<ReconciliationLeg>, Boolean) -> Unit,
    val ignoreAll: (List<ReconciliationLeg>) -> Unit,
    val copyAll: (List<List<ReconciliationLeg>>) -> Unit,
    val select: (UnmatchedSourceLeg) -> Unit,
)

/** The Unmatched and Matched tabs of one source's comparison, each list grouped by wallet and month. */
internal fun LazyListScope.resultTabs(
    source: ReconciliationSource,
    loaded: ReconciliationResult,
    prepared: ReconciliationGroups,
    tab: ResultTab,
    onSelectTab: (ResultTab) -> Unit,
    showUnlinked: Boolean,
    onShowUnlinked: (Boolean) -> Unit,
    hideUnknownAssets: Boolean,
    onHideUnknownAssets: (Boolean) -> Unit,
    expanded: MutableMap<String, Boolean>,
    highlight: Long?,
    accountNames: Map<AccountId, String>,
    writing: Boolean,
    onOpenLeg: (ReconciliationLeg) -> Unit,
    actions: ResultActions,
) {
    item {
        SecondaryTabRow(selectedTabIndex = tab.ordinal, modifier = Modifier.padding(top = 12.dp)) {
            ResultTab.entries.forEach { entry ->
                Tab(selected = tab == entry, onClick = { onSelectTab(entry) }, text = { Text(entry.label) })
            }
        }
    }
    when (tab) {
        ResultTab.UNMATCHED -> {
            item {
                SecondaryTabRow(selectedTabIndex = if (showUnlinked) 1 else 0, modifier = Modifier.padding(top = 4.dp)) {
                    Tab(
                        selected = !showUnlinked,
                        onClick = { onShowUnlinked(false) },
                        text = { Text("Linked accounts") },
                    )
                    Tab(
                        selected = showUnlinked,
                        onClick = { onShowUnlinked(true) },
                        text = { Text("Unlinked accounts (${loaded.unlinkedLegs.size})") },
                    )
                }
            }
            if (showUnlinked) {
                legGroups(
                    prefix = "unlinked-source",
                    groups = prepared.unlinked,
                    expanded = expanded,
                    leafIds = { listOf(it.transactionId) },
                    highlight = highlight,
                    empty = "No transactions on unlinked wallets.",
                ) { LegRow(it, accountNames, onOpenLeg) }
            } else {
                sectionHeading("near", "Near matches (${prepared.nearCount})") {
                    prepared.unstoredNear.let { BulkButton("Accept all", it.size, enabled = !writing) { actions.acceptAll(it) } }
                }
                legGroups(
                    prefix = "near",
                    groups = prepared.near,
                    expanded = expanded,
                    leafIds = { match -> match.sourceLegs.map { it.transactionId } },
                    highlight = highlight,
                    empty = "No near matches: every match agrees to the second.",
                    headerAction = { matches, _, _ ->
                        val pending = remember(matches) { matches.filter { it.matchId == null } }
                        BulkButton("Accept all", pending.size, enabled = !writing) { actions.acceptAll(pending) }
                    },
                ) { match ->
                    MatchRow(match, accountNames, onOpenLeg) {
                        TextButton(
                            onClick = { actions.accept(match) },
                            enabled = !writing,
                        ) { Text("Accept") }
                    }
                }
                val onlyInSource = prepared.onlyInSource
                sectionHeading("source-only", "Only in ${source.comparisonLabel} (${onlyInSource.size})") {
                    BulkButton("Ignore all", onlyInSource.size, enabled = !writing) { actions.ignoreAll(loaded.movementsOf(onlyInSource)) }
                    BulkButton("Copy all to Money Manager", onlyInSource.size, enabled = !writing) {
                        actions.copyAll(loaded.eachMovementOf(onlyInSource))
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = hideUnknownAssets, onCheckedChange = onHideUnknownAssets)
                        Text("Hide assets Money Manager has never seen on the linked accounts (e.g. spam airdrops)")
                    }
                }
                legGroups(
                    prefix = "source-only",
                    groups = prepared.source,
                    expanded = expanded,
                    leafIds = { listOf(it.leg.transactionId) },
                    highlight = highlight,
                    empty = "Everything ${source.name} has on the linked wallets is in Money Manager.",
                    headerAction = {
                        rows,
                        _,
                        _,
                        ->
                        BulkButton("Ignore all", rows.size, enabled = !writing) { actions.ignoreAll(loaded.movementsOf(rows)) }
                        BulkButton("Copy all to Money Manager", rows.size, enabled = !writing) {
                            actions.copyAll(loaded.eachMovementOf(rows))
                        }
                    },
                ) { unmatched ->
                    LegRow(unmatched.leg, accountNames, onOpenLeg) {
                        TextButton(
                            onClick = { actions.setIgnored(loaded.movementOf(unmatched), true) },
                            enabled = !writing,
                        ) { Text("Ignore") }
                        TextButton(
                            onClick = { actions.select(unmatched) },
                            enabled = !writing,
                        ) { Text("Select matching transactions…") }
                    }
                }
                sectionHeading("money-manager-only", "Only in Money Manager (${loaded.missingInSource.size})")
                legGroups(
                    prefix = "mm-only",
                    groups = prepared.real,
                    expanded = expanded,
                    leafIds = { listOf(it.leg.transactionId) },
                    highlight = highlight,
                    empty = "Everything on the linked accounts in ${source.name}'s date range is in ${source.name}.",
                ) { LegRow(it.leg, accountNames, onOpenLeg) }
            }
        }

        ResultTab.MATCHED -> {
            // Accepted and not-yet-accepted apart, so "Accept all" covers exactly the rows listed beneath it.
            val accepted = prepared.accepted
            val notAccepted = prepared.notAccepted
            sectionHeading("not-accepted", "Not accepted (${notAccepted.size})") {
                BulkButton("Accept all", notAccepted.size, enabled = !writing) { actions.acceptAll(notAccepted) }
            }
            legGroups(
                prefix = "not-accepted",
                groups = prepared.notAcceptedGroups,
                expanded = expanded,
                leafIds = { match -> match.sourceLegs.map { it.transactionId } },
                highlight = highlight,
                empty = "Nothing waiting to be accepted.",
                headerAction = { items, _, _ ->
                    BulkButton("Accept all", items.size, enabled = !writing) { actions.acceptAll(items) }
                },
            ) { match ->
                MatchRow(match, accountNames, onOpenLeg) {
                    TextButton(
                        onClick = { actions.accept(match) },
                        enabled = !writing,
                    ) { Text("Accept") }
                }
            }
            sectionHeading("accepted", "Accepted (${accepted.size})")
            legGroups(
                prefix = "accepted",
                groups = prepared.acceptedGroups,
                expanded = expanded,
                leafIds = { match -> match.sourceLegs.map { it.transactionId } },
                highlight = highlight,
                empty = "Nothing accepted yet.",
            ) { match ->
                val matchId = requireNotNull(match.matchId)
                MatchRow(match, accountNames, onOpenLeg) {
                    TextButton(
                        onClick = { actions.unmatch(matchId) },
                        enabled = !writing,
                    ) { Text("Unmatch") }
                }
            }
            sectionHeading("ignored", "Ignored (${loaded.ignored.size})")
            legGroups(
                prefix = "ignored",
                groups = prepared.ignored,
                expanded = expanded,
                leafIds = { listOf(it.leg.transactionId) },
                highlight = highlight,
                empty = "No ${source.name} rows ignored.",
            ) { ignored ->
                LegRow(ignored.leg, accountNames, onOpenLeg) {
                    TextButton(
                        onClick = { actions.setIgnored(listOf(ignored.leg), false) },
                        enabled = !writing,
                    ) { Text("Un-ignore") }
                }
            }
        }
    }
}
