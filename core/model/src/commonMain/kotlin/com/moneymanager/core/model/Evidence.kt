package com.moneymanager.core.model

data class SourceRow(
    val sheet: Int,
    val row: Int,
)

/** Coordinates relative to the source. */
sealed interface Place {
    data class Cell(
        val sheet: Int,
        val row: Int,
        val column: Int,
    ) : Place

    data class JsonPath(
        val response: Int,
        val path: String,
    ) : Place
}

data class Fact<out T>(
    val value: T,
    val places: List<Place> = emptyList(),
)
