package com.moneymanager.presenter.wizard.di

import com.moneymanager.presenter.wizard.StartPages

/** Makes the screen where a database is chosen, which says when the one opened last has [gone]. */
fun interface StartFrom {
    fun pages(gone: String?): StartPages
}
