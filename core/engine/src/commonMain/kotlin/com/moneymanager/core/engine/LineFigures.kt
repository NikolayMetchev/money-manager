package com.moneymanager.core.engine

import com.moneymanager.core.db.sql.AttributesQueries
import com.moneymanager.core.model.LineFigure

internal suspend fun AttributesQueries.saveLineFigures(
    line: Long,
    figures: List<LineFigure>,
) {
    for (figure in figures.trimmed()) saveLineFigure(line, figure.subject, figure.figure)
}

internal suspend fun AttributesQueries.saveSubLineFigures(
    subLine: Long,
    figures: List<LineFigure>,
) {
    for (figure in figures.trimmed()) saveSubLineFigure(subLine, figure.subject, figure.figure)
}

private fun List<LineFigure>.trimmed(): List<LineFigure> = map { LineFigure(it.subject.trim(), it.figure.trim()) }.distinct()
