package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.imports.FolderPages
import com.moneymanager.presenter.parts.PageAction
import kotlinx.coroutines.launch

@Composable
fun AddDriveFolderAction(
    folders: FolderPages,
    added: () -> Unit,
) {
    if (!folders.drive) return
    val scope = rememberCoroutineScope()
    var browsing by rememberSaveable { mutableStateOf(false) }
    TextAction(PageAction("Add a Google Drive folder…", writes = true) { browsing = true })
    if (browsing) {
        DriveFolderDialog(folders, "Which folder of Google Drive?", { browsing = false }) { chosen ->
            browsing = false
            scope.launch {
                folders.addDrive(chosen)
                added()
            }
        }
    }
}
