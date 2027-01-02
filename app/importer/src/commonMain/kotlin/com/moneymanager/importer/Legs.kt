package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Standing
import com.moneymanager.importengineapi.Unbalanced
import com.moneymanager.observationmatcher.ChosenFact
import com.moneymanager.observationmatcher.Decided
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Moment
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.SubLine
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.agreeAtCommonDecimals
import com.moneymanager.observationmatcher.decimals
import com.moneymanager.observationmatcher.partialSweepOf
import com.moneymanager.observationmatcher.plain
import com.moneymanager.observationmatcher.sameAmountAs
import com.moneymanager.observationmatcher.sweepCreditsRoundedAlike
import com.moneymanager.observationmatcher.tradeDebits
import kotlin.time.Instant

/** A leg worked out from a group of records, and the lines that support it. */
internal data class ConcludedLeg(
    val movement: Movement,
    val lines: List<Line> = emptyList(),
    val subLines: List<SubLine> = emptyList(),
    /** Why the leg is there when no record supports it. */
    val workedOut: String? = null,
) {
    val own: Boolean get() = lines.any { it.standing == Standing.Own }
}

internal data class Conclusion(
    val records: List<Record>,
    val legs: List<ConcludedLeg>,
    /** Why the event is set aside for a person instead of counted. */
    val setAside: String? = null,
    /** By how much, and in which assets, a set-aside event does not add up. */
    val unbalanced: List<Unbalanced> = emptyList(),
) {
    val movements: List<Movement> get() = legs.map { it.movement }

    /** The records that say what happened. One that only says what an amount was made of dates and names nothing. */
    private val said: List<Record> get() = records.filterNot { it.onlyItemises }.ifEmpty { records }

    /**
     * When each amount of [legs] happened. A date that a person typed or chose dates the amounts its record knows about,
     * and one of the account's own statement before one of a record that only names the account.
     * Otherwise it is what the account's own statement says, else what the others that name the amount say. An amount
     * that no record supports has the transaction's.
     */
    val legTimes: List<Moment> by lazy {
        val known =
            legs.map { leg ->
                val lines = leg.lines.map { it.id }.toSet()
                val supporting = said.filter { record -> record.lines.any { it.id in lines } }
                val own = supporting.filter { record -> record.ownLines().any { it.id in lines } }
                decidedTime(own) ?: decidedTime(supporting) ?: earliest(own.ifEmpty { supporting })
            }
        val rest by lazy { known.filterNotNull().minOrNull() ?: decidedTime(said) ?: checkNotNull(earliest(said)) }
        known.map { it ?: rest }
    }

    /** The earliest of the amounts'. */
    val time: Moment get() = legTimes.minOrNull() ?: decidedTime(said) ?: checkNotNull(earliest(said))

    val date: String get() = time.date

    /** The description a person typed or chose, else the newest record's. */
    val description: String
        get() =
            latest(
                said.flatMap { record ->
                    listOfNotNull(record.decided.description) + record.chosen(ChosenFact.DESCRIPTION) { it.description }
                },
            ) ?: said
                .sortedWith(age)
                .lastOrNull { it.description.isNotBlank() }
                ?.description
                .orEmpty()

    /**
     * Why the event did not happen, or should not count. A person's latest decision says, typed or by choosing a record.
     * Otherwise it is void when, for every account with an own line, the newest record says so.
     */
    val void: String?
        get() {
            val typed = said.mapNotNull { record -> record.decided.void?.let { Decided<String?>(it.value, it.word) } }
            val chosen = said.flatMap { record -> record.chosen(ChosenFact.VOID) { it.voidReason } }
            val happened = said.mapNotNull { record -> record.decided.happened?.let { Decided<String?>(null, it) } }
            (typed + chosen + happened).maxByOrNull { it.word }?.let { return it.value }
            val accounts = said.flatMap { record -> record.ownLines().map { it.movement.accountKey() } }.distinct()
            val believed =
                if (accounts.isEmpty()) {
                    listOfNotNull(said.maxWithOrNull(age))
                } else {
                    accounts.map { account ->
                        said.filter { record -> record.ownLines().any { it.movement.accountKey() == account } }.maxWith(age)
                    }
                }
            return believed.map { it.voidReason }.takeIf { reasons -> reasons.all { it != null } }?.firstOrNull()
        }
}

