package com.moneymanager.di.scope

/** What there is one of for as long as the app runs. */
abstract class AppScope private constructor()

/** What there is one of for each database that is open. */
abstract class DatabaseScope private constructor()
