package com.moneymanager.importer

import com.moneymanager.database.LedgerDatabase

/**
 * One account, person or asset as it stands, followed to the one it was merged into.
 *
 * What it calls suspends, which detekt can't see of the internal functions of the module under test.
 */
@Suppress("RedundantSuspendModifier")
internal suspend fun LedgerDatabase.entityDetails(entity: Long): EntityDetails = detailsOf(entity, activeMerges(), settingsInForce())