private fun Record.ownLines(): List<Line> = lines.filter { it.standing == Standing.Own }

private fun decidedTime(records: List<Record>): Moment? =
    latest(records.flatMap { record -> listOfNotNull(record.decided.time) + record.chosen(ChosenFact.DATE) { it.occurred } })

/** A record that only says between which times it happened counts if no other says when. */
private fun earliest(records: List<Record>): Moment? =
    records.filter { it.timeRange == null }.ifEmpty { records }.minOfOrNull { it.occurred }

private fun <T> latest(decided: List<Decided<T>>): T? = decided.maxByOrNull { it.word }?.value

private fun <T> Record.chosen(
    fact: ChosenFact,
    value: (Record) -> T,
): List<Decided<T>> = lines.mapNotNull { line -> line.chosen[fact]?.let { Decided(value(this), it) } }

/** Where the fees of an account go. */
internal data class FeeAccount(
    /** Null if nobody knows which account was charged. Below zero if the fee account still has to be opened: see [feesOf]. */
    val accountId: Long?,
    val name: String,
)

internal const val RECORDS_DISAGREE = "Records produced at the same moment disagree"
internal const val SIDES_DISAGREE = "Its records name both sides and they do not agree"
internal const val ITEMISES_NOTHING = "Nothing that it says was made of something is there"

/** The reasons the legs give for setting an event aside, cleared and worked out again with every change. */
internal val WORKED_OUT_SET_ASIDE = listOf(RECORDS_DISAGREE, SIDES_DISAGREE, ITEMISES_NOTHING)

private val age = compareBy<Record, Instant?>(nullsFirst(naturalOrder())) { it.producedAt }.thenBy { it.source.value }.thenBy { it.id }

private fun Movement.accountKey(): String = accountId?.let { "#$it" } ?: "=$account"

private fun Movement.assetKey(): String = assetId?.let { "#$it" } ?: "=$asset"

private fun Movement.legKey(): Pair<String, String> = accountKey() to assetKey()

private fun List<BigDecimal>.total(): BigDecimal = fold(BigDecimal.ZERO) { sum, amount -> sum + amount }

/** What one record says about one account: an own line, or a claim on its way. */
private class Entry(
    val record: Record,
    val movement: Movement,
    val line: Line?,
)

/** Works out a group's legs as records.md, "Work out the legs", describes. */
internal fun conclude(
    records: List<Record>,
    feeAccounts: Map<Long, FeeAccount> = emptyMap(),
): Conclusion {
    // What only itemises decides no amount: it is put on the amounts that the other records make.
    val [itemising, deciding] = records.sortedWith(age).asSaid().partition { it.onlyItemises }
    if (deciding.isEmpty()) return Conclusion(itemising, emptyList(), ITEMISES_NOTHING)
    val conclusion = workLegs(deciding, feeAccounts)
    return if (itemising.isEmpty()) conclusion else conclusion.itemisedBy(itemising)
}

