package com.moneymanager.screens.overview

import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.overview.OverviewPages
import com.moneymanager.pages.sources.Runs
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens

/** The overview, the place the app starts with. [folders] says whether this device has folders to look through. */
class OverviewScreens(
    private val pages: OverviewPages,
    private val runs: Runs,
    private val folders: Boolean = true,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.OVERVIEW) ({ OverviewPane(pages, runs, folders) }) else null
}
