package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import com.jakewharton.mosaic.LocalTerminalState
import com.jakewharton.mosaic.layout.drawBehind
import com.jakewharton.mosaic.layout.padding
import com.jakewharton.mosaic.layout.size
import com.jakewharton.mosaic.layout.width
import com.jakewharton.mosaic.modifier.Modifier
import com.jakewharton.mosaic.ui.Alignment
import com.jakewharton.mosaic.ui.Box
import com.jakewharton.mosaic.ui.Color
import com.jakewharton.mosaic.ui.Column
import com.jakewharton.mosaic.ui.Text
import com.jakewharton.mosaic.ui.TextStyle
import com.moneymanager.terminal.fit

/** Columns a panel's border and padding take from its width. */
internal const val PANEL_INSET = 4
internal const val MAX_DIALOG_WIDTH = 72

/** A bordered box over the centre of the screen (or of the [areaColumns] × [areaRows] it's in), blanking what's beneath it. */
@Composable
internal fun Panel(
    columns: Int,
    areaColumns: Int = LocalTerminalState.current.size.columns,
    areaRows: Int = LocalTerminalState.current.size.rows,
    content: @Composable () -> Unit,
) {
    Box(modifier = Modifier.size(areaColumns, areaRows), contentAlignment = Alignment.Center) {
        Column(
            modifier =
                Modifier
                    .width(columns)
                    .drawBehind {
                        drawRect(' ')
                        if (width >= 2 && height >= 2) {
                            val bar = "─".repeat(width - 2)
                            drawText(0, 0, "┌$bar┐")
                            for (row in 1 until height - 1) {
                                drawText(row, 0, "│")
                                drawText(row, width - 1, "│")
                            }
                            drawText(height - 1, 0, "└$bar┘")
                        }
                    }.padding(horizontal = PANEL_INSET / 2, vertical = 1),
        ) {
            content()
        }
    }
}

@Composable
internal fun NoticeLine(
    notice: Notice?,
    width: Int,
) {
    if (notice != null) Text(fit(notice.message, width), color = if (notice.error) Color.Red else Color.Yellow)
}

@Composable
internal fun PromptDialog(
    request: PromptRequest,
    notice: Notice?,
    width: Int,
) {
    val inner = width - PANEL_INSET
    Panel(width) {
        NoticeLine(notice, inner)
        for (line in wrap(request.label, inner)) Text(line, textStyle = TextStyle.Bold)
        when (request) {
            is PromptRequest.Line -> {
                LineField(request.editor, inner, request.masked)
                Text(fit("Enter to confirm · Esc to cancel", inner), textStyle = TextStyle.Dim)
            }

            is PromptRequest.Confirm -> {
                Text(fit(if (request.default) "[Y/n]" else "[y/N]", inner), textStyle = TextStyle.Dim)
            }
        }
    }
}

@Composable
internal fun InfoDialog(
    info: Info,
    width: Int,
) {
    val inner = width - PANEL_INSET
    Panel(width) {
        Text(fit(info.title, inner), textStyle = TextStyle.Bold)
        for (line in wrap(info.text, inner)) Text(line)
        Text(fit("Enter or Esc to close", inner), textStyle = TextStyle.Dim)
    }
}

/** [text] in lines of at most [width] columns, broken at spaces where it can be and mid-word (a URL) where it can't. */
internal fun wrap(
    text: String,
    width: Int,
): List<String> {
    if (width <= 0) return emptyList()
    return text.lines().flatMap { paragraph ->
        val lines = mutableListOf<String>()
        var line = ""
        for (word in paragraph.split(' ')) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (candidate.length <= width) {
                line = candidate
                continue
            }
            if (line.isNotEmpty()) lines += line
            line = word
            while (line.length > width) {
                lines += line.take(width)
                line = line.drop(width)
            }
        }
        lines + line
    }
}