private fun workLegs(
    ordered: List<Record>,
    feeAccounts: Map<Long, FeeAccount>,
): Conclusion {
    val owned =
        ordered.flatMap { record -> record.lines.filter { it.standing == Standing.Own }.map { Entry(record, it.movement, it) } }
    val legs = mutableListOf<ConcludedLeg>()
    for (entries in owned.groupBy { it.movement.legKey() }.values) {
        legs += legsFor(entries, setAsideOnTie = true) ?: return Conclusion(ordered, emptyList(), RECORDS_DISAGREE)
    }
    val speaking = owned.map { it.movement.accountKey() }.toSet()
    val spoken = owned.map { it.movement.accountKey() to it.movement.assetKey() }.toSet()
    val outdated = outdatedClaimers(owned) + itemisedClaims(ordered, owned)
    val answered = answeredAlone(ordered, owned, speaking)
    val claims =
        ordered.filter { it !in outdated }.flatMap { record ->
            val moot = exchangedAway(record, ordered)
            record.lines
                .filter { it.standing == Standing.Claimed && it.id !in answered && it.id !in moot }
                .flatMap { route(record, it, speaking, spoken) }
        }
    for (entries in claims.groupBy { it.movement.legKey() to it.typedFee() }.values) {
        legs += checkNotNull(legsFor(entries, setAsideOnTie = false))
    }
    val counted = legs.flatMap { it.lines }.map { it.id }.toSet()
    // A claim that met an own line supports the first it meets on its way: a line supports one leg.
    val meetings = mutableMapOf<Int, MutableList<Line>>()
    for (line in ordered.flatMap { it.lines }.filter { it.standing == Standing.Claimed && it.id !in counted }) {
        val leg =
            (listOfNotNull(answered[line.id]) + line.landingVariants).firstNotNullOfOrNull { landing ->
                legs.indexOfFirst { it.own && landing.sameAmountAs(it.movement) }.takeIf { it >= 0 }
            } ?: continue
        meetings.getOrPut(leg) { mutableListOf() } += line
    }
    val met = legs.mapIndexed { index, leg -> meetings[index]?.let { leg.copy(lines = leg.lines + it) } ?: leg }
    return balance(ordered, met.map(::corrected), feeAccounts)
}

/** Which side of an event a line is on: what a person says about one line holds for every line that says the same. */
private fun Movement.side(): Triple<String, String, Int> = Triple(accountKey(), assetKey(), amount.compareTo(BigDecimal.ZERO))

/** The records with each account and asset as a person said it is, the latest decision winning. */
private fun List<Record>.asSaid(): List<Record> {
    val lines = flatMap { it.lines }
    val accounts =
        lines
            .mapNotNull { line -> line.accountCorrection?.let { line.movement.side() to it } }
            .groupBy({ it.first }, { it.second })
            .mapValues { [_, said] -> said.maxBy { it.word }.value }
    val assets =
        lines
            .mapNotNull { line -> line.assetCorrection?.let { line.movement.side() to it } }
            .groupBy({ it.first }, { it.second })
            .mapValues { [_, said] -> said.maxBy { it.word }.value }
    if (accounts.isEmpty() && assets.isEmpty()) return this
    return map { record ->
        record.copy(
            lines =
                record.lines.map { line ->
                    val account = accounts[line.movement.side()]
                    val asset = assets[line.movement.side()]
                    line.copy(
                        movement =
                            line.movement.copy(
                                account = account?.name ?: line.movement.account,
                                accountId = account?.id ?: line.movement.accountId,
                                asset = asset?.name ?: line.movement.asset,
                                assetId = asset?.id ?: line.movement.assetId,
                            ),
                        // The winner is in the movement now. A line's own older choice would override it again.
                        accountCorrection = null,
                        assetCorrection = null,
                    )
                },
        )
    }
}

/**
 * A balanced document can itemise the other side of an account's net receipt, such as an employer's payslip: what the
 * account's record says about where the money came from is then what the document says in full. A document that says only
 * that the amount arrived somewhere speaks for any payer the record names, as a bank often names one by a payment reference.
 * One that names the account speaks only for a payer it names too.
 */
private fun itemisedClaims(
    records: List<Record>,
    owned: List<Entry>,
): Set<Record> {
    val documents = records.filter { !it.speaks && it.lines.count { line -> line.standing == Standing.Claimed } > 2 }
    return owned
        .filter { entry ->
            val claim = entry.record.claims().singleOrNull() ?: return@filter false
            documents.any { document -> document.itemisesReceipt(entry.movement, claim) }
        }.map { it.record }
        .toSet()
}

private fun Record.itemisesReceipt(
    received: Movement,
    claim: Line,
): Boolean {
    val unplaced =
        claim.through.isEmpty() && received.amount > BigDecimal.ZERO &&
            lines.any { line ->
                line.movement.account == UNIDENTIFIED && line.movement.asset == received.asset &&
                    line.movement.amount.compareTo(received.amount) == 0
            }
    return unplaced ||
        (
            lines.any { it.movement.sameAmountAs(received) } &&
                lines.any { it.movement.accountKey() == claim.movement.accountKey() }
        )
}

