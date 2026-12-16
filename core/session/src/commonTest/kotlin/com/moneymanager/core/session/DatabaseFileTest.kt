package com.moneymanager.core.session

import kotlinx.io.files.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class DatabaseFileTest {
    @Test
    fun the_default_database_is_in_the_apps_own_directory() {
        assertEquals(Path("data", DEFAULT_DATABASE_NAME), defaultDatabaseFile(Path("data")))
    }

    @Test
    fun the_default_database_is_never_the_one_that_version_1_made() {
        assertNotEquals("money_manager.db", defaultDatabaseFile(Path("data")).name)
    }
}
