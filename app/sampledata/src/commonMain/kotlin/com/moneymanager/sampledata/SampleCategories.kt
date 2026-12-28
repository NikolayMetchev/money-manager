package com.moneymanager.sampledata

import com.moneymanager.importer.categorise
import com.moneymanager.importer.createCategory

/** A tree of categories, given to some payments. */
internal suspend fun SampleContext.addCategories() {
    val spending = database.createCategory("Spending", null, now)
    val food = database.createCategory("Food", spending, now)
    val groceries = database.createCategory("Groceries", food, now)
    val coffee = database.createCategory("Coffee", food, now)
    val home = database.createCategory("Home", spending, now)
    val income = database.createCategory("Income", null, now)

    val of = suspend { description: String -> record(MONZO_FILE, description) }
    database.categorise(listOf(of("Weekly shop")), groceries, now)
    database.categorise(listOf(of("Morning coffee"), of("Coffee in Paris")), coffee, now)
    database.categorise(listOf(of("Kettle")), home, now)
    database.categorise(listOf(of("Salary 0"), of("Salary 1")), income, now)
}
