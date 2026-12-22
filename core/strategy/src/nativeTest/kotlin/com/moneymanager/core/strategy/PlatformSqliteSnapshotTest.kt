package com.moneymanager.core.strategy

import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class PlatformSqliteSnapshotTest {
    @Test
    fun `read an original database and run a read-only projection`() = runTest { checkSnapshot(originalDatabase()) }
}
