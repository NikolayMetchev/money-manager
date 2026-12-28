package com.moneymanager.apiimporter

import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Value
import kotlin.time.Instant

/** What a first download would ask of one request, to be said under its pages and dates. */
data class RequestPlan(
    /** How many windows of dates, or null without dates. */
    val windows: Int?,
    /** The first two addresses, with what isn't known yet written as the strategy writes it. */
    val addresses: List<String>,
)

/** The plan of [request] as a first download at [now] would ask it. Nothing is sent. */
fun Strategy.plan(
    request: Request,
    now: Instant,
): RequestPlan {
    val base = api?.url?.trimEnd('/').orEmpty()
    val path = if (request.path.startsWith("http")) request.path else base + request.path
    val query = request.query.map { [name, value] -> name to ((value as? Value.Text)?.template ?: "…") }
    val window = request.window
    val dated = window?.let { windows(it, now, null) }
    val paging = request.paging

    fun address(
        bounds: List<Pair<String, String>>,
        page: Pair<String, String>?,
    ): String {
        val size = paging?.sizeParameter?.let { name -> name to paging.size.toString() }
        val all = query + bounds + listOfNotNull(size, page)
        return path + if (all.isEmpty()) "" else all.joinToString("&", "?") { [name, value] -> "$name=$value" }
    }

    fun boundsOf(each: TimeWindow): List<Pair<String, String>> {
        val asked = window ?: return emptyList()
        return listOfNotNull(
            asked.from to windowText(each.from, asked.format),
            asked.to?.let { it to windowText(each.to, asked.format) },
        )
    }
    val first =
        paging?.takeIf { it.kind == PagingKind.OFFSET }?.let { it.send to if (it.pages) "1" else "0" }
    val next =
        paging?.let {
            when (it.kind) {
                PagingKind.OFFSET -> it.send to if (it.pages) "2" else (it.size?.toString() ?: "…")
                PagingKind.TOKEN -> it.send to "{${it.read.orEmpty()}}"
                PagingKind.LAST -> it.send to "{the last ${it.read.orEmpty()}}"
                PagingKind.OLDEST -> it.send to "{the oldest ${it.read.orEmpty()}}"
            }
        }
    val addresses =
        when {
            dated == null -> listOfNotNull(address(emptyList(), first), next?.let { address(emptyList(), it) })
            dated.size > 1 -> dated.take(2).map { address(boundsOf(it), first) }
            else -> listOfNotNull(dated.firstOrNull()?.let { address(boundsOf(it), first) })
        }
    return RequestPlan(dated?.size, addresses)
}
