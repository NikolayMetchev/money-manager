package com.moneymanager.tui

import com.jakewharton.mosaic.testing.TestMosaic
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.accounts.ThroughRef
import com.moneymanager.presenter.accounts.UnidentifiedRef
import com.moneymanager.presenter.checks.OwnCheckRef
import com.moneymanager.presenter.checks.UncheckedRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.pay.NewPayslipRef
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.presenter.setup.LocationRef
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.setup.StrategyPageRef
import com.moneymanager.presenter.spending.UncategorisedRef
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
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
