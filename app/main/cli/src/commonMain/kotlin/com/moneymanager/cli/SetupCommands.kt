package com.moneymanager.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.enum
import com.github.ajalt.mordant.table.table
import com.moneymanager.database.di.repositories
import com.moneymanager.query.SetupQueries
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
internal data class PersonJson(
    val id: Long,
    val name: String,
    val favourite: Boolean,
    val accounts: List<AccountNameJson>,
)

@Serializable
internal data class StrategyJson(
    /** Differs between databases, so [name] is what identifies a strategy across them. */
    val id: Long,
    val name: String,
    /** `file`, `api`, or `unreadable` for one that this version can't read. */
    val kind: String,
    val institution: String?,
)

@Serializable
internal data class ImportFolderJson(
    val id: Long,
    val name: String,
    val localPath: String?,
    val device: String?,
    val driveId: String?,
    val addsWithoutAsking: Boolean,
    val files: Long,
    val added: Long,
    val accounts: List<FolderAccountJson>,
)

@Serializable
internal data class FolderAccountJson(
    val path: String,
    val account: AccountNameJson,
)

internal class PeopleCommand : SuspendingCliktCommand(name = "people") {
    private val runtime by requireObject<CliRuntime>()

    override fun help(context: Context): String = "List people and their accounts"

    override suspend fun run() {
        val people =
            runtime.database.use { ledger ->
                ledger.database.repositories.people.people().map { person ->
                    PersonJson(person.id, person.name, person.favourite, person.accounts.map { it.toJson() })
                }
            }
        runtime.output.emit(people, ListSerializer(PersonJson.serializer())) { rows ->
            table {
                header { row("Id", "Name", "Favourite", "Accounts") }
                body {
                    rows.forEach { person ->
                        row(person.id, person.name, if (person.favourite) "yes" else "", person.accounts.joinToString("\n") { it.name })
                    }
                }
            }
        }
    }
}

internal enum class StrategyKindFilter { FILE, API }

internal class StrategiesCommand : SuspendingCliktCommand(name = "strategies") {
    private val runtime by requireObject<CliRuntime>()
    private val kind by option("--kind", help = "Only strategies for files, or for APIs")
        .enum<StrategyKindFilter> { it.name.lowercase() }

    override fun help(context: Context): String = "List the installed import strategies"

    override suspend fun run() {
        val strategies =
            runtime.database.use { ledger ->
                val ids =
                    SetupQueries(ledger.database)
                        .strategies()
                        .filterNot { it.removed }
                        .associate { it.name to it.id }
                StrategyFiles(ledger.database).stored().map { stored ->
                    val strategy = (stored as? StoredStrategy.Readable)?.strategy
                    val kind =
                        when {
                            strategy == null -> "unreadable"
                            strategy.api != null -> "api"
                            else -> "file"
                        }
                    StrategyJson(ids.getValue(stored.name), stored.name, kind, strategy?.institution)
                }
            }
        val shown =
            strategies
                .filter { strategy -> kind == null || strategy.kind == kind?.name?.lowercase() }
                .sortedWith(compareBy({ KIND_ORDER.indexOf(it.kind) }, { it.name.lowercase() }))
        runtime.output.emit(shown, ListSerializer(StrategyJson.serializer())) { rows ->
            table {
                header { row("Name", "Kind", "Institution", "Id") }
                body { rows.forEach { row(it.name, it.kind, it.institution.orEmpty(), it.id) } }
            }
        }
    }

    private companion object {
        val KIND_ORDER = listOf("file", "api", "unreadable")
    }
}

internal class ImportDirsCommand : SuspendingCliktCommand(name = "import-dirs") {
    private val runtime by requireObject<CliRuntime>()

    override fun help(context: Context): String = "List the import folders"

    override suspend fun run() {
        val folders =
            runtime.database.use { ledger ->
                SetupQueries(ledger.database).folders().map { folder ->
                    ImportFolderJson(
                        folder.id,
                        folder.name,
                        folder.localPath,
                        folder.device,
                        folder.driveId,
                        folder.unasked,
                        folder.files,
                        folder.added,
                        folder.accounts.map { FolderAccountJson(it.path, it.account.toJson()) },
                    )
                }
            }
        runtime.output.emit(folders, ListSerializer(ImportFolderJson.serializer())) { rows ->
            table {
                header { row("Name", "Where", "Accounts", "Files", "Added") }
                body {
                    rows.forEach { folder ->
                        row(
                            folder.name,
                            listOfNotNull(
                                folder.localPath?.let { "$it (${folder.device})" },
                                folder.driveId?.let { "Google Drive $it" },
                            ).joinToString("\n"),
                            folder.accounts.joinToString("\n") { "${it.path.ifEmpty { "." }}: ${it.account.name}" },
                            folder.files,
                            folder.added,
                        )
                    }
                }
            }
        }
    }
}
