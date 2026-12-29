package com.moneymanager.presenter.imports

import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.session.RulesReview

suspend fun RulesReview.rulesReport(
    blocked: String?,
    accept: () -> Unit,
    dismiss: () -> Unit,
): ReportView =
    reportView(
        ReportKind.MATCHING_RULES,
        report,
        saved = false,
        context = reportContext(ledger.database),
        confirm = PageAction("Accept", enabled = blocked == null, run = accept),
        dismiss = PageAction("Not now", run = dismiss),
    ).copy(
        verdict = blocked ?: "Review how the updated matching rules would change this database.",
    )
