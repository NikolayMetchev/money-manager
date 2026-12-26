package com.moneymanager.screens.database

import com.moneymanager.pages.database.CredentialsPages
import com.moneymanager.pages.database.DatabasePages
import com.moneymanager.pages.database.DatabasesPages
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.setup.SetupPage
import com.moneymanager.pages.setup.SetupRef
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens

/**
 * The device's file dialogs, which answer null when nothing was chosen. A front end without paths leaves them out, and so
 * what needs one.
 */
class DatabaseOutside(
    val chooseFile: (suspend () -> String?)? = null,
    /** Where to save, offering `suggested` as the file's name. */
    val chooseNew: (suspend (suggested: String) -> String?)? = null,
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
