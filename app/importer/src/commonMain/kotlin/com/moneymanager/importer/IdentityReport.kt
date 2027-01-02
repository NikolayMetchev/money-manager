package com.moneymanager.importer

import com.moneymanager.domain.model.AssetKind
import com.moneymanager.observationmatcher.nameKey
import kotlin.time.Instant

data class IdentityReport(
    val id: Long,
    val source: Long,
    val producedAt: Instant,
    val own: Boolean,
    val names: List<String>,
    val identifiers: Set<ReportedIdentifier>,
    val previous: Long?,
    val forced: Long?,
    val through: List<Long> = emptyList(),
    val typed: Boolean = false,
    val ambiguous: Boolean = false,
    val reportedNames: List<String> = names,
    val catalog: Boolean = false,
    val assetKind: String? = null,
    val decimals: Long? = null,
    /** The people the source says own it. */
    val owners: Set<Long> = emptySet(),
    /** Whether the source says how others write that money goes through it, as PayPal's does. */
    val passesOn: Boolean = false,
) {
    // Grouping asks for these again and again, and sorting asks at every comparison, so each is made once.
    val keys by lazy { names.map(::nameKey).toSet() }
    val unique by lazy { identifiers.filterNot { it.shareable } }

    /** A bank account also says its account number, which a statement that has no bank code writes alone. */
    val shared by lazy { identifiers.filter { it.shareable } + identifiers.mapNotNull { it.accountNumber() } }

    val nameOrder by lazy { keys.sorted().joinToString() }
    val uniqueOrder by lazy { unique.sortedWith(compareBy(ReportedIdentifier::type, ReportedIdentifier::value)).joinToString() }
}

class IdentityGroup(
    val reports: MutableList<IdentityReport> = mutableListOf(),
    val forced: Long? = null,
) {
    val identifiers: MutableSet<ReportedIdentifier> = mutableSetOf()
    val names: MutableSet<String> = mutableSetOf()

    fun add(report: IdentityReport) {
        reports.add(report)
        identifiers.addAll(report.identifiers)
        names.addAll(report.keys)
    }

    fun supportedBy(report: IdentityReport): Boolean =
        report.unique.none { reported -> identifiers.any { it.type == reported.type && !it.shareable && it.value != reported.value } }
}

