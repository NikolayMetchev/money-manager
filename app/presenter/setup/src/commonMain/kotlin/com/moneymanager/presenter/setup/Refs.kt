package com.moneymanager.presenter.setup

import com.moneymanager.presenter.core.PageRef

/** The pages that the Set-up list leads to, in its two halves. */
enum class SetupPage(
    val title: String,
    val ofDevice: Boolean = false,
) {
    PEOPLE("People"),
    ASSETS("Assets"),
    CATEGORIES("Categories"),
    STRATEGIES("Strategies"),
    CONNECTIONS("Connections"),
    FOLDERS("Folders"),
    LOCATIONS("Locations"),
    DEFAULTS("Defaults"),
    DATABASE("The database"),
    DATABASES("Databases", ofDevice = true),
    CREDENTIALS("Credentials", ofDevice = true),
    APP("The app", ofDevice = true),

    /** Reached from Strategies, not from the list. */
    CATALOGUE("Catalogue"),
}

data class SetupRef(
    val page: SetupPage,
) : PageRef

/** The page of a person, whether oneself or a friend. */
data class PersonRef(
    val person: Long,
) : PageRef

data class AssetPageRef(
    val asset: Long,
) : PageRef

data class CategoryRef(
    val category: Long,
) : PageRef

data class LocationRef(
    val location: Long,
) : PageRef

/** The page of one strategy. */
data class StrategyPageRef(
    val name: String,
) : PageRef

/** The page of one connection. */
data class ConnectionRef(
    val connection: Long,
) : PageRef
