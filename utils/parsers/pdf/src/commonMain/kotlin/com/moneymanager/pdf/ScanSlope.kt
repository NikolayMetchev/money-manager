package com.moneymanager.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

private const val MAX_SLOPE = 0.08
private const val SLOPE_STEP = 0.005
private const val MIN_WORD_SEPARATION = 3.0
private const val MAX_WORD_SEPARATION = 25.0
private const val MIN_AGREEMENT = 5

/** Estimate a scan's slight tilt from the most common slope between nearby words. The original boxes stay unchanged. */
internal fun estimatedSlope(glyphs: List<PdfGlyph>): Double {
    if (glyphs.size < MIN_AGREEMENT) return 0.0
    val ordered = glyphs.sortedBy { it.left }
    val heights = glyphs.map { it.size }.filter { it > 0 }.sorted()
    val height = heights.getOrNull(heights.size / 2) ?: return 0.0
    val slopes = mutableMapOf<Int, MutableList<Double>>()
    for ((index, word) in ordered.withIndex()) {
        for (other in ordered.subList(index + 1, ordered.size)) {
            val distance = (other.left + other.right - word.left - word.right) / 2
            if (other.left - word.left > height * MAX_WORD_SEPARATION) break
            if (distance >= height * MIN_WORD_SEPARATION && other.left >= word.right && abs(other.size - word.size) <= height) {
                val slope = (other.baseline - word.baseline) / distance
                if (abs(slope) <= MAX_SLOPE) slopes.getOrPut((slope / SLOPE_STEP).roundToInt()) { mutableListOf() } += slope
            }
        }
    }
    val dominant = slopes.maxWithOrNull(compareBy<Map.Entry<Int, MutableList<Double>>> { it.value.size }.thenBy { -abs(it.key) })
    if (dominant == null) return 0.0
    if (dominant.key == 0 || dominant.value.size < MIN_AGREEMENT) return 0.0
    return dominant.value.average()
}
