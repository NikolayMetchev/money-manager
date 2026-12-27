package com.moneymanager.tools.schemaspy

import com.moneymanager.core.db.withFileLedger
import kotlinx.io.files.Path
import kotlin.system.exitProcess

/** Writes an empty database to the path given, for SchemaSpy to document its schema. */
suspend fun main(args: Array<String>) {
    if (args.size != 1) {
        System.err.println("usage: SchemaSpyDatabaseCreator <database-file-path>")
        exitProcess(1)
    }
    // Closing it checkpoints the schema into the file SchemaSpy reads, as a -wal sidecar isn't part of the output.
    withFileLedger(Path(args.single())) { }
}
