package com.moneymanager.screens.sources

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.sources.ComparisonFilesRef
import com.moneymanager.pages.sources.CoverageRef
import com.moneymanager.pages.sources.FolderRef
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourceFilter
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.pages.sources.SourceRowRef
import com.moneymanager.pages.sources.TypingRef
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens

/** The list of sources, the page of one, and the report of what is being added. */
class SourceScreens(
    private val pages: SourcePages,
    private val runs: Runs,
    private val vault: CredentialVault,
    /** Whether this device has folders that can be looked through. */
    private val folders: Boolean = true,
    /** What narrowed the list last time. */
    remembered: SourceFilter = SourceFilter(),
    private val remember: (SourceFilter) -> Unit = {},
) : Screens {
    private var filter by mutableStateOf(remembered)

    private fun narrow(to: SourceFilter) {
        filter = to
        remember(to)
    }

    override fun list(place: Place): PaneContent? =
        if (place == Place.SOURCES) ({ SourceListPage(pages, runs, vault, folders, filter, ::narrow) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is SourceRef -> ({ SourcePageContent(pages, runs, ref) })
            is SourceRowRef -> ({ SourcePageContent(pages, runs, SourceRef(ref.source), ref.at) })
            is FolderRef -> ({ FolderPageContent(pages, runs, ref) })
            is ComparisonFilesRef -> ({ ComparisonFilesPage(pages, ref) })
            is ReportRef -> ({ ReportPage(runs, vault) })
            is CoverageRef -> ({ CoveragePage(pages, runs, vault) })
            is TypingRef -> ({ TypingPage(pages, runs, ref) })
            else -> null
        }
}
