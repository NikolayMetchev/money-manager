package com.moneymanager.tools.schemaspy

import com.moneymanager.database.withFileLedger
import kotlinx.io.files.Path

/** Writes an empty database to the path given, for SchemaSpy to document its schema. */
suspend fun main(args: Array<String>) {
    require(args.size == 1) { "usage: SchemaSpyDatabaseCreator <database-file-path>" }
    // Closing it checkpoints the schema into the file SchemaSpy reads, as a -wal sidecar isn't part of the output.
    withFileLedger(Path(args.single())) { }
}
