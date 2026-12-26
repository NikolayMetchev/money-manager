package com.moneymanager.core.queries

import com.moneymanager.bigdecimal.BigDecimal

private val WRITTEN_AMOUNT = Regex("""[-+−]?(\d{1,3}(,\d{3})+|\d+)(\.\d*)?""")

/** The size of the amount that [text] is, such as `-1,240.50`, or null if it isn't one. A search box finds it too. */
fun typedSize(text: String): BigDecimal? {
    val typed = text.trim()
    if (!WRITTEN_AMOUNT.matches(typed)) return null
    return BigDecimal(typed.trimStart('-', '+', '−').replace(",", "").removeSuffix("."))
}
