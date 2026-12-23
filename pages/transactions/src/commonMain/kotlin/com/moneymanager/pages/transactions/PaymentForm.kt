package com.moneymanager.pages.transactions

/** An account as a form holds it: one that is there, or one that is typed and made with the save. */
sealed interface FormAccount {
    val name: String

    data class Known(
        val id: Long,
        override val name: String,
    ) : FormAccount

    data class Typed(
        override val name: String,
    ) : FormAccount
}

data class FormDetail(
    val name: String,
    val value: String,
)

/** What the form of a payment holds, as it was typed. */
data class PaymentForm(
    val date: String = "",
    /** Blank if only the date is known. */
    val time: String = "",
    val description: String = "",
    val from: FormAccount? = null,
    val to: FormAccount? = null,
    val amount: String = "",
    val asset: Long? = null,
    val category: Long? = null,
    val details: List<FormDetail> = emptyList(),
)

/** Why a form can't be saved, by the field that says it. */
data class FormProblems(
    val date: String? = null,
    val time: String? = null,
    val description: String? = null,
    val from: String? = null,
    val to: String? = null,
    val amount: String? = null,
    val asset: String? = null,
) {
    val none: Boolean get() = this == FormProblems()
}
