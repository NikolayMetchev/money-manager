package com.moneymanager.presenter.setup

import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.Saving
import com.moneymanager.presenter.parts.Outcome

/** One request for each action, at the time of it. */
open class Requests internal constructor(
    internal val saving: Saving,
    private val stamp: () -> ChangeStamp,
) {
    internal fun request(edit: Edit) = ImportRequest(time = stamp(), edits = listOf(edit))

    internal suspend fun save(edit: Edit): Outcome = saving.save(request(edit))

    internal fun withdrawal(decision: Long) = ImportRequest(time = stamp(), decisions = listOf(RequestDecision.Withdraw(decision)))
}

/** What can be done with a person and with an asset alike. */
open class EntityPages internal constructor(
    saving: Saving,
    stamp: () -> ChangeStamp,
) : Requests(saving, stamp) {
    suspend fun rename(
        entity: Long,
        name: String,
    ): Outcome = save(Edit.Rename(entity, name.trim()))

    suspend fun addFact(
        entity: Long,
        fact: TypedFact,
    ): Outcome = save(Edit.AddFacts(entity, listOf(fact)))

    suspend fun removeFact(
        entity: Long,
        fact: TypedFact,
    ): Outcome = save(Edit.RemoveFact(entity, fact))

    suspend fun setDetail(
        entity: Long,
        name: String,
        value: String?,
    ): Outcome = save(Edit.Set(entity, Setting.Detail(name.trim(), value?.trim())))

    suspend fun delete(entity: Long): Outcome =
        saving.preview("Delete it", request(Edit.Delete(entity)), "Nothing refers to what is deleted. It can't be brought back.")

    suspend fun undoMerge(decision: Long): Outcome = saving.preview("Undo the merge", withdrawal(decision))
}
