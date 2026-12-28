package com.moneymanager.ui.screens.strategy

import androidx.compose.runtime.compositionLocalOf
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.presenter.strategy.FormatAdvice
import com.moneymanager.presenter.strategy.ValueKind

/** What the form of one rule knows of the sample and its columns. Without a sample, only the names are known. */
internal class Editing(
    /** What a `{` can name. */
    val names: List<String> = emptyList(),
    /** What a value gives on the chosen row, in words. */
    val given: (Value, ValueKind) -> String? = { _, _ -> null },
    /** What a value reads on the chosen row. */
    val read: (Value) -> String? = { null },
    val advice: (Value.Time) -> FormatAdvice? = { null },
    val holds: (List<Condition>) -> String? = { null },
    /** What a `{` names: a column of a file, or a field of an item. */
    val noun: String = "column",
)

internal val LocalEditing = compositionLocalOf { Editing() }
