package com.moneymanager.ui.screens.payslips

import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransferId

/**
 * The PDF an imported payslip or P60 came from, when its file is a real one: editing it opens the PDF beside the form and
 * records the edit against that file ([importId]) rather than as a separate typed document. [own] is every transfer
 * the document booked, which is all the file may hold for it to be edited that way.
 */
class PdfEditTarget(
    val importId: CsvImportId,
    val own: Set<TransferId>,
)
