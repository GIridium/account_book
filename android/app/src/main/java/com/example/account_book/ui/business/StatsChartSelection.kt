package com.example.account_book.ui.business

import java.time.LocalDate
import kotlin.math.roundToInt

internal class StatsChartSelection {
    private var selectedDate: LocalDate? = null

    fun select(points: List<StatisticsPoint>, index: Int) {
        selectedDate = points.getOrNull(index)?.date
    }

    fun indexIn(points: List<StatisticsPoint>): Int? = selectedDate?.let { date ->
        points.indexOfFirst { it.date == date }.takeIf { it >= 0 }
    }
}

internal object StatsChartGeometry {
    const val left = 42f
    fun right(width: Float): Float = width - 4f
    fun hasValidWidth(width: Float): Boolean = width.isFinite() && right(width) > left

    fun pointX(width: Float, count: Int, index: Int): Float =
        left + if (count <= 1) (right(width) - left) / 2 else (right(width) - left) * index / (count - 1)

    fun nearestIndex(x: Float, width: Float, count: Int): Int? {
        if (count <= 0 || !hasValidWidth(width) || !x.isFinite()) return null
        if (count == 1) return 0
        val fraction = ((x.coerceIn(left, right(width)) - left) / (right(width) - left))
        return (fraction * (count - 1)).roundToInt().coerceIn(0, count - 1)
    }
}
