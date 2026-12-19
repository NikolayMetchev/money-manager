package com.moneymanager.database.csv

import com.moneymanager.csvimporter.scanImportDirectory
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.ImportDirectoryId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.importdirectory.ImportDirectory
import com.moneymanager.domain.model.importdirectory.ImportDirectoryProvider
import com.moneymanager.importengineapi.CsvImportMutation
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.applyCsvImportMutations
import com.moneymanager.importengineapi.createImportDirectory
import com.moneymanager.importengineapi.deleteCsvImport
import com.moneymanager.importfilesource.source.ImportFileEntry
import com.moneymanager.importfilesource.source.ImportFileSource
import com.moneymanager.importfilesource.source.ImportSubfolder
import com.moneymanager.test.database.DbTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private class FileSpec(
    val name: String,
    var content: String,
    var lastModifiedEpochMs: Long,
    // A server-provided content hash (e.g. Drive md5Checksum); null models a local file with none.
    var remoteContentHash: String? = null,
    // The id the source knows the file by: Drive keeps it across a rename or a move.
    val ref: String = name,
)

/** A controllable [ImportFileSource] over an in-memory set of files. */
private class FakeFileSource(
    private val files: List<FileSpec>,
    // Runs inside each download, after it is counted; lets a test hold downloads open.
    private val onDownload: suspend (startedSoFar: Int) -> Unit = {},
) : ImportFileSource {
    // The scanner downloads concurrently on the IO dispatcher, so the counter needs a lock.
    private val countLock = Mutex()

    /** Counts downloads so tests can assert the scanner skipped them for unchanged remote files. */
    var downloadCount: Int = 0
        private set

    override suspend fun list(): List<ImportFileEntry> =
        files.map {
            ImportFileEntry(
                ref = it.ref,
                name = it.name,
                lastModifiedEpochMs = it.lastModifiedEpochMs,
                remoteContentHash = it.remoteContentHash,
            )
        }

    override suspend fun listSubfolders(): List<ImportSubfolder> = emptyList()

    override suspend fun download(fileRef: String): ByteArray {
        onDownload(countLock.withLock { ++downloadCount })
        return files.first { it.ref == fileRef }.content.encodeToByteArray()
    }
}

class ImportDirectoryScannerTest : DbTest() {
    private val csvV1 =
        """
        Date,Description,Amount
        01/01/2024,Coffee,3.50
        02/01/2024,Lunch,12.00
        """.trimIndent()

    private suspend fun newDirectory(
        engine: ImportEngine,
        name: String = "Bank exports",
    ): ImportDirectory {
        val id =
            engine.createImportDirectory(
                ImportDirectory(
                    id = ImportDirectoryId(Uuid.random()),
                    name = name,
                    provider = ImportDirectoryProvider.LOCAL,
                    folderRef = "/fake/$name",
                    deviceId = repositories.deviceId,
                    createdAt = Clock.System.now(),
                    updatedAt = Clock.System.now(),
                    source = Source.Manual,
                ),
            )
        return repositories.importDirectoryRepository.getDirectoryById(id).first()!!
    }

    private suspend fun scan(
        engine: ImportEngine,
        directory: ImportDirectory,
        source: ImportFileSource,
    ) = scanImportDirectory(
        directory = directory,
        fileSource = source,
        importDirectoryRepository = repositories.importDirectoryRepository,
        csvImportRepository = repositories.csvImportRepository,
        importEngine = engine,
    )

    @Test
    fun `scan downloads every file concurrently`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            val names = listOf("jan.csv", "feb.csv", "mar.csv")
            // No download may finish until all of them have started, which a one-at-a-time scan never reaches.
            val allStarted = CompletableDeferred<Unit>()
            val source =
                FakeFileSource(names.mapIndexed { i, name -> FileSpec(name, "$csvV1\n0$i/03/2024,Extra,1.00", 1_000) }) { started ->
                    if (started == names.size) allStarted.complete(Unit)
                    withTimeout(10.seconds) { allStarted.await() }
                }

            val result = scan(engine, directory, source)

