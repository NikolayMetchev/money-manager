package com.moneymanager.dates

import kotlinx.datetime.Month

/** The English month name, such as `March`. */
fun monthName(month: Month): String = month.name.lowercase().replaceFirstChar { it.uppercase() }
