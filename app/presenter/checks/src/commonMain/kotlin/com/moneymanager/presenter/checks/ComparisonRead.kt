package com.moneymanager.presenter.checks

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.importer.ComparisonReport
import com.moneymanager.importer.NotComparedReason
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.parts.figure
import com.moneymanager.presenter.parts.monthText
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.transactions.FormFee
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.query.CheckLeg
import com.moneymanager.query.QuestionRecord
import com.moneymanager.reconciliation.ComparedLeg
import com.moneymanager.reconciliation.ComparedPair
import com.moneymanager.reconciliation.PairedBy
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Instant

/** What the parts of a comparison are worked out from: the report and the names of our accounts and assets. */
internal class ComparisonRead(
    val name: String,
    val report: ComparisonReport,
    val accounts: Map<Long, String>,
    val symbols: Map<Long, String>,
    val decimals: Map<Long, Int>,
    /** The accounts of ours that are shown. Empty means all of them. */
    val shown: Set<Long>,
    /** When each decision that links an account was made. */
    private val decided: Map<Long, Instant> = emptyMap(),
    private val filter: ComparisonFilter = ComparisonFilter(),
    /** The ignored events that the filter leaves, or null for all of them. */
    ignoredShown: Set<Long>? = null,
) {
    private val ignored = report.ignored.filter { ignoredShown == null || it.record in ignoredShown }

    private val compared = report.compared

    /** Accounts of theirs that have no link have no owner, so they are always shown. */
    private fun visible(account: Long) = shown.isEmpty() || account in shown

    fun account(id: Long): String = accounts[id].orEmpty()

    fun asset(id: Long): String = symbols[id].orEmpty()

    fun amount(
        leg: ComparedLeg,
        signs: Signs = Signs.CHANGE,
    ) = figure(leg.amount, asset(leg.asset), decimals[leg.asset] ?: 0, signs)

    val onlyTheirs: List<ComparedLeg> =
        compared.onlyTheirs.filter { visible(it.group) && filter.matches(it) && it.id !in compared.unknownAssets }

    val neverHad: List<ComparedLeg> =
        compared.onlyTheirs.filter { visible(it.group) && filter.matches(it) && it.id in compared.unknownAssets }

    val onlyOurs: List<ComparedLeg> = compared.onlyOurs.filter { visible(it.group) && filter.matches(it) }

    val pairs: List<ComparedPair> =
        compared.pairs.filter { pair -> visible(pair.theirs.first().group) && pair.theirs.any(filter::matches) }

    fun bucketOf(pair: ComparedPair): ComparisonBucket =
        when {
            pair.countedFromTheirs -> ComparisonBucket.COUNTED
            pair.by is PairedBy.Person -> ComparisonBucket.SAID
            pair.by == PairedBy.SameSecond && pair.agrees -> ComparisonBucket.TO_THE_SECOND
            else -> ComparisonBucket.NEARLY
        }

    /** The events that only they have, each with its amounts that nothing agrees with. */
    val theirEvents: Map<Long, List<ComparedLeg>> = onlyTheirs.groupBy { it.movement }

    val unknownEvents: Map<Long, List<ComparedLeg>> = neverHad.groupBy { it.movement }.filterKeys { it !in theirEvents }

    val ourEvents: Map<Long, List<ComparedLeg>> = onlyOurs.groupBy { it.movement }

    val differing: Int get() = theirEvents.size + ourEvents.size

    /** The pairs of one part, together by their event: a row is an event of theirs. */
    private fun eventsIn(bucket: ComparisonBucket): List<List<ComparedPair>> =
        pairs
            .filter { bucketOf(it) == bucket }
            .groupBy { it.theirs.first().movement }
            .values
            .sortedBy { of ->
                of
                    .first()
                    .theirs
                    .first()
                    .time
            }

    fun page(
        unlinkedCounts: Map<String, Int>,
        suggestions: Map<String, AccountPick?>,
        sourceNames: Int,
    ): ComparisonPage {
        val covered =
            report.covered?.let { "From ${dayText(it.start)} to ${dayText(it.endInclusive)}." }.orEmpty()
        val counts =
            listOf(
                ComparisonBucket.TO_THE_SECOND,
                ComparisonBucket.NEARLY,
                ComparisonBucket.SAID,
                ComparisonBucket.COUNTED,
            ).associateWith { bucket -> eventsIn(bucket).size }
        val buckets =
            listOf(
                grouped(ComparisonBucket.ONLY_THEIRS, theirEvents),
                grouped(ComparisonBucket.ONLY_OURS, ourEvents),
            ) +
                counts.map { [bucket, count] -> BucketView(BucketKey(bucket), count) } +
                BucketView(BucketKey(ComparisonBucket.IGNORED), ignored.size) +
                BucketView(BucketKey(ComparisonBucket.NEVER_HAD), unknownEvents.size) +
                // What isn't compared has nothing to filter by.
                listOfNotNull(notCompared().takeUnless { filter.narrows })
        return ComparisonPage(
            name,
            "${theirEvents.size} only they have, ${ourEvents.size} only we have.",
            covered,
            sourceNames,
            report.sources,
            report.unlinked.map { Whose(it, unlinkedCounts[it] ?: 0, suggestions[it]) },
            accounts.map { AccountPick(it.key, it.value) }.sortedBy { it.name.lowercase() },
            buckets.filter { it.count > 0 },
            links(),
        )
    }

    private fun links(): List<LinkLine> =
        report.links
            .filter { visible(it.account) }
            .map {
                val says = if (it.decisions.isEmpty()) "by its name" else byYou(it.decisions)
                LinkLine(it.name, account(it.account), says, it.decisions)
            } + report.noneOfOurs.map { LinkLine(it.name, null, byYou(it.decisions), it.decisions) }

    /** Such as "by you, 9 January". */
    private fun byYou(decisions: Set<Long>): String {
        val day = decisions.mapNotNull(decided::get).maxOrNull() ?: return "by you"
        return "by you, ${dayText(day)}"
    }

    private fun notCompared(): BucketView {
        val notes =
            report.notCompared.groupBy { it.reason }.map { [reason, lines] ->
                val words =
                    when (reason) {
                        NotComparedReason.NOT_LINKED -> "on an account that isn't linked yet"
                        NotComparedReason.NONE_OF_OURS -> "on an account that is none of ours"
                        NotComparedReason.UNKNOWN_ASSET -> "in an asset that wasn't recognised"
                        NotComparedReason.WITHIN_ACCOUNT -> "a move between two accounts that we keep as one"
                    }
                "${lines.map { it.record }.distinct().size} $words"
            }
        val count =
            report.notCompared
                .map { it.record }
                .distinct()
                .size
        return BucketView(BucketKey(ComparisonBucket.NOT_COMPARED), count, notes = notes)
    }

    private fun grouped(
        bucket: ComparisonBucket,
        events: Map<Long, List<ComparedLeg>>,
    ): BucketView {
        val theirs = bucket == ComparisonBucket.ONLY_THEIRS
        // An account that we have nothing on in a month is where a file was never added.
        val oursIn =
            (pairs.flatMap { it.ours } + onlyOurs).map { it.group to monthOf(it) }.toSet()
        val groups =
            events.entries
                .groupBy { it.value.first().group }
                .map { [account, of] ->
                    val months =
                        of
                            .groupBy { monthOf(it.value.first()) }
                            .toList()
                            .sortedBy { it.first }
                            .map { [month, inMonth] ->
                                val start =
                                    dayOf(
                                        inMonth
                                            .first()
                                            .value
                                            .first()
                                            .time,
                                    )
                                val nothing = if (theirs && (account to month) !in oursIn) ", nothing of ours" else ""
                                MonthGroup(
                                    monthText(start) + nothing,
                                    BucketKey(bucket, account, month),
                                    inMonth.size,
                                    if (theirs) inMonth.map { it.key } else emptyList(),
                                )
                            }
                    AccountGroup(account(account), account, of.size, months)
                }.sortedByDescending { it.count }
        return BucketView(BucketKey(bucket), events.size, groups)
    }

    private fun monthOf(leg: ComparedLeg): String = dayOf(leg.time).toString().take(MONTH_LENGTH)

    private fun inBucket(
        events: Map<Long, List<ComparedLeg>>,
        key: BucketKey,
    ): List<Map.Entry<Long, List<ComparedLeg>>> =
        events.entries
            .filter { [_, legs] ->
                (key.account == null || legs.first().group == key.account) && (key.month == null || monthOf(legs.first()) == key.month)
            }.sortedBy { it.value.first().time }

    /** The records and the legs of ours that the rows of [key] need, the first [limit] of them. */
    fun needs(
        key: BucketKey,
        limit: Int,
    ): Pair<List<Long>, List<Long>> =
        when (key.bucket) {
            ComparisonBucket.ONLY_THEIRS -> {
                inBucket(theirEvents, key).take(limit).map { it.key } to emptyList()
            }

            ComparisonBucket.NEVER_HAD -> {
                inBucket(unknownEvents, key).take(limit).map { it.key } to emptyList()
            }

            ComparisonBucket.ONLY_OURS -> {
                emptyList<Long>() to inBucket(ourEvents, key).take(limit).flatMap { entry -> entry.value.map { it.id } }
            }

            ComparisonBucket.IGNORED -> {
                ignored.take(limit).map { it.record } to emptyList()
            }

            ComparisonBucket.NOT_COMPARED -> {
                emptyList<Long>() to emptyList()
            }

            else -> {
                val shownPairs = eventsIn(key.bucket).take(limit).flatten()
                shownPairs.map { it.theirs.first().movement }.distinct() to shownPairs.flatMap { pair -> pair.ours.map { it.id } }
            }
        }

    fun rows(
        key: BucketKey,
        limit: Int,
        records: Map<Long, QuestionRecord>,
        legs: Map<Long, CheckLeg>,
    ): List<EventRow> =
        when (key.bucket) {
            ComparisonBucket.ONLY_THEIRS -> {
                inBucket(theirEvents, key).take(limit).map { theirRow(it.key, it.value, records) }
            }

            ComparisonBucket.NEVER_HAD -> {
                inBucket(unknownEvents, key).take(limit).map { theirRow(it.key, it.value, records) }
            }

            ComparisonBucket.ONLY_OURS -> {
                inBucket(ourEvents, key).take(limit).map { [transaction, of] ->
                    EventRow(
                        "t$transaction",
                        TransactionRef(transaction),
                        legs[of.first().id]?.description.orEmpty(),
                        "${dayText(of.first().time)}  ·  ${account(of.first().group)}",
                        of.map { amount(it) },
                    )
                }
            }

            ComparisonBucket.IGNORED -> {
                ignored.take(limit).mapNotNull { ignored ->
                    records[ignored.record]?.let { record ->
                        val who = ignored.sourceReason?.let { "Their program says: $it" } ?: "By you"
                        EventRow(
                            "r${record.id}",
                            ComparedEventRef(name, record.id),
                            record.description,
                            "${dayText(record.date)}  ·  $who",
                            record.lines.map { figure(it.amount, it.symbol ?: it.code, decimals[it.asset] ?: 0) },
                            deeds = if (ignored.decisions.isEmpty()) emptyList() else listOf(RowDeed.Undo(ignored.decisions)),
                        )
                    }
                }
            }

            ComparisonBucket.NOT_COMPARED -> {
                emptyList()
            }

            else -> {
                eventsIn(key.bucket).take(limit).map { pairRow(it, records, legs) }
            }
        }

    private fun theirRow(
        record: Long,
        of: List<ComparedLeg>,
        records: Map<Long, QuestionRecord>,
    ): EventRow {
        val partly = pairs.any { pair -> pair.theirs.any { it.movement == record } }
        return EventRow(
            "r$record",
            ComparedEventRef(name, record),
            records[record]?.description.orEmpty(),
            "${dayText(of.first().time)}  ·  ${account(of.first().group)}" + if (partly) "  ·  the rest agrees" else "",
            of.map { amount(it) },
        )
    }

    private fun pairRow(
        of: List<ComparedPair>,
        records: Map<Long, QuestionRecord>,
        legs: Map<Long, CheckLeg>,
    ): EventRow {
        val pair = of.first()
        val record = pair.theirs.first().movement
        val theirLegs = of.flatMap { it.theirs }
        val ourLegs = of.flatMap { it.ours }
        val theirs = theirLegs.map { it.movement }.distinct()
        val ours = ourLegs.map { it.movement }.distinct()
        val ourWords =
            ourLegs.joinToString("; ") { leg ->
                "Ours ${legs[leg.id]?.description.orEmpty()} ${amount(leg)}"
            }
        val said = of.flatMap { (it.by as? PairedBy.Person)?.decisions.orEmpty() }.toSet()
        val deeds =
            when {
                said.isNotEmpty() -> {
                    listOf(RowDeed.Undo(said))
                }

                else -> {
                    if (bucketOf(pair) == ComparisonBucket.NEARLY) {
                        listOf(RowDeed.ItsRight(theirs, ours), RowDeed.NotTheSame(theirs, ours))
                    } else {
                        emptyList()
                    }
                }
            }
        val counted =
            if (bucketOf(pair) == ComparisonBucket.COUNTED) {
                report.adopted
                    .firstOrNull { it.record == record }
                    ?.let { listOf(RowDeed.Undo(it.decisions)) }
                    .orEmpty()
            } else {
                emptyList()
            }
        return EventRow(
            "p${theirLegs.joinToString { it.id.toString() }}",
            TransactionRef(ours.first()),
            records[record]?.description.orEmpty(),
            "${dayText(pair.theirs.first().time)}  ·  $ourWords",
            theirLegs.map { amount(it) },
            note =
                of
                    .map(::how)
                    .distinct()
                    .filter { it.isNotEmpty() }
                    .joinToString("  ·  "),
            deeds = counted.ifEmpty { deeds },
        )
    }

    /** How sure a pair is. */
    private fun how(pair: ComparedPair): String {
        val apart = apart(pair)
        return when (val by = pair.by) {
            is PairedBy.Person -> {
                val theirs = pair.theirs.sumAmounts()
                val ours = pair.ours.sumAmounts()
                val differs = if (theirs.sameAs(ours)) "" else ", though they differ"
                "You said that these are the same$differs"
            }

            PairedBy.SameSecond -> {
                if (pair.agrees) "" else apart
            }

            PairedBy.OtherTime -> {
                apart
            }

            PairedBy.AddedUp -> {
                val who = if (pair.ours.size > 1) "Our ${pair.ours.size}" else "Their ${pair.theirs.size}"
                "$who amounts add up to it, $apart"
            }

            PairedBy.TradeFees -> {
                "Fees of the same trade"
            }

            is PairedBy.FewerDecimals -> {
                "The same to ${by.places} decimal places"
            }
        }
    }

    private fun apart(pair: ComparedPair): String {
        val times = pair.theirs.map { it.time }
        val furthest: Duration = pair.ours.maxOf { ours -> times.minOf { (ours.time - it).absoluteValue } }
        return when {
            furthest.inWholeSeconds == 0L -> "at the same second"
            furthest.inWholeMinutes == 0L -> "${counted(furthest.inWholeSeconds.toInt(), "second")} apart"
            furthest.inWholeHours == 0L -> "${counted(furthest.inWholeMinutes.toInt(), "minute")} apart"
            furthest.inWholeDays == 0L -> "${counted(furthest.inWholeHours.toInt(), "hour")} apart"
            else -> "${counted(furthest.inWholeDays.toInt(), "day")} apart"
        }
    }

    private fun List<ComparedLeg>.sumAmounts(): BigDecimal = fold(BigDecimal.ZERO) { sum, leg -> sum + leg.amount }

    private companion object {
        const val MONTH_LENGTH = 7
    }
}

