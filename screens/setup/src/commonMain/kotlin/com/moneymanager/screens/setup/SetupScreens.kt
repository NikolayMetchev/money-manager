package com.moneymanager.screens.setup

import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.setup.AssetPageRef
import com.moneymanager.pages.setup.CategoryRef
import com.moneymanager.pages.setup.LocationRef
import com.moneymanager.pages.setup.PersonRef
import com.moneymanager.pages.setup.SetupPage
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.pages.setup.SetupRef
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens
import com.moneymanager.screens.why.EntityEvidence

/** The Set-up place: its list, people, assets, categories, locations, defaults and the app. */
class SetupScreens(
    private val pages: SetupPages,
    private val evidence: EntityEvidence,
    /** Runs the wizard again. Null where there is none. */
    private val onWizard: (() -> Unit)? = null,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.SET_UP) ({ HomePane(pages, onWizard) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is SetupRef -> setupPage(ref.page)
            is PersonRef -> ({ PersonPane(pages, evidence, ref) })
            is AssetPageRef -> ({ AssetPane(pages, evidence, ref) })
            is CategoryRef -> ({ CategoryPane(pages, ref) })
            is LocationRef -> ({ LocationPane(pages, ref) })
            else -> null
        }

    private fun setupPage(page: SetupPage): PaneContent? =
        when (page) {
            SetupPage.PEOPLE -> ({ PeoplePane(pages) })
            SetupPage.ASSETS -> ({ AssetsPane(pages) })
            SetupPage.CATEGORIES -> ({ CategoriesPane(pages) })
            SetupPage.LOCATIONS -> ({ LocationsPane(pages) })
            SetupPage.DEFAULTS -> ({ DefaultsPane(pages) })
            SetupPage.APP -> ({ AppInfoPane(pages) })
            SetupPage.STRATEGIES -> ({ StrategiesPane(pages) })
            SetupPage.CATALOGUE -> pages.catalogue?.let { catalogue -> ({ CataloguePane(catalogue) }) }
            SetupPage.CONNECTIONS, SetupPage.FOLDERS -> null
        }
}
