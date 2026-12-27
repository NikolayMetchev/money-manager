package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.StrategyException
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.core.Remembered
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

private val DRAFTS = Remembered("strategyDrafts", MapSerializer(String.serializer(), String.serializer()), emptyMap())

/** The drafts that weren't saved, which this device keeps for this database. Without [memory] none is kept. */
internal class Drafts(
    private val memory: Memory?,
) {
    fun of(name: String): Strategy? =
        memory?.get(DRAFTS)?.get(name.lowercase())?.let { text ->
            try {
                StrategyJson.read(text)
            } catch (_: StrategyException) {
                null
            }
        }

    fun keep(
        name: String,
        draft: Strategy,
    ) {
        val memory = memory ?: return
        memory[DRAFTS] = memory[DRAFTS] + (name.lowercase() to StrategyJson.write(draft))
    }

    fun drop(name: String) {
        val memory = memory ?: return
        val kept = memory[DRAFTS]
        if (name.lowercase() in kept) memory[DRAFTS] = kept - name.lowercase()
    }
}
