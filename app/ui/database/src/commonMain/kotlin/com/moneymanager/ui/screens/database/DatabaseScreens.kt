package com.moneymanager.ui.screens.database

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.database.CredentialsPages
import com.moneymanager.presenter.database.DatabasePages
import com.moneymanager.presenter.database.DatabasesPages
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens

/**
 * The device's file dialogs, which answer null when nothing was chosen. A front end without paths leaves them out, and so
 * what needs one.
 */
class DatabaseOutside(
    val chooseFile: (suspend () -> String?)? = null,
    /** Where to save, offering `suggested` as the file's name. */
    val chooseNew: (suspend (suggested: String) -> String?)? = null,
    /** Which credentials file to use instead. Where the app keeps the one there is, it is left out. */
    val chooseVault: (suspend () -> String?)? = null,
    /** Whether where a file is means anything to a person. Not where the app keeps its files to itself. */
    val showsPaths: Boolean = true,
)

/** The pages of the database, the databases and the credentials file, which Set-up's list leads to. */
class DatabaseScreens(
    private val database: DatabasePages,
    private val databases: DatabasesPages,
    private val credentials: CredentialsPages,
    private val outside: DatabaseOutside = DatabaseOutside(),
) : Screens {
    override fun page(ref: PageRef): PaneContent? =
        when ((ref as? SetupRef)?.page) {
            SetupPage.DATABASE -> ({ DatabasePane(database, credentials.vault, outside) })
            SetupPage.DATABASES -> ({ DatabasesPane(databases, database.cloud, credentials.vault, outside) })
            SetupPage.CREDENTIALS -> ({ CredentialsPane(credentials, outside) })
            else -> null
        }
}
