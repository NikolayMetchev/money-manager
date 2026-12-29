package com.moneymanager.session

import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importer.RulesOpening
import kotlinx.coroutines.CoroutineScope

const val REVIEW_RULES = "Money Manager works some transactions out differently now. Accept its report first."
const val UPDATE_APP = "Update Money Manager. A newer version changed this database."

/** What the session records when it works a ledger out again. */
class RulesCheck(
    internal val scope: CoroutineScope,
    internal val stamp: () -> ChangeStamp,
    internal val appVersion: String = GeneratedVersion.VERSION,
)

/** The report awaiting acceptance for this open ledger. */
class RulesReview internal constructor(
    val ledger: Ledger,
    internal val opening: RulesOpening.Improved,
) {
    val report get() = opening.report
}
