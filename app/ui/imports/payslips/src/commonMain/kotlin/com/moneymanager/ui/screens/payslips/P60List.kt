package com.moneymanager.ui.screens.payslips

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moneymanager.reconciliation.EmploymentP60s
import com.moneymanager.reconciliation.P60Figure
import com.moneymanager.reconciliation.P60Status
import com.moneymanager.reconciliation.TaxYearP60
import com.moneymanager.ui.util.formatAmount

/** The key a tax year is selected and remembered by. */
internal val TaxYearP60.selectionKey: String get() = "$employment|p60|$taxYear"

/** How a tax year's P60 stands, as the dot and pill of the payslips say it. */
internal val TaxYearP60.rowStatus: PayslipStatus
    get() =
        when (status) {
            P60Status.MATCHES -> PayslipStatus.SETTLED
            P60Status.DIFFERS -> PayslipStatus.PROBLEM
            P60Status.NO_PAYSLIPS, P60Status.NO_P60 -> PayslipStatus.UNMATCHED
        }

internal val TaxYearP60.statusLabel: String
    get() =
        when (status) {
            P60Status.MATCHES -> "Matches payslips"
            P60Status.DIFFERS -> "Differs from payslips"
            P60Status.NO_PAYSLIPS -> "No payslips"
            P60Status.NO_P60 -> "No P60"
        }

/**
 * One employment in the list: a header that folds it, then its tax years, newest first. With [toCheckOnly], the years
 * whose P60 matches their payslips are left out, except the selected one, so what the detail shows is always in the list.
 */
internal fun LazyListScope.p60Branch(
    employment: EmploymentP60s,
    expanded: MutableMap<String, Boolean>,
    toCheckOnly: Boolean,
    selectedKey: String,
    onSelect: (String) -> Unit,
) {
    val open = expanded[employment.employment] ?: true
    item(key = "p60-employment|${employment.employment}") {
        P60EmploymentHeader(employment, open) { expanded[employment.employment] = !open }
    }
    if (!open) return
    val shown =
        employment.years.sortedByDescending { it.taxYear }.filter { !toCheckOnly || it.needsAttention || it.selectionKey == selectedKey }
    items(shown, key = { it.selectionKey }) { year ->
        P60Row(year, chosen = year.selectionKey == selectedKey) { onSelect(year.selectionKey) }
    }
}

@Composable
private fun P60EmploymentHeader(
    employment: EmploymentP60s,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val turn by animateFloatAsState(if (open) 90f else 0f)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onToggle)
                .padding(horizontal = 8.dp, vertical = 10.dp)
                .testTag("p60-employment"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "›",
            modifier = Modifier.width(20.dp).rotate(turn),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                employerOf(employment.employment),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val count = employment.years.count { it.p60.isNotEmpty() }
            Text(
                listOfNotNull(
                    employeeNumberOf(employment.employment)?.let { "Employee #$it" },
                    "$count P60" + if (count == 1) "" else "s",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val attention = employment.needsAttention
        if (attention > 0) {
            Pill("$attention to check", toneOf(PayslipStatus.PROBLEM), modifier = Modifier.padding(start = 8.dp))
        } else {
            Pill("All clear", toneOf(PayslipStatus.SETTLED), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun P60Row(
    year: TaxYearP60,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tone = toneOf(year.rowStatus)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 1.dp, bottom = 1.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (chosen) colors.secondaryContainer else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("p60-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(16.dp), contentAlignment = Alignment.CenterStart) { Dot(tone.content) }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "Tax year ${taxYearLabel(year.taxYear)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
            val count = year.payslips.size
            Text(
                "$count payslip" + if (count == 1) "" else "s",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                year.figures.firstOrNull { it.figure == P60Figure.PAY }?.let { check -> (check.p60 ?: check.payslips)?.let(::formatAmount) }
                    ?: "—",
                style = MaterialTheme.typography.bodyMedium.tabular(),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                year.statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = tone.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
