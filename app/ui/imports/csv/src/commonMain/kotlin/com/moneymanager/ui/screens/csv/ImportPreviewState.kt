package com.moneymanager.ui.screens.csv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.csvimporter.ImportPreparation

/** The import the chosen strategy would do: from the stored account mappings alone, and with the accounts picked here. */
internal class ImportPreviewState {
    var base by mutableStateOf<ImportPreparation?>(null)
    var current by mutableStateOf<ImportPreparation?>(null)
}
