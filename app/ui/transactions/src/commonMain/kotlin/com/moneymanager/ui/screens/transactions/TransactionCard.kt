@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.ExchangeOrderId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.ui.util.ScreenSizeClass
import com.moneymanager.ui.util.formatAmount
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime

/** Reconciled tick color; the Material color scheme has no "success" green, so a fixed one. */
private val RECONCILED_GREEN = Color(0xFF4CAF50)

/** The icon a [TransactionKind] renders as in the type column (and its header legend). */
internal fun TransactionKind.icon(): ImageVector =
    when (this) {
        TransactionKind.TRANSFER -> Icons.AutoMirrored.Filled.ArrowForward
        TransactionKind.TRADE -> Icons.Filled.Refresh
    }

internal fun TransactionKind.displayLabel(): String =
    when (this) {
        TransactionKind.TRANSFER -> "Transfer"
        TransactionKind.TRADE -> "Trade"
    }

@Composable
fun AccountTransactionCard(
    runningBalance: AccountRow,
    accounts: List<Account>,
    screenSizeClass: ScreenSizeClass,
    // A trade inside one account shown as one line: the running balance of the asset it received.
    counterBalance: Money? = null,
    isHighlighted: Boolean = false,
    onAccountClick: (AccountId) -> Unit = {},
    onEditClick: (Transfer) -> Unit = {},
    onEditTradeClick: (TradeId) -> Unit = {},
    onAuditClick: (TransferId) -> Unit = {},
    onDeleteClick: (AccountRow) -> Unit = {},
    onFeeLinkClick: (TransferId) -> Unit = {},
    onOrderLinkClick: (ExchangeOrderId) -> Unit = {},
    loadBreakdown: (suspend (TransferId) -> List<Transfer>)? = null,
    // Null hides "Break down…"; a trade or a breakdown item never offers it.
    onBreakDownClick: ((TransferId) -> Unit)? = null,
) {
    var breakdownOpen by remember(runningBalance.transactionId) { mutableStateOf(false) }
    // Determine which account to display based on the current view
    // The account column should show the OTHER account in the transaction
    // runningBalance.accountId tells us which account's perspective we're viewing
    val otherAccount =
        when {
            // If current account is the source, show the target (where money went)
            runningBalance.sourceAccountId == runningBalance.accountId -> accounts.find { it.id == runningBalance.targetAccountId }

            // If current account is the target, show the source (where money came from)
            runningBalance.targetAccountId == runningBalance.accountId -> accounts.find { it.id == runningBalance.sourceAccountId }

            // Fallback: shouldn't happen, but if neither matches, show nothing
            else -> null
        }

    val cardColors =
        when {
            isHighlighted -> {
                CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            }

            runningBalance.isExcluded -> {
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
                )
            }

            else -> {
                CardDefaults.cardColors()
            }
        }

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = cardColors,
    ) {
        // Use consistent style and autoSize for all columns
        val cellStyle = MaterialTheme.typography.bodyMedium
        val cellAutoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 14.sp)
        val mutedAlpha = if (runningBalance.isExcluded) 0.5f else 1f

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransactionStatusIcons(runningBalance = runningBalance, mutedAlpha = mutedAlpha)

            // Date column
            val dateTime = runningBalance.timestamp.toLocalDateTime(TimeZoneContext.System.currentTimeZone())
            Text(
                text = "${dateTime.date}",
                style = cellStyle,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = mutedAlpha),
                maxLines = 1,
                autoSize = cellAutoSize,
                modifier = Modifier.weight(TransactionColumns.DATE_WEIGHT),
            )

            // Time column (only on medium/expanded screens)
            if (screenSizeClass != ScreenSizeClass.Compact) {
                val time = dateTime.time
                val millis = time.nanosecond / 1_000_000
                val timeText =
                    "${time.hour.toString().padStart(2, '0')}:" +
                        "${time.minute.toString().padStart(2, '0')}:" +
                        "${time.second.toString().padStart(2, '0')}." +
                        millis.toString().padStart(3, '0')
                Text(
                    text = timeText,
                    style = cellStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = mutedAlpha),
                    maxLines = 1,
                    autoSize = cellAutoSize,
                    modifier = Modifier.weight(TransactionColumns.TIME_WEIGHT),
                )
            }

            // Account name column (clickable)
            Text(
                text = otherAccount?.name ?: "Unknown",
                style = cellStyle,
                color =
                    if (otherAccount != null) {
                        MaterialTheme.colorScheme.primary.copy(alpha = mutedAlpha)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = mutedAlpha)
                    },
                maxLines = 1,
                autoSize = cellAutoSize,
                modifier =
                    Modifier
                        .weight(TransactionColumns.ACCOUNT_WEIGHT)
                        .padding(horizontal = TransactionColumns.CELL_PADDING)
                        .clickable(enabled = otherAccount != null) {
                            otherAccount?.id?.let { accountId ->
                                onAccountClick(accountId)
                            }
                        },
            )

            DescriptionCell(
                modifier = Modifier.weight(TransactionColumns.DESCRIPTION_WEIGHT),
                runningBalance = runningBalance,
                onFeeLinkClick = onFeeLinkClick,
                onOrderLinkClick = onOrderLinkClick,
                loadBreakdown = loadBreakdown,
                mutedAlpha = mutedAlpha,
                cellStyle = cellStyle,
                cellAutoSize = cellAutoSize,
                breakdownOpen = breakdownOpen,
                onToggleBreakdown = { breakdownOpen = !breakdownOpen },
            )

            AmountCell(
                modifier = Modifier.weight(TransactionColumns.AMOUNT_WEIGHT),
                runningBalance = runningBalance,
                mutedAlpha = mutedAlpha,
                cellStyle = cellStyle,
                cellAutoSize = cellAutoSize,
            )

            BalanceCell(
                modifier = Modifier.weight(TransactionColumns.BALANCE_WEIGHT),
                runningBalance = runningBalance,
                counterBalance = counterBalance,
                mutedAlpha = mutedAlpha,
                cellStyle = cellStyle,
                cellAutoSize = cellAutoSize,
            )

            // The actions take the same width on every row, so the weighted columns line up with the header's.
            Row(
                modifier = Modifier.width(TransactionColumns.ACTIONS_WIDTH),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TransactionActions(
                    runningBalance = runningBalance,
                    onEditClick = onEditClick,
                    onEditTradeClick = onEditTradeClick,
                    onAuditClick = onAuditClick,
                    onDeleteClick = onDeleteClick,
                    onBreakDownClick = onBreakDownClick,
                )
            }
        }
        if (breakdownOpen && loadBreakdown != null) {
            BreakdownItemList(
                whole = runningBalance.transactionId as TransferId,
                wholeTarget = runningBalance.targetAccountId,
                firstItem = runningBalance.breakdownFirstItemId,
                loadBreakdown = loadBreakdown,
                onItemClick = onFeeLinkClick,
            )
        }
    }
}

