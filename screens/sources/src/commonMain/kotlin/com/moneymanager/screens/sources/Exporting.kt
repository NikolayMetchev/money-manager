package com.moneymanager.screens.sources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.moneymanager.compose.filepicker.SavedFile
import com.moneymanager.compose.filepicker.rememberFilesSaver
import com.moneymanager.pages.sources.SourcePages
import kotlinx.coroutines.launch

/** Saves sources as files where a person says. A locked database can be exported from too. */
@Composable
internal fun rememberExport(pages: SourcePages): (List<Long>) -> Unit {
    val saver = rememberFilesSaver {}
    val scope = rememberCoroutineScope()
    return { sources ->
        scope.launch { saver.launch(pages.exported(sources).map { SavedFile(it.name, it.bytes) }) }
    }
}
