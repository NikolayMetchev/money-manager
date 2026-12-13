package com.moneymanager.ui.screens.reconciliation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.createManualFee
import com.moneymanager.reconciliation.CopyPlan
import com.moneymanager.reconciliation.ReconciliationResult
import com.moneymanager.reconciliation.acceptMatches
import com.moneymanager.reconciliation.copyToMoneyManager
import com.moneymanager.reconciliation.planCopies
import com.moneymanager.reconciliation.planCopy

/** The "Copy all to Money Manager" dialog, while one is being planned. */
@Composable
internal fun CopyAllDialogHost(
    actions: ReconciliationActions,
    sourceName: String,
    shadowAccounts: List<ShadowAccount>,
    links: List<ReconciliationLink>,
    accountNames: Map<AccountId, String>,
    copyChoices: CopyAccountChoices,
) {
    actions.copyAllRequest?.let { request ->
        val unchosen = remember(request, shadowAccounts, links, accountNames) { planCopies(request, shadowAccounts, links, accountNames) }
        val plan =
            remember(unchosen, actions.copyAllChosen) {
                if (actions.copyAllChosen.isEmpty()) {
                    unchosen
                } else {
                    planCopies(
                        request,
                        shadowAccounts,
                        links,
                        accountNames,
                        actions.copyAllChosen,
                    )
                }
            }
        CopyAllDialog(
            sourceName = sourceName,
            plan = plan,
            needs = plan.needsAccount + unchosen.needsAccount,
            chosen = actions.copyAllChosen,
            choices = copyChoices,
            onChoose = { shadow, account -> actions.copyAllChosen += shadow to account },
            onDismiss = { actions.copyAllRequest = null },
            onConfirm = {
                actions.copyAllRequest = null
                actions.copyAllToMoneyManager(plan)
            },
        )
    }
}

/** The dialog matching one of the source's rows by hand, while a row is picked. */
@Composable
internal fun MatchPickerDialogHost(
    actions: ReconciliationActions,
    sourceName: String,
    result: ReconciliationResult?,
    shadowAccounts: List<ShadowAccount>,
    links: List<ReconciliationLink>,
    accountNames: Map<AccountId, String>,
    copyChoices: CopyAccountChoices,
    pickerState: MatchPickerState,
    importEngine: ImportEngine,
    refreshViews: suspend () -> Unit,
    onOpenLeg: (ReconciliationLeg) -> Unit,
    onOpenSource: (ReconciliationLeg) -> Unit,
) {
    val loaded = result
    val picked = pickerState.pickedKey?.let { key -> loaded?.missingInMm?.firstOrNull { it.pickerKey == key } }
    // Keyed on the picked row, not its reload: creating an account for the copy reloads the comparison, which must not
    // forget the account just chosen.
    var chosen by remember(pickerState.pickedKey) { mutableStateOf(emptyMap<AccountId, AccountId>()) }
    if (loaded != null && picked != null) {
        val movement = remember(loaded, picked) { loaded.movementOf(picked) }
        val unchosenCopy =
            remember(movement, shadowAccounts, links, accountNames) { planCopy(movement, shadowAccounts, links, accountNames) }
        val copyPlan =
            remember(unchosenCopy, chosen) {
                if (chosen.isEmpty()) unchosenCopy else planCopy(movement, shadowAccounts, links, accountNames, chosen)
            }
        // Every account no link decides that the movement reaches, so a chooser stays to change once an account is chosen.
        val copyNeeds = listOfNotNull(unchosenCopy as? CopyPlan.NeedsAccount, copyPlan as? CopyPlan.NeedsAccount).distinct()
        MatchPickerDialog(
            sourceName = sourceName,
            movement = movement,
            wallet = picked.walletAccountId,
            result = loaded,
            accountNames = accountNames,
            state = pickerState,
            onDismiss = pickerState::close,
            onIgnore = {
                pickerState.close()
                actions.setIgnored(movement, ignored = true)
            },
            onConfirm = { selected ->
                pickerState.close()
                actions.storeMatch(movement + selected)
            },
            onBookFee = { fee, selected ->
                pickerState.close()
                actions.write("Adding the fee") {
                    val feeId = importEngine.createManualFee(fee.account, fee.fee, fee.timestamp)
                    importEngine.acceptMatches(listOf((movement + selected).map { it.transactionRef } + feeId))
                    refreshViews()
                }
            },
            onOpenLeg = onOpenLeg,
            onOpenSource = onOpenSource,
            copyPlan = copyPlan,
            copyChoice =
                copyNeeds.takeIf { it.isNotEmpty() }?.let { needs ->
                    {
                        needs.forEach { need ->
                            CopyAccountChooser(need, chosen[need.shadow], copyChoices, onChosen = { chosen += need.shadow to it })
                        }
                    }
                },
            onCopy = { plan ->
                pickerState.close()
                actions.write("Copying to Money Manager") {
                    importEngine.copyToMoneyManager(movement, plan)
                    refreshViews()
                }
            },
        )
    }
}
