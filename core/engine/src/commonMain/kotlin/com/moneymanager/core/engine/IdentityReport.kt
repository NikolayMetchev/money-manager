package com.moneymanager.core.engine

import kotlin.time.Instant

internal data class IdentityReport(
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
) {
    val keys get() = names.map(::nameKey).toSet()
    val unique get() = identifiers.filterNot { it.shareable }
    val shared get() = identifiers.filter { it.shareable }
}

internal class IdentityGroup(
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

private class IdentityIndex {
    private val forced = mutableMapOf<Long, IdentityGroup>()
    val groups = mutableListOf<IdentityGroup>()
    private val byUnique = mutableMapOf<ReportedIdentifier, MutableSet<IdentityGroup>>()
    private val byShared = mutableMapOf<ReportedIdentifier, MutableSet<IdentityGroup>>()
    private val byName = mutableMapOf<String, MutableSet<IdentityGroup>>()

    fun add(
        group: IdentityGroup,
        report: IdentityReport,
    ) {
        group.add(report)
        for (identifier in report.unique) byUnique.getOrPut(identifier) { mutableSetOf() }.add(group)
        for (identifier in report.shared) byShared.getOrPut(identifier) { mutableSetOf() }.add(group)
        for (name in report.keys) byName.getOrPut(name) { mutableSetOf() }.add(group)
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
                report.keys
                    .flatMap { byName[it].orEmpty() }
                    .filter { it.supportedBy(report) }
                    .toSet()
            }

    private fun moveGroup(
        other: IdentityGroup,
        target: IdentityGroup,
    ) {
        for (member in other.reports) {
            for (identifier in member.unique) byUnique[identifier]?.remove(other)
            for (identifier in member.shared) byShared[identifier]?.remove(other)
            for (name in member.keys) byName[name]?.remove(other)
            add(target, member)
        }
        groups.remove(other)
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
            matches.isNotEmpty() -> null
            report.keys.isNotEmpty() || report.unique.isNotEmpty() -> newGroup()
            else -> null
        }
    }
}

/** Resolve stable identifiers before names in a deterministic evidence order. */
internal fun groupIdentities(reports: List<IdentityReport>): List<IdentityGroup> {
    val index = IdentityIndex()
    val ordered =
        reports.filterNot { it.ambiguous }.sortedWith(
            compareByDescending<IdentityReport> { it.forced != null }
                .thenByDescending { it.unique.isNotEmpty() }
                .thenByDescending { it.own }
                .thenBy { it.keys.sorted().joinToString() }
                .thenBy { it.unique.sortedWith(compareBy(ReportedIdentifier::type, ReportedIdentifier::value)).joinToString() }
                .thenByDescending { it.producedAt },
        )
    val unresolved = mutableListOf<IdentityReport>()
    for (report in ordered) {
        val group = index.choose(report)
        if (group != null) index.add(group, report) else unresolved.add(report)
    }
    for (report in unresolved) index.candidates(report).singleOrNull()?.let { index.add(it, report) }
    return index.groups
}

internal fun IdentityGroup.displayName(): String =
    reports
        .sortedWith(compareByDescending<IdentityReport> { it.typed }.thenByDescending { it.own }.thenByDescending { it.producedAt })
        .firstNotNullOfOrNull { it.names.firstOrNull() }
        ?: identifiers.firstOrNull { !it.shareable }?.value
        ?: error("An identity group must have a name or an exclusive identifier")
