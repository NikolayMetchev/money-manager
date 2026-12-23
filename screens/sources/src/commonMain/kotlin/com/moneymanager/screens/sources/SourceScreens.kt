package com.moneymanager.screens.sources

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.sources.CoverageRef
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens

/** The list of sources, the page of one, and the report of what is being added. */
class SourceScreens(
    private val pages: SourcePages,
    private val runs: Runs,
    private val vault: CredentialVault,
    /** Whether this device has folders that can be looked through. */
    private val folders: Boolean = true,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.SOURCES) ({ SourceListPage(pages, runs, vault, folders) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is SourceRef -> ({ SourcePageContent(pages, runs, ref) })
            is ReportRef -> ({ ReportPage(runs, vault) })
            is CoverageRef -> ({ CoveragePage(pages, runs, vault) })
            else -> null
        }
}
