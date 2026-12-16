package com.moneymanager.core.session

import com.moneymanager.files.appDataDirectory
import kotlinx.io.files.Path

/**
 * The name of the database that is opened when nobody chose one. It isn't version 1's (`money_manager.db`): neither app
 * can read the other's, and both can be installed at once.
 */
const val DEFAULT_DATABASE_NAME = "money_manager_2.db"

/** Where that database is, in [directory]. */
fun defaultDatabaseFile(directory: Path = appDataDirectory()): Path = Path(directory, DEFAULT_DATABASE_NAME)
