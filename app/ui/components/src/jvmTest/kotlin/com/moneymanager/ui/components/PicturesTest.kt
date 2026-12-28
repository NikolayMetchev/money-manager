package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.moneymanager.presenter.core.Appearance
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WIDE = 720
private const val NARROW = 375
private const val FRAME_NANOS = 16_000_000L
private const val FRAMES = 4
private const val LARGE_TYPE = 1.5f

private class Picture(
    val name: String,
    val width: Int,
    val height: Int,
    val fontScale: Float = 1f,
    val content: @Composable () -> Unit,
)

private val PICTURES =
    listOf(
        Picture("amounts", WIDE, 820) { AmountsSheet() },
        Picture("list", WIDE, 840) { ListSheet() },
        Picture("table", WIDE, 380) { TableSheet() },
        Picture("form", WIDE, 900) { FormSheet() },
        Picture("states", WIDE, 720) { StatesSheet() },
        Picture("page", WIDE, 620) { PageSheet() },
        Picture("phone-page", NARROW, 640) { PageSheet() },
        Picture("phone", NARROW, 640) { PhoneSheet() },
        Picture("phone-large", NARROW, 1000, LARGE_TYPE) { PhoneSheet() },
    )

/**
 * The parts, drawn and compared with the pictures kept in `src/jvmTest/resources/pictures`, pixel for pixel
 * (docs/v2/design/ui/look.md, "How the pictures are made", says how to draw them again).
 */
class PicturesTest {
    @Test
    fun every_part_looks_as_its_picture_in_light_and_dark() {
        val drawnInto = File(checkNotNull(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")))
        val differing = mutableListOf<String>()
        for (picture in PICTURES) {
            for (appearance in listOf(Appearance.LIGHT, Appearance.DARK)) {
                val file = "${picture.name}-${appearance.name.lowercase()}.png"
                val drawn = picture.draw(appearance)
                val kept = javaClass.getResourceAsStream("/pictures/$file")?.use { it.readBytes() }
                if (kept == null || !samePixels(kept, drawn)) {
                    drawnInto.resolve(file).writeBytes(drawn)
                    differing += file
                }
            }
        }
        assertEquals(emptyList(), differing, "These differ from their pictures. What was drawn is in the test's outputs")
    }

    /**
     * On the thread of the windows. Once another test has shown one, changes are told to Compose from that thread, and a
     * scene drawn on another would be measured on two at once.
     */
    private fun Picture.draw(appearance: Appearance): ByteArray {
        lateinit var drawn: ByteArray
        SwingUtilities.invokeAndWait { drawn = render(appearance) }
        return drawn
    }

    private fun Picture.render(appearance: Appearance): ByteArray {
        val scene = ImageComposeScene(width, height, Density(1f, fontScale)) { MoneyTheme(appearance, content) }
        try {
            // A few frames, so that what is measured in one and placed in the next has settled.
            var image = scene.render(0)
            for (frame in 1..FRAMES) image = scene.render(frame * FRAME_NANOS)
            return checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes
        } finally {
            scene.close()
        }
    }

    private fun samePixels(
        kept: ByteArray,
        drawn: ByteArray,
    ): Boolean = pixels(kept).contentEquals(pixels(drawn))

    private fun pixels(png: ByteArray): ByteArray {
        val image = Image.makeFromEncoded(png)
        val bitmap = Bitmap.makeFromImage(image)
        return checkNotNull(bitmap.readPixels())
    }
}