/**
 * Claims that amount and time alone (matching's step 6) answered, by line id, with the own line each is about. A claim naming
 * an account that has no statement, such as a bank's payment to "Freetrade Limited", is about the own line of another record
 * that said nothing of where its money came from, when that line receives what the claim sends and no claim names it. It is
 * also about the own line of a record that claims this one's: an exchange that says what reached the bank, after its fee, is
 * the "Payments Ltd" that the bank was paid by. Overlapping files repeat a claim, and every copy is about the same line.
 */
private fun answeredAlone(
    ordered: List<Record>,
    owned: List<Entry>,
    speaking: Set<String>,
): Map<Long, Movement> {
    val claims = ordered.flatMap { record -> record.claims().map { record to it } }
    val silentLines =
        owned
            .filter { entry ->
                entry.record.claims().isNotEmpty() && entry.record.claims().all { it.movement.account == UNIDENTIFIED } &&
                    claims.none { [_, claim] -> claim.landingVariants.any { it.sameAmountAs(entry.movement) } }
            }
    // Who each silent line has answered: a copy of the same claim, from another source, may be answered by it again.
    val takers = mutableMapOf<Entry, MutableList<Record>>()
    val answered = mutableMapOf<Long, Movement>()
    val named =
        claims.filter { [_, claim] ->
            val counted = claim.decidedVariants.single()
            claim.through.isEmpty() && counted.account != UNIDENTIFIED && counted.accountKey() !in speaking
        }
    for ([record, claim] in named) {
        val counted = claim.decidedVariants.single()
        val payer = owned.firstOrNull { it.record != record && it.isOtherEndOf(record, counted) }
        val silent =
            silentLines.firstOrNull { entry ->
                entry.record != record && entry.movement.assetKey() == counted.assetKey() &&
                    entry.movement.amount.compareTo(counted.amount) == 0 &&
                    takers[entry].orEmpty().all { record.repeatsInAnotherSource(it) }
            }
        val entry = payer ?: silent ?: continue
        if (payer == null) takers.getOrPut(entry) { mutableListOf() } += record
        answered[claim.id] = entry.movement
    }
    return answered
}

/** Both say the same of the same accounts, as two files that cover one day do. */
private fun Record.repeatsInAnotherSource(other: Record): Boolean {
    val own = ownLines().map { it.movement }
    val theirs = other.ownLines().map { it.movement }
    return source != other.source && own.isNotEmpty() && own.size == theirs.size &&
        own.all { mine -> theirs.any { mine.sameAmountAs(it) } }
}

/** This own line's record names [record]'s own line, and gives or takes as [claim], the only one of [record], says. */
private fun Entry.isOtherEndOf(
    record: Record,
    claim: Movement,
): Boolean =
    record.claims().size == 1 && movement.assetKey() == claim.assetKey() &&
        (movement.amount > BigDecimal.ZERO) == (claim.amount > BigDecimal.ZERO) &&
        this.record.claims().any { theirs ->
            theirs.landingVariants.any { landing -> record.ownLines().any { landing.sameAmountAs(it.movement) } }
        }

/**
 * Of two records of the same line, the newer one's claims count; if it makes none, the older one's do. Two records produced
 * at the same moment are neither newer, so both claims count and a disagreement between them sets the event aside.
 */
private fun outdatedClaimers(owned: List<Entry>): Set<Record> {
    val claiming = owned.map { it.record }.filter { record -> record.lines.any { it.standing == Standing.Claimed } }.toSet()
    return owned
        .groupBy { it.movement.legKey() }
        .values
        .flatMap { entries ->
            val records = entries.map { it.record }.filter { it in claiming }.distinct()
            val believed =
                entries.mapNotNull { entry ->
                    entry.line
                        ?.chosen
                        ?.get(ChosenFact.AMOUNT)
                        ?.let { it to entry.record.source }
                }
            believed.maxByOrNull { it.first }?.let { [_, source] -> return@flatMap records.filter { it.source != source } }
            val newest = records.mapNotNull { it.producedAt }.maxOrNull() ?: return@flatMap emptyList()
            val older = records.filter { record -> record.producedAt.let { it == null || it < newest } }
            val itemising = (records - older.toSet()).singleOrNull()?.let { latest -> older.lastOrNull { it.itemises(latest) } }
            if (itemising != null) records - itemising else older
        }.toSet()
}

