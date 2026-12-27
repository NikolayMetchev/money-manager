package com.moneymanager.importengineapi

import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

/** The public request and original response, including the items of earlier requests that it asked about. */
data class DownloadExchange(
    val name: String,
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val requestedAt: Instant,
    val respondedAt: Instant,
    val json: String?,
    val scopes: JsonObject,
)

/** An API reading with evidence addressed relative to its original responses. */
data class DownloadBatch(
    val connection: Long,
    val batch: ImportBatch,
    val exchanges: List<DownloadExchange>,
    val coverage: Map<String, Instant>,
    val items: Map<SourceRow, Place.JsonPath>,
    /** Items a rule left out, with the reason it gave. */
    val skipped: Map<SourceRow, String> = emptyMap(),
    /** What went wrong while downloading. It is stored, so it must hold no secret. */
    val errors: List<String> = emptyList(),
)
