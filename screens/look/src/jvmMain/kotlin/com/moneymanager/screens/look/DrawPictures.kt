package com.moneymanager.screens.look

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.math.roundToInt

private const val SHEET_WIDTH = 2640
private const val SHEET_HEIGHT = 2548
private const val SHEET_SCALE = 0.91f
private const val PICTURE_SCALE = 2f
private const val LARGE_TYPE = 1.5f

/**
 * Draws every direction into the directory named first: a sheet of all its pictures, each picture alone, and the phone's
 * again with large type (`bazel run //screens/look:draw -- <directory>`).
 */
fun main(args: Array<String>) {
    val directory = Path.of(args.single()).createDirectories()
    for (direction in Direction.entries) {
        val name = direction.name.lowercase()
        directory.resolve("$name.png").draw(SHEET_WIDTH, SHEET_HEIGHT, Density(SHEET_SCALE)) { Sheet(direction) }
        for (drawing in Drawing.entries) {
            val width = drawing.width.value.roundToInt()
            val height = drawing.height.value.roundToInt()
            for (dark in listOf(false, true)) {
                val file = "$name-${drawing.name.lowercase()}-${if (dark) "dark" else "light"}"
                directory.resolve("$file.png").draw(width, height, Density(PICTURE_SCALE)) {
                    Draw(direction, drawing, dark, typefaces(direction))
                }
            }
            if (drawing.screen == Screen.PHONE) {
                directory.resolve("$name-${drawing.name.lowercase()}-large.png").draw(width, height, Density(PICTURE_SCALE, LARGE_TYPE)) {
                    Draw(direction, drawing, dark = false, typefaces(direction))
                }
            }
        }
    }
}

/** Light on the left and dark on the right: both windows, then the three phones. */
@Composable
private fun Sheet(direction: Direction) {
    val typefaces = typefaces(direction)
    Row(
        Modifier.fillMaxSize().background(Color(0xFF7C8084)).padding(26.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        for (dark in listOf(false, true)) {
            Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
                val [windows, phones] = Drawing.entries.partition { it.screen == Screen.WINDOW }
                windows.forEach { Picture(direction, it, dark, typefaces) }
                Row(horizontalArrangement = Arrangement.spacedBy(55.dp)) {
                    phones.forEach { Picture(direction, it, dark, typefaces) }
                }
            }
        }
    }
}

@Composable
private fun Picture(
    direction: Direction,
    drawing: Drawing,
    dark: Boolean,
    typefaces: Typefaces,
) {
    Box(Modifier.size(drawing.width, drawing.height)) { Draw(direction, drawing, dark, typefaces) }
}

private fun Path.draw(
    width: Int,
    height: Int,
    density: Density,
    content: @Composable () -> Unit,
) {
    val scene =
        ImageComposeScene((width * density.density).roundToInt(), (height * density.density).roundToInt(), density, content = content)
    try {
        writeBytes(checkNotNull(scene.render().encodeToData(EncodedImageFormat.PNG)).bytes)
    } finally {
        scene.close()
    }
}

private val inter = FontFamily(font("Inter-Regular.otf"), font("Inter-SemiBold.otf", FontWeight.SemiBold))
private val jetBrainsMono =
    FontFamily(font("JetBrainsMono-Regular.ttf"), font("JetBrainsMono-SemiBold.ttf", FontWeight.SemiBold))
private val notoSerifDisplay = FontFamily(font("NotoSerifDisplay-SemiBold.ttf", FontWeight.SemiBold))
private val droidSerif = FontFamily(font("DroidSerif-Regular.ttf"))
private val cantarell =
    FontFamily(listOf(FontWeight.Normal, FontWeight.Bold, FontWeight.ExtraBold).map { font("Cantarell-VF.otf", it) })

private fun typefaces(direction: Direction) =
    when (direction) {
        Direction.STATEMENT -> Typefaces(display = notoSerifDisplay, text = droidSerif, figures = inter)
        Direction.WORKBENCH -> Typefaces(display = inter, text = inter, figures = jetBrainsMono)
        Direction.CARDS -> Typefaces(display = cantarell, text = cantarell, figures = cantarell)
    }

private fun font(
    file: String,
    weight: FontWeight = FontWeight.Normal,
) = Font(
    identity = "$file-${weight.weight}",
    data = checkNotNull(Direction::class.java.getResourceAsStream("/fonts/$file")) { "No font $file" }.use { it.readBytes() },
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)
