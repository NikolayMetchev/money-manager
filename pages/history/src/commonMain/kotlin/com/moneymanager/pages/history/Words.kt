package com.moneymanager.pages.history

import com.moneymanager.core.db.CategoryChange
import com.moneymanager.core.queries.ChangeFacts
import com.moneymanager.core.queries.ChangedEntityFact
import com.moneymanager.core.queries.ChangedSource
import com.moneymanager.core.queries.ChangedSourceKind
import com.moneymanager.core.queries.DecisionMade
import com.moneymanager.core.queries.SourceAct

/** A change in words: what caused it, and what came of it. */
data class Wording(
    val title: String,
    val under: String = "",
    /** Lines of one kind that follow each other are one line. Null for one that always stands alone. */
    val alike: Alike? = null,
    /** It was added or downloaded, and brought nothing. Such downloads fold across days. */
    val nothingNew: Boolean = false,
)

/** What lines that fold have in common. */
sealed interface Alike {
    data object Answered : Alike

    data class Downloaded(
        val name: String,
    ) : Alike

    data object Changed : Alike

    data object Added : Alike
}

/** The facts of a decision by which a question is answered. */
private val ANSWERS = setOf("SAME_EVENT", "GAP", "QUESTION", "COMPARED", "NONE_OF_OURS", "DIFFERENCE_UNKNOWN")

/** The facts of a decision that is about payments, with what the screen calls each. */
private val PAYMENT_FACTS =
    mapOf(
        "DESCRIPTION" to "Description",
        "DATE" to "Date",
        "VOID" to "Didn't happen",
        "AMOUNT" to "Amount",
        "ACCOUNT" to "Account",
        "ASSET" to "Asset",
        "ATTRIBUTE" to "Details",
        "CATEGORY" to "Category",
        "REFUND" to "Refund",
        "EXCHANGED" to "Exchange",
        "ADOPT" to "Counted as ours",
        "NO_PAYSLIP" to "No payslip",
    )

/** The words of [facts]. [undone] is the change that it undid, if it is an undo. */
fun wording(
    facts: ChangeFacts,
    undone: ChangeFacts? = null,
): Wording {
    val version = facts.version
    return when {
        version != null -> Wording("Money Manager $version worked these out again", came(facts))
        facts.undid != null -> undoWording(facts, undone)
        else -> erasedWording(facts) ?: fromSources(facts) ?: decidedWording(facts)
    }
}

private fun erasedWording(facts: ChangeFacts): Wording? {
    val erased = facts.erased["ERASED"] ?: return null
    return Wording(if (erased == 1L) "A source was erased" else "$erased sources were erased", came(facts))
}

/** The words of a change of files and downloads. */
private fun fromSources(facts: ChangeFacts): Wording? {
    val read = facts.sources.any { it.kind != ChangedSourceKind.TYPED } || facts.erased.isNotEmpty()
    return if (read) sourceWording(facts) else null
}

/** The words of what a person did by hand. */
private fun decidedWording(facts: ChangeFacts): Wording {
    merged(facts.entities)?.let { return it }
    val categorising = facts.decisions.any { "CATEGORY" in it.facts }
    val payments = facts.decisions.filter { decision -> decision.facts.any { it in ANSWERS || it in PAYMENT_FACTS } }
    return when {
        facts.categories.isNotEmpty() && !categorising -> categoryWording(facts.categories)
        facts.sources.isNotEmpty() && facts.entities.isEmpty() -> typedWording(facts)
        payments.isNotEmpty() -> decisionWording(facts, payments)
        facts.entities.isNotEmpty() -> entityWording(facts.entities)
        facts.categories.isNotEmpty() -> categoryWording(facts.categories)
        else -> otherWording(facts)
    }
}

private fun otherWording(facts: ChangeFacts): Wording {
    val title =
        when {
            facts.withdrawn == 1L -> "You took back a decision"
            facts.withdrawn > 1L -> "You took back ${facts.withdrawn} decisions"
            facts.decisions.isEmpty() -> "Something was changed"
            else -> "You decided something"
        }
    return Wording(title, came(facts))
}

