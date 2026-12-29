package com.moneymanager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import co.touchlab.kermit.Logger
import java.awt.GraphicsEnvironment
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT

private const val UNSCALED_DPI = 96f
private const val LARGEST_SCALE = 4f

private val logger = Logger.withTag("DisplayScale")

/**
 * How much the window has to enlarge itself, which is only ever more than 1 on X11. There a desktop asks for a
 * fractional scale with the `Xft.dpi` resource, which the JDK ignores: it takes whole numbers alone, from
 * `GDK_SCALE` or `sun.java2d.uiScale`. Where the JDK did scale, or the system does it for the app, this is 1.
 */
internal fun displayScale(): Float {
    val linux = System.getProperty("os.name").orEmpty().startsWith("Linux")
    if (!linux || GraphicsEnvironment.isHeadless()) return 1f
    val applied =
        GraphicsEnvironment
            .getLocalGraphicsEnvironment()
            .defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX
    if (applied != 1.0) return 1f
    return scaleAskedFor(xResources().orEmpty())
}

/** The scale the `Xft.dpi` line of an X resource database asks for. */
internal fun scaleAskedFor(resources: String): Float {
    val dpi =
        resources
            .lineSequence()
            .firstOrNull { it.startsWith("Xft.dpi:") }
            ?.substringAfter(':')
            ?.trim()
            ?.toFloatOrNull()
            ?: return 1f
    return (dpi / UNSCALED_DPI).coerceIn(1f, LARGEST_SCALE)
}

/** The X server's resource database, asked of libX11 itself as `xrdb` may not be installed. */
private fun xResources(): String? =
    try {
        Arena.ofConfined().use { arena ->
            val x11 = SymbolLookup.libraryLookup("libX11.so.6", arena)
            val linker = Linker.nativeLinker()

            fun function(
                name: String,
                descriptor: FunctionDescriptor,
            ) = linker.downcallHandle(x11.find(name).orElseThrow(), descriptor)

            val open = function("XOpenDisplay", FunctionDescriptor.of(ADDRESS, ADDRESS))
            val read = function("XResourceManagerString", FunctionDescriptor.of(ADDRESS, ADDRESS))
            val close = function("XCloseDisplay", FunctionDescriptor.of(JAVA_INT, ADDRESS))
            val display = open.invokeWithArguments(MemorySegment.NULL) as MemorySegment
            if (display == MemorySegment.NULL) return null
            try {
                val text = read.invokeWithArguments(display) as MemorySegment
                if (text == MemorySegment.NULL) null else text.reinterpret(Long.MAX_VALUE).getString(0)
            } finally {
                close.invokeWithArguments(display)
            }
        }
    } catch (expected: Exception) {
        // A desktop without libX11 has no resources to read, and the app starts unscaled.
        logger.w(expected) { "The display's scale could not be read" }
        null
    }

/** Draws [content], popups and dialogs included, [scale] times as large. */
@Composable
internal fun Scaled(
    scale: Float,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale), content = content)
}
