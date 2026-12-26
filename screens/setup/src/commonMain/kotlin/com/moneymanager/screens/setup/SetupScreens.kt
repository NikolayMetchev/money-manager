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

/** The Set-up place: its list, people, assets, categories, locations, defaults and the app. */
class SetupScreens(
    private val pages: SetupPages,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.SET_UP) ({ HomePane(pages) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is SetupRef -> setupPage(ref.page)
            is PersonRef -> ({ PersonPane(pages, ref) })
            is AssetPageRef -> ({ AssetPane(pages, ref) })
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
            SetupPage.CONNECTIONS, SetupPage.FOLDERS -> null
        }
}
