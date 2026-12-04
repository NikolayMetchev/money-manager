package com.moneymanager.bazel.kmp.resolver

private const val MAVEN_COORDINATE_PARTS = 3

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
            require(parts.size == MAVEN_COORDINATE_PARTS && parts.none { it.isEmpty() }) { "want group:artifact:version, got \"$s\"" }
            return Coordinate(parts[0], parts[1], parts[2])
        }
    }
}

/** A download failed: the network, or an HTTP error a retry didn't cure. */
internal open class FetchException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** A repository has no such file (HTTP 404). */
internal class NotFoundException : FetchException("not found")

/** A library has no variant for the platform (a JVM-only library on native). */
internal class NoVariantException(
    message: String,
) : Exception("$message: no variant for this platform")

/** Throws a [NoVariantException]: [error]'s counterpart. */
internal fun noVariant(message: String): Nothing = throw NoVariantException(message)

/** [message] that already says what [cause] did, keeping [cause] (Go's `%w`). */
internal class Wrapped(
    message: String,
    cause: Throwable,
) : Exception(message, cause)

/**
 * [block], with [describe] of whatever it threw as the message: what was being done when it failed, the cause kept,
 * as the Go resolver's `fmt.Errorf("…: %w", err)`.
 */
@Suppress("TooGenericExceptionCaught") // Only adds context: everything it catches is thrown again, wrapped.
internal inline fun <T> failingAs(
    describe: (Throwable) -> String,
    block: () -> T,
): T =
    try {
        block()
    } catch (e: Exception) {
        throw Wrapped(describe(e), e)
    }

/** [block], whatever it threw prefixed with [what]. */
internal inline fun <T> failingAs(
    what: String,
    block: () -> T,
): T = failingAs({ "$what: ${it.message}" }, block)