/**
 * Which account of ours one of theirs could be: the one whose name is the last part of theirs, else one whose name
 * contains the other or is contained in it. The closest is taken, and none if two are equally close.
 */
internal fun suggestedAccount(
    theirs: String,
    ours: Map<Long, String>,
): AccountPick? {
    val name = theirs.trim()
    val last = name.substringAfterLast('/').trim()
    val exact = ours.filter { it.value.equals(last, ignoreCase = true) }
    val candidates =
        exact.ifEmpty {
            ours.filter { [_, account] ->
                account.isNotEmpty() &&
                    (account.contains(last, ignoreCase = true) || last.contains(account, ignoreCase = true))
            }
        }
    if (candidates.isEmpty()) return null
    val closest = candidates.minOf { abs(it.value.length - last.length) }
    return candidates.entries
        .singleOrNull { abs(it.value.length - last.length) == closest }
        ?.let { AccountPick(it.key, it.value) }
}

/** What the chosen payments of ours add up to against what is missing, asset by asset. */
fun selectionSays(
    page: EventPage,
    selected: List<NearLine>,
): String {
    if (page.missing.isEmpty()) return ""
    val sums =
        selected
            .groupBy { it.asset }
            .mapValues { [_, of] -> of.fold(BigDecimal.ZERO) { sum, line -> sum + BigDecimal(line.value) } }
    return (page.missing.keys + sums.keys).joinToString(" ") { asset ->
        val wanted = page.missing[asset]?.let(::BigDecimal) ?: BigDecimal.ZERO
        val chosen = sums[asset] ?: BigDecimal.ZERO
        val decimals = page.decimals[asset] ?: 0

        fun written(value: BigDecimal) = figure(value.abs(), asset, decimals, Signs.NONE).number

        val missing = wanted - chosen
        when {
            missing.compareTo(BigDecimal.ZERO) == 0 -> "${written(chosen)} of ${written(wanted)} $asset. It adds up."

            chosen.compareTo(BigDecimal.ZERO) == 0 -> "Nothing of ${written(wanted)} $asset is chosen."

            // Only a payment out that falls short is likely to have had a fee taken off it.
            wanted < BigDecimal.ZERO && chosen.abs() < wanted.abs() -> "${written(missing)} $asset is missing, perhaps a fee."

            chosen.abs() < wanted.abs() -> "${written(missing)} $asset is missing."

            else -> "${written(missing)} $asset too much is chosen."
        }
    }
}

/**
 * The fee that the chosen payments of ours are short of their event by, filled in: from their account to its fee account,
 * at the same time. Only a single payment out that falls short is likely to have had a fee taken off it.
 */
fun missingFee(
    page: EventPage,
    selected: List<NearLine>,
): PaymentForm? {
    val [asset, wanted] = page.missing.entries.singleOrNull() ?: return null
    val line = selected.singleOrNull { it.asset == asset } ?: return null
    val chosen = BigDecimal(line.value)
    val short = BigDecimal(wanted) - chosen
    val zero = BigDecimal.ZERO
    if (chosen >= zero || short >= zero) return null
    val account = FormAccount.Known(line.accountId, line.account)
    return PaymentForm(
        date = line.day,
        time = line.time,
        gave = emptyList(),
        received = emptyList(),
        fees = listOf(FormFee(account, short.abs().toString(), line.assetId)),
        more = true,
    )
}
