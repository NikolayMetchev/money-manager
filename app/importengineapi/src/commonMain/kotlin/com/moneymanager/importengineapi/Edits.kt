package com.moneymanager.importengineapi

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** A set, under a name that [Edit.Set] doesn't hide. */
typealias DaysOrDates<T> = Set<T>

/** A change to a person's entities, saved with the rest of a request. */
sealed interface Edit {
    /** An entity with all that is known of it: nothing else in the request could name what this makes. */
    data class Create(
        val kind: EntityKind,
        val name: String,
        val facts: List<TypedFact> = emptyList(),
        val settings: List<Setting> = emptyList(),
    ) : Edit

    /** Sets or clears what an entity has only one of. */
    data class Set(
        val entity: Long,
        val setting: Setting,
    ) : Edit

    data class AddFacts(
        val entity: Long,
        val facts: List<TypedFact>,
    ) : Edit

    data class RemoveFact(
        val entity: Long,
        val fact: TypedFact,
    ) : Edit

    data class Rename(
        val entity: Long,
        val name: String,
    ) : Edit

    data class Pattern(
        val entity: Long,
        val pattern: String,
    ) : Edit

/** Which of an asset's codes it is shown by after an amount. */
    data class ShowAs(
        val entity: Long,
        val type: String,
        val value: String,
    ) : Edit

    data class InstitutionName(
        val entity: Long,
        val institution: String,
        val name: String,
    ) : Edit

    data class Merge(
        val entity: Long,
        val into: Long,
    ) : Edit

    data class NotSame(
        val first: Long,
        val second: Long,
    ) : Edit

    data class Delete(
        val entity: Long,
    ) : Edit

    data class CreateCategory(
        val name: String,
        val parent: Long? = null,
    ) : Edit

    /** Renames or moves a category. */
    data class ChangeCategory(
        val category: Long,
        val name: String,
        val parent: Long?,
    ) : Edit

    /** The payments given the category are given [replacement], or none. */
    data class RemoveCategory(
        val category: Long,
        val replacement: Long?,
    ) : Edit

    /** Adds a location, or gives the one of this name these days. */
    data class SaveLocation(
        val name: String,
        val zone: TimeZone,
        val holidays: DaysOrDates<LocalDate>,
        val weekend: DaysOrDates<DayOfWeek>,
    ) : Edit

    /** Refused while an account is at the location, or it is the default one. */
    data class RemoveLocation(
        val location: Long,
    ) : Edit

    /** Where an account is that has no location of its own. */
    data class DefaultLocation(
        val location: Long,
    ) : Edit

    /** The currency that comes first in lists of assets and is offered in forms. */
    data class DefaultCurrency(
        val asset: Long,
    ) : Edit

    /** Brings a removed category back. What its payments became stays, unless those decisions are withdrawn too. */
    data class RestoreCategory(
        val category: Long,
    ) : Edit
}
