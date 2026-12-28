package com.moneymanager.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class SourceRow(
    val sheet: Int,
    val row: Int,
)

/** Coordinates relative to the source. */
@Serializable
sealed interface Place {
    @Serializable
    data class Cell(
        val sheet: Int,
        val row: Int,
        val column: Int,
    ) : Place

    @Serializable
    data class JsonPath(
        val response: Int,
        val path: String,
    ) : Place
}

@Serializable
data class Fact<out T>(
    val value: T,
    val places: List<Place> = emptyList(),
)
