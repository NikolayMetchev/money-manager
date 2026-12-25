package com.moneymanager.compose.filepicker

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.io.IOException

private const val ANY_TYPE = "application/octet-stream"

@Composable
actual fun rememberFilesSaver(onResult: (saved: Boolean) -> Unit): FilesSaverLauncher {
    val context = LocalContext.current
    val result = rememberUpdatedState(onResult)
    var waiting by remember { mutableStateOf(emptyList<SavedFile>()) }
    val one =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ANY_TYPE)) { uri: Uri? ->
            val file = waiting.singleOrNull()
            result.value(uri != null && file != null && write(context, uri, file.bytes))
            waiting = emptyList()
        }
    val folder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree: Uri? ->
            result.value(tree != null && waiting.map { create(context, tree, it) }.all { it })
            waiting = emptyList()
        }
    return remember(one, folder) {
        FilesSaverLauncher { files ->
            waiting = files
            if (files.size == 1) one.launch(files.single().name) else folder.launch(null)
        }
    }
}

actual class FilesSaverLauncher(
    private val start: (List<SavedFile>) -> Unit,
) {
    actual fun launch(files: List<SavedFile>) {
        if (files.isNotEmpty()) start(files)
    }
}

// The provider gives a second file of one name a number of its own.
private fun create(
    context: Context,
    tree: Uri,
    file: SavedFile,
): Boolean {
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val made =
        try {
            DocumentsContract.createDocument(context.contentResolver, parent, ANY_TYPE, file.name)
        } catch (_: IOException) {
            null
        }
    return made != null && write(context, made, file.bytes)
}

private fun write(
    context: Context,
    uri: Uri,
    bytes: ByteArray,
): Boolean =
    try {
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
    } catch (_: IOException) {
        false
    }
