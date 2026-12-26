package com.moneymanager.compose.filepicker

import androidx.compose.runtime.Composable

/**
 * Saves files where a person says: one as a file that they name, several into a folder that they choose. In the browser
 * each is a download. [onResult] is told whether they were saved, which isn't so if the person chose nothing.
 */
@Composable
expect fun rememberFilesSaver(onResult: (saved: Boolean) -> Unit): FilesSaverLauncher

expect class FilesSaverLauncher {
    fun launch(files: List<SavedFile>)
}
