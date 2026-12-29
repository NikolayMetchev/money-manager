package com.moneymanager.importdirectory

import com.moneymanager.csvimporter.done
import com.moneymanager.csvimporter.says
import com.moneymanager.pdf.PdfReadStep
import com.moneymanager.tasks.TaskScope

/**
 * Says on this task what reading the file [name], the [index]th (from 0) of [total], is doing, after [counted]. The bar
 * moves through the file's own share of it.
 */
internal fun TaskScope.reportingSteps(
    counted: String,
    name: String,
    index: Int,
    total: Int,
): suspend (PdfReadStep) -> Unit = { step -> report("$counted · $name: ${step.says()}", (index + step.done) / total) }
