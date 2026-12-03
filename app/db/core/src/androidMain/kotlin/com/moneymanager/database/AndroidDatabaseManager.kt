package com.moneymanager.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.moneymanager.database.rawsql.RawSql
import com.moneymanager.database.sql.seed.MoneyManagerDatabase
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.CurrencyExportEntry
import com.moneymanager.domain.model.DEFAULT_DATABASE_NAME
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val OPEN_STEPS = 6
private const val SCHEMA_STEP = 3
private const val DATABASE_SETTINGS_STEP = 4
private const val REPOSITORY_SETUP_STEP = 5

private val DEFAULT_DB_LOCATION = DbLocation(DEFAULT_DATABASE_NAME)

/**
 * Android implementation of DatabaseManager.
 * Manages SQLite databases using Android's built-in database support.
 * Stateless - does not track open databases.
 */
class AndroidDatabaseManager(
    private val context: Context,
    // None in the app, which installs currencies from the strategy catalog; tests seed the few they use
    // (see :test:app:db's createTestDatabaseManager).
    private val currenciesToSeed: () -> List<CurrencyExportEntry> = { emptyList() },
) : DatabaseManager {
    override suspend fun openDatabase(location: DbLocation): MoneyManagerDatabaseWrapper = openDatabaseWithProgress(location) {}

    override suspend fun openDatabaseWithProgress(
        location: DbLocation,
        onProgress: (Progress) -> Unit,
    ): MoneyManagerDatabaseWrapper =
        withContext(Dispatchers.IO) {
            onProgress(Progress.counted("Checking for an existing database...", 1, OPEN_STEPS))
            // Check if this is a new database before opening
            val isNewDatabase = !context.getDatabasePath(location.path).exists()

            onProgress(Progress.counted("Opening the SQLite database...", 2, OPEN_STEPS))
            // Use custom callback that handles existing databases gracefully
            val driver =
                AndroidSqliteDriver(
                    schema = MoneyManagerDatabase.Schema.synchronous(),
                    context = context,
                    name = location.path,
                    callback =
                        object : AndroidSqliteDriver.Callback(MoneyManagerDatabase.Schema.synchronous()) {
                            override fun onConfigure(db: SupportSQLiteDatabase) {
                                super.onConfigure(db)
                                // WAL must be enabled in onConfigure so it is active during
                                // onCreate and onUpgrade, not just after onOpen.
                                db.enableWriteAheadLogging()
                                DatabaseConfig.connectionPragmas.forEach { pragma ->
                                    db.execSQL(pragma)
                                }
                            }

                            override fun onCreate(db: SupportSQLiteDatabase) {
                                // Only create schema for truly new databases
                                if (isNewDatabase) {
                                    super.onCreate(db)
                                }
                                // For existing databases (e.g., copied test DBs), skip schema creation
                                // This allows opening databases with potentially incompatible schemas
                                // which will be detected at runtime via schema error handling
                            }

                            override fun onUpgrade(
                                db: SupportSQLiteDatabase,
                                oldVersion: Int,
                                newVersion: Int,
                            ) {
                                // Skip automatic migration - let schema errors surface at runtime
                                // The global schema error handler will show DatabaseSchemaErrorDialog
                            }
                        },
                )

            onProgress(
                if (isNewDatabase) {
                    Progress.counted("Creating the database schema...", SCHEMA_STEP, OPEN_STEPS)
                } else {
                    Progress.counted("Checking the database schema...", SCHEMA_STEP, OPEN_STEPS)
                },
            )
            val database = MoneyManagerDatabaseWrapper(driver)

            // Lookups and the system device are seeded inside Schema.create (the :app:db:seed module).
            onProgress(Progress.counted("Applying database settings...", DATABASE_SETTINGS_STEP, OPEN_STEPS))
            if (isNewDatabase) {
                DatabaseConfig.seedCurrencies(database, currenciesToSeed())
            }
            onProgress(Progress.counted("Preparing repositories...", REPOSITORY_SETUP_STEP, OPEN_STEPS))
            onProgress(Progress.counted("Finishing database startup...", OPEN_STEPS, OPEN_STEPS))
            database
        }

    override suspend fun databaseExists(location: DbLocation): Boolean {
        // On Android, we can check if the database file exists in the databases directory
        return context.getDatabasePath(location.path).exists()
    }

    override fun getDefaultLocation(): DbLocation = DEFAULT_DB_LOCATION

    override suspend fun backupDatabase(location: DbLocation): DbLocation =
        withContext(Dispatchers.IO) {
            val dbFile = context.getDatabasePath(location.path)
            require(dbFile.exists()) { "Database does not exist: ${location.path}" }

            val backupName = "${location.path}.backup"
            val backupFile = context.getDatabasePath(backupName)
            val backupLocation = DbLocation(backupName)

            // Delete existing backup if it exists
            if (backupFile.exists()) {
                backupFile.delete()
            }

            // Copy the database file to backup
            dbFile.copyTo(backupFile, overwrite = true)

            // Delete the original database so a fresh one can be created
            context.deleteDatabase(location.path)

            backupLocation
        }

    override suspend fun deleteDatabase(location: DbLocation): Unit =
        withContext(Dispatchers.IO) {
            // Use Android's deleteDatabase method for proper cleanup
            context.deleteDatabase(location.path)
        }

    override suspend fun databaseSizeBytes(location: DbLocation): Long? =
        withContext(Dispatchers.IO) {
            val dbFile = context.getDatabasePath(location.path)
            if (!dbFile.exists()) {
                null
            } else {
                // File.length() is 0 for absent sidecars, so no existence guard is needed.
                dbFile.length() + File("${dbFile.path}-wal").length() + File("${dbFile.path}-shm").length()
            }
        }

    override suspend fun snapshot(database: MoneyManagerDatabaseWrapper): ByteArray =
        withContext(Dispatchers.IO) {
            // VACUUM INTO requires the target file to not already exist.
            val tempFile = File.createTempFile("mm-snapshot", ".db", context.cacheDir)
            tempFile.delete()
            try {
                RawSql(database.driver).executeWithStrings("VACUUM INTO ?", listOf(tempFile.absolutePath))
                tempFile.readBytes()
            } finally {
                tempFile.delete()
            }
        }

    override suspend fun restore(
        location: DbLocation,
        bytes: ByteArray,
    ): Unit =
        withContext(Dispatchers.IO) {
            val dbFile = context.getDatabasePath(location.path)
            dbFile.parentFile?.mkdirs()
            // Drop stale WAL/SHM sidecars so the restored file isn't shadowed by an old write-ahead log.
            // Fail if a surviving sidecar can't be removed (matches the JVM impl's deleteIfExists), since
            // SQLite would otherwise replay the old WAL and silently shadow the restored main file.
            deleteSidecarOrThrow("${dbFile.path}-wal")
            deleteSidecarOrThrow("${dbFile.path}-shm")
            dbFile.writeBytes(bytes)
        }

    private fun deleteSidecarOrThrow(path: String) {
        val file = File(path)
        check(!file.exists() || file.delete()) { "Failed to delete stale database sidecar: $path" }
    }
}
