package com.moneymanager.database.csv

import com.moneymanager.domain.model.ImportDirectoryId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.importdirectory.ImportDirectory
import com.moneymanager.domain.model.importdirectory.ImportDirectoryProvider
import com.moneymanager.test.database.DbTest
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.uuid.Uuid

class ImportDirectoryNamesTest : DbTest() {
    @Test
    fun foldersWithTheSameNameInDifferentPlacesAreBothKept() =
        runDbTest {
            val now = Clock.System.now()

            fun directory(folderRef: String) =
                ImportDirectory(
                    id = ImportDirectoryId(Uuid.random()),
                    name = "bluecove",
                    provider = ImportDirectoryProvider.LOCAL,
                    folderRef = folderRef,
                    deviceId = repositories.deviceId,
                    createdAt = now,
                    updatedAt = now,
                )
            repositories.importDirectoryRepository.createDirectory(directory("/a/bluecove"), Source.Manual)
            repositories.importDirectoryRepository.createDirectory(directory("/b/bluecove"), Source.Manual)

            assertEquals(
                2,
                repositories.importDirectoryRepository
                    .getAllDirectories()
                    .first()
                    .size,
            )
        }

    @Test
    fun theSameFolderTwiceOnOneDeviceIsRejected() =
        runDbTest {
            val now = Clock.System.now()

            fun directory() =
                ImportDirectory(
                    id = ImportDirectoryId(Uuid.random()),
                    name = "bluecove",
                    provider = ImportDirectoryProvider.GDRIVE,
                    folderRef = "drive-folder-1",
                    createdAt = now,
                    updatedAt = now,
                )
            repositories.importDirectoryRepository.createDirectory(directory(), Source.Manual)

            assertFailsWith<Exception> {
                repositories.importDirectoryRepository.createDirectory(directory(), Source.Manual)
            }
        }
}
