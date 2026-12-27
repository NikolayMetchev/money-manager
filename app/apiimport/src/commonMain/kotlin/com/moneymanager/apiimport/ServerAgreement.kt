package com.moneymanager.apiimport

import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.importdirectory.Adding
import com.moneymanager.importdirectory.ImportRun
import com.moneymanager.importdirectory.ServerAgreement
import com.moneymanager.tasks.TaskScope
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Records that a person agreed to the secrets going to [agreement]'s servers, and downloads that connection, in place of
 * what [adding] says of it being held.
 */
suspend fun ImportRun.agree(
    scope: TaskScope,
    adding: Adding,
    agreement: ServerAgreement,
    vault: CredentialVault,
    http: HttpTransport,
    clock: () -> Instant = { Clock.System.now() },
): Adding {
    val connections = Connections(database, vault, clock)
    val connection = connections.list().single { it.name == agreement.connection }
    connections.allowServers(connection, agreement.servers)
    return adding.withoutHeld(connection.name) +
        prepareOne(scope, connections, connection, vault, http, agreement.full, vaultLocked = false, clock)
}