@Composable
private fun TransactionStatusIcons(
    runningBalance: AccountRow,
    mutedAlpha: Float,
) {
    // Reconciled column: green tick when this transfer is part of a reconciliation, red cross otherwise.
    Box(modifier = Modifier.width(TransactionColumns.ICON_WIDTH), contentAlignment = Alignment.Center) {
        val reconciledLabel = if (runningBalance.isReconciled) "Reconciled" else "Not reconciled"
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(reconciledLabel) } },
            state = rememberTooltipState(),
        ) {
            Icon(
                imageVector = if (runningBalance.isReconciled) Icons.Filled.Check else Icons.Filled.Close,
                contentDescription = reconciledLabel,
                tint =
                    if (runningBalance.isReconciled) {
                        RECONCILED_GREEN.copy(alpha = mutedAlpha)
                    } else {
                        MaterialTheme.colorScheme.error.copy(alpha = mutedAlpha)
                    },
                modifier = Modifier.size(18.dp),
            )
        }
    }

    // Transaction type column: transfer / trade / order as an icon with a hover tooltip.
    Box(modifier = Modifier.width(TransactionColumns.ICON_WIDTH), contentAlignment = Alignment.Center) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(runningBalance.kind.displayLabel()) } },
            state = rememberTooltipState(),
        ) {
            Icon(
                imageVector = runningBalance.kind.icon(),
                contentDescription = runningBalance.kind.displayLabel(),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = mutedAlpha),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun DescriptionCell(
    modifier: Modifier,
    runningBalance: AccountRow,
    onFeeLinkClick: (TransferId) -> Unit,
    onOrderLinkClick: (ExchangeOrderId) -> Unit,
    loadBreakdown: (suspend (TransferId) -> List<Transfer>)?,
    mutedAlpha: Float,
    cellStyle: TextStyle,
    cellAutoSize: TextAutoSize,
    breakdownOpen: Boolean,
    onToggleBreakdown: () -> Unit,
) {
    // Description column, prefixed with a fee badge. A main transaction that incurred a fee shows
    // "Has fee"; the fee movement itself shows "Fee". Clicking either jumps to the linked transfer.
    Row(
        modifier = modifier.padding(horizontal = TransactionColumns.CELL_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        runningBalance.feeTransferId?.let { linkedFeeId ->
            FeeBadge(
                text = "Has fee",
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = mutedAlpha),
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = mutedAlpha),
                onClick = { onFeeLinkClick(linkedFeeId) },
            )
        }
        runningBalance.feeParentTransferId?.let { linkedParentId ->
            FeeBadge(
                text = "Fee",
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = mutedAlpha),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = mutedAlpha),
                onClick = { onFeeLinkClick(linkedParentId) },
            )
        }
        // Pass-through (conduit) links, e.g. Curve. The funding leg (card â conduit) shows
        // "Pass-through" â its merchant spend; the spend leg (conduit â merchant) shows
        // "Via conduit" â its funding leg. Clicking either jumps to the linked transfer.
        runningBalance.passThroughSpendId?.let { linkedSpendId ->
            FeeBadge(
                text = "Pass-through",
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = mutedAlpha),
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = mutedAlpha),
                onClick = { onFeeLinkClick(linkedSpendId) },
            )
        }
        runningBalance.passThroughFundingId?.let { linkedFundingId ->
            FeeBadge(
                text = "Via conduit",
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = mutedAlpha),
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = mutedAlpha),
                onClick = { onFeeLinkClick(linkedFundingId) },
            )
        }
        // A breakdown (a payslip's gross pay into its earnings): the whole shows how many items it has and opens
        // them under its row (without a loader, it jumps to the first); each item, excluded from balances, jumps
        // back to its whole.
        runningBalance.breakdownFirstItemId?.let { firstItemId ->
            FeeBadge(
                text = "Breakdown (${runningBalance.breakdownCount}) " + if (breakdownOpen) "\u25B4" else "\u25BE",
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = mutedAlpha),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = mutedAlpha),
                onClick = {
                    if (loadBreakdown == null) onFeeLinkClick(firstItemId) else onToggleBreakdown()
                },
            )
        }
        runningBalance.breakdownWholeId?.let { wholeId ->
            FeeBadge(
                text = "Part of",
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = mutedAlpha),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = mutedAlpha),
                onClick = { onFeeLinkClick(wholeId) },
            )
        }
        // A trade that fills an exchange order links to that order's detail screen.
        runningBalance.exchangeOrderId?.let { orderId ->
            FeeBadge(
                text = "Order",
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = mutedAlpha),
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = mutedAlpha),
                onClick = { onOrderLinkClick(orderId) },
            )
        }
        if (runningBalance.description.isNotBlank()) {
            Text(
                text = runningBalance.description,
                style = cellStyle,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = mutedAlpha),
                maxLines = 1,
                autoSize = cellAutoSize,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** This row's leg, and for a trade its other leg under it, so both sides of the trade show. */
@Composable
private fun AmountCell(
    modifier: Modifier,
    runningBalance: AccountRow,
    mutedAlpha: Float,
    cellStyle: TextStyle,
    cellAutoSize: TextAutoSize,
) {
    Column(
        modifier = modifier.testTag("transactionAmountCell"),
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            text = formatAmount(runningBalance.transactionAmount),
            style = cellStyle,
            color = amountColor(runningBalance.transactionAmount, mutedAlpha),
            textAlign = TextAlign.End,
            maxLines = 1,
            autoSize = cellAutoSize,
        )
        runningBalance.counterAmount?.let { counter ->
            Text(
                text = "⇄ ${formatAmount(counter)}",
                style = MaterialTheme.typography.bodySmall,
                color = amountColor(counter, mutedAlpha),
                textAlign = TextAlign.End,
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.sp),
                modifier = Modifier.testTag("tradeCounterAmount"),
            )
        }
    }
}

