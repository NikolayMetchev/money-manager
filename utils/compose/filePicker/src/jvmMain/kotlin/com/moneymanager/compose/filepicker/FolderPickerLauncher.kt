package com.moneymanager.compose.filepicker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.moneymanager.localsettings.KEY_LAST_DIRECTORY
import kotlinx.coroutines.launch
import java.awt.EventQueue
import javax.swing.JFileChooser

@Composable
actual fun rememberFolderPicker(onResult: (PickedFolder?) -> Unit): FolderPickerLauncher {
    val scope = rememberCoroutineScope()
    return remember(onResult) {
        FolderPickerLauncher(onResult = { picked -> scope.launch { onResult(picked) } })
    }
}

actual val manualFolderEntrySupported: Boolean = true

actual class FolderPickerLauncher(
    private val onResult: (PickedFolder?) -> Unit,
) {
    actual fun launch() {
        // A modal dialog shown from inside a coroutine re-enters Compose's dispatcher and crashes it.
        EventQueue.invokeLater {
            val chooser =
                JFileChooser().apply {
                    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                    dialogTitle = "Select a folder"
                    localSettings.getString(KEY_LAST_DIRECTORY)?.let { currentDirectory = java.io.File(it) }
                }
            val chosen =
                if (chooser.showOpenDialog(dialogOwner()) == JFileChooser.APPROVE_OPTION) {
                    chooser.selectedFile?.absolutePath
                } else {
                    null
                }
            chosen?.let { localSettings.putString(KEY_LAST_DIRECTORY, it) }
            onResult(chosen?.let { PickedFolder(ref = it, displayName = it) })
        }
    }
}
