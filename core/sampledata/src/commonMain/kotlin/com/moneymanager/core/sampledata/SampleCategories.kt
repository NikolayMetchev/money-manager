package com.moneymanager.core.sampledata

import com.moneymanager.core.engine.assignCategories
import com.moneymanager.core.engine.createCategory

/** A tree of categories, given to some payments. */
internal suspend fun SampleContext.addCategories() {
    val spending = database.createCategory("Spending", null, now)
    val food = database.createCategory("Food", spending, now)
    val groceries = database.createCategory("Groceries", food, now)
    val coffee = database.createCategory("Coffee", food, now)
    val home = database.createCategory("Home", spending, now)
    val income = database.createCategory("Income", null, now)

    val of = suspend { description: String -> transactionOf(record(MONZO_FILE, description)) }
    database.assignCategories(setOf(of("Weekly shop")), groceries, now)
    database.assignCategories(setOf(of("Morning coffee"), of("Coffee in Paris")), coffee, now)
    database.assignCategories(setOf(of("Kettle")), home, now)
    database.assignCategories(setOf(of("Salary 0"), of("Salary 1")), income, now)
}
