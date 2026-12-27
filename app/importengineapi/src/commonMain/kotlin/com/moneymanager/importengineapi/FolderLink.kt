package com.moneymanager.importengineapi

import com.moneymanager.domain.model.SourceKey

/** What a scan observed at a place, with the previous version and source it must still replace. */
data class FolderLink(
    val folder: Long,
    val fileKey: String,
    val path: String,
    val version: String,
    val source: SourceKey,
    val previousVersion: String?,
    val previousSource: Long?,
)
