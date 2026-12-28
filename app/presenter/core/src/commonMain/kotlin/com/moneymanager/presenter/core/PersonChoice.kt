package com.moneymanager.presenter.core

/** Someone that the app can be filtered by. */
data class PersonChoice(
    val id: Long,
    val name: String,
    val favourite: Boolean,
)