/** This record's claims split [other]'s into more parts that add up to the same: a fee [other] counted in its payment. */
private fun Record.itemises(other: Record): Boolean = claims().size > other.claims().size && claimed().sameAs(other.claimed())

private fun Record.claims(): List<Line> = lines.filter { it.standing == Standing.Claimed }

private fun Record.claimed(): Map<String, BigDecimal> =
    claims().groupBy { it.movement.assetKey() }.mapValues { [_, lines] -> lines.map { it.movement.amount }.total() }

/**
 * The legs of one account and asset. One source's lines are each a leg. Sources whose totals agree, at the decimals both
 * give, are one movement: the line the others add up to, or their sum if it was rounded. So are those that differ only in how
 * their fee was rounded. Otherwise a sweep's credit stated
 * outright beats one worked out with a fee that differs only by rounding, and else the newest source wins. Null means
 * sources produced at the same moment disagree.
 */
private fun legsFor(
    entries: List<Entry>,
    setAsideOnTie: Boolean,
): List<ConcludedLeg>? {
    val bySource = entries.groupBy { it.record.source }
    if (bySource.size == 1) return entries.map { leg(it, listOf(it)) }
    val chosen =
        entries
            .mapNotNull { entry ->
                entry.line
                    ?.chosen
                    ?.get(ChosenFact.AMOUNT)
                    ?.let { it to entry.record.source }
            }.maxByOrNull { it.first }
    if (chosen != null) return assign(bySource.getValue(chosen.second), entries)
    val totals = bySource.mapValues { it.value.sum() }
    val agree = totals.values.all { first -> totals.values.all { agreeAtCommonDecimals(first, it) } }
    val newestFirst = bySource.values.sortedWith(compareBy(age) { it.last().record }).reversed()
    // Before agreement: a stated figure that ends in a zero it doesn't write looks less precise than one worked out.
    val stated = statedSweepCredit(newestFirst)
    if (stated != null) return assign(stated, entries)
    val precise = if (agree) totals.values.maxBy { it.decimals() } else preciseAfterFees(bySource.values)
    if (precise != null) {
        val chosen = newestFirst.minBy { it.size }
        if (chosen.size == 1) {
            val movement = chosen.single().movement
            val amount = if (!agree || precise.decimals() > movement.amount.decimals()) precise else movement.amount
            return listOf(leg(Entry(chosen.single().record, movement.copy(amount = amount), chosen.single().line), entries))
        }
        return assign(chosen, entries)
    }
    // The larger credit of a complete sweep remains authoritative when the API kept only a subset of its debits.
    val complete =
        newestFirst.firstOrNull { candidate ->
            newestFirst.any { other -> partialSweepOf(other.first().record, candidate.first().record) } &&
                newestFirst.none { other -> partialSweepOf(candidate.first().record, other.first().record) }
        }
    if (complete != null) return assign(complete, entries)
    val newest = newestFirst.first()
    val rivals = newestFirst.count { it.last().record.producedAt == newest.last().record.producedAt }
    if (rivals > 1 && setAsideOnTie) {
        // One that names no fee doesn't contradict one whose fee is all that is between them.
        val explained = preciseAfterFees(bySource.values, silentIsZero = true) ?: return null
        return assign(newestFirst.first { it.sum().compareTo(explained) == 0 }, entries)
    }
    return assign(newest, entries)
}

/**
 * What a sweep received, as the newest source that states it outright says, when every other source either says the same or
 * charges a fee to it and differs only by rounding, and at least one does. Such a source worked its figure out from amounts that were each rounded
 * by themselves, so it can be a last digit or two away from what arrived.
 */
