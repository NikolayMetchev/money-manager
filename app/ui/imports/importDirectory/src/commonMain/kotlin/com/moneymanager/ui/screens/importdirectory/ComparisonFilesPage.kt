package com.moneymanager.ui.screens.importdirectory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.presenter.imports.ComparisonFilesRef
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.coveredDays
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** The files of one comparison, apart from the statements. */
@Composable
internal fun PaneScope.ComparisonFilesPage(
    pages: SourcePages,
    ref: ComparisonFilesRef,
) {
    val result by readCached("sources.comparisonFiles", pages, ref) { pages.list().sources.filter { it.comparison == ref.comparison } }
    ReadContent(result) { files ->
        DetailPage("Files of ${ref.comparison}", back = back) {
            items(files.size, { "file ${files[it].id}" }) { index ->
                val file = files[index]
                ListRow(
                    file.displayName,
                    about = coveredDays(file.firstDate, file.lastDate).orEmpty(),
                    chosen = chosen == SourceRef(file.id),
                    onClick = { open(SourceRef(file.id)) },
                )
                Rule()
            }
        }
    }
}
