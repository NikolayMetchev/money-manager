package com.moneymanager

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.Font
import java.awt.GraphicsEnvironment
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
        EventQueue.invokeLater { status.text = message }
    }

    override fun close() {
        val dispose = Runnable { window.dispose() }
        if (EventQueue.isDispatchThread()) dispose.run() else EventQueue.invokeAndWait(dispose)
    }

    companion object {
        fun show(
            title: String,
            message: String = "Preparing startup…",
        ): StartupSplash? {
            if (GraphicsEnvironment.isHeadless()) return null
            lateinit var splash: StartupSplash
            val show =
                Runnable {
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
                        JWindow().apply {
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
                            setLocationRelativeTo(null)
                            isVisible = true
                        }
                    splash = StartupSplash(window, status)
                }
            if (EventQueue.isDispatchThread()) show.run() else EventQueue.invokeAndWait(show)
            return splash
        }
    }
}
