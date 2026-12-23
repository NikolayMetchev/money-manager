package com.moneymanager.pages.frame

/** Someone that the app can be filtered by. */
data class PersonChoice(
    val id: Long,
    val name: String,
    val favourite: Boolean,
)