private fun statedSweepCredit(newestFirst: List<List<Entry>>): List<Entry>? {
    val [workedOut, stated] = newestFirst.map { it.singleOrNull() ?: return null }.partition { it.chargedAFee() }
    val chosen = stated.firstOrNull()?.takeIf { workedOut.isNotEmpty() } ?: return null
    val amount = chosen.movement.amount
    val explained =
        stated.all { it.movement.amount.compareTo(amount) == 0 } &&
            workedOut.all { sweepCreditsRoundedAlike(amount, it.movement.amount, it.record.tradeDebits().size) }
    return if (explained) listOf(chosen) else null
}

private fun Entry.chargedAFee(): Boolean = line != null && record.lines.any { fee -> fee.feeOf?.let(record.lines::getOrNull) === line }

/**
 * The total of the source whose fee is the most precise, when all say the same before their fees and the fees differ only by
 * rounding. Each total has the decimals of what was traded, so a rounded fee doesn't show in how many it has. With
 * [silentIsZero] a source may name no fee, as an export does that rounds a tiny one to nothing.
 */
private fun preciseAfterFees(
    sources: Collection<List<Entry>>,
    silentIsZero: Boolean = false,
): BigDecimal? {
    val fees = sources.map { it.feeTaken() }
    if (fees.all { it == null } || (!silentIsZero && null in fees)) return null
    val totals = sources.zip(fees) { entries, fee -> entries.sum() to (fee ?: BigDecimal.ZERO) }
    val [total, fee] = totals.maxBy { [_, fee] -> fee.decimals() }
    val agree =
        totals.all { [other, taken] ->
            (other + taken).compareTo(total + fee) == 0 && (taken.compareTo(BigDecimal.ZERO) == 0 || agreeAtCommonDecimals(taken, fee))
        }
    return total.takeIf { agree }
}

private fun List<Entry>.sum(): BigDecimal = map { it.movement.amount }.total()

/** What the records of these entries say was charged to their account in their asset, or null if they name no fee. */
private fun List<Entry>.feeTaken(): BigDecimal? {
    val account = first().movement.legKey()
    return map { it.record }
        .distinct()
        .flatMap { record ->
            record.lines.filter { fee ->
                val charged = fee.feeOf?.let(record.lines::getOrNull)?.movement
                charged != null && charged.accountKey() to fee.movement.assetKey() == account
            }
        }.takeIf { it.isNotEmpty() }
        ?.map { it.movement.amount }
        ?.total()
}

/** The chosen source's entries become the legs, and every other entry is kept on the leg nearest its amount. */
private fun assign(
    chosen: List<Entry>,
    all: List<Entry>,
): List<ConcludedLeg> {
    val members = chosen.associateWith { mutableListOf(it) }
    for (other in all - chosen.toSet()) {
        val nearest = chosen.minBy { (it.movement.amount - other.movement.amount).abs() }
        members.getValue(nearest).add(other)
    }
    return chosen.map { leg(it, members.getValue(it)) }
}

/** Sub-legs come from the record whose document itemises the leg, then the newest. */
private fun leg(
    chosen: Entry,
    supporting: List<Entry>,
): ConcludedLeg =
    ConcludedLeg(
        chosen.movement,
        supporting.mapNotNull { it.line },
        supporting
            .filter { it.line?.subLines?.isNotEmpty() == true }
            .maxWithOrNull(compareBy(age) { it.record })
            ?.line
            ?.subLines
            .orEmpty(),
    )

/** A record is believed up to the first account that speaks for itself. */
private fun route(
    record: Record,
    line: Line,
    speaking: Set<String>,
    spoken: Set<Pair<String, String>>,
): List<Entry> {
    val counted = line.decidedVariants.single()
    // The other half of an exchange is claimed on the account itself, and counts until its statement says it in that asset.
    val speaks = { movement: Movement ->
        movement.accountKey() in speaking && (!line.exchanged || movement.accountKey() to movement.assetKey() in spoken)
    }
    val amount = counted.amount
    val entries = mutableListOf<Entry>()
    for (via in line.through) {
        val arrives = counted.copy(account = via.account, accountId = via.accountId)
        if (speaks(arrives)) return entries
        entries += Entry(record, arrives, line.takeIf { entries.isEmpty() })
        entries += Entry(record, arrives.copy(amount = -amount), null)
    }
    // A typed other half that names no account is still received somewhere: on Unidentified, so the money is not lost.
    val unknownHalf = line.exchanged && !record.speaks
    if (!speaks(counted) && (counted.account != UNIDENTIFIED || unknownHalf)) {
        entries += Entry(record, counted, line.takeIf { entries.isEmpty() })
    }
    return entries
}

