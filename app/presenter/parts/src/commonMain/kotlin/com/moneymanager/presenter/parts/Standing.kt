package com.moneymanager.presenter.parts

/** Whether something agrees with what else is known. Each is drawn with a sign, words and a colour. */
enum class Standing {
    AGREES,

    /** It doesn't agree, or isn't counted yet. */
    DIFFERS,

    /** Nobody has explained it. */
    UNEXPLAINED,
    NOT_CHECKED,
    ;

    val needsAttention: Boolean get() = this == DIFFERS || this == UNEXPLAINED
}
