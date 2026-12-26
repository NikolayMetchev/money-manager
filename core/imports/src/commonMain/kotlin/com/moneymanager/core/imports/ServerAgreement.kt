package com.moneymanager.core.imports

import com.moneymanager.core.strategy.Connections
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.tasks.TaskScope
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * A connection that was held, with nothing sent, because its secrets weren't given for [servers], which its strategy now
 * sends them to. A person is told them and agrees with [ImportRun.agree].
 */
class ServerAgreement internal constructor(
    val connection: String,
    val strategy: String,
    val servers: Set<String>,
    internal val full: Boolean,
)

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
