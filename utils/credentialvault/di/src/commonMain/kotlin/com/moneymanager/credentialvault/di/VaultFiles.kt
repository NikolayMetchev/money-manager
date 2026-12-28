package com.moneymanager.credentialvault.di

import com.moneymanager.credentialvault.VaultStorage

/** Where the credentials file of a database is, and what reads and writes it. */
class VaultFiles(
    val storage: VaultStorage,
    /** The file that goes with the database at a location. */
    val path: (database: String) -> String,
)
