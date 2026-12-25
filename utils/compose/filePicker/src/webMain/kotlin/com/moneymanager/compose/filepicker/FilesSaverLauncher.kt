@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.compose.filepicker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toInt8Array
import kotlin.js.ExperimentalWasmJsInterop

@Composable
actual fun rememberFilesSaver(onResult: (saved: Boolean) -> Unit): FilesSaverLauncher {
    val result = rememberUpdatedState(onResult)
    return remember { FilesSaverLauncher { result.value(it) } }
}

// Where a download lands is the browser's choice, or the person's if it asks.
actual class FilesSaverLauncher(
    private val onResult: (Boolean) -> Unit,
) {
    actual fun launch(files: List<SavedFile>) {
        files.forEach { downloadBytes(it.name, it.bytes.toInt8Array()) }
        if (files.isNotEmpty()) onResult(true)
    }
}

@Suppress("UnusedParameter")
private fun downloadBytes(
    fileName: String,
    content: Int8Array,
): Unit =
    js(
        """{
        const url = URL.createObjectURL(new Blob([content], { type: "application/octet-stream" }));
        const link = document.createElement("a");
        link.href = url;
        link.download = fileName;
        link.click();
        setTimeout(() => URL.revokeObjectURL(url), 60000);
    }""",
    )
