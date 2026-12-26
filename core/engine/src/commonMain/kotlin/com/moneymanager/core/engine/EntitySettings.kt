package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.accountLocationsInForce
import com.moneymanager.core.db.feeAccountsInForce
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.survivorOf
import com.moneymanager.core.model.ChangeStamp

/**
 * What an entity has only one of, which no source says, so there is nothing to overrule: setting it to nothing clears what
 * the entity itself has.
 */
sealed interface Setting {
    /** Where the account is, which decides its business days. */
    data class Location(
        val calendar: Long?,
    ) : Setting

    /** Where the fees charged to the account go. Cleared, the next fee that counts opens one again. */
    data class FeeAccount(
        val account: Long?,
    ) : Setting

    /** A detail of an account, a person or an asset, such as the branch. */
    data class Detail(
        val name: String,
        val value: String?,
    ) : Setting

    /** Whether a person's accounts matter most: the filter by person starts with them. */
    data class Favourite(
        val favourite: Boolean,
    ) : Setting
}

/**
 * Sets or clears one thing of an entity, as it is after merges. Editing an entity confirms it, and choosing a fee account
 * confirms that one too, so that neither goes by itself.
 */
suspend fun MoneyManagerDatabase.changeSetting(
    entity: Long,
    setting: Setting,
    at: ChangeStamp,
) {
    this.transaction {
        val merges = activeMerges()
        val target = survivorOf(entity, merges)
        val kind = kindOf(target)
        if (ownSetting(target, setting) == setting.normalised(merges)) return@transaction
        entityEdit(at) { change ->
            confirmEntity(target, change, at)
            writeSetting(target, kind, setting, change, at)
        }
    }
}

/** What the entity itself has in place of [setting], not counting what it gets from those merged into it. */
internal suspend fun MoneyManagerDatabase.ownSetting(
    entity: Long,
    setting: Setting,
): Setting =
    when (setting) {
        is Setting.Location -> {
            Setting.Location(settingsQueries.accountLocation(entity).awaitAsOneOrNull())
        }

        is Setting.FeeAccount -> {
            Setting.FeeAccount(
                entitiesQueries
                    .feeAccountLinksOf(entity)
                    .awaitAsList()
                    .firstOrNull { it.account_id == entity }
                    ?.fee_account_id,
            )
        }

        is Setting.Detail -> {
            val name = setting.name.trim()
            val value =
                attributesQueries
                    .entityAttributes(entity)
                    .awaitAsList()
                    .firstOrNull { it.name.equals(name, ignoreCase = true) }
                    ?.attribute_value
            Setting.Detail(name, value)
        }

        is Setting.Favourite -> {
            Setting.Favourite(entitiesQueries.isFavourite(mergedInto(entity)).awaitAsOne())
        }
    }

private fun Setting.normalised(merges: Map<Long, Long>): Setting =
    when (this) {
        is Setting.Location -> this
        is Setting.FeeAccount -> Setting.FeeAccount(account?.let { survivorOf(it, merges) })
        is Setting.Detail -> Setting.Detail(name.trim(), value?.trim()?.takeIf { it.isNotEmpty() })
        is Setting.Favourite -> this
    }

/** Writes a setting of an entity of [kind] into [change], with its history. Nothing is written if it is so already. */
internal suspend fun MoneyManagerDatabase.writeSetting(
    entity: Long,
    kind: EntityKind,
    setting: Setting,
    change: Long,
    at: ChangeStamp,
) {
    val old = ownSetting(entity, setting)
    val new = setting.normalised(activeMerges())
    if (old == new) return
    when (new) {
        is Setting.Location -> {
            require(kind == EntityKind.ACCOUNT) { "Only an account has a location" }
            val calendar = new.calendar
            if (calendar == null) {
                settingsQueries.clearAccountLocation(entity)
            } else {
                requireNotNull(settingsQueries.calendarById(calendar).awaitAsOneOrNull()) { "No location $calendar" }
                settingsQueries.setAccountLocation(entity, calendar)
            }
            history(change, entity, "LOCATION", "Location", (old as Setting.Location).calendar?.toString(), calendar?.toString())
        }

        is Setting.FeeAccount -> {
            require(kind == EntityKind.ACCOUNT) { "Only an account has a fee account" }
            val fees = new.account
            if (fees != null) {
                require(fees != entity) { "An account can't take its own fees" }
                require(kindOf(fees) == EntityKind.ACCOUNT) { "A fee account is an account" }
                confirmEntity(fees, change, at)
            }
            if ((old as Setting.FeeAccount).account != null) entitiesQueries.deleteFeeAccountLink(entity)
            if (fees != null) entitiesQueries.insertFeeAccountLink(entity, fees)
            history(change, entity, "FEE_ACCOUNT", "Fee account", old.account?.toString(), fees?.toString())
        }

        is Setting.Detail -> {
            require(new.name.isNotEmpty()) { "A detail needs a name" }
            attributesQueries.insertAttributeName(new.name)
            val name = attributesQueries.attributeNameId(new.name).awaitAsOne()
            val value = new.value
            if (value == null) {
                attributesQueries.removeEntityAttribute(entity, name)
            } else {
                attributesQueries.saveEntityAttribute(entity, name, value)
            }
            history(change, entity, "ATTRIBUTE", new.name, (old as Setting.Detail).value, value)
        }

        is Setting.Favourite -> {
            require(kind == EntityKind.PERSON) { "Only a person can be a favourite" }
            if (new.favourite) {
                entitiesQueries.addFavourite(entity)
            } else {
                entitiesQueries.removeFavourites(mergedInto(entity))
            }
            val was = FAVOURITE_VALUE.takeIf { (old as Setting.Favourite).favourite }
            history(change, entity, "FAVOURITE", "Favourite", was, FAVOURITE_VALUE.takeIf { new.favourite })
        }
    }
    suggestionsQueries.outdateSuggestions()
}

