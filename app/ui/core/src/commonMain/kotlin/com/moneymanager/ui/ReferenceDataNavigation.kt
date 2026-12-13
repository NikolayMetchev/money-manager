package com.moneymanager.ui

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.moneymanager.domain.model.PersonId
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.screens.categories.CategoriesScreen
import com.moneymanager.ui.screens.currencies.AssetsScreen
import com.moneymanager.ui.screens.people.PeopleScreen

/** The assets, categories and people screens. */
internal fun referenceDataEntries(
    entries: EntryProviderScope<NavKey>,
    app: AppNavigationContext,
) {
    val services = app.host.services
    entries.entry<Screen.Currencies> {
        app.resetViewedIds()
        AssetsScreen(
            currencyRepository = services.accounts.currencyRepository,
            cryptoRepository = services.accounts.cryptoRepository,
            assetExportService = services.accounts.assetExportService,
            appVersion = app.host.appVersion,
            onCurrencyAuditClick = { currency ->
                app.navigationHistory.navigateTo(Screen.CurrencyAuditHistory(currency.id, currency.code))
            },
        )
    }
    entries.entry<Screen.Categories> {
        app.resetViewedIds()
        CategoriesScreen(
            categoryRepository = services.accounts.categoryRepository,
            currencyRepository = services.accounts.currencyRepository,
            onAuditClick = { category ->
                app.navigationHistory.navigateTo(Screen.CategoryAuditHistory(category.id, category.name))
            },
        )
    }
    val peopleScreen: @Composable (scrollToPersonId: PersonId?) -> Unit = { scrollToPersonId ->
        app.resetViewedIds()
        PeopleScreen(
            personRepository = services.people.personRepository,
            accountRepository = services.accounts.accountRepository,
            personAttributeRepository = services.people.personAttributeRepository,
            personAccountOwnershipRepository = services.people.personAccountOwnershipRepository,
            attributeTypeRepository = services.transactions.attributeTypeRepository,
            scrollToPersonId = scrollToPersonId,
            onAccountClick = { account ->
                app.navigationHistory.navigateTo(Screen.AccountTransactions(account.id, account.name))
            },
            onAuditClick = { person ->
                app.navigationHistory.navigateTo(Screen.PersonAuditHistory(person.id, person.fullName))
            },
        )
    }
    entries.entry<Screen.People> {
        peopleScreen(null)
    }
    // Shares the People content key so switching between the plain and
    // scroll-target variants keeps the same entry, as the old switcher did.
    entries.entry<Screen.PeopleScroll>(clazzContentKey = { "People" }) { screen ->
        peopleScreen(screen.personId)
    }
}
