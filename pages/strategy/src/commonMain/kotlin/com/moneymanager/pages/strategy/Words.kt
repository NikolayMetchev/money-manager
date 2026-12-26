package com.moneymanager.pages.strategy

import com.moneymanager.core.strategy.Condition
import com.moneymanager.core.strategy.Rule
import com.moneymanager.core.strategy.Sign
import com.moneymanager.core.strategy.Value

/** A value in one line, with columns in braces. */
fun Value.inWords(): String =
    when (this) {
        is Value.Text -> template
        is Value.FirstOf -> values.joinToString(", else ") { it.inWords() }
        is Value.Cases -> "by pattern, from ${read.inWords()}"
        is Value.Sum -> sum.joinToString(" + ") { it.inWords() }
        is Value.Product -> product.joinToString(" × ") { it.inWords() }
        is Value.Minor -> "${minor.inWords()} in the smallest unit of ${of.inWords()}"
        is Value.Time -> "${read.inWords()} ${formats.joinToString(" or ")}"
    }

fun Condition.inWords(): String {
    val not = if (not) "not " else ""
    val what = value.inWords()
    val any = isAny
    return when {
        any != null -> "$what is $not${any.joinToString(" or ") { it.inWords() }}"
        matches != null -> "$what does ${not}fit $matches"
        blank != null -> "$what is ${if ((blank == true) != this.not) "blank" else "not blank"}"
        sign != null -> "$what is $not${if (sign == Sign.NEGATIVE) "below" else "above"} zero"
        else -> "$what has no test yet"
    }
}

/** The "If" of a rule in one line. */
fun Rule.ifInWords(): String = if (conditions.isEmpty()) "Always" else "If " + conditions.joinToString(" and ") { it.inWords() }