private suspend fun MoneyManagerDatabase.history(
    change: Long,
    entity: Long,
    fact: String,
    label: String,
    old: String?,
    new: String?,
) {
    if (old != null) entitiesQueries.addEntityHistory(change, entity, "REMOVED", fact, label, old)
    if (new != null) entitiesQueries.addEntityHistory(change, entity, "ADDED", fact, label, new)
}

/**
 * The settings to put back to take back what [change] set, but not what [change] created, which goes whole, and not what was
 * set again since.
 */
internal suspend fun MoneyManagerDatabase.settingsToRestore(
    change: Long,
    left: MutableList<LeftAlone>,
): List<Edit.Set> {
    val merges = activeMerges()
    return entitiesQueries
        .settingsOfChange(change)
        .awaitAsList()
        .groupBy { Triple(it.entity_id, it.fact, it.label) }
        .mapNotNull { [key, rows] ->
            val [entity, fact, label] = key
            if (entitiesQueries.entityMadeBy(entity).awaitAsOne().MIN == change) return@mapNotNull null
            val before = rows.first().takeIf { it.action == "REMOVED" }?.value_
            val after = rows.last().takeIf { it.action == "ADDED" }?.value_
            // The app opening a fee account is part of working the change out, not something anybody chose.
            val opened =
                fact == "FEE_ACCOUNT" && before == null && after != null &&
                    entitiesQueries.entityMadeBy(after.toLong()).awaitAsOne().MIN == change
            if (opened) return@mapNotNull null
            val set = setting(fact, label, after)
            if (ownSetting(entity, set) != set) {
                historyQueries
                    .settingSetSince(entity, fact, label, change)
                    .awaitAsOne()
                    .since
                    ?.let { left += LeftAlone.Setting(entity, label, it) }
                return@mapNotNull null
            }
            val restored =
                when (val wanted = setting(fact, label, before)) {
                    is Setting.Location -> {
                        Setting.Location(wanted.calendar?.takeIf { settingsQueries.calendarById(it).awaitAsOneOrNull() != null })
                    }

                    is Setting.FeeAccount -> {
                        Setting.FeeAccount(
                            wanted.account?.takeIf {
                                entitiesQueries.entityKind(it).awaitAsOneOrNull() != null && survivorOf(it, merges) != entity
                            },
                        )
                    }

                    is Setting.Detail -> {
                        wanted
                    }

                    is Setting.Favourite -> {
                        wanted
                    }
                }
            restored.takeIf { it != set }?.let { Edit.Set(entity, it) }
        }
}

private fun setting(
    fact: String,
    label: String,
    value: String?,
): Setting =
    when (fact) {
        "LOCATION" -> Setting.Location(value?.toLong())
        "FEE_ACCOUNT" -> Setting.FeeAccount(value?.toLong())
        "FAVOURITE" -> Setting.Favourite(value != null)
        else -> Setting.Detail(label, value)
    }

/** The entity and those merged into it, as what one of them has one of is the other's too. */
private suspend fun MoneyManagerDatabase.mergedInto(entity: Long): List<Long> {
    val merges = activeMerges()
    return listOf(entity) + merges.keys.filter { survivorOf(it, merges) == entity }
}

private const val FAVOURITE_VALUE = "yes"

/** What each entity has one of, as it is after merges, read once for many entities. */
internal class SettingsInForce(
    val locations: Map<Long, Long>,
    val feeAccounts: Map<Long, Long>,
)

internal suspend fun MoneyManagerDatabase.settingsInForce(): SettingsInForce =
    SettingsInForce(accountLocationsInForce(), feeAccountsInForce())
