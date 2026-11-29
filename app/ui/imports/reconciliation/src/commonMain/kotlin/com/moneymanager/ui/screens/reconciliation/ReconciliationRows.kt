package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.RelationshipId
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.reconciliation.IGNORED_IN_RECONCILIATION
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.ReconciliationReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.importengineapi.createManualFee
import com.moneymanager.importengineapi.deleteRelationship
import com.moneymanager.importengineapi.setReconciliationLinks
import com.moneymanager.importengineapi.setTradeExcluded
import com.moneymanager.importengineapi.setTransferExcluded
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.reconciliation.LegMatch
import com.moneymanager.reconciliation.ReconciliationResult
import com.moneymanager.reconciliation.UnlinkedWallet
import com.moneymanager.reconciliation.UnmatchedSourceLeg
import com.moneymanager.reconciliation.acceptMatches
import com.moneymanager.reconciliation.applyAutoLinks
import com.moneymanager.reconciliation.copyToMoneyManager
import com.moneymanager.reconciliation.createAndLinkAccounts
import com.moneymanager.reconciliation.planAccountCreation
import com.moneymanager.reconciliation.planAutoLinks
import com.moneymanager.reconciliation.planCopy
import com.moneymanager.reconciliation.planSuggestedLinks
import com.moneymanager.reconciliation.realAccounts
import com.moneymanager.reconciliation.reconcile
import com.moneymanager.reconciliation.unlinkedWallets
import com.moneymanager.tasks.Progress
import com.moneymanager.ui.components.AccountPicker
import com.moneymanager.ui.components.CreateAccountDialog
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.foundation.ReconciliationFocusState
import com.moneymanager.ui.foundation.rememberPersistedState
import com.moneymanager.ui.tasks.LocalTaskManager
import com.moneymanager.ui.util.displayDateTime
import com.moneymanager.ui.util.formatAmount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlin.time.Clock
import kotlin.time.Duration

internal val ReconciliationSource.comparisonLabel: String
    get() = if (name == "Money Manager") "imported Money Manager" else name

internal fun LazyListScope.sectionHeading(
    key: String,
    text: String,
    action: (@Composable () -> Unit)? = null,
) {
    item(key = "heading-$key") {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            action?.invoke()
        }
    }
}

/** A header's bulk button, covering the [count] rows beneath it; absent when there are none. */
@Composable
internal fun BulkButton(
    label: String,
    count: Int,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    if (count > 0) TextButton(onClick = onClick, enabled = enabled) { Text("$label ($count)") }
}

@Composable
internal fun SummaryHeader(
    source: ReconciliationSource,
    result: ReconciliationResult?,
    hideUnknownAssets: Boolean,
    onRefresh: () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(source.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh) { Text("Refresh") }
        }
        Text(
            "Strategies: ${source.strategyNames.joinToString()}" +
                (result?.sourceRange?.let { " · data from ${it.start.displayDateTime()} to ${it.endInclusive.displayDateTime()}" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (result != null) {
            val missingInMm = result.missingInMm.count { !hideUnknownAssets || !it.assetUnknownToMm }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                AssistChip(onClick = {}, label = { Text("Matched: ${result.matched.size}") })
                AssistChip(onClick = {}, label = { Text("Near matches: ${result.nearMatches.size}") })
                AssistChip(onClick = {}, label = { Text("Only in ${source.comparisonLabel}: $missingInMm") })
                AssistChip(onClick = {}, label = { Text("Only in Money Manager: ${result.missingInSource.size}") })
                AssistChip(onClick = {}, label = { Text("Ignored: ${result.ignored.size}") })
            }
        }
    }
}

@Composable
internal fun UnlinkedWalletCard(
    wallet: UnlinkedWallet,
    walletName: String,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    existingNames: Set<String>,
    enabled: Boolean,
    isReal: (Account) -> Boolean,
    linkError: String?,
    onLink: (AccountId) -> Unit,
) {
    val declined = wallet.wallet.autoLinkDeclined
    var showCreateDialog by remember { mutableStateOf(false) }
    Card(
        colors =
            CardDefaults.cardColors(
                containerColor = if (declined) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.errorContainer,
            ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(walletName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                if (declined) {
                    "You removed this wallet's links, so it isn't compared or linked automatically. Link it again to compare it."
                } else {
                    "Pick the Money Manager account this wallet mirrors, or create it."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            wallet.suggestion?.let { suggestion ->
                TextButton(
                    onClick = { onLink(suggestion.id) },
                    enabled = enabled,
                ) { Text("Link to suggested account \"${suggestion.name}\"") }
            }
            AccountPicker(
                selectedAccountId = null,
                onAccountSelected = onLink,
                label = "Link to account",
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
                enabled = enabled,
                accountFilter = isReal,
            )
            linkError?.let { LinkError(it) }
            TextButton(onClick = { showCreateDialog = true }, enabled = enabled) { Text("Create new account") }
        }
    }
    if (showCreateDialog) {
        CreateAccountDialog(
            categoryRepository = categoryRepository,
            personRepository = personRepository,
            onDismiss = { showCreateDialog = false },
            onAccountCreated = onLink,
            initialName = walletName,
            existingNames = existingNames,
        )
    }
}

internal fun LazyListScope.linkedWallets(
    source: ReconciliationSource,
    linked: List<ShadowAccount>,
    linksByWallet: Map<AccountId, List<AccountId>>,
    open: Boolean,
    onToggle: () -> Unit,
    enabled: Boolean,
    accountNames: Map<AccountId, String>,
    counts: Map<AccountId, WalletCounts>,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    isReal: (Account) -> Boolean,
    linkErrors: Map<AccountId, String>,
    onSetLinks: (AccountId, Set<AccountId>) -> Unit,
) {
    if (linked.isEmpty()) return
    item(key = "linked-wallets-heading") {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp).clickable(onClick = onToggle)) {
            Text(
                "${if (open) "▾" else "▸"} Linked wallets (${linked.size})",
                style = MaterialTheme.typography.titleSmall,
            )
        }
    }
    if (!open) return
    items(linked, key = { "linked-wallet-${it.accountId.id}" }) { wallet ->
        val realIds = linksByWallet[wallet.accountId].orEmpty().toSet()
        val count = counts[wallet.accountId]
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            Text(
                source.walletName(wallet) +
                    (
                        count?.let {
                            " — ${it.missingInMm} to import into Money Manager, ${it.missingInSource} into ${source.name}"
                        } ?: ""
                    ),
                fontWeight = FontWeight.Medium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                realIds.forEach { realId ->
                    InputChip(
                        selected = false,
                        enabled = enabled,
                        onClick = { onSetLinks(wallet.accountId, realIds - realId) },
                        label = { Text("${accountNames[realId] ?: realId}  ✕") },
                    )
                }
            }
            Row(modifier = Modifier.width(360.dp)) {
                AccountPicker(
                    selectedAccountId = null,
                    onAccountSelected = { onSetLinks(wallet.accountId, realIds + it) },
                    label = "Also compare with…",
                    accountRepository = accountRepository,
                    categoryRepository = categoryRepository,
                    personRepository = personRepository,
                    accountFilter = { isReal(it) && it.id !in realIds },
                    enabled = enabled,
                )
            }
            linkErrors[wallet.accountId]?.let { LinkError(it) }
        }
    }
}

