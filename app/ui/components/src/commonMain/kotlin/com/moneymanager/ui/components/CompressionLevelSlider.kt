package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.archive.ArchiveCodec
import kotlin.math.roundToInt

private const val COMPRESSION_SLIDER_STEPS = ArchiveCodec.MAX_COMPRESSION_LEVEL - ArchiveCodec.MIN_COMPRESSION_LEVEL - 1

/**
 * Picks the zlib level uploads are compressed at. Higher levels take much longer for a slightly smaller archive, so the
 * default is the fastest; the browser build ignores the level.
 */
@Composable
fun CompressionLevelSlider(
    level: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLevelChange: (Int) -> Unit,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "Upload compression", style = MaterialTheme.typography.bodyMedium)
            Text(text = compressionLevelLabel(level), style = MaterialTheme.typography.bodyMedium)
        }
        val state =
            remember {
                SliderState(
                    value = level.toFloat(),
                    steps = COMPRESSION_SLIDER_STEPS,
                    trackRange = ArchiveCodec.MIN_COMPRESSION_LEVEL.toFloat()..ArchiveCodec.MAX_COMPRESSION_LEVEL.toFloat(),
                )
            }
        Slider(
            state = state,
            onValueChange = {
                val snapped = it.roundToInt()
                state.value = snapped.toFloat()
                onLevelChange(snapped)
            },
            enabled = enabled,
        )
        Text(
            text = "Lower is faster to close and sync; higher makes a slightly smaller upload but can take minutes on a large database.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun compressionLevelLabel(level: Int): String =
    when (level) {
        ArchiveCodec.MIN_COMPRESSION_LEVEL -> "$level (fastest)"
        ArchiveCodec.MAX_COMPRESSION_LEVEL -> "$level (smallest)"
        else -> "$level"
    }
