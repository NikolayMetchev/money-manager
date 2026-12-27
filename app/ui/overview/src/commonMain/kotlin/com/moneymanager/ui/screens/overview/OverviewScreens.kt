package com.moneymanager.ui.screens.overview

import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.overview.OverviewPages
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens

/** The overview, the place the app starts with. [folders] says whether this device has folders to look through. */
class OverviewScreens(
    private val pages: OverviewPages,
    private val runs: Runs,
    private val folders: Boolean = true,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.OVERVIEW) ({ OverviewPane(pages, runs, folders) }) else null
}
