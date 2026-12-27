package com.moneymanager.presenter.parts

/** What a request would do, in words, before it is saved. [confirm] saves it, and returns why if it couldn't. */
data class Preview(
    val title: String,
    val lines: List<String>,
    val confirm: suspend () -> String?,
)

/** What became of something a page asked for. */
sealed interface Outcome {
    data object Saved : Outcome

    /** Nothing is saved until the person agrees to the [preview]. */
    data class Ask(
        val preview: Preview,
    ) : Outcome

    data class Refused(
        val why: String,
    ) : Outcome
}
