package com.moneymanager.compose.filepicker

import java.awt.Dialog
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.Window

/**
 * The app window a file dialog belongs to: the focused one, else any showing one. A dialog with no owner is a
 * top-level window of its own, which a tiling window manager (Hyprland) may place behind the app or on another
 * workspace while the modal dialog blocks the app; one with an owner is its transient child, kept above it.
 */
internal fun dialogOwner(): Window? =
    KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
        ?: Window.getWindows().firstOrNull { it.isShowing }

/** Runs [block] with an AWT file dialog owned by the app window, or by a throwaway frame when no frame or dialog shows. */
fun <T> withFileDialog(
    title: String,
    mode: Int,
    block: (FileDialog) -> T,
): T {
    val owner = dialogOwner()
    val throwaway = if (owner is Frame || owner is Dialog) null else Frame()
    val dialog =
        when (owner) {
            is Dialog -> FileDialog(owner, title, mode)
            is Frame -> FileDialog(owner, title, mode)
            else -> FileDialog(throwaway, title, mode)
        }
    try {
        return block(dialog)
    } finally {
        dialog.dispose()
        throwaway?.dispose()
    }
}
