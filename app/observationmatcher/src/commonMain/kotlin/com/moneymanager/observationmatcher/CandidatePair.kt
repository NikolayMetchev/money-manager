package com.moneymanager.observationmatcher

internal data class CandidatePair(
    val first: Int,
    val second: Int,
    val distance: Long,
)

/** Find independent pairs in each connected component, maximizing count before minimizing total distance. */
internal fun selectPairs(candidates: List<CandidatePair>): List<CandidatePair> {
    val incident = candidates.flatMap { listOf(it.first to it, it.second to it) }.groupBy({ it.first }, { it.second })
    val remaining = incident.keys.toMutableSet()
    val result = mutableListOf<CandidatePair>()
    while (remaining.isNotEmpty()) {
        val component = mutableSetOf(remaining.first())
        val queue = ArrayDeque(component)
        while (queue.isNotEmpty()) {
            val vertex = queue.removeFirst()
            for (edge in incident[vertex].orEmpty()) {
                val next = edge.other(vertex)
                if (component.add(next)) queue.addLast(next)
            }
        }
        remaining.removeAll(component)
        val edges = component.flatMap { incident[it].orEmpty() }.distinct()
        val sides = bipartition(component, incident)
        result.addAll(if (sides == null) generalPairs(component, incident) else bipartitePairs(edges, sides))
    }
    return result
}

private fun CandidatePair.other(vertex: Int): Int = if (first == vertex) second else first

private fun bipartition(
    vertices: Set<Int>,
    incident: Map<Int, List<CandidatePair>>,
): Map<Int, Boolean>? {
    val first = vertices.first()
    val sides = mutableMapOf(first to false)
    val queue = ArrayDeque(listOf(first))
    while (queue.isNotEmpty()) {
        val vertex = queue.removeFirst()
        val opposite = !sides.getValue(vertex)
        for (edge in incident[vertex].orEmpty()) {
            val next = edge.other(vertex)
            val assigned = sides[next]
            if (assigned == null) {
                sides[next] = opposite
                queue.addLast(next)
            } else if (assigned != opposite) {
                return null
            }
        }
    }
    return sides
}

/** Successive shortest augmenting paths can undo an earlier pair to make room for another. */
private fun bipartitePairs(
    edges: List<CandidatePair>,
    sides: Map<Int, Boolean>,
): List<CandidatePair> {
    val selected = mutableSetOf<CandidatePair>()
    while (true) {
        val path = shortestPath(edges, sides, selected)
        if (path.isEmpty()) break
        for (edge in path) {
            if (!selected.add(edge)) selected.remove(edge)
        }
    }
    return selected.toList()
}

private fun shortestPath(
    edges: List<CandidatePair>,
    sides: Map<Int, Boolean>,
    selected: Set<CandidatePair>,
): List<CandidatePair> {
    val vertices = sides.keys.sorted()
    val matched = selected.flatMap { listOf(it.first, it.second) }.toSet()
    val distances = vertices.filter { !sides.getValue(it) && it !in matched }.associateWith { 0L }.toMutableMap()
    val previous = mutableMapOf<Int, CandidatePair>()
    var remainingIterations = vertices.size
    while (remainingIterations > 0) {
        if (!relaxPaths(edges, sides, selected, distances, previous)) break
        remainingIterations--
    }
    var endpoint =
        vertices.filter { sides.getValue(it) && it !in matched && it in distances }.minByOrNull { distances.getValue(it) }
            ?: return emptyList()
    val path = mutableListOf<CandidatePair>()
    while (endpoint in previous) {
        val edge = previous.getValue(endpoint)
        path.add(edge)
        endpoint = edge.other(endpoint)
    }
    return path
}

private fun relaxPaths(
    edges: List<CandidatePair>,
    sides: Map<Int, Boolean>,
    selected: Set<CandidatePair>,
    distances: MutableMap<Int, Long>,
    previous: MutableMap<Int, CandidatePair>,
): Boolean {
    var changed = false
    for (edge in edges) {
        val reverse = edge in selected
        val from = if (sides.getValue(edge.first) == reverse) edge.first else edge.second
        val to = edge.other(from)
        val distance = distances[from]?.let { it + if (reverse) -edge.distance else edge.distance } ?: continue
        if (distance < (distances[to] ?: Long.MAX_VALUE)) {
            distances[to] = distance
            previous[to] = edge
            changed = true
        }
    }
    return changed
}

/** Multiple overlapping exports can produce an odd cycle. Use the same objective for those components. */
private fun generalPairs(
    vertices: Set<Int>,
    incident: Map<Int, List<CandidatePair>>,
): List<CandidatePair> {
    val cache = mutableMapOf<Set<Int>, List<CandidatePair>>()

    fun search(remaining: Set<Int>): List<CandidatePair> {
        if (remaining.size < 2) return emptyList()
        cache[remaining]?.let { return it }
        val vertex = remaining.minBy { candidate -> incident[candidate].orEmpty().count { it.other(candidate) in remaining } }
        val rest = remaining - vertex
        var best = emptyList<CandidatePair>()
        for (edge in incident[vertex].orEmpty().filter { it.other(vertex) in rest }.sortedBy { it.distance }) {
            val result = listOf(edge) + search(rest - edge.other(vertex))
            if (result.size > best.size ||
                (result.size == best.size && result.sumOf { it.distance } < best.sumOf { it.distance })
            ) {
                best = result
            }
            if (best.size == remaining.size / 2 && best.all { it.distance == 0L }) break
        }
        if (best.size < remaining.size / 2 || best.any { it.distance != 0L }) {
            val result = search(rest)
            if (result.size > best.size ||
                (result.size == best.size && result.sumOf { it.distance } < best.sumOf { it.distance })
            ) {
                best = result
            }
        }
        cache[remaining] = best
        return best
    }
    return search(vertices)
}