/** This row's asset, and for a trade inside one account the received asset's balance under it. */
@Composable
private fun BalanceCell(
    modifier: Modifier,
    runningBalance: AccountRow,
    counterBalance: Money?,
    mutedAlpha: Float,
    cellStyle: TextStyle,
    cellAutoSize: TextAutoSize,
) {
    Column(
        modifier =
            modifier
                .padding(start = TransactionColumns.CELL_PADDING)
                .testTag("transactionBalanceCell"),
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            text = formatAmount(runningBalance.runningBalance),
            style = cellStyle,
            color = amountColor(runningBalance.runningBalance, mutedAlpha),
            textAlign = TextAlign.End,
            maxLines = 1,
            autoSize = cellAutoSize,
        )
        counterBalance?.let { balance ->
            Text(
                text = formatAmount(balance),
                style = MaterialTheme.typography.bodySmall,
                color = amountColor(balance, mutedAlpha),
                textAlign = TextAlign.End,
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.sp),
                modifier = Modifier.testTag("tradeCounterBalance"),
            )
        }
    }
}

@Composable
private fun amountColor(
    amount: Money,
    alpha: Float,
): Color =
    if (amount.isNegative()) {
        MaterialTheme.colorScheme.error.copy(alpha = alpha)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = alpha)
    }

