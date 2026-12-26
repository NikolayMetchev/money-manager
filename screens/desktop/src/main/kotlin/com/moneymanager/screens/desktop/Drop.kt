package com.moneymanager.screens.desktop

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.files.readBytes
import com.moneymanager.screens.parts.offered
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import java.io.File
import java.net.URI

/** The files among what was dropped, as they are now. A folder that is dropped is added in Set-up, not here. */
internal suspend fun droppedFiles(addresses: List<String>): List<SourceFile> =
    withContext(ioDispatcher) {
        addresses.mapNotNull { address ->
            val file = File(URI(address))
            // One that can't be opened never stops the others.
            runCatchingCancellable { if (file.isFile) SourceFile(file.name, readBytes(Path(file.path))) else null }.getOrNull()
        }
    }

/** Takes files that are dropped, and hands them to [add]. Nothing is taken while nothing can be written. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun fileDrops(add: (List<SourceFile>) -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val added = rememberUpdatedState(add)
    val writable = rememberUpdatedState(offered(writes = true))
    val target =
        remember {
            object : DragAndDropTarget {
                override fun onDrop(event: DragAndDropEvent): Boolean {
                    val data = event.dragData() as? DragData.FilesList ?: return false
                    val addresses = data.readFiles()
                    scope.launch {
                        val files = droppedFiles(addresses)
                        if (files.isNotEmpty()) added.value(files)
                    }
                    return true
                }
            }
        }
    return Modifier.dragAndDropTarget({ writable.value }, target)
}
