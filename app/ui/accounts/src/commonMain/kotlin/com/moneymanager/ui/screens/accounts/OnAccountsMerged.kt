package com.moneymanager.ui.screens.accounts

import com.moneymanager.domain.model.AccountId

/**
 * Called once a merge or an unmerge of accounts is written, with the accounts whose transactions moved, so the app can
 * offer to re-import the sources that booked onto them: until they are, records of one movement booked onto the two
 * accounts stay two transactions.
 */
typealias OnAccountsMerged = (Set<AccountId>) -> Unit