/** Edit, break down, audit and delete, each in an [TransactionColumns.ACTION_SLOT]; break down leaves its slot empty. */
@Composable
private fun TransactionActions(
    runningBalance: AccountRow,
    onEditClick: (Transfer) -> Unit,
    onEditTradeClick: (TradeId) -> Unit,
    onAuditClick: (TransferId) -> Unit,
    onDeleteClick: (AccountRow) -> Unit,
    onBreakDownClick: ((TransferId) -> Unit)?,
) {
    // Edit button - reconstruct Transfer from AccountRow
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text("Edit transaction") } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            onClick = onClick@{
                if (runningBalance.kind == TransactionKind.TRADE) {
                    onEditTradeClick(TradeId(runningBalance.transactionId.id))
                    return@onClick
                }
                // Reconstruct Transfer object from AccountRow fields
                // Note: Amount needs to be positive value from the materialized view
                val amount =
                    if (runningBalance.transactionAmount.isNegative()) {
                        Money(-runningBalance.transactionAmount.amount, runningBalance.transactionAmount.asset)
                    } else {
                        runningBalance.transactionAmount
                    }
                val transfer =
                    Transfer(
                        id = runningBalance.transactionId as TransferId,
                        timestamp = runningBalance.timestamp,
                        description = runningBalance.description,
                        sourceAccountId = runningBalance.sourceAccountId,
                        targetAccountId = runningBalance.targetAccountId,
                        amount = amount,
                    )
                onEditClick(transfer)
            },
            modifier = Modifier.size(TransactionColumns.ACTION_SLOT),
        ) {
            Text(
                text = "\u270F\uFE0F",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }

    if (onBreakDownClick != null && runningBalance.kind == TransactionKind.TRANSFER && runningBalance.breakdownWholeId == null) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text("Break down\u2026") } },
            state = rememberTooltipState(),
        ) {
            IconButton(
                onClick = { onBreakDownClick(runningBalance.transactionId as TransferId) },
                modifier = Modifier.size(TransactionColumns.ACTION_SLOT).testTag("breakDownButton"),
            ) {
                Text(
                    text = "\uD83E\uDDFE",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    } else {
        Spacer(Modifier.width(TransactionColumns.ACTION_SLOT))
    }

    // Audit button - show audit history for this transaction
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text("Audit history") } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            onClick = {
                onAuditClick(runningBalance.transactionId as TransferId)
            },
            modifier = Modifier.size(TransactionColumns.ACTION_SLOT),
        ) {
            Text(
                text = "\uD83D\uDCDC",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }

    // Delete button - works on transfers and trades alike
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text("Delete transaction") } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            onClick = { onDeleteClick(runningBalance) },
            modifier = Modifier.size(TransactionColumns.ACTION_SLOT).testTag("deleteTransactionButton"),
        ) {
            Text(
                text = "\uD83D\uDDD1\uFE0F",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

/** A small, clickable pill labelling a transfer's fee relationship; tapping jumps to the linked transfer. */
@Composable
private fun FeeBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = contentColor,
        maxLines = 1,
        modifier =
            Modifier
                .clip(MaterialTheme.shapes.small)
                .background(color = containerColor)
                .clickable(onClick = onClick)
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** A breakdown's items under its whole's row: each item's description and amount, tapping one jumps to it. */
@Composable
private fun BreakdownItemList(
    whole: TransferId,
    // Where the whole's money lands: an item that lands elsewhere (a salary sacrifice, paid to the pension) takes from the whole.
    wholeTarget: AccountId,
    // An edit books new items, so a new first item reloads the list.
    firstItem: TransferId?,
    loadBreakdown: suspend (TransferId) -> List<Transfer>,
    onItemClick: (TransferId) -> Unit,
) {
    val items by produceState<List<Transfer>?>(initialValue = null, whole, firstItem) { value = loadBreakdown(whole) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 64.dp, end = 16.dp, bottom = 12.dp).testTag("breakdown-items"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val loaded = items
        if (loaded == null) {
            Text("Loading\u2026", style = MaterialTheme.typography.bodySmall)
        } else {
            loaded.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onItemClick(item.id) },
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(item.description, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    val signed = if (item.targetAccountId == wholeTarget) item.amount else -item.amount
                    Text(formatAmount(signed), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
