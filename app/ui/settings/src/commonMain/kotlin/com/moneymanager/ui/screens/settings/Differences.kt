package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import com.moneymanager.strategycatalog.DifferingPart
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words

private const val LONGEST_VALUE = 120

/** What differs between two files, part by part, with what each side calls its own. */
@Composable
internal fun Differences(
    parts: List<DifferingPart>,
    here: String = "Here",
    there: String = "New",
) {
    parts.forEach { part ->
        Words(part.path, style = Theme.type.name)
        Remark("$here: ${shortened(part.here)}")
        Remark("$there: ${shortened(part.there)}")
    }
}

private fun shortened(value: String): String =
    when {
        value.isEmpty() -> "none"
        value.length > LONGEST_VALUE -> value.take(LONGEST_VALUE) + "…"
        else -> value
    }