/**
 * Whatever no record names goes to Unidentified, and a difference between records that share an identifier is a fee nobody
 * stated. Any other difference sets the event aside.
 */
private fun balance(
    ordered: List<Record>,
    legs: List<ConcludedLeg>,
    feeAccounts: Map<Long, FeeAccount>,
): Conclusion {
    val allLines = ordered.flatMap { it.lines }
    val exchanged = allLines.filter { it.exchanged }.map { it.movement.assetKey() }.toSet()
    val result = legs.toMutableList()
    val differences = mutableListOf<Unbalanced>()
    val unbalanced =
        legs
            .groupBy { it.movement.assetKey() }
            .filterKeys { exchanged.size < 2 || it !in exchanged }
            .mapValues { [_, assetLegs] -> assetLegs.map { it.movement.amount }.total() }
            .filterValues { it.compareTo(BigDecimal.ZERO) != 0 }
    for ([asset, total] in unbalanced) {
        val assetLegs = legs.filter { it.movement.assetKey() == asset }
        val unidentified =
            allLines.filter {
                it.standing == Standing.Claimed && it.movement.account == UNIDENTIFIED && it.movement.assetKey() == asset
            }
        val template = assetLegs.first().movement
        result +=
            if (unidentified.isNotEmpty()) {
                ConcludedLeg(Movement(UNIDENTIFIED, template.asset, -total, assetId = template.assetId), unidentified)
            } else {
                unstatedFee(ordered, assetLegs, total, feeAccounts) ?: unknownDifference(ordered, template, total) ?: run {
                    differences += Unbalanced(template.asset, total)
                    continue
                }
            }
    }
    // What a person joined can leave an exchange that receives nothing, or gives nothing, once an asset of it adds up.
    differences += oneSided(exchanged, legs)
    if (differences.isNotEmpty()) return Conclusion(ordered, emptyList(), SIDES_DISAGREE, differences)
    // Rows of one account that cancel out, joined by what a person said, move nothing anywhere. Nothing is out by any amount.
    val movesNothing = result.isNotEmpty() && result.all { it.own } && result.map { it.movement.legKey() }.distinct().size == 1
    if (movesNothing) return Conclusion(ordered, emptyList(), SIDES_DISAGREE)
    return Conclusion(ordered, result)
}

/** What doesn't add up if an exchange of [exchanged] assets doesn't both give and receive. */
private fun oneSided(
    exchanged: Set<String>,
    legs: List<ConcludedLeg>,
): List<Unbalanced> {
    if (exchanged.size < 2) return emptyList()
    val totals =
        legs
            .filter { it.movement.assetKey() in exchanged }
            .groupBy { it.movement.assetKey() }
            .values
            .map { assetLegs -> Unbalanced(assetLegs.first().movement.asset, assetLegs.map { it.movement.amount }.total()) }
    val both = totals.any { it.amount < BigDecimal.ZERO } && totals.any { it.amount > BigDecimal.ZERO }
    return if (both) emptyList() else totals.filter { it.amount.compareTo(BigDecimal.ZERO) != 0 }.ifEmpty { totals }
}

/** Where the rest goes, if a person said that nobody knows what it was. */
private fun unknownDifference(
    ordered: List<Record>,
    template: Movement,
    total: BigDecimal,
): ConcludedLeg? {
    if (ordered.none { it.decided.differenceUnknown != null }) return null
    return ConcludedLeg(
        Movement(UNIDENTIFIED, template.asset, -total, assetId = template.assetId),
        workedOut = "Nobody knows what the difference of ${total.abs().plain()} was",
    )
}

