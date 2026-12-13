package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository

/** The account search, the wallets still to link and the linked ones. */
internal fun LazyListScope.walletSections(
    source: ReconciliationSource,
    listing: WalletListing,
    linkedOpenState: MutableState<Boolean>,
    actions: ReconciliationActions,
    writing: Boolean,
    accountNames: Map<AccountId, String>,
    existingNames: Set<String>,
    allShadowIds: Set<AccountId>,
    counts: Map<AccountId, WalletCounts>,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
) {
    var search by listing.searchState
    var suggestionTab by listing.suggestionTabState
    var linkedOpen by linkedOpenState
    val unlinked = listing.unlinked
    val linksByWallet = listing.linksByWallet
    val visibleUnlinked = listing.visibleUnlinked
    val visibleLinked = listing.visibleLinked
    val withSuggestion = listing.withSuggestion
    val withoutSuggestion = listing.withoutSuggestion
    val showSuggestions = listing.showSuggestions
    val walletsInTab = listing.walletsInTab
    val visibleCreatePlan = listing.visibleCreatePlan
    val visibleLinkPlan = listing.visibleLinkPlan
    val accountQuery = search.trim()
    if (unlinked.isNotEmpty() || linksByWallet.isNotEmpty() || search.isNotEmpty()) {
        item(key = "account-search") {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Search accounts") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        if (visibleUnlinked.isEmpty() && visibleLinked.isEmpty() && accountQuery.isNotEmpty()) {
            item { Text("No accounts match your search", modifier = Modifier.padding(vertical = 12.dp)) }
        }
    }
    if (unlinked.isNotEmpty()) {
        item(key = "wallet-suggestion-tabs") {
            SecondaryTabRow(selectedTabIndex = if (showSuggestions) 0 else 1, modifier = Modifier.padding(top = 8.dp)) {
                Tab(
                    selected = showSuggestions,
                    onClick = { suggestionTab = true },
                    text = { Text("With suggestion (${withSuggestion.size})") },
                )
                Tab(
                    selected = !showSuggestions,
                    onClick = { suggestionTab = false },
                    text = { Text("Without suggestion (${withoutSuggestion.size})") },
                )
            }
        }
        val hasVisibleWallets = visibleUnlinked.isNotEmpty() || visibleLinked.isNotEmpty()
        if (walletsInTab.isEmpty() && (accountQuery.isEmpty() || hasVisibleWallets)) {
            item {
                Text("No wallets in this tab", modifier = Modifier.padding(vertical = 12.dp))
            }
        }
    }
    // Wallets the user deliberately unlinked aren't a problem to fix, just not compared.
    val [declined, needsAttention] = walletsInTab.partition { it.wallet.autoLinkDeclined }
    listOf(
        needsAttention to "Needs attention: ${needsAttention.size} ${source.name} wallet(s) not linked to an account",
        declined to "Not compared: ${declined.size} wallet(s) whose links you removed",
    ).forEach { [wallets, heading] ->
        if (wallets.isEmpty()) return@forEach
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                Text(
                    heading,
                    style = MaterialTheme.typography.titleSmall,
                    color =
                        if (wallets ===
                            needsAttention
                        ) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    modifier = Modifier.weight(1f),
                )
                if (wallets === needsAttention && visibleLinkPlan.isNotEmpty()) {
                    TextButton(onClick = { actions.linkAll(visibleLinkPlan) }, enabled = !actions.creatingAll && !writing) {
                        Text("Link all (${visibleLinkPlan.size})")
                    }
                }
                if (wallets === needsAttention) {
                    TextButton(
                        onClick = { actions.createAll(visibleCreatePlan) },
                        enabled = visibleCreatePlan.isNotEmpty() && !actions.creatingAll && !writing,
                    ) {
                        Text("Create all (${visibleCreatePlan.size})")
                    }
                }
            }
        }
        items(wallets.size, key = { "unlinked-${wallets[it].wallet.accountId.id}" }) { index ->
            val wallet = wallets[index]
            UnlinkedWalletCard(
                wallet = wallet,
                walletName = source.walletName(wallet.wallet),
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
                existingNames = existingNames,
                // "Create all" links in a second batch that would overwrite a link made meanwhile.
                enabled = !actions.creatingAll && !writing,
                isReal = { it.id !in allShadowIds },
                linkError = actions.linkErrors[wallet.wallet.accountId],
                onLink = { realId -> actions.setLinks(wallet.wallet.accountId, setOf(realId)) },
            )
        }
    }
    linkedWallets(
        source = source,
        linked = visibleLinked,
        linksByWallet = linksByWallet,
        open = linkedOpen,
        onToggle = { linkedOpen = !linkedOpen },
        enabled = !actions.creatingAll && !writing,
        accountNames = accountNames,
        counts = counts,
        accountRepository = accountRepository,
        categoryRepository = categoryRepository,
        personRepository = personRepository,
        isReal = { it.id !in allShadowIds },
        linkErrors = actions.linkErrors,
        onSetLinks = actions::setLinks,
    )
}
