package com.moneymanager.ui.screens.importdirectory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.ComparisonFilesRef
import com.moneymanager.presenter.imports.CoverageRef
import com.moneymanager.presenter.imports.FolderRef
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourceFilter
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.SourceRequestRef
import com.moneymanager.presenter.imports.SourceRowRef
import com.moneymanager.presenter.imports.TypingRef
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens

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
            is SourceRequestRef -> ({ RequestPage(pages, ref) })
            is SourceRowRef -> ({ SourcePageContent(pages, runs, SourceRef(ref.source), ref.at) })
            is FolderRef -> ({ FolderPageContent(pages, runs, ref) })
            is ComparisonFilesRef -> ({ ComparisonFilesPage(pages, ref) })
            is ReportRef -> ({ ReportPage(runs, vault) })
            is CoverageRef -> ({ CoveragePage(pages, runs, vault) })
            is TypingRef -> ({ TypingPage(pages, runs, ref) })
            else -> null
        }
}