private fun unstatedFee(
    ordered: List<Record>,
    assetLegs: List<ConcludedLeg>,
    total: BigDecimal,
    feeAccounts: Map<Long, FeeAccount>,
): ConcludedLeg? {
    if (total >= BigDecimal.ZERO) return null
    val shared = ordered.flatMap { record -> record.identifiers.map { it to record.source } }.groupBy({ it.first }, { it.second })
    if (shared.values.none { it.distinct().size > 1 }) return null
    val sender = assetLegs.singleOrNull { it.own && it.movement.amount < BigDecimal.ZERO } ?: return null
    val arrived = assetLegs.filter { it.own && it.movement.amount > BigDecimal.ZERO }.map { it.movement.amount }
    if (arrived.isEmpty()) return null
    val from = sender.movement
    val fees = feeAccounts.feesOf(from)
    return ConcludedLeg(
        Movement(fees.name, from.asset, -total, accountId = fees.accountId, assetId = from.assetId),
        workedOut = "Worked out: ${(-from.amount).plain()} was sent, and ${arrived.total().plain()} arrived",
    )
}

internal fun checkTransactions(conclusions: List<Conclusion>): List<Conclusion> =
    conclusions.onEach { conclusion ->
        require(conclusion.setAside == null) { "A set-aside event has no transaction" }
        val exchanged =
            conclusion.records
                .flatMap { it.lines }
                .filter { it.exchanged }
                .map { it.movement.assetKey() }
                .toSet()
        val totals = conclusion.movements.groupBy { it.assetKey() }.filterKeys { exchanged.size < 2 || it !in exchanged }
        require(totals.values.all { legs -> legs.map { it.amount }.total().compareTo(BigDecimal.ZERO) == 0 }) {
            "A transaction does not balance"
        }
    }

/** A typed amount holds for the whole leg, whichever of its records it is about, unless a record was chosen since. */
private fun corrected(leg: ConcludedLeg): ConcludedLeg {
    val correction = leg.lines.mapNotNull { it.correction }.maxByOrNull { it.word } ?: return leg
    val choice = leg.lines.mapNotNull { it.chosen[ChosenFact.AMOUNT] }.maxOrNull()
    if (choice != null && choice > correction.word) return leg
    return leg.copy(movement = leg.movement.copy(amount = correction.value))
}

private fun Map<String, BigDecimal>.sameAs(other: Map<String, BigDecimal>): Boolean =
    keys == other.keys && all { [asset, amount] -> amount.compareTo(other.getValue(asset)) == 0 }

/**
 * A typed fee is another amount, beside what else is said of the account that paid it: it is charged and it goes to the fee
 * account, and neither is a second account of the same money.
 */
private fun Entry.typedFee(): Boolean {
    if (!record.source.isTyped) return false
    val index = record.lines.indexOfFirst { it.id == line?.id }
    return index >= 0 && (record.lines[index].feeOf != null || record.lines.any { it.feeOf == index })
}

/**
 * The claims of [record] that say where one side of a person's exchange came from or went: the other side is the other
 * record's, in another asset. It takes both sides to be said.
 */
private fun exchangedAway(
    record: Record,
    records: List<Record>,
): Set<Long> {
    val assets =
        records
            .flatMap { it.lines }
            .filter { it.exchanged }
            .map { it.movement.assetKey() }
            .toSet()
    if (assets.size < 2) return emptySet()
    val decided =
        record.lines
            .filter { it.standing == Standing.Own && it.decidedExchange }
            .map { it.movement.assetKey() }
            .toSet()
    return record.lines
        .filter { it.standing == Standing.Claimed && it.feeOf == null && it.movement.assetKey() in decided }
        .map { it.id }
        .toSet()
}

/**
 * What was typed about the parts of an amount goes on the leg of its account and asset, the nearest in amount. It is shown
 * instead of what a source itemised, and the newest of it wins.
 */
private fun Conclusion.itemisedBy(itemising: List<Record>): Conclusion {
    val legs = legs.toMutableList()
    for (line in itemising.flatMap { it.lines }) {
        val movement = line.movement
        val index =
            legs.indices
                .filter { legs[it].movement.legKey() == movement.legKey() }
                .minByOrNull { (legs[it].movement.amount - movement.amount).abs() } ?: continue
        legs[index] = legs[index].copy(lines = legs[index].lines + line, subLines = line.subLines)
    }
    return copy(records = records + itemising, legs = legs)
}
