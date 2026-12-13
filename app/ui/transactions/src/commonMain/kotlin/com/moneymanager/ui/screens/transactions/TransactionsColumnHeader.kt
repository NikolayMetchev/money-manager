package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.ui.util.ScreenSizeClass

/** The column headings above the transaction rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionsColumnHeader(screenSizeClass: ScreenSizeClass) {
    // A fixed font size keeps the headings consistent with each other.
    val headerStyle = MaterialTheme.typography.labelSmall
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Reconciliation column heading: blank; the per-row tick/cross icons are
        // self-explanatory via their tooltips.
        Spacer(modifier = Modifier.width(TransactionColumns.ICON_WIDTH))
        // Transaction type column heading: an icon whose tooltip legends the per-row icons.
        Box(modifier = Modifier.width(TransactionColumns.ICON_WIDTH), contentAlignment = Alignment.Center) {
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                tooltip = {
                    PlainTooltip {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Transaction type",
                                style = MaterialTheme.typography.labelMedium,
                            )
                            TransactionKind.entries.forEach { kind ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = kind.icon(),
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = kind.displayLabel(),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                },
                state = rememberTooltipState(),
            ) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = "Transaction type",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Text(
            text = "Date",
            style = headerStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(TransactionColumns.DATE_WEIGHT),
        )
        if (screenSizeClass != ScreenSizeClass.Compact) {
            Text(
                text = "Time",
                style = headerStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(TransactionColumns.TIME_WEIGHT),
            )
        }
        Text(
            text = "Account",
            style = headerStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(TransactionColumns.ACCOUNT_WEIGHT).padding(horizontal = TransactionColumns.CELL_PADDING),
        )
        Text(
            text = "Description",
            style = headerStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(TransactionColumns.DESCRIPTION_WEIGHT).padding(horizontal = TransactionColumns.CELL_PADDING),
        )
        Text(
            text = "Amount",
            style = headerStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(TransactionColumns.AMOUNT_WEIGHT),
        )
        Text(
            text = "Balance",
            style = headerStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(TransactionColumns.BALANCE_WEIGHT).padding(start = TransactionColumns.CELL_PADDING),
        )
        // The rows' action buttons
        Spacer(modifier = Modifier.width(TransactionColumns.ACTIONS_WIDTH))
    }
}
