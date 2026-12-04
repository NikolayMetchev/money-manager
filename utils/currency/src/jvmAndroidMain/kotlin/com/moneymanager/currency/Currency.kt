@file:Suppress("UnusedPrivateProperty") // False positive: javaCurrency and formatter are used

package com.moneymanager.currency

import com.moneymanager.bigdecimal.BigDecimal
import java.text.NumberFormat
import java.util.Locale
import java.util.Currency as JavaCurrency

actual class Currency actual constructor(
    actual val code: String,
    @Suppress("UnusedParameter") fractionDigits: Int?,
) {
    private val javaCurrency: JavaCurrency = JavaCurrency.getInstance(code)
    private val formatter: NumberFormat =
        NumberFormat.getCurrencyInstance(Locale.getDefault(Locale.Category.FORMAT)).apply {
            currency = javaCurrency
        }

    // Detekt cannot resolve the NumberFormat call when it analyzes the expect and actual together.
    @Suppress("ImplicitDefaultLocale")
    actual fun format(amount: Number): String = formatter.format(amount)

    actual fun format(amount: BigDecimal): String = format(java.math.BigDecimal(amount.toString()))

    actual companion object {
        actual fun getDefaultCurrencyCode(): String? =
            try {
                JavaCurrency.getInstance(Locale.getDefault()).currencyCode
            } catch (_: IllegalArgumentException) {
                null
            }
    }
}
