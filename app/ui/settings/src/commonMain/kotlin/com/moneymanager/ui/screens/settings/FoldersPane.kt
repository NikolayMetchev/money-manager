package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.compose.filepicker.rememberFolderPicker
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.FolderRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch

/** The folders that are looked through. A folder's page is the one in Sources. */
@Composable
internal fun PaneScope.FoldersPane(
    pages: SetupPages,
    diskFolders: Boolean = true,
) {
    var changed by rememberSaveable { mutableStateOf(0) }
    val result by readCached("settings.folders", pages, changed) { pages.folders() }
    val scope = rememberCoroutineScope()
    val folder =
        rememberFolderPicker { picked ->
            if (picked != null) {
                scope.launch {
                    pages.addFolder(picked.ref, picked.displayName)
                    changed++
                }
            }
        }
    ReadContent(result) { folders ->
        PageColumn {
            PageHeading("Folders", back = back)
            if (folders.isEmpty()) Empty("No folder is looked through. Files can also be added one at a time.")
            folders.forEach { row ->
                ListRow(
                    row.name,
                    about = row.place,
                    note = row.files,
                    chosen = chosen == FolderRef(row.id),
                    onClick = { open(FolderRef(row.id)) },
                )
            }
            if (diskFolders) TextAction(PageAction("Add a folder on this device", writes = true) { folder.launch() })
            TextAction(PageAction("Add a Google Drive folder, in Sources", writes = true) { goTo(Place.SOURCES) })
        }
    }
}
