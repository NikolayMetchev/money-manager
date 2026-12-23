package com.moneymanager.screens.sources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.pages.sources.ComparisonFilesRef
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.pages.sources.coveredDays
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Rule

/** The files of one comparison, apart from the statements. */
@Composable
internal fun PaneScope.ComparisonFilesPage(
    pages: SourcePages,
    ref: ComparisonFilesRef,
) {
    val result by read(pages, ref) { pages.list().sources.filter { it.comparison == ref.comparison } }
    ReadContent(result) { files ->
        DetailPage("Files of ${ref.comparison}", back = back) {
            items(files.size, { "file ${files[it].id}" }) { index ->
                val file = files[index]
                ListRow(
                    file.name,
                    about = coveredDays(file.firstDate, file.lastDate).orEmpty(),
                    chosen = chosen == SourceRef(file.id),
                    onClick = { open(SourceRef(file.id)) },
                )
                Rule()
            }
        }
    }
}
