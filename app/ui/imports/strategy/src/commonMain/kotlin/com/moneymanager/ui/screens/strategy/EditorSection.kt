package com.moneymanager.ui.screens.strategy

import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.presenter.strategy.EditorState

/** The sections of the editor, as far as a strategy has them. */
internal enum class EditorSection(
    val title: String,
) {
    WHICH_FILES("Which files"),
    SERVER("Server"),
    REQUESTS("Requests"),
    TEXT("Text"),
    QUERY("Query"),
    RULES("Rules"),
    ORDER("Lines order"),
    ABOUT("About"),
}

internal fun EditorState.sections(): List<EditorSection> {
    val strategy = draft ?: return emptyList()
    val kind = strategy.recognise?.kind
    return EditorSection.entries.filter {
        when (it) {
            EditorSection.WHICH_FILES -> kind != null
            EditorSection.SERVER, EditorSection.REQUESTS -> strategy.api != null
            EditorSection.TEXT -> kind == FileKind.PDF || strategy.text.isNotEmpty() || !reading?.lines.isNullOrEmpty()
            EditorSection.QUERY -> kind == FileKind.SQLITE
            EditorSection.RULES -> strategy.api == null
            else -> true
        }
    }
}
