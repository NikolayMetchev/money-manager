package com.moneymanager.ui.screens.settings

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.presenter.setup.ConnectionRef
import com.moneymanager.presenter.setup.LocationRef
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.setup.StrategyPageRef
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import com.moneymanager.ui.screens.why.EntityEvidence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** The Set-up place: its list and the pages that it leads to. */
class SetupScreens(
    private val pages: SetupPages,
    private val evidence: EntityEvidence,
    /** Runs the wizard again. Null where there is none. */
    private val onWizard: (() -> Unit)? = null,
    private val outside: SetupOutside? = null,
    /** Tells when what the list says of the device may have changed without anything being saved. */
    private val deviceChanges: Flow<Any> = emptyFlow(),
    private val runs: Runs? = null,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.SET_UP) ({ HomePane(pages, onWizard, deviceChanges) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is SetupRef -> setupPage(ref.page)
            is PersonRef -> ({ PersonPane(pages, evidence, ref, runs) })
            is AssetPageRef -> ({ AssetPane(pages, evidence, ref) })
            is CategoryRef -> ({ CategoryPane(pages, ref) })
            is LocationRef -> ({ LocationPane(pages, ref) })
            is StrategyPageRef -> ({ StrategyPane(pages, ref) })
            is ConnectionRef -> pages.connections?.let { connections -> ({ ConnectionPane(connections, outside, ref) }) }
            else -> null
        }

    private fun setupPage(page: SetupPage): PaneContent? =
        when (page) {
            SetupPage.PEOPLE -> ({ PeoplePane(pages, outside) })

            SetupPage.ASSETS -> ({ AssetsPane(pages) })

            SetupPage.CATEGORIES -> ({ CategoriesPane(pages) })

            SetupPage.LOCATIONS -> ({ LocationsPane(pages) })

            SetupPage.DEFAULTS -> ({ DefaultsPane(pages) })

            SetupPage.APP -> ({ AppInfoPane(pages) })

            SetupPage.STRATEGIES -> ({ StrategiesPane(pages) })

            SetupPage.CATALOGUE -> pages.catalogue?.let { catalogue -> ({ CataloguePane(catalogue, outside) }) }

            SetupPage.CONNECTIONS -> pages.connections?.let { connections -> ({ ConnectionsPane(connections) }) }

            SetupPage.FOLDERS -> ({ FoldersPane(pages, outside?.diskFolders != false) })

            // Drawn by the screens of the database, which the frame asks too.
            SetupPage.DATABASE, SetupPage.DATABASES, SetupPage.CREDENTIALS -> null
        }
}