/** How many payments a change made, altered and removed, such as "340 new payments, 5 changed". */
private fun came(facts: ChangeFacts): String {
    val changed = facts.altered - facts.gone
    val parts =
        listOfNotNull(
            payments(facts.made, "new ").takeIf { facts.made > 0 },
            (if (facts.made > 0) "$changed changed" else "${payments(changed)} changed").takeIf { changed > 0 },
            "${facts.gone} ${if (facts.gone == 1L) "is" else "are"} gone".takeIf { facts.gone > 0 },
        )
    return parts.joinToString(", ")
}

internal fun payments(
    count: Long,
    kind: String = "",
): String = "$count ${kind}payment${if (count == 1L) "" else "s"}"

private fun undoWording(
    facts: ChangeFacts,
    undone: ChangeFacts?,
): Wording {
    val what = undone?.let { wording(it).title }.orEmpty()
    val again = undone?.undid != null
    val title =
        when {
            what.isEmpty() -> "You undid a change"
            again -> "You did again: " + what.removePrefix("You undid: ")
            else -> "You undid: $what"
        }
    val only = facts.made > 0 && facts.altered == 0L
    val under = if (only) "${payments(facts.made)} ${if (facts.made == 1L) "is" else "are"} back" else came(facts)
    return Wording(title, under)
}

private fun sourceWording(facts: ChangeFacts): Wording {
    val kept = facts.sources.filter { it.kind != ChangedSourceKind.TYPED }
    val erased = facts.erased.filterKeys { it != "ERASED" }
    val act =
        SourceAct.entries.firstOrNull { wanted -> kept.any { it.act == wanted } || erased.keys.any { it == wanted.name } }
            ?: SourceAct.OTHER
    val count = kept.size + erased.values.sum().toInt()
    val downloads = kept.filter { it.kind == ChangedSourceKind.DOWNLOAD }
    val connection =
        downloads
            .map { it.name }
            .distinct()
            .singleOrNull()
            ?.takeIf { downloads.size == count }
    val subject = subject(kept, count, act, connection)
    val answers = facts.decisions.size
    val nothing = act == SourceAct.ADDED && facts.made == 0L && facts.altered == 0L && answers == 0
    val under =
        listOfNotNull(
            if (nothing) "Nothing new" else came(facts).takeIf { it.isNotEmpty() },
            "with $answers ${if (answers == 1) "answer" else "answers"}".takeIf { answers > 0 },
        ).joinToString(", ")
    val alike =
        when {
            act != SourceAct.ADDED || answers > 0 -> null
            connection != null -> Alike.Downloaded(connection)
            else -> Alike.Added
        }
    return Wording(subject, under, alike, nothing)
}

private fun subject(
    kept: List<ChangedSource>,
    count: Int,
    act: SourceAct,
    connection: String?,
): String {
    val were = if (count == 1) "was" else "were"
    val did =
        when (act) {
            SourceAct.ADDED -> "added"
            SourceAct.REMOVED -> "removed"
            SourceAct.RESTORED -> "restored"
            SourceAct.READ_AGAIN -> "read again"
            SourceAct.OTHER -> "changed"
        }
    val name = kept.firstOrNull()?.name
    return when {
        connection != null && act == SourceAct.ADDED -> "$connection was downloaded"
        name == null && count == 1 -> "A source that has been erased was $did"
        name == null -> "$count sources that have been erased were $did"
        count == 1 -> "$name was $did"
        act == SourceAct.READ_AGAIN -> "$name and ${count - 1} other ${if (count == 2) "file" else "files"} were $did"
        kept.all { it.kind == ChangedSourceKind.FILE } && kept.size == count -> "$count files $were $did"
        else -> "$count sources $were $did"
    }
}

