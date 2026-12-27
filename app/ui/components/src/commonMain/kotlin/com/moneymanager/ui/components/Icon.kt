package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.Place

private const val GRID = 24f
private const val STROKE = 1.5f

/** Icons grow with the text, up to this. */
private const val LARGEST_ICON = 1.5f

/** Outlines on a grid of 24. Signs are drawn, and not typed: no font has all of them. */
enum class Icon(
    private val path: String,
) {
    OVERVIEW("M3 12 L12 4 L21 12 M6 10 V21 H18 V10 M10 21 V15 H14 V21"),
    ACCOUNTS("M3 10 L12 4 L21 10 Z M5 10 V18 M10 10 V18 M14 10 V18 M19 10 V18 M3 20 H21"),
    TRANSACTIONS("M4 8 H19 M15 4 L19 8 L15 12 M20 16 H5 M9 12 L5 16 L9 20"),
    PAY("M6 3 H18 V21 L15 19 L12 21 L9 19 L6 21 Z M9 8 H15 M9 12 H15"),
    SPENDING("M12 3 A9 9 0 1 0 21 12 H12 Z M16 3.9 A9 9 0 0 1 20.1 8 H16 Z"),
    TO_DO("M4 6 L5.5 7.5 L8 4.5 M4 12 L5.5 13.5 L8 10.5 M4 18 L5.5 19.5 L8 16.5 M12 6 H20 M12 12 H20 M12 18 H20"),
    SOURCES("M4 13 V20 H20 V13 M12 4 V15 M8 11 L12 15 L16 11"),
    CHECKS("M12 3 L20 6 V12 C20 16.5 16.5 19.5 12 21 C7.5 19.5 4 16.5 4 12 V6 Z M8.5 12 L11 14.5 L15.5 9.5"),
    HISTORY("M4 12 A8 8 0 1 0 6.5 6.2 M4 4 V8 H8 M12 8 V12.5 L15 14.5"),
    SET_UP("M4 7 H13 M17 7 H20 M4 17 H7 M11 17 H20 M15 5 A2 2 0 1 0 15 9 A2 2 0 1 0 15 5 M9 15 A2 2 0 1 0 9 19 A2 2 0 1 0 9 15"),
    MORE("M5 12 H5.01 M12 12 H12.01 M19 12 H19.01"),
    SEARCH("M10.5 4 A6.5 6.5 0 1 0 10.5 17 A6.5 6.5 0 1 0 10.5 4 M15.5 15.5 L20.5 20.5"),
    TICK("M5 12.5 L10 17.5 L19 7"),
    WARNING("M12 4 L21.5 20 H2.5 Z M12 10 V14.5 M12 17.2 V17.21"),
    QUESTION("M12 3 A9 9 0 1 0 12 21 A9 9 0 1 0 12 3 M9.5 9.5 A2.5 2.5 0 1 1 12 12.2 V13.5 M12 16.8 V16.81"),
    DASH("M7 12 H17"),
    RIGHT("M9 5 L16 12 L9 19"),
    DOWN("M5 9 L12 16 L19 9"),
    LEFT("M15 5 L8 12 L15 19"),
    ARROW_RIGHT("M4 12 H20 M14 6 L20 12 L14 18"),
    BOX("M5 5 H19 V19 H5 Z"),
    TICKED_BOX("M5 5 H19 V19 H5 Z M8 12 L11 15 L16 9"),
    CIRCLE("M12 5 A7 7 0 1 0 12 19 A7 7 0 1 0 12 5"),
    CHOSEN_CIRCLE("M12 5 A7 7 0 1 0 12 19 A7 7 0 1 0 12 5 M12 10 A2 2 0 1 0 12 14 A2 2 0 1 0 12 10 M12 11.5 V12.5"),
    ;

    internal val vector: ImageVector by lazy { drawn() }

    private fun drawn(): ImageVector =
        ImageVector
            .Builder(defaultWidth = GRID.dp, defaultHeight = GRID.dp, viewportWidth = GRID, viewportHeight = GRID)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                // Dots are lines of no length, which only a thicker line shows.
                strokeLineWidth = if (this == MORE) STROKE * 2 else STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()
}

val Place.icon: Icon
    get() =
        when (this) {
            Place.OVERVIEW -> Icon.OVERVIEW
            Place.ACCOUNTS -> Icon.ACCOUNTS
            Place.TRANSACTIONS -> Icon.TRANSACTIONS
            Place.PAY -> Icon.PAY
            Place.SPENDING -> Icon.SPENDING
            Place.TO_DO -> Icon.TO_DO
            Place.SOURCES -> Icon.SOURCES
            Place.CHECKS -> Icon.CHECKS
            Place.HISTORY -> Icon.HISTORY
            Place.SET_UP -> Icon.SET_UP
        }

/** An icon, sized with the text but not without end. It says nothing by itself: words are beside it. */
@Composable
fun Symbol(
    icon: Icon,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    val painter = rememberVectorPainter(icon.vector)
    Box(
        modifier
            .size(size * LocalDensity.current.fontScale.coerceAtMost(LARGEST_ICON))
            .paint(painter, colorFilter = ColorFilter.tint(color)),
    )
}
