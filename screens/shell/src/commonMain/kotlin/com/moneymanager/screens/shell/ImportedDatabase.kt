package com.moneymanager.screens.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.moneymanager.compose.filepicker.BinaryFilePickerResult
import com.moneymanager.compose.filepicker.rememberMultipleBinaryFilePicker
import com.moneymanager.core.db.LedgerStore
import com.moneymanager.pages.wizard.Places
import kotlinx.coroutines.CompletableDeferred

/**
 * Opening a file where the app keeps databases itself: the file that a person picks is copied in, and the answer is
 * where the copy is. Null when nothing was picked. A file that isn't a database of this app is refused with an error.
 */
@Composable
fun rememberDatabaseImport(
    store: LedgerStore,
    places: Places,
): suspend () -> String? {
    val picked = remember { Picked() }
    val picker = rememberMultipleBinaryFilePicker(listOf("*/*")) { files -> picked.got(files.firstOrNull()) }
    return remember(picker, store, places) {
        suspend {
            picked.wait { picker.launch() }?.let { file ->
                val location = places.locationFor(file.fileName.removeSuffix(".db"))
                store.replace(location, file.bytes)
                location
            }
        }
    }
}

private class Picked {
    private var waiting: CompletableDeferred<BinaryFilePickerResult?>? = null

    fun got(file: BinaryFilePickerResult?) {
        waiting?.complete(file)
    }

    suspend fun wait(ask: () -> Unit): BinaryFilePickerResult? {
        waiting?.complete(null)
        val answer = CompletableDeferred<BinaryFilePickerResult?>()
        waiting = answer
        ask()
        return answer.await()
    }
}
