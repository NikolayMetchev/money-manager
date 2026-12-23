package com.moneymanager.pages.sources

import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.PageAction

/** A report as it is shown: the same before and after. */
data class ReportView(
    val title: String,
    val subtitle: String,
    /** The sentence at the top. */
    val verdict: String,
    /** Whether something isn't normal. */
    val needs: Boolean,
    /** What a person has to say, or may, before it is added. */
    val questions: List<ReportQuestion> = emptyList(),
    val balances: List<BalanceLine> = emptyList(),
    /** What isn't normal comes first and is open. The rest is folded. */
    val sections: List<ReportSection> = emptyList(),
    val confirm: PageAction? = null,
    /** "Not now" before, "Close" after. */
    val dismiss: PageAction,
    val undo: PageAction? = null,
)

/** A question with its answers, such as which account a file is for. */
data class ReportQuestion(
    val title: String,
    val about: String,
    val answers: List<PageAction>,
)

data class BalanceLine(
    val account: String,
    val amount: Figure,
    /** Whether a statement agrees, or empty if none states a balance. */
    val says: String,
    val differs: Boolean = false,
)

data class ReportSection(
    val key: String,
    val title: String,
    val rows: List<ReportRow>,
    /** It isn't normal, so it isn't folded. */
    val standsOut: Boolean = false,
)

data class ReportRow(
    val text: String,
    val date: String = "",
    val about: String = "",
    val amounts: List<Figure> = emptyList(),
    val note: String = "",
    /** The payment it leads to, once it is saved. */
    val transaction: Long? = null,
    val source: Long? = null,
    val actions: List<PageAction> = emptyList(),
)
