package com.moneymanager.database.repository

import com.moneymanager.database.sql.read.entities.EntityAttributes
import com.moneymanager.database.sql.read.ledger.EveryIdentifier
import com.moneymanager.database.sql.read.ledger.FactSources
import com.moneymanager.database.sql.read.ledger.MergesIntoAccount
import com.moneymanager.domain.model.accounts.AboutMerge
import com.moneymanager.domain.model.accounts.Giver
import com.moneymanager.domain.model.accounts.Identifier

// Written out: in Kotlin/Wasm, Mappie cannot map between two types of other modules.
internal object GiverMapper {
    fun map(from: FactSources): Giver = Giver(from.fact, from.source, from.name, from.at, from.typed, from.placed)
}

internal object AboutMergeMapper {
    fun map(from: MergesIntoAccount): AboutMerge = AboutMerge(from.account, from.name, from.decision, from.at)
}

internal object EntityAttributeMapper {
    fun map(from: EntityAttributes): Identifier = Identifier(from.type, from.value_)
}

internal object EveryIdentifierMapper {
    fun map(from: EveryIdentifier): Identifier = Identifier(from.type, from.value_)
}