private class IdentityIndex(
    private val kind: String,
) {
    private val forced = mutableMapOf<Long, IdentityGroup>()
    val groups = mutableListOf<IdentityGroup>()
    private val byUnique = mutableMapOf<ReportedIdentifier, MutableSet<IdentityGroup>>()
    private val byShared = mutableMapOf<ReportedIdentifier, MutableSet<IdentityGroup>>()
    private val byName = mutableMapOf<String, MutableSet<IdentityGroup>>()
    private val byPublicCode = mutableMapOf<String, MutableSet<IdentityGroup>>()
    private val byProviderCode = mutableMapOf<String, MutableSet<IdentityGroup>>()

    fun add(
        group: IdentityGroup,
        report: IdentityReport,
    ) {
        group.add(report)
        for (identifier in report.unique) byUnique.getOrPut(identifier) { mutableSetOf() }.add(group)
        for (identifier in report.shared) byShared.getOrPut(identifier) { mutableSetOf() }.add(group)
        for (name in report.keys) byName.getOrPut(name) { mutableSetOf() }.add(group)
        for (identifier in report.identifiers) {
            if (identifier.isPublicCode()) byPublicCode.getOrPut(identifier.value.uppercase()) { mutableSetOf() }.add(group)
            if (identifier.providerCode) byProviderCode.getOrPut(identifier.value.uppercase()) { mutableSetOf() }.add(group)
        }
    }

    private fun newGroup(forcedId: Long? = null): IdentityGroup = IdentityGroup(forced = forcedId).also { groups.add(it) }

    private fun exact(report: IdentityReport): Set<IdentityGroup> = report.unique.flatMap { byUnique[it].orEmpty() }.toSet()

    fun candidates(report: IdentityReport): Set<IdentityGroup> =
        exact(report)
            .ifEmpty {
                report.shared
                    .flatMap { byShared[it].orEmpty() }
                    .filter { it.supportedBy(report) }
                    .toSet()
            }.ifEmpty {
                providerCandidates(report)
            }.ifEmpty {
                report.keys
                    .flatMap { byName[it].orEmpty() }
                    .filter { it.supportedBy(report) }
                    .toSet()
            }

    private fun providerCandidates(report: IdentityReport): Set<IdentityGroup> {
        if (kind != "ASSET") return emptySet()
        val codes = report.identifiers.filter { it.providerCode }.map { it.value.uppercase() }
        return codes
            .flatMap { byPublicCode[it].orEmpty() }
            .filter { it.supportedBy(report) }
            .toSet()
            .ifEmpty { codes.flatMap { byProviderCode[it].orEmpty() }.filter { it.supportedBy(report) }.toSet() }
    }

    private fun moveGroup(
        other: IdentityGroup,
        target: IdentityGroup,
    ) {
        for (member in other.reports) {
            for (identifier in member.unique) byUnique[identifier]?.remove(other)
            for (identifier in member.shared) byShared[identifier]?.remove(other)
            for (name in member.keys) byName[name]?.remove(other)
            for (identifier in member.identifiers) {
                if (identifier.isPublicCode()) byPublicCode[identifier.value.uppercase()]?.remove(other)
                if (identifier.providerCode) byProviderCode[identifier.value.uppercase()]?.remove(other)
            }
            add(target, member)
        }
        groups.remove(other)
    }

    /**
     * The account of a statement that gives only a name, which several have. A statement speaks for an account of its own, so
     * payees that share its name don't leave it with none. Null if one that has the name could be it.
     */
    private fun statementAmongPayees(
        report: IdentityReport,
        named: Set<IdentityGroup>,
    ): IdentityGroup? {
        if (kind != "ACCOUNT" || !report.own || report.identifiers.isNotEmpty()) return null
        val spokenFor = named.filter { it.isSpokenFor }
        return when {
            spokenFor.isEmpty() -> newGroup()
            else -> spokenFor.singleOrNull()?.takeIf { group -> group.forced == null && group.identifiers.isEmpty() }
        }
    }

    /**
     * An account that money passes through, for a payee written as its bare name, which others have too: they are accounts
     * that somebody paid, each with an identifier of its own. Null if it isn't the only one of them that is spoken for.
     */
    private fun passThroughAmongPayees(
        report: IdentityReport,
        named: Set<IdentityGroup>,
    ): IdentityGroup? {
        if (kind != "ACCOUNT" || report.own || report.identifiers.isNotEmpty()) return null
        return named.singleOrNull { it.isSpokenFor }?.takeIf { group -> group.reports.any { it.passesOn } }
    }

    fun choose(report: IdentityReport): IdentityGroup? {
        report.forced?.let { return forced.getOrPut(it) { newGroup(it) } }
        report.previous?.let { forced[it] }?.let { return it }
        val exact = exact(report)
        if (exact.size > 1 && exact.mapNotNull { it.forced }.distinct().size <= 1) {
            val target = exact.firstOrNull { it.forced != null } ?: exact.first()
            for (other in exact - target) moveGroup(other, target)
            return target
        }
        val matches = candidates(report)
        return when {
            matches.size == 1 -> matches.single()
            matches.isNotEmpty() -> passThroughAmongPayees(report, matches) ?: statementAmongPayees(report, matches)
            report.keys.isNotEmpty() || report.unique.isNotEmpty() -> newGroup()
            kind == "ASSET" && report.identifiers.isNotEmpty() -> newGroup()
            else -> null
        }
    }
}

/** Whether a statement speaks for it or a person knows it, so it is more than somebody that money went to. */
internal val IdentityGroup.isSpokenFor get() = forced != null || reports.any { it.own || it.typed }

/** Resolve stable identifiers before names in a deterministic evidence order. */
internal fun groupIdentities(
    reports: List<IdentityReport>,
    kind: String,
): List<IdentityGroup> {
    val index = IdentityIndex(kind)
    val ordered =
        reports.filterNot { it.ambiguous }.sortedWith(
            compareByDescending<IdentityReport> { it.forced != null }
                .thenByDescending { it.catalog || it.typed }
                .thenByDescending { it.identifiers.any(ReportedIdentifier::isPublicCode) }
                .thenByDescending { it.unique.isNotEmpty() }
                .thenByDescending { it.own }
                .thenBy { it.nameOrder }
                .thenBy { it.uniqueOrder }
                .thenByDescending { it.producedAt },
        )
    val unresolved = mutableListOf<IdentityReport>()
    for (report in ordered) {
        val group = index.choose(report)
        if (group != null) index.add(group, report) else unresolved.add(report)
    }
    for (report in unresolved) index.candidates(report).singleOrNull()?.let { index.add(it, report) }
    return index.groups.filter { group -> group.reports.any { !it.catalog || it.isCatalogueCurrency() } }
}

