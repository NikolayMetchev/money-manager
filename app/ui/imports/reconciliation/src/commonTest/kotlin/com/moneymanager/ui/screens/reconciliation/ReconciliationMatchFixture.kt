@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.reconciliation

import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.TransferId

internal abstract class ReconciliationMatchFixture : ReconciliationScreenFixture() {
    protected fun match(id: Long) = RelationshipMember(TransferId(id), RelationshipRole.MEMBER)
}
