package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.pay.PayShare
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words

/** How much of the accent each share after the net is drawn with. */
private val SHADES = listOf(1f, 0.65f, 0.45f, 0.3f, 0.2f, 0.12f)

/** A bar of where the pay went, with what each share is under it. */
@Composable
internal fun SharesBar(
    shares: List<PayShare>,
    says: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (shares.isEmpty()) {
            Remark(says)
            return@Column
        }
        val accent = Theme.colours.accent
        Row(Modifier.fillMaxWidth().height(14.dp), Arrangement.spacedBy(1.dp)) {
            for ([index, share] in shares.withIndex()) {
                // Only for drawing, so it needn't be exact.
                val weight = share.size.toString().toFloat()
                Box(Modifier.weight(weight).height(14.dp).background(accent.copy(alpha = SHADES[index % SHADES.size])))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for ([index, share] in shares.withIndex()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(9.dp).background(accent.copy(alpha = SHADES[index % SHADES.size])))
                    Words(share.name, style = Theme.type.small)
                    AmountText(share.amount, style = Theme.type.small)
                }
            }
        }
        if (says.isNotEmpty()) Words(says, style = Theme.type.small, color = Theme.colours.quiet)
    }
}
