package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.reconciliation.PayPeriod
import com.moneymanager.reconciliation.Payslip
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.format
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding

/** How a payslip, or the gap where one should be, stands: what its dot and pill say. */
internal enum class PayslipStatus {
    /** Its net pay is matched to the bank's record and it adds up. */
    SETTLED,

    /** Imported, but its net pay isn't matched to a bank record yet. */
    UNMATCHED,

    /** Something a person must fix: a missing payslip, a payment no payslip explains, or one that doesn't add up. */
    PROBLEM,
}

internal val Payslip.status: PayslipStatus
    get() =
        when {
            imbalance?.isZero() == false -> PayslipStatus.PROBLEM
            runningTotalsNeedAttention -> PayslipStatus.PROBLEM
            mismatchedPayment != null -> PayslipStatus.PROBLEM
            net != null && !netMatched -> PayslipStatus.UNMATCHED
            else -> PayslipStatus.SETTLED
        }

/** A foreground colour for [status], and the soft background a pill of it sits on. */
internal data class Tone(
    val content: Color,
    val container: Color,
)

// Material 3 has no "success" or "warning" role, so these two are chosen per light or dark scheme to sit beside it.
@Composable
@ReadOnlyComposable
internal fun toneOf(status: PayslipStatus): Tone {
    val dark = MaterialTheme.colorScheme.surface.luminance() < HALF
    return when (status) {
        PayslipStatus.SETTLED -> {
            if (dark) Tone(Color(0xFF8FD6A1), Color(0xFF1E3B27)) else Tone(Color(0xFF1B6E36), Color(0xFFDCF2E1))
        }

        PayslipStatus.UNMATCHED -> {
            if (dark) Tone(Color(0xFFF2C46D), Color(0xFF3F3014)) else Tone(Color(0xFF8A5A00), Color(0xFFFBEBC8))
        }

        PayslipStatus.PROBLEM -> {
            Tone(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.errorContainer)
        }
    }
}

private const val HALF = 0.5f

/** A small filled dot, the status marker the list and the breakdown legend share. */
@Composable
internal fun Dot(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp,
) {
    Box(modifier.size(size).background(color, CircleShape))
}

/** A rounded label on a soft background: a status, a count, a period. */
@Composable
internal fun Pill(
    text: String,
    tone: Tone,
    modifier: Modifier = Modifier,
    dot: Boolean = false,
) {
    Row(
        modifier =
            modifier
                .background(tone.container, RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot) Dot(tone.content, size = 6.dp)
        Text(text, style = MaterialTheme.typography.labelMedium, color = tone.content, maxLines = 1)
    }
}

/** The small capitals over a heading that say what kind of thing it is. */
@Composable
internal fun Overline(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
        color = color,
    )
}

/** Amounts line up digit under digit. */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private val DAY_MONTH_YEAR =
    LocalDate.Format {
        day(Padding.NONE)
        chars(" ")
        monthName(MonthNames.ENGLISH_ABBREVIATED)
        chars(" ")
        year()
    }

/** "14 Jun 2024": a pay day as people write it. */
internal fun LocalDate.display(): String = format(DAY_MONTH_YEAR)

/** The UK tax year [date] falls in, as "2024/25": they start on 6 April. */
internal fun taxYearOf(date: LocalDate): String =
    taxYearLabel(if (date < LocalDate(date.year, Month.APRIL, TAX_YEAR_START_DAY)) date.year - 1 else date.year)

internal fun taxYearLabel(startYear: Int): String = "$startYear/${(startYear + 1).toString().takeLast(2)}"

internal val PayPeriod.taxYearLabel: String get() = taxYearLabel(taxYear)

private const val TAX_YEAR_START_DAY = 6

internal fun employerOf(employment: String): String = splitEmployment(employment).first

internal fun employeeNumberOf(employment: String): String? = splitEmployment(employment).second.takeIf { it.isNotEmpty() }

private val MONTH_YEAR =
    LocalDate.Format {
        monthName(MonthNames.ENGLISH_ABBREVIATED)
        chars(" ")
        year()
    }

private val MONTH =
    LocalDate.Format {
        monthName(MonthNames.ENGLISH_ABBREVIATED)
    }

/** "Jun – Sep 2024", "Nov 2024 – Feb 2025" or "Jun 2024": the months [from] to [to] span. */
internal fun monthSpan(
    from: LocalDate,
    to: LocalDate,
): String =
    when {
        from.year == to.year && from.month == to.month -> from.format(MONTH_YEAR)
        from.year == to.year -> "${from.format(MONTH)} – ${to.format(MONTH_YEAR)}"
        else -> "${from.format(MONTH_YEAR)} – ${to.format(MONTH_YEAR)}"
    }
