package com.moneymanager.presenter.history

import com.moneymanager.presenter.core.Remembered
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.query.CauseFilter
import com.moneymanager.query.ChangeFilter
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/** The filters of History as a person chose them, which the device remembers. Zero and empty mean any. */
@Serializable
data class HistorySettings(
    val mine: Boolean = false,
    val cause: CauseFilter? = null,
    val device: Long = 0,
    val source: Long = 0,
    val entity: Long = 0,
    val category: Long = 0,
    /** A date as `2026-07-01`. */
    val from: String = "",
    /** The last day. */
    val to: String = "",
) {
    val filtered: Boolean get() = this != HistorySettings()

    fun filter(): ChangeFilter {
        val last = to.takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) }
        return ChangeFilter(
            mine,
            cause,
            device,
            source,
            entity,
            category,
            from,
            last?.plus(DatePeriod(days = 1))?.toString().orEmpty(),
        )
    }
}

val HISTORY_FILTER = Remembered("history", HistorySettings.serializer(), HistorySettings())

/** One change, as a line of the list. */
data class HistoryLine(
    val change: Long,
    /** "July 2026". */
    val month: String,
    val title: String,
    /** What came of it, when and on which device, and whether it was undone. */
    val about: String,
)

/** A row of the list: a change, or several alike ones that unfold. */
sealed interface HistoryRow {
    val key: String
    val month: String

    data class One(
        val line: HistoryLine,
        /** It is one of a fold that is open. */
        val inside: Boolean = false,
    ) : HistoryRow {
        override val key: String get() = "change ${line.change}"
        override val month: String get() = line.month
    }

    data class Fold(
        override val month: String,
        val title: String,
        val about: String,
        val changes: Set<Long>,
        val open: Boolean,
    ) : HistoryRow {
        override val key: String get() = "fold ${changes.min()}"
    }
}

data class HistoryList(
    val rows: List<HistoryRow>,
    /** There are changes newer than those shown, after a month was gone to. */
    val newer: Boolean,
    val older: Boolean,
    /** "Only what you did. 1,204 other changes are left out", or empty. */
    val leftOut: String,
    /** No change at all has happened yet. */
    val nothingYet: Boolean,
)

/** A choice of a filter. */
data class Pick(
    val id: Long,
    val name: String,
)

/** What the filters can be set to. */
data class HistoryChoices(
    val accounts: List<Pick>,
    val people: List<Pick>,
    val assets: List<Pick>,
    val categories: List<Pick>,
    /** Accounts, people and assets that were deleted or merged away. */
    val gone: List<Pick>,
    val goneCategories: List<Pick>,
    val sources: List<Pick>,
    val devices: List<Pick>,
    /** The months that have a change, as `2026-07` with "July 2026", newest first. */
    val months: List<Pair<String, String>>,
)

/** The filters in force, each with the words of it and the settings without it. */
fun appliedFilters(
    settings: HistorySettings,
    choices: HistoryChoices,
): List<Pair<String, HistorySettings>> {
    fun List<Pick>.named(id: Long) = firstOrNull { it.id == id }?.name ?: "Something that is gone"
    return listOfNotNull(
        settings.entity.takeIf { it != 0L }?.let {
            (choices.accounts + choices.people + choices.assets + choices.gone).named(it) to settings.copy(entity = 0)
        },
        settings.category.takeIf { it != 0L }?.let {
            (choices.categories + choices.goneCategories).named(it) to settings.copy(category = 0)
        },
        settings.cause?.let { causeName(it) to settings.copy(cause = null) },
        settings.source.takeIf { it != 0L }?.let { choices.sources.named(it) to settings.copy(source = 0) },
        settings.device.takeIf { it != 0L }?.let { choices.devices.named(it) to settings.copy(device = 0) },
        settings.from.takeIf { it.isNotEmpty() }?.let { "From ${dayText(it)}" to settings.copy(from = "") },
        settings.to.takeIf { it.isNotEmpty() }?.let { "To ${dayText(it)}" to settings.copy(to = "") },
    )
}

fun causeName(cause: CauseFilter): String =
    when (cause) {
        CauseFilter.SOURCES -> "Files and downloads"
        CauseFilter.BY_HAND -> "By hand"
        CauseFilter.APP -> "The app"
    }
