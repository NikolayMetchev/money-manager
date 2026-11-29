package com.moneymanager.bazel.kmp.resolver

/** group:artifact:version. */
internal data class Coordinate(
    val group: String,
    val artifact: String,
    val version: String,
) {
    val module: String get() = "$group:$artifact"

    override fun toString(): String = "$module:$version"

    companion object {
        /** group:artifact:version, each part non-empty. */
        fun parse(s: String): Coordinate {
            val parts = s.split(':')
            require(parts.size == 3 && parts.none { it.isEmpty() }) { "want group:artifact:version, got \"$s\"" }
            return Coordinate(parts[0], parts[1], parts[2])
        }
    }
}

/** A repository has no such file (HTTP 404). */
internal class NotFoundException(
    message: String = "not found",
) : Exception(message)

/** A library has no variant for the platform (a JVM-only library on native). */
internal class NoVariantException(
    message: String,
) : Exception("$message: no variant for this platform")

/** [message] with [cause]'s after it, keeping [cause] for [isNoVariant] and [isNotFound] (Go's `%w`). */
internal class Wrapped(
    message: String,
    cause: Throwable,
) : Exception("$message: ${cause.message}", cause)

internal fun Throwable.isNoVariant(): Boolean = generateSequence(this) { it.cause }.any { it is NoVariantException }

internal fun Throwable.isNotFound(): Boolean = generateSequence(this) { it.cause }.any { it is NotFoundException }
