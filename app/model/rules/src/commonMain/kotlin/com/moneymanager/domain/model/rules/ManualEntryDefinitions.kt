package com.moneymanager.domain.model.rules

/**
 * What identifies the records a [RuleAction.ManualEntry] waits on: the entry's [name] (all a record is tagged with) and the
 * [relationshipType] linking a record to its entry once it is made.
 */
data class ManualEntryKey(
    val name: String,
    val relationshipType: String,
)

/**
 * Every strategy's [RuleAction.ManualEntry] actions under one [ManualEntryKey]. A record carries only its entry's name, so
 * actions sharing a key share its records: one entry definition must hold for all of them, or nobody can tell which
 * description, account or exclusion a record was asked for.
 */
sealed interface ManualEntryDefinition {
    val key: ManualEntryKey

    /** The strategies whose rules ask for this key's entries, in the order they were given. */
    val strategyNames: List<String>

    /** Every action under the key is the same [entry]: its records are entered as it says. */
    data class Agreed(
        override val key: ManualEntryKey,
        override val strategyNames: List<String>,
        val entry: RuleAction.ManualEntry,
    ) : ManualEntryDefinition

    /** The actions under the key differ ([entries], each once): no entry can be made until the rules agree. */
    data class Conflicting(
        override val key: ManualEntryKey,
        override val strategyNames: List<String>,
        val entries: List<RuleAction.ManualEntry>,
    ) : ManualEntryDefinition
}

/** The key the records this action tags are found by. */
val RuleAction.ManualEntry.key: ManualEntryKey get() = ManualEntryKey(name, relationshipType)

/**
 * The manual-entry definitions [rulesByStrategy] (each strategy's name and rule list) ask for, one per [ManualEntryKey],
 * in the order the keys first appear. Identical actions, in one strategy or in several, are one definition.
 */
fun manualEntryDefinitions(rulesByStrategy: List<Pair<String, List<StrategyRule>>>): List<ManualEntryDefinition> {
    val uses =
        rulesByStrategy.flatMap { [strategyName, rules] ->
            rules.flatMap { it.actions }.filterIsInstance<RuleAction.ManualEntry>().map { strategyName to it }
        }
    return uses.groupBy { [_, entry] -> entry.key }.map { [key, keyUses] ->
        val strategyNames = keyUses.map { it.first }.distinct()
        val entries = keyUses.map { it.second }.distinct()
        entries.singleOrNull()?.let { ManualEntryDefinition.Agreed(key, strategyNames, it) }
            ?: ManualEntryDefinition.Conflicting(key, strategyNames, entries)
    }
}
