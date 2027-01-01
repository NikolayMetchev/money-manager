package com.moneymanager.presenter.strategy

import com.moneymanager.apiimporter.RequestPlan
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.ExchangeAuth
import com.moneymanager.domain.model.rules.JwtAlgorithm
import com.moneymanager.domain.model.rules.JwtAuth
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Placement
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.SignAlgorithm
import com.moneymanager.domain.model.rules.SignAuth
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.TokenAuth
import com.moneymanager.domain.model.rules.Window

/** Changes how the server is talked to. Unchanged for a strategy of files. */
fun Strategy.withApi(edit: Api.() -> Api): Strategy = api?.let { copy(api = it.edit()) } ?: this

fun Strategy.withRequest(
    index: Int,
    request: Request,
): Strategy = copy(requests = requests.mapIndexed { at, old -> if (at == index) request else old })

/** A request at the end, under a name that no other has. */
fun Strategy.withRequestAdded(): Strategy {
    var number = requests.size + 1
    while (requests.any { it.name == "request $number" }) number++
    return copy(requests = requests + Request(name = "request $number", path = "/"))
}

fun Strategy.withRequestRemoved(index: Int): Strategy = copy(requests = requests.filterIndexed { at, _ -> at != index })

/** Whether the request at [index] can go [by] places: one can only be asked once for the items of one above it. */
fun Strategy.canMoveRequest(
    index: Int,
    by: Int,
): Boolean {
    val to = index + by
    if (index !in requests.indices || to !in requests.indices) return false
    val moved = requests.toMutableList().apply { add(to, removeAt(index)) }
    return moved.withIndex().all { [at, request] ->
        val parent = request.forEach
        parent == null || moved.take(at).any { it.name == parent }
    }
}

fun Strategy.withRequestMoved(
    index: Int,
    by: Int,
): Strategy =
    if (canMoveRequest(index, by)) {
        copy(requests = requests.toMutableList().apply { add(index + by, removeAt(index)) })
    } else {
        this
    }

/**
 * The request at [index] called [name], wherever it is named. Unchanged if [name] is blank or another request has it.
 * Responses kept under the old name aren't read any more.
 */
fun Strategy.withRequestRenamed(
    index: Int,
    name: String,
): Strategy {
    val old = requests.getOrNull(index)?.name ?: return this
    val new = name.trim()
    val taken = requests.any { it.name == new }
    if (new == old || taken || !new.isRequestName()) return this
    val renamed =
        copy(
            requests =
                requests.mapIndexed { at, request ->
                    request.copy(
                        name = if (at == index) new else request.name,
                        forEach = if (request.forEach == old) new else request.forEach,
                    )
                },
        )
    // Every value that reads it is written `{@name.` or `{@name[`, in the strategy's file as anywhere.
    val text =
        StrategyJson
            .write(renamed)
            .replace("{@$old.", "{@$new.")
            .replace("{@$old[", "{@$new[")
    return StrategyJson.read(text)
}

// A name is read inside a template, so it has none of the signs that end one.
private fun String.isRequestName(): Boolean = isNotEmpty() && none { it in "{}[]." }

/** The kind of proof that a server asks for. */
enum class ProofKind(
    val title: String,
) {
    NONE("None"),
    TOKEN("A token"),
    EXCHANGE("A token exchanged for an id and a secret"),
    SIGN("Signed requests"),
    JWT("A signed document"),
}

val Auth.kind: ProofKind
    get() =
        when {
            token != null -> ProofKind.TOKEN
            exchange != null -> ProofKind.EXCHANGE
            sign != null -> ProofKind.SIGN
            jwt != null -> ProofKind.JWT
            else -> ProofKind.NONE
        }

/** Another kind of proof, with what it needs to start. What the kind it was said is lost, and undo brings it back. */
fun Auth.of(kind: ProofKind): Auth =
    if (kind == this.kind) {
        this
    } else {
        when (kind) {
            ProofKind.NONE -> Auth()
            ProofKind.TOKEN -> Auth(token = TokenAuth())
            ProofKind.EXCHANGE -> Auth(exchange = ExchangeAuth(url = "/oauth/token"))
            ProofKind.SIGN -> Auth(sign = SignAuth(SignAlgorithm.HMAC_SHA256, message = emptyList(), signature = Placement(header = "")))
            ProofKind.JWT -> Auth(jwt = JwtAuth(JwtAlgorithm.DETECT, claims = emptyMap()))
        }
    }

/** Where a value is put, as one of a header, a query parameter or a form field. */
enum class PlaceKind(
    val title: String,
) {
    HEADER("header"),
    QUERY("query parameter"),
    FORM("form field"),
}

val Placement.kind: PlaceKind
    get() =
        when {
            query != null -> PlaceKind.QUERY
            form != null -> PlaceKind.FORM
            else -> PlaceKind.HEADER
        }

val Placement.named: String get() = header ?: query ?: form.orEmpty()

fun placed(
    kind: PlaceKind,
    name: String,
): Placement =
    when (kind) {
        PlaceKind.HEADER -> Placement(header = name)
        PlaceKind.QUERY -> Placement(query = name)
        PlaceKind.FORM -> Placement(form = name)
    }

/** [this] with the entry at [index] called [name], in the order they are in. Unchanged if another has the name. */
fun <V> Map<String, V>.renamedAt(
    index: Int,
    name: String,
): Map<String, V> {
    if (entries.withIndex().any { [at, entry] -> at != index && entry.key == name }) return this
    return entries.withIndex().associate { [at, entry] -> (if (at == index) name else entry.key) to entry.value }
}

fun <V> Map<String, V>.without(index: Int): Map<String, V> = entries.filterIndexed { at, _ -> at != index }.associate { it.key to it.value }

/** A name for one more entry that no other has: blank while that is free. */
fun <V> Map<String, V>.added(value: V): Map<String, V> {
    var name = ""
    var number = 2
    while (name in this) name = "name ${number++}"
    return this + (name to value)
}

/** What the dates of this window make a first download ask, in a sentence. */
fun Window.sentence(plan: RequestPlan): String {
    val asked = "The first download asks for ${thousands(goBack)} days"
    val windows = plan.windows ?: return "$asked."
    return if (days == null) "$asked, at once." else "$asked, in ${count(windows, "window")} of $days."
}

/** How the next page is asked for, in a sentence. */
fun Paging.sentence(): String {
    val many = size?.let { ", $it at a time" }.orEmpty()
    return when (kind) {
        PagingKind.OFFSET -> {
            "Asks for the next page with $send, counted in ${if (pages) "pages" else "items"}$many."
        }

        PagingKind.TOKEN -> {
            "Asks for the next page with $send, taken from ${read ?: "the answer"}$many, while the answer gives one."
        }

        PagingKind.LAST -> {
            val later = if (resume) " A later download goes on from there." else ""
            "Asks for the items after the last with $send, taken from its ${read ?: "id"}$many.$later"
        }

        PagingKind.OLDEST -> {
            "Asks for older items with $send, the oldest ${read ?: "time"} so far$many, until a page is empty."
        }
    }
}

private fun thousands(number: Int): String =
    number
        .toString()
        .reversed()
        .chunked(THREE)
        .joinToString(",")
        .reversed()

private const val THREE = 3

/** Removes the request at [index], and shows the one that took its place. */
fun EditorSession.removeRequest(index: Int) {
    change { it.withRequestRemoved(index) }
    val last =
        state.value.draft
            ?.requests
            ?.lastIndex ?: 0
    chooseRequest(minOf(index, last).coerceAtLeast(0))
}
