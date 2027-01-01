package com.moneymanager.presenter.checks.di

import com.moneymanager.database.Ledger
import com.moneymanager.database.integrityFindings
import com.moneymanager.database.ownCheck
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.database.rememberCheck
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.LocalDate

/** The checks pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object ChecksModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun checksPages(
        ledger: Ledger,
        stamp: () -> ChangeStamp,
    ): ChecksPages = ChecksPages(ledger, stamp)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun ownCheck(
        params: DatabaseParams,
        memory: Memory,
        today: () -> LocalDate,
    ): OwnCheck =
        OwnCheck(
            ran = { found ->
                memory.rememberCheck(today(), found)
                params.onOwnCheck(found)
            },
            // The SQLite foreign-key scan traverses the whole ledger and competes with opening reads.
            startupCheck = { params.ledger.database.integrityFindings() },
        ) { params.ledger.ownCheck() }
}
