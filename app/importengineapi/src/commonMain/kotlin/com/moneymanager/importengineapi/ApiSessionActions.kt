package com.moneymanager.importengineapi

import com.moneymanager.domain.model.ApiCredentialId
import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.ApiRequestId
import com.moneymanager.domain.model.ApiResponseId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.ImportDirectoryId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.importdirectory.ImportDirectory
import kotlin.time.Instant

/*
 * Convenience ImportEngine extensions mirroring the config/staging/session/settings write repositories,
 * each building a one-item ImportBatch. Callers use these instead of injecting the corresponding write
 * repository, keeping the engine the sole writer. Each create reads its generated id back from the
 * result map under a per-call read-back key derived from the input.
 */

// region Observation decisions

/**
 * Gets or creates the connection rows for [strategyIds], returning each one's credential id. Idempotent,
 * so it is safe to call whenever the credential vault shows a strategy as connected.
 */
suspend fun ImportEngine.ensureApiCredentials(
    strategyIds: Collection<ApiImportStrategyId>,
    createdAt: Instant,
): Map<ApiImportStrategyId, ApiCredentialId> {
    if (strategyIds.isEmpty()) return emptyMap()
    val distinct = strategyIds.distinct()
    val result =
        import(
            ImportBatch(
                apiSessionMutations = distinct.map { ApiSessionMutation.EnsureCredential(it.toString(), it, createdAt) },
            ),
        )
    return distinct.associateWith { requireNotNull(result.apiCredentialIds[it.toString()]) }
}

suspend fun ImportEngine.ensureApiCredential(
    strategyId: ApiImportStrategyId,
    createdAt: Instant,
): ApiCredentialId = ensureApiCredentials(listOf(strategyId), createdAt).getValue(strategyId)

suspend fun ImportEngine.createApiSession(
    deviceId: DeviceId,
    createdAt: Instant,
    credentialId: ApiCredentialId? = null,
): ApiSessionId {
    // A helper creates exactly one session per batch, so any unique key will do.
    val key = createdAt.toString()
    return requireNotNull(
        import(
            ImportBatch(
                apiSessionMutations =
                    listOf(ApiSessionMutation.CreateSession(key, deviceId, createdAt, credentialId)),
            ),
        ).apiSessionIds[key],
    )
}

suspend fun ImportEngine.deleteApiSession(id: ApiSessionId) {
    import(ImportBatch(apiSessionMutations = listOf(ApiSessionMutation.DeleteSession(id))))
}

suspend fun ImportEngine.insertApiRequest(
    sessionId: ApiSessionId,
    method: String,
    url: String,
    headers: Map<String, String>,
): ApiRequestId =
    requireNotNull(
        import(ImportBatch(apiSessionMutations = listOf(ApiSessionMutation.InsertRequest(url, sessionId, method, url, headers))))
            .apiRequestIds[url],
    )

suspend fun ImportEngine.recordApiDownloadCoverage(
    sessionId: ApiSessionId,
    endpointKey: String,
    coversUntil: Instant,
) {
    import(
        ImportBatch(
            apiSessionMutations = listOf(ApiSessionMutation.RecordDownloadCoverage(sessionId, endpointKey, coversUntil)),
        ),
    )
}

suspend fun ImportEngine.insertApiResponse(
    requestId: ApiRequestId,
    sessionId: ApiSessionId,
    json: String,
): ApiResponseId {
    val key = requestId.toString()
    return requireNotNull(
        import(ImportBatch(apiSessionMutations = listOf(ApiSessionMutation.InsertResponse(key, requestId, sessionId, json))))
            .apiResponseIds[key],
    )
}

suspend fun ImportEngine.markApiSessionImported(
    id: ApiSessionId,
    revisionId: Long,
    importedAt: Instant,
    importDurationMillis: Long? = null,
) {
    import(
        ImportBatch(
            apiSessionMutations = listOf(ApiSessionMutation.MarkSessionImported(id, revisionId, importedAt, importDurationMillis)),
        ),
    )
}

suspend fun ImportEngine.createImportDirectory(
    directory: ImportDirectory,
    source: Source = Source.Manual,
): ImportDirectoryId {
    val key = directory.id.toString()
    return requireNotNull(
        import(ImportBatch(importDirectoryMutations = listOf(ImportDirectoryMutation.Create(key, directory, source))))
            .createdImportDirectoryIds[key],
    )
}

suspend fun ImportEngine.updateImportDirectory(
    directory: ImportDirectory,
    source: Source = Source.Manual,
) {
    import(ImportBatch(importDirectoryMutations = listOf(ImportDirectoryMutation.Update(directory, source))))
}

suspend fun ImportEngine.deleteImportDirectory(id: ImportDirectoryId) {
    import(ImportBatch(importDirectoryMutations = listOf(ImportDirectoryMutation.Delete(id))))
}

@Suppress("LongParameterList")
suspend fun ImportEngine.recordDirectoryFileImported(
    directoryId: ImportDirectoryId,
    fileRef: String,
    fileName: String,
    lastModified: Instant,
    checksum: String?,
    remoteContentHash: String? = null,
    csvImportId: CsvImportId? = null,
    importedAt: Instant,
) {
    import(
        ImportBatch(
            importDirectoryMutations =
                listOf(
                    ImportDirectoryMutation.RecordFileImported(
                        directoryId = directoryId,
                        fileRef = fileRef,
                        fileName = fileName,
                        lastModified = lastModified,
                        checksum = checksum,
                        remoteContentHash = remoteContentHash,
                        csvImportId = csvImportId,
                        importedAt = importedAt,
                    ),
                ),
        ),
    )
}

suspend fun ImportEngine.forgetDirectoryFile(
    directoryId: ImportDirectoryId,
    fileRef: String,
) {
    import(ImportBatch(importDirectoryMutations = listOf(ImportDirectoryMutation.ForgetFile(directoryId, fileRef))))
}