            assertEquals(names.size, result.filesDownloaded, "every file should be staged once all downloads overlapped")
        }

    @Test
    fun `scan stages a new csv then skips it when unchanged`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            val source = FakeFileSource(listOf(FileSpec("jan.csv", csvV1, 1_000)))

            val first = scan(engine, directory, source)
            assertEquals(1, first.filesDownloaded, "new file should be downloaded/staged")
            val tracked = repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")
            assertNotNull(tracked?.csvImportId, "a CSV staging row should be recorded")
            assertEquals(
                1,
                repositories.csvImportRepository
                    .getAllImports()
                    .first()
                    .size,
                "file appears in the Imports section",
            )

            val second = scan(engine, directory, source)
            assertEquals(0, second.filesDownloaded, "unchanged file should not re-stage")
            assertEquals(1, second.filesUnchanged, "unchanged file should be counted")
            // A local file (no remote hash) is downloaded on every scan; the sha256 confirms it is unchanged.
            assertEquals(2, source.downloadCount, "local files fall back to download + sha256 each scan")
        }

    @Test
    fun `deleting a staged import makes the next scan stage the file again`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            // A remote file whose hash never changes: only forgetting it can bring it back.
            val source = FakeFileSource(listOf(FileSpec("jan.csv", csvV1, 1_000, remoteContentHash = "md5-aaa")))
            scan(engine, directory, source)
            val staged = assertNotNull(repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")?.csvImportId)

            engine.deleteCsvImport(staged)

            assertEquals(
                null,
                repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv"),
                "the folder forgets the file",
            )
            val rescan = scan(engine, directory, source)
            assertEquals(1, rescan.filesDownloaded, "the deleted file is staged afresh")
            val restaged = assertNotNull(repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")?.csvImportId)
            assertEquals(false, restaged == staged)
        }

    @Test
    fun `scan skips unsupported files like docx and stages only supported ones`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            val source =
                FakeFileSource(
                    listOf(
                        FileSpec("statement.docx", "not a spreadsheet", 1_000),
                        FileSpec("jan.csv", csvV1, 1_000),
                    ),
                )

            val result = scan(engine, directory, source)
            assertEquals(1, result.filesDownloaded, "only the csv is staged")
            assertEquals(1, result.filesSkipped, "the docx is skipped")
            // The docx must never have been staged (no tracking row, no import).
            assertEquals(null, repositories.importDirectoryRepository.getTrackedFile(directory.id, "statement.docx"))
            assertEquals(
                1,
                repositories.csvImportRepository
                    .getAllImports()
                    .first()
                    .size,
            )
        }

    @Test
    fun `scan skips the download entirely when the remote content hash is unchanged`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            val source = FakeFileSource(listOf(FileSpec("jan.csv", csvV1, 1_000, remoteContentHash = "md5-aaa")))

            val first = scan(engine, directory, source)
            assertEquals(1, first.filesDownloaded, "new file is downloaded/staged on the first scan")
            assertEquals(1, source.downloadCount, "first scan must download to stage the file")

            val second = scan(engine, directory, source)
            assertEquals(0, second.filesDownloaded, "unchanged remote file should not re-stage")
            assertEquals(1, second.filesUnchanged, "unchanged remote file should be counted")
            assertEquals(1, source.downloadCount, "matching remote hash must skip the download on re-scan")
        }

    @Test
    fun `scan re-downloads and re-stages when the remote content hash changes`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            val file = FileSpec("jan.csv", csvV1, 1_000, remoteContentHash = "md5-aaa")
            val source = FakeFileSource(listOf(file))

            scan(engine, directory, source)
            val firstStaging = repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")!!.csvImportId
            assertEquals(1, source.downloadCount)

            // Content and its server hash change.
            file.content = "$csvV1\n03/01/2024,Dinner,20.00"
            file.remoteContentHash = "md5-bbb"

            val rescan = scan(engine, directory, source)
            assertEquals(1, rescan.filesDownloaded, "changed remote hash should re-download and re-stage")
            assertEquals(2, source.downloadCount, "a changed remote hash must trigger a download")

            val secondStaging = repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")!!.csvImportId
            assertEquals(false, firstStaging == secondStaging, "re-stage should create a fresh staging row")
        }

    @Test
    fun `scan re-stages a changed csv as a new staging row`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            val file = FileSpec("jan.csv", csvV1, 1_000)
            val source = FakeFileSource(listOf(file))

            scan(engine, directory, source)
            val firstStaging = repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")!!.csvImportId

            // Add a row and bump the timestamp.
            file.content = "$csvV1\n03/01/2024,Dinner,20.00"
            file.lastModifiedEpochMs = 2_000

            val rescan = scan(engine, directory, source)
            assertEquals(1, rescan.filesDownloaded, "changed file should re-stage")

            val secondStaging = repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")!!.csvImportId
            assertEquals(false, firstStaging == secondStaging, "re-stage should create a fresh staging row")
        }

    @Test
    fun `a file moved and renamed into another folder is recognised by its content hash`() =
        runDbTest {
            val engine = repositories.importEngine
            val statements = newDirectory(engine, "Statements")
            val archive = newDirectory(engine, "Archive")
            val original = FileSpec("jan.csv", csvV1, 1_000, remoteContentHash = "md5-aaa", ref = "drive-1")
            scan(engine, statements, FakeFileSource(listOf(original)))
            val staged = assertNotNull(repositories.importDirectoryRepository.getTrackedFile(statements.id, "drive-1")?.csvImportId)

            val moved = FakeFileSource(listOf(FileSpec("2024-01-01 jan.csv", csvV1, 2_000, remoteContentHash = "md5-aaa", ref = "drive-1")))
            val arrived = scan(engine, archive, moved)
            val left = scan(engine, statements, FakeFileSource(emptyList()))

            assertEquals(0, moved.downloadCount, "the moved file is not downloaded again")
            assertEquals(1, arrived.filesUnchanged)
            val tracked = assertNotNull(repositories.importDirectoryRepository.getTrackedFile(archive.id, "drive-1"))
            assertEquals(staged, tracked.csvImportId, "the new folder points at the import already staged")
            assertEquals("2024-01-01 jan.csv", tracked.fileName)
            assertEquals(1, left.filesRemoved, "the old folder forgets it")
            assertEquals(
                listOf(archive.id),
                repositories.importDirectoryRepository.getTrackedFilesForCsvImport(staged).map { it.directoryId },
            )
        }

    @Test
    fun `a file the folder no longer lists is forgotten with its import when nothing applied it`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            scan(engine, directory, FakeFileSource(listOf(FileSpec("jan.csv", csvV1, 1_000))))
            val staged = assertNotNull(repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")?.csvImportId)

            val result = scan(engine, directory, FakeFileSource(emptyList()))

            assertEquals(1, result.filesRemoved)
            assertEquals(null, repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv"))
            assertEquals(null, repositories.csvImportRepository.getImport(staged).first(), "the never-applied import goes with it")
        }

    @Test
    fun `the only tracked copy of an applied import is kept when its file goes`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            scan(engine, directory, FakeFileSource(listOf(FileSpec("jan.csv", csvV1, 1_000))))
            val staged = assertNotNull(repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv")?.csvImportId)
            val strategyId = CsvImportStrategyId(Uuid.random())
            repositories.csvImportStrategyRepository.createStrategy(
                CsvImportStrategy(
                    id = strategyId,
                    name = "Bank",
                    config = CsvStrategyConfig(identificationColumns = setOf("Date"), fieldMappings = emptyMap()),
                    createdAt = Clock.System.now(),
                    updatedAt = Clock.System.now(),
                ),
                Source.Manual,
            )
            engine.applyCsvImportMutations(
                listOf(CsvImportMutation.RecordApplication(staged, strategyId, "Bank", Clock.System.now())),
            )

            val result = scan(engine, directory, FakeFileSource(emptyList()))

            assertEquals(0, result.filesRemoved, "a re-import still reads its account from this folder")
            assertNotNull(repositories.importDirectoryRepository.getTrackedFile(directory.id, "jan.csv"))
        }

    @Test
    fun `a file renamed in place gives its import the new name without a download`() =
        runDbTest {
            val engine = repositories.importEngine
            val directory = newDirectory(engine)
            val file = FileSpec("jan.csv", csvV1, 1_000, remoteContentHash = "md5-aaa", ref = "drive-1")
            scan(engine, directory, FakeFileSource(listOf(file)))
            val staged = assertNotNull(repositories.importDirectoryRepository.getTrackedFile(directory.id, "drive-1")?.csvImportId)

            val renamed =
                FakeFileSource(
                    listOf(FileSpec("2024-01-01_2024-01-02 jan.csv", csvV1, 2_000, remoteContentHash = "md5-aaa", ref = "drive-1")),
                )
            val result = scan(engine, directory, renamed)

            assertEquals(0, renamed.downloadCount)
            assertEquals(1, result.filesUnchanged)
            assertEquals(
                "2024-01-01_2024-01-02 jan.csv",
                repositories.csvImportRepository
                    .getImport(staged)
                    .first()
                    ?.originalFileName,
            )
        }
}
