package com.moneymanager.sampledata

import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.Source
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportCategoryIntent
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.LocalCategoryKey

internal suspend fun createCategories(
    importEngine: ImportEngine,
    hierarchy: List<CategoryWithChildren>,
    source: Source,
): List<Long> {
    val parentKeys = hierarchy.indices.map { LocalCategoryKey("category-parent-$it") }
    val parentResult =
        importEngine.import(
            ImportBatch.manualEdits(
                categories =
                    hierarchy.mapIndexed { index, parent ->
                        ImportCategoryIntent(key = parentKeys[index], source = source, name = parent.category.name)
                    },
            ),
        )
    val parentIds = parentKeys.map { parentResult.createdCategoryIds.getValue(it) }

    val childIntents =
        hierarchy.flatMapIndexed { parentIndex, parent ->
            parent.children.mapIndexed { childIndex, child ->
                ImportCategoryIntent(
                    key = LocalCategoryKey("category-child-$parentIndex-$childIndex"),
                    source = source,
                    name = child.name,
                    parentId = parentIds[parentIndex],
                )
            }
        }
    val childResult = importEngine.import(ImportBatch.manualEdits(categories = childIntents))

    return parentIds + childIntents.map { childResult.createdCategoryIds.getValue(it.key) }
}

internal data class CategoryWithChildren(
    val category: Category,
    val children: List<Category>,
)

internal fun generateCategoryHierarchy(): List<CategoryWithChildren> =
    listOf(
        CategoryWithChildren(
            category = Category(name = "Income"),
            children =
                listOf(
                    Category(name = "Salary"),
                    Category(name = "Freelance"),
                    Category(name = "Investments"),
                    Category(name = "Dividends"),
                    Category(name = "Interest"),
                    Category(name = "Gifts Received"),
                    Category(name = "Refunds"),
                    Category(name = "Other Income"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Housing"),
            children =
                listOf(
                    Category(name = "Rent"),
                    Category(name = "Mortgage"),
                    Category(name = "Property Tax"),
                    Category(name = "Home Insurance"),
                    Category(name = "Maintenance"),
                    Category(name = "Utilities"),
                    Category(name = "HOA Fees"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Transportation"),
            children =
                listOf(
                    Category(name = "Fuel"),
                    Category(name = "Public Transit"),
                    Category(name = "Car Payment"),
                    Category(name = "Car Insurance"),
                    Category(name = "Maintenance & Repairs"),
                    Category(name = "Parking"),
                    Category(name = "Tolls"),
                    Category(name = "Rideshare"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Food & Dining"),
            children =
                listOf(
                    Category(name = "Groceries"),
                    Category(name = "Restaurants"),
                    Category(name = "Coffee Shops"),
                    Category(name = "Fast Food"),
                    Category(name = "Delivery"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Shopping"),
            children =
                listOf(
                    Category(name = "Clothing"),
                    Category(name = "Electronics"),
                    Category(name = "Home Goods"),
                    Category(name = "Personal Care"),
                    Category(name = "Gifts"),
                    Category(name = "Books"),
                    Category(name = "Hobbies"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Entertainment"),
            children =
                listOf(
                    Category(name = "Streaming Services"),
                    Category(name = "Movies & Theater"),
                    Category(name = "Concerts & Events"),
                    Category(name = "Sports"),
                    Category(name = "Gaming"),
                    Category(name = "Subscriptions"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Health & Fitness"),
            children =
                listOf(
                    Category(name = "Medical"),
                    Category(name = "Dental"),
                    Category(name = "Vision"),
                    Category(name = "Pharmacy"),
                    Category(name = "Gym Membership"),
                    Category(name = "Health Insurance"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Personal"),
            children =
                listOf(
                    Category(name = "Hair & Beauty"),
                    Category(name = "Clothing"),
                    Category(name = "Education"),
                    Category(name = "Professional Development"),
                    Category(name = "Legal"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Travel"),
            children =
                listOf(
                    Category(name = "Flights"),
                    Category(name = "Hotels"),
                    Category(name = "Car Rental"),
                    Category(name = "Vacation"),
                    Category(name = "Business Travel"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Financial"),
            children =
                listOf(
                    Category(name = "Bank Fees"),
                    Category(name = "Investment Fees"),
                    Category(name = "Tax Preparation"),
                    Category(name = "Financial Advisor"),
                    Category(name = "Insurance Premiums"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Family"),
            children =
                listOf(
                    Category(name = "Childcare"),
                    Category(name = "Child Support"),
                    Category(name = "Pet Care"),
                    Category(name = "Allowance"),
                    Category(name = "Gifts to Family"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Bills & Utilities"),
            children =
                listOf(
                    Category(name = "Electricity"),
                    Category(name = "Water"),
                    Category(name = "Gas"),
                    Category(name = "Internet"),
                    Category(name = "Phone"),
                    Category(name = "Cable/Satellite"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Savings & Investments"),
            children =
                listOf(
                    Category(name = "Emergency Fund"),
                    Category(name = "Retirement"),
                    Category(name = "Stocks"),
                    Category(name = "Bonds"),
                    Category(name = "Real Estate"),
                    Category(name = "Cryptocurrency"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Charity"),
            children =
                listOf(
                    Category(name = "Religious Organizations"),
                    Category(name = "Nonprofits"),
                    Category(name = "Education"),
                    Category(name = "Community"),
                ),
        ),
        CategoryWithChildren(
            category = Category(name = "Business"),
            children =
                listOf(
                    Category(name = "Office Supplies"),
                    Category(name = "Software"),
                    Category(name = "Marketing"),
                    Category(name = "Professional Services"),
                    Category(name = "Business Travel"),
                    Category(name = "Equipment"),
                ),
        ),
    )
