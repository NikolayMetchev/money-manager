package com.moneymanager.screens.terminal

import com.jakewharton.mosaic.testing.TestMosaic
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.accounts.MergeRef
import com.moneymanager.pages.accounts.ThroughRef
import com.moneymanager.pages.accounts.UnidentifiedRef
import com.moneymanager.pages.checks.OwnCheckRef
import com.moneymanager.pages.checks.UncheckedRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.pay.NewPayslipRef
import com.moneymanager.pages.pay.PayslipRef
import com.moneymanager.pages.setup.AssetPageRef
import com.moneymanager.pages.setup.CategoryRef
import com.moneymanager.pages.setup.LocationRef
import com.moneymanager.pages.setup.PersonRef
import com.moneymanager.pages.setup.SetupPage
import com.moneymanager.pages.setup.SetupRef
import com.moneymanager.pages.setup.StrategyPageRef
import com.moneymanager.pages.spending.UncategorisedRef
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-01T00:00:00Z")

class PlacesTest {
    /** Every place and page draws something of a database with sample data, without failing. */
    @Test
    fun everyPlaceAndPageOfASampleDatabaseIsDrawn() =
        withLedger({ generateSampleData(it, SampleSize.SMALL, seed = 1, now = NOW) }) { ledgers ->
            terminal(ledgers, startsAt = Place.OVERVIEW) { _, controller ->
                screen { it.contains("0 Set-up") }
                val open = checkNotNull(controller.database)
                val pages = open.session.pages(open.ledger)
                val setup = pages.setupPages

                for (place in Place.entries) {
                    open.session.goTo(place)
                    drawn()
                }

                val account = checkNotNull(open.ledger.database.accountId("Current Account"))
                val refs =
                    buildList {
                        addAll(SetupPage.entries.map(::SetupRef))
                        add(WizardRef)
                        add(
                            PersonRef(
                                setup.people
                                    .list()
                                    .first()
                                    .id,
                            ),
                        )
                        add(
                            AssetPageRef(
                                setup.assets
                                    .list()
                                    .first()
                                    .rows
                                    .first()
                                    .id,
                            ),
                        )
                        add(
                            CategoryRef(
                                setup.categories
                                    .tree()
                                    .lines
                                    .first()
                                    .id,
                            ),
                        )
                        setup.places
                            .list()
                            .firstOrNull()
                            ?.let { add(LocationRef(it.id)) }
                        setup.strategies
                            .list()
                            .firstOrNull()
                            ?.let { add(StrategyPageRef(it.name)) }
                        add(AboutRef(account))
                        add(OrdersRef(account))
                        add(ThroughRef(account))
                        add(UnidentifiedRef("Current Account"))
                        add(MergeRef(account))
                        add(TransactionRef(1))
                        add(PaymentFormRef(null))
                        add(PaymentFormRef(1))
                        add(JoinRef(1))
                        add(UncheckedRef)
                        add(OwnCheckRef)
                        add(UncategorisedRef(allTime = true))
                        add(PayslipRef(1))
                        add(NewPayslipRef)
                    }
                for (ref in refs) {
                    open.session.goTo(Place.OVERVIEW)
                    open.session.open(ref)
                    drawn()
                }
            }
        }

    @Test
    fun aDatabaseThatHasNotBeenSetUpOpensAtTheWizardAndFinishingItLeadsToTheOverview() =
        withLedger { ledgers ->
            terminal(ledgers, setUp = false) { _, _ ->
                val wizard = screen { it.contains("Set up Money Manager") && it.contains("Skip setup") }
                assertContains(wizard, "Strategies")

                press("End")
                press("Enter")

                screen { it.contains("1 Overview") && !it.contains("Skip setup") }
            }
        }

    @Test
    fun aLockedDatabaseOffersNothingThatWrites() =
        withLedger({ generateSampleData(it, SampleSize.SMALL, seed = 1, now = NOW) }) { ledgers ->
            terminal(ledgers, startsAt = Place.OVERVIEW) { _, controller ->
                screen { it.contains("0 Set-up") }
                val open = checkNotNull(controller.database)
                open.ledger.lockWrites("A newer copy is in the cloud")
                screen { it.contains("editing locked") }

                open.session.open(SetupRef(SetupPage.PEOPLE))
                val people = screen { it.contains("Search:") && !it.contains("Reading…") }

                assertFalse(people.contains("Add a person"))
            }
        }
}

private suspend fun TestMosaic<String>.drawn(): String = screen { !it.contains("Reading…") }