private fun IdentityReport.isCatalogueCurrency(): Boolean =
    assetKind == AssetKind.CURRENCY.name && identifiers.any { it.type == "Currency code" }

private val IdentityGroup.byAuthority: List<IdentityReport>
    get() =
        reports
            .sortedWith(compareByDescending<IdentityReport> { it.typed }.thenByDescending { it.own }.thenByDescending { it.producedAt })

/** The name a person chose, if it still has it, spelt as the report with the most say spells it. */
internal fun IdentityGroup.chosenName(key: String): String? =
    byAuthority.firstNotNullOfOrNull { report -> report.names.firstOrNull { nameKey(it) == key } }

fun IdentityGroup.displayName(): String =
    byAuthority
        .firstNotNullOfOrNull { it.names.firstOrNull() }
        ?: identifiers.firstOrNull { it.isPublicCode() || it.providerCode }?.value
        ?: identifiers.firstOrNull { !it.shareable }?.value
        ?: identifiers.firstOrNull()?.value
        ?: error("An identity group must have a name or an exclusive identifier")

internal fun ReportedIdentifier.isPublicCode(): Boolean =
    type.equals("Currency code", ignoreCase = true) || type.equals("Ticker", ignoreCase = true)

internal fun IdentityGroup.assetSymbol(): String =
    identifiers.firstOrNull { it.type.equals("Currency code", ignoreCase = true) }?.value
        ?: identifiers.firstOrNull { it.type.equals("Ticker", ignoreCase = true) }?.value
        ?: identifiers.firstOrNull { it.providerCode }?.value
        ?: displayName()

/** An unexplained readable code with competing exclusive IDs must not choose one ID for itself. */
internal fun ambiguousProviderReports(reports: List<IdentityReport>): Set<Long> {
    val authoritative = reports.filter { it.catalog || it.typed }.flatMap { it.unique }.toSet()
    val byCode =
        reports
            .filter { !it.catalog && !it.typed && it.forced == null }
            .flatMap { report ->
                report.identifiers.filter { it.providerCode && it.shareable }.map { it to report }
            }.groupBy({ it.first }, { it.second })
    return byCode.values
        .flatMap { candidates ->
            val unresolved = candidates.filter { report -> report.unique.none { it in authoritative } }
            val competing =
                unresolved.flatMap { it.unique }.groupBy { it.type }.any { [_, ids] -> ids.map { it.value }.distinct().size > 1 }
            if (competing) unresolved.map { it.id } else emptyList()
        }.toSet()
}

private fun ReportedIdentifier.accountNumber(): ReportedIdentifier? {
    if (type != "Bank account") return null
    val parts = value.split(' ')
    return ReportedIdentifier(ACCOUNT_NUMBER, "${parts.first()} ${parts.last()}", true)
}

/**
 * A payment that names the holder of the statement's account, and no identifier, went to or came from another of their
 * accounts, and the source doesn't say which: a claim with no account. Who holds the account is known once its reports are
 * grouped, from any of them (another source's, or what a person typed), so the claims are found then and the reports grouped
 * again without them. Null if there are none.
 */
internal fun regroupHoldersOwnAccounts(
    reports: List<IdentityReport>,
    groups: List<IdentityGroup>,
): List<IdentityGroup>? {
    val holders = mutableMapOf<Long, MutableSet<Long>>()
    for (group in groups) {
        val people = group.reports.flatMap { it.owners }.toSet()
        if (people.isEmpty()) continue
        for (report in group.reports.filter { it.own }) holders.getOrPut(report.source) { mutableSetOf() }.addAll(people)
    }
    val holdersOwn =
        reports
            .filter { report ->
                !report.own && !report.ambiguous && report.forced == null && report.unique.isEmpty() &&
                    report.owners.any { it in holders[report.source].orEmpty() }
            }.map { it.id }
            .toSet()
    if (holdersOwn.isEmpty()) return null
    return groupIdentities(reports.map { if (it.id in holdersOwn) it.copy(ambiguous = true) else it }, "ACCOUNT")
}
