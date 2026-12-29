package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.imports.DRIVE_ROOTS
import com.moneymanager.presenter.imports.DriveChoice
import com.moneymanager.presenter.imports.FolderPages
import com.moneymanager.presenter.imports.drivePath
import com.moneymanager.presenter.parts.PageAction
import kotlin.coroutines.cancellation.CancellationException

/** Browses Google Drive a level at a time until a person chooses a folder. */
@Composable
fun DriveFolderDialog(
    pages: FolderPages,
    title: String,
    dismiss: () -> Unit,
    choose: (DriveChoice) -> Unit,
) {
    var path by remember { mutableStateOf(emptyList<DriveChoice>()) }
    val current = path.lastOrNull()
    val inside by produceState<Result<List<DriveChoice>>?>(null, current) {
        value = null
        value =
            if (current == null) {
                Result.success(DRIVE_ROOTS)
            } else {
                runCatching { pages.driveFolders(current.id) }.also {
                    val failure = it.exceptionOrNull()
                    if (failure is CancellationException) throw failure
                }
            }
    }
    AppDialog(
        title,
        dismiss,
        buttons = {
            TextAction(PageAction("Cancel", run = dismiss))
            // What is shared with a person is no folder itself.
            if (current != null && current.id != DRIVE_ROOTS.last().id) {
                PrimaryButton(PageAction("Choose ${current.name}", writes = true) { choose(current.copy(name = drivePath(path))) })
            }
        },
    ) {
        if (current != null) {
            Words(drivePath(path))
            TextAction(PageAction("Up") { path = path.dropLast(1) })
        }
        val folders = inside
        when {
            folders == null -> {
                Words("Looking…")
            }

            folders.isFailure -> {
                Words(folders.exceptionOrNull()?.message ?: "Google Drive can't be reached")
            }

            else -> {
                val list = folders.getOrThrow()
                if (list.isEmpty()) Empty("No folders inside")
                for (folder in list) {
                    ListRow(folder.name, onClick = { path = path + folder })
                    Rule()
                }
            }
        }
    }
}
