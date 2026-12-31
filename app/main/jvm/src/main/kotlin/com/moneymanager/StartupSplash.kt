package com.moneymanager

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.database.Ledger
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.Font
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Window
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.JWindow
import javax.swing.SwingConstants

/** Uses Swing so the splash can paint while the ledger and Compose are still starting. */
internal class StartupSplash private constructor(
    private val window: JWindow,
    private val status: JLabel,
) : AutoCloseable {
    fun showStatus(message: String) {
        if (EventQueue.isDispatchThread()) {
            status.text = message
            // Compose starts on this thread too. Paint the update before its next startup step can block Swing.
            status.paintImmediately(status.visibleRect)
        } else {
            EventQueue.invokeLater { status.text = message }
        }
    }

    override fun close() {
        val dispose = Runnable { window.dispose() }
        if (EventQueue.isDispatchThread()) dispose.run() else EventQueue.invokeAndWait(dispose)
    }

    companion object {
        fun show(
            title: String,
            message: String = "Preparing startup…",
            display: GraphicsConfiguration? = null,
        ): StartupSplash? {
            if (GraphicsEnvironment.isHeadless()) return null
            lateinit var splash: StartupSplash
            val show =
                Runnable {
                    val configuration =
                        display ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
                    val heading =
                        JLabel(title, SwingConstants.CENTER).apply {
                            font = font.deriveFont(Font.BOLD, 22f)
                        }
                    val progress =
                        JProgressBar().apply {
                            preferredSize = Dimension(400, 8)
                            isIndeterminate = true
                            accessibleContext.accessibleName = "Starting Money Manager"
                        }
                    val status = JLabel(message, SwingConstants.CENTER)
                    val window =
                        JWindow(configuration).apply {
                            focusableWindowState = false
                            isAlwaysOnTop = true
                            contentPane =
                                JPanel(BorderLayout(0, 24)).apply {
                                    border = BorderFactory.createEmptyBorder(32, 40, 32, 40)
                                    add(heading, BorderLayout.CENTER)
                                    add(
                                        JPanel(BorderLayout(0, 10)).apply {
                                            add(status, BorderLayout.CENTER)
                                            add(progress, BorderLayout.SOUTH)
                                        },
                                        BorderLayout.SOUTH,
                                    )
                                }
                            pack()
                            val screen = configuration.bounds
                            setLocation(screen.x + (screen.width - width) / 2, screen.y + (screen.height - height) / 2)
                            isVisible = true
                        }
                    splash = StartupSplash(window, status)
                }
            if (EventQueue.isDispatchThread()) show.run() else EventQueue.invokeAndWait(show)
            return splash
        }
    }
}

/** Hands the splash off to the new window, or back to the old one when opening fails. */
internal class DatabaseSwitchSplash {
    var window: Window? = null

    var opening by mutableStateOf(false)
        private set

    private var splash: StartupSplash? = null
    private var ready: Ledger? = null

    fun show(current: () -> Ledger?): AutoCloseable? {
        if (GraphicsEnvironment.isHeadless()) return null
        val previous = current()
        var previousWindow: Window? = null
        onEventThread {
            previousWindow = window
            val display = previousWindow?.graphicsConfiguration
            previousWindow?.isVisible = false
            splash = StartupSplash.show(TITLE, "Opening database…", display)
            opening = true
        }
        return AutoCloseable {
            onEventThread {
                opening = false
                val ledger = current()
                if (ledger === previous) previousWindow?.isVisible = true
                if (ledger === previous || ledger === ready) close()
            }
        }
    }

    fun ready(ledger: Ledger?) {
        ready = ledger
        if (!opening) close()
    }

    fun showStatus(message: String) {
        splash?.showStatus(message)
    }

    private fun close() {
        splash?.close()
        splash = null
    }

    private fun onEventThread(action: () -> Unit) {
        if (EventQueue.isDispatchThread()) action() else EventQueue.invokeAndWait(action)
    }
}
