package com.moneymanager.ui.screens.wizard

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.setup.CataloguePages
import com.moneymanager.presenter.setup.ConnectionPages
import com.moneymanager.presenter.setup.PlacePages
import com.moneymanager.presenter.setup.SharingPages

/** What the steps need: the pages of Set-up that each step is, and what the device says of itself. */
class WizardContent(
    val catalogue: CataloguePages,
    val places: PlacePages,
    val sources: SourcePages,
    val vault: CredentialVault,
    /** The currency of the device's country, such as `GBP`. */
    val currency: String?,
    val timeZone: String,
    /** Whether this device has folders that can be looked through. */
    val folders: Boolean = true,
    /** Null where there are no connections to make. */
    val connections: ConnectionPages? = null,
    /** Null where nothing can be shared. */
    val sharing: SharingPages? = null,
)