private fun typedWording(facts: ChangeFacts): Wording {
    val what = facts.payment?.description?.takeIf { it.isNotBlank() } ?: came(facts)
    val count = facts.sources.size
    val thing = if (count == 1) "a payment" else "$count payments"
    val title =
        when (facts.sources.first().act) {
            SourceAct.ADDED -> "You added $thing"
            SourceAct.REMOVED -> "You removed $thing you typed"
            SourceAct.RESTORED -> "You restored $thing you typed"
            SourceAct.READ_AGAIN, SourceAct.OTHER -> "You changed $thing you typed"
        }
    return Wording(title, what, Alike.Changed.takeIf { facts.sources.first().act == SourceAct.READ_AGAIN })
}

private fun decisionWording(
    facts: ChangeFacts,
    decisions: List<DecisionMade>,
): Wording {
    val named = facts.payment?.description?.takeIf { it.isNotBlank() }
    if (decisions.all { decision -> decision.facts.any { it in ANSWERS } }) {
        return Wording("You answered a question", named ?: came(facts), Alike.Answered)
    }
    val fields = decisions.flatMap { it.facts }.mapNotNull { PAYMENT_FACTS[it] }.distinct()
    val categorised = decisions.filter { "CATEGORY" in it.facts }
    if (categorised.size == decisions.size && categorised.size > 1) {
        val category =
            categorised
                .map { it.category }
                .distinct()
                .singleOrNull()
        val under = category?.ifEmpty { "No category" }.orEmpty()
        return Wording("You gave ${payments(categorised.size.toLong())} a category", under)
    }
    if (named != null && facts.made + facts.altered <= 1) {
        val under =
            categorised
                .singleOrNull()
                ?.category
                ?.takeIf { it.isNotEmpty() && fields.size == 1 }
                ?: fields.joinToString(", ")
        return Wording("You changed $named", under, Alike.Changed)
    }
    val count = maxOf(facts.altered + facts.made, 1)
    return Wording("You changed ${payments(count)}", fields.joinToString(", "), Alike.Changed.takeIf { count == 1L })
}

private fun kindName(kind: String?): String =
    when (kind) {
        "ACCOUNT" -> "account"
        "PERSON" -> "person"
        "ASSET" -> "asset"
        else -> "thing"
    }

private fun plural(kind: String?): String = if (kind == "PERSON") "people" else "${kindName(kind)}s"

private fun article(kind: String?): String = if (kindName(kind).first() in "aeiou") "an" else "a"

private fun merged(entities: List<ChangedEntityFact>): Wording? {
    val merge = entities.firstOrNull { it.fact == "MERGED_INTO" } ?: return null
    val title = if (merge.added) "You merged two ${plural(merge.kind)}" else "You separated two ${plural(merge.kind)}"
    return Wording(title, "${merge.name} into ${merge.intoName}")
}

private fun entityWording(entities: List<ChangedEntityFact>): Wording {
    val names = entities.filter { it.fact == "SHOWN_NAME" }
    val new = names.firstOrNull { it.added }
    val old = names.firstOrNull { !it.added }
    if (new != null && old != null) {
        return Wording("You renamed ${article(new.kind)} ${kindName(new.kind)}", "${old.value} → ${new.value}")
    }
    if (new != null) return Wording("You added ${article(new.kind)} ${kindName(new.kind)}", new.value)
    if (old != null) return Wording("You deleted ${article(old.kind)} ${kindName(old.kind)}", old.value)
    val first = entities.first()
    val labels = entities.map { it.label }.distinct()
    return Wording("You changed ${first.name}", labels.joinToString(", "), Alike.Changed)
}

private fun categoryWording(changes: List<CategoryChange>): Wording {
    // One below a renamed or moved one only has another path.
    val own =
        changes.firstOrNull { change ->
            val before = change.before
            before == null ||
                before.name != change.after.name ||
                before.parent != change.after.parent ||
                before.removed != change.after.removed
        } ?: changes.first()
    val before = own.before
    val after = own.after
    return when {
        before == null -> Wording("You added a category", after.name)
        after.removed && !before.removed -> Wording("You removed a category", before.name)
        !after.removed && before.removed -> Wording("You restored a category", after.name)
        before.name != after.name -> Wording("You renamed a category", "${before.name} → ${after.name}")
        else -> Wording("You moved a category", after.path.joinToString(" / "))
    }
}
