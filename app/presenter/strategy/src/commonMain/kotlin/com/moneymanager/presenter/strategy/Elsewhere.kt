package com.moneymanager.presenter.strategy

import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.differences

/** What became of the stored strategy while it was edited: what it is now, and where it differs from what was opened. */
data class Elsewhere(
    val theirs: Strategy,
    val differences: List<String>,
)

/** The copy of [name] that this database holds, if it can be read. */
internal suspend fun EditorPages.ownCopy(name: String): Strategy? =
    (files.stored().firstOrNull { it.name.equals(name, ignoreCase = true) } as? StoredStrategy.Readable)?.strategy

/** Whether someone else saved [name] since it was opened as [opened], so that saving [draft] would undo what they did. */
internal suspend fun EditorPages.savedElsewhere(
    name: String,
    opened: Strategy?,
    draft: Strategy,
): Elsewhere? {
    val theirs = ownCopy(name) ?: return null
    val before = opened ?: builtInStrategies.firstOrNull { it.name.equals(name, ignoreCase = true) }
    if (theirs == draft || theirs == before) return null
    return Elsewhere(theirs, differences(before ?: draft, theirs))
}

/** Whether this database has its own copy of a built-in strategy that differs from the built-in one. */
internal suspend fun EditorPages.differsFromBuiltIn(name: String): Boolean {
    val builtIn = builtInStrategies.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return false
    val own = ownCopy(name) ?: return false
    return own != builtIn
}

/** Renames the stored strategy [name], with its files, connections and secrets. Throws if the new name can't be used. */
internal suspend fun EditorPages.rename(
    name: String,
    newName: String,
) {
    val secrets = requireNotNull(vault) { "There is no credentials file here" }
    require(newName.isNotBlank()) { "A strategy has a name" }
    require(!isTaken(newName) || newName.trim().equals(name, ignoreCase = true)) {
        "There is a strategy called ${newName.trim()} already"
    }
    require(files.rename(name, newName.trim(), secrets)) { "Only a saved strategy can be renamed" }
}
