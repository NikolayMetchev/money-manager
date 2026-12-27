package com.moneymanager.presenter.core

/** What the app shows when it is opened (docs/v2/design/ui/README.md, "What the app opens with"). */
sealed interface Opening {
    /** A database has to be chosen, or where to keep a new one. */
    data object NoDatabase : Opening

    /** The wizard comes first. */
    data object NotSetUp : Opening

    data class At(
        val place: Place,
    ) : Opening
}

/** The place that was open last. Only a place: the page of one account or transaction may be gone by the next time. */
val LAST_PLACE = Remembered("place", Place.serializer(), Place.FIRST)

/** [isSetUp] is what the database says of itself, so a second device doesn't ask everything again. */
fun opening(
    hasDatabase: Boolean,
    isSetUp: Boolean,
    memory: DeviceMemory,
): Opening =
    when {
        !hasDatabase -> Opening.NoDatabase
        !isSetUp -> Opening.NotSetUp
        else -> Opening.At(memory.device[LAST_PLACE])
    }

/** Where the wizard leads, finished or skipped, whatever was open before. */
fun afterWizard(memory: DeviceMemory): Opening {
    memory.device[LAST_PLACE] = Place.FIRST
    return Opening.At(Place.FIRST)
}