internal fun <T> LazyListScope.legGroups(
    prefix: String,
    groups: List<WalletGroup<T>>,
    expanded: MutableMap<String, Boolean>,
    leafIds: (T) -> List<Long>,
    highlight: Long?,
    empty: String,
    headerAction: (@Composable (items: List<T>, wallet: AccountId, month: String?) -> Unit)? = null,
    row: @Composable (T) -> Unit,
) {
    if (groups.isEmpty()) {
        item { Text(empty, modifier = Modifier.padding(vertical = 12.dp)) }
        return
    }
    groups.forEach { group ->
        val walletKey = "$prefix-${group.walletAccountId.id}"
        item(key = walletKey) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${if (expanded[walletKey] == true) "▾" else "▸"} ${group.walletName} (${group.count})",
                    style = MaterialTheme.typography.titleSmall,
                    modifier =
                        Modifier
                            .weight(1f)
                            .clickable { expanded[walletKey] = expanded[walletKey] != true }
                            .padding(vertical = 8.dp),
                )
                headerAction?.invoke(group.months.flatMap { it.items }, group.walletAccountId, null)
            }
        }
        if (expanded[walletKey] != true) return@forEach
        group.months.forEach { month ->
            val monthKey = "$walletKey-${month.month}"
            item(key = monthKey) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${if (expanded[monthKey] == true) "▾" else "▸"} ${month.month} (${month.items.size})",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier =
                            Modifier
                                .weight(1f)
                                .clickable { expanded[monthKey] = expanded[monthKey] != true }
                                .padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                    )
                    headerAction?.invoke(month.items, group.walletAccountId, month.month)
                }
            }
            if (expanded[monthKey] == true) {
                items(month.items.size, key = { leafKey(leafIds(month.items[it]), monthKey, it) }) {
                    val marked = highlight != null && highlight in leafIds(month.items[it])
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .then(
                                    if (marked) {
                                        Modifier
                                            .background(
                                                MaterialTheme.colorScheme.primaryContainer,
                                            ).testTag(HIGHLIGHTED_TAG)
                                    } else {
                                        Modifier
                                    },
                                ).padding(start = 32.dp),
                    ) { row(month.items[it]) }
                }
            }
        }
    }
}

@Composable
internal fun LegRow(
    leg: ReconciliationLeg,
    accountNames: Map<AccountId, String>,
    onOpenLeg: (ReconciliationLeg) -> Unit,
    actions: (@Composable () -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onOpenLeg(leg) }.padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(leg.timestamp.displayDateTime(), modifier = Modifier.width(140.dp), style = MaterialTheme.typography.bodySmall)
            Text(formatAmount(leg.amount), modifier = Modifier.width(180.dp), style = MaterialTheme.typography.bodySmall)
            Text(
                leg.description + (leg.counterpartyAccountId?.let { "  ·  ${accountNames[it].orEmpty()}" } ?: "  ·  trade"),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
        }
        // On a line of their own, so a phone-width row still has room for them.
        if (actions != null) {
            Row(modifier = Modifier.align(Alignment.End)) { actions() }
        }
    }
}

@Composable
internal fun MatchRow(
    match: LegMatch,
    accountNames: Map<AccountId, String>,
    onOpenLeg: (ReconciliationLeg) -> Unit,
    action: (@Composable () -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        match.sourceLegs.forEach { LegRow(it, accountNames, onOpenLeg) }
        match.realLegs.forEach { real ->
            Row {
                Text("↳ ", style = MaterialTheme.typography.bodySmall)
                LegRow(real, accountNames, onOpenLeg)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                match.matchId != null -> "Matched by hand"
                !match.exact -> "Δt ${formatDelta(match.timeDelta)}"
                else -> null
            }?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
            }
            action?.invoke()
        }
    }
}

/** The bar and step shown while reconciling or applying a bulk action. */
@Composable
internal fun ReconciliationProgress(progress: Progress?) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val fraction = progress?.fraction
        if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Text(
            progress?.detail.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun LinkError(message: String) {
    Text(
        message,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 4.dp).testTag("link-error"),
    )
}
