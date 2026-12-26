package com.moneymanager.screens.cli

import com.github.ajalt.mordant.terminal.Terminal
import com.moneymanager.files.isRegularFile
import com.moneymanager.files.readText
import com.moneymanager.terminal.Prompter
import com.moneymanager.terminal.StderrRegion
import kotlinx.io.files.Path

private const val HOSTNAME_FILE = "/etc/hostname"

/**
 * What a person is told besides the result, and asked. It all goes through stderr, so stdout stays the result even when
 * a question is answered. Secrets come from the environment, stdin or a prompt without echo, and are never written.
 */
internal class Console(
    private val terminal: Terminal,
    private val readEnvvar: (String) -> String?,
    /** `--vault-password-stdin`: the first line of stdin is the password, so stdin isn't a person. */
    private val vaultPasswordFromStdin: Boolean,
    private val quiet: Boolean,
    private val stderr: StderrRegion,
) : Prompter {
    private val stdinPassword: String? by lazy {
        stderr.paused { terminal.readLineOrNull(hideInput = true) }?.trimEnd('\r', '\n')?.takeIf { it.isNotEmpty() }
    }

    override val interactive: Boolean get() = !vaultPasswordFromStdin && terminal.terminalInfo.inputInteractive

    /** A message the person must see, even with `--quiet`. */
    override fun error(message: String) = stderr.printAbove("$message\n")

    override fun warn(message: String) {
        if (!quiet) error(message)
    }

    /** The password of the credentials file that was given up front, or null. */
    fun suppliedVaultPassword(): String? =
        if (vaultPasswordFromStdin) stdinPassword else readEnvvar(VAULT_PASSWORD_ENV)?.takeIf { it.isNotEmpty() }

    /** The password of the copy in the cloud from [CLOUD_PASSWORD_ENV], never asking. */
    fun suppliedCloudPassword(): String? = readEnvvar(CLOUD_PASSWORD_ENV)?.takeIf { it.isNotEmpty() }

    /** What this computer is called, unless a person named it in the app. Windows and some shells say, and Linux has a file. */
    fun computersName(): String =
        listOf("COMPUTERNAME", "HOSTNAME").firstNotNullOfOrNull { readEnvvar(it)?.takeIf(String::isNotBlank) }
            ?: Path(HOSTNAME_FILE).takeIf(::isRegularFile)?.let { readText(it).trim() }?.takeIf { it.isNotEmpty() }
            ?: "A computer"

    override suspend fun secret(label: String): String? = ask(label, hideInput = true)?.takeIf { it.isNotEmpty() }

    override suspend fun text(
        label: String,
        default: String,
    ): String? = ask("$label [$default]", hideInput = false)?.trim()?.ifEmpty { default }

    override suspend fun confirm(
        label: String,
        default: Boolean,
    ): Boolean {
        repeat(MAX_ATTEMPTS) {
            val answer = ask("$label [${if (default) "Y/n" else "y/N"}]", hideInput = false)?.trim()?.lowercase() ?: return default
            when (answer) {
                "" -> return default
                "y", "yes" -> return true
                "n", "no" -> return false
            }
            error("Please answer y or n.")
        }
        return default
    }

    private fun ask(
        label: String,
        hideInput: Boolean,
    ): String? =
        stderr.paused {
            stderr.printAbove("$label: ")
            val line = terminal.readLineOrNull(hideInput)
            // A hidden read swallows the newline the person typed.
            if (hideInput) stderr.printAbove("\n")
            line
        }

    companion object {
        const val VAULT_PASSWORD_ENV = "MM_VAULT_PASSWORD"
        const val CLOUD_PASSWORD_ENV = "MM_REMOTE_PASSWORD"
        const val MAX_ATTEMPTS = 3
    }
}
