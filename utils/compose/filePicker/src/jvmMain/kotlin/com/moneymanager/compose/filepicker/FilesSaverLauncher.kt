package com.moneymanager.compose.filepicker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.moneymanager.files.freeName
import com.moneymanager.localsettings.KEY_LAST_DIRECTORY
import java.awt.EventQueue
import java.awt.FileDialog
import java.io.File
import java.io.IOException
import javax.swing.JFileChooser

@Composable
actual fun rememberFilesSaver(onResult: (saved: Boolean) -> Unit): FilesSaverLauncher {
    val result = rememberUpdatedState(onResult)
    return remember { FilesSaverLauncher { result.value(it) } }
}

actual class FilesSaverLauncher(
    private val onResult: (Boolean) -> Unit,
) {
    actual fun launch(files: List<SavedFile>) {
        if (files.isEmpty()) return
        // A modal dialog shown from inside a coroutine re-enters Compose's dispatcher and crashes it.
        EventQueue.invokeLater { onResult(if (files.size == 1) saveOne(files.single()) else saveAll(files)) }
    }

    private fun saveOne(file: SavedFile): Boolean =
        withFileDialog("Save file", FileDialog.SAVE) { dialog ->
            dialog.file = file.name
            localSettings.getString(KEY_LAST_DIRECTORY)?.let { dialog.directory = it }
            dialog.isVisible = true
            val directory = dialog.directory
            val name = dialog.file
            if (directory == null || name == null) {
                false
            } else {
                localSettings.putString(KEY_LAST_DIRECTORY, directory)
                write(File(directory, name), file.bytes)
            }
        }

    private fun saveAll(files: List<SavedFile>): Boolean {
        val chooser =
            JFileChooser().apply {
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                dialogTitle = "Save ${files.size} files into a folder"
                localSettings.getString(KEY_LAST_DIRECTORY)?.let { currentDirectory = File(it) }
            }
        if (chooser.showSaveDialog(dialogOwner()) != JFileChooser.APPROVE_OPTION) return false
        val folder = chooser.selectedFile ?: return false
        localSettings.putString(KEY_LAST_DIRECTORY, folder.absolutePath)
        return files.map { write(File(folder, freeName(it.name) { name -> File(folder, name).exists() }), it.bytes) }.all { it }
    }

    private fun write(
        file: File,
        bytes: ByteArray,
    ): Boolean =
        try {
            file.writeBytes(bytes)
            true
        } catch (_: IOException) {
            false
        }
}
