package com.example.account_book.ui.business

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class StatsChartSelectionTest {
    private fun points(start: String, count: Int) = List(count) {
        StatisticsPoint(LocalDate.parse(start).plusDays(it.toLong()), 0, 100)
    }

    @Test fun shorterRangeDropsSelectionOutsideRange() {
        val selection = StatsChartSelection()
        selection.select(points("2026-09-01", 30), 29)
        assertNull(selection.indexIn(points("2026-09-01", 2)))
    }

    @Test fun changedRangeNeverReinterpretsIndexAsAnotherDate() {
        val selection = StatsChartSelection()
        selection.select(points("2026-09-01", 30), 10)
        assertEquals(1, selection.indexIn(points("2026-09-10", 20)))
        assertNull(selection.indexIn(points("2026-10-01", 30)))
    }

    @Test fun emptyAndInvalidSelectionAreSafe() {
        val selection = StatsChartSelection()
        selection.select(points("2026-09-01", 1), 4)
        assertNull(selection.indexIn(points("2026-09-01", 1)))
        assertNull(selection.indexIn(emptyList()))
        assertNull(StatsChartGeometry.nearestIndex(100f, 400f, 0))
    }

    @Test fun everyDrawnPointIncludingEndpointsSelectsItself() {
        for (count in listOf(2, 7, 30)) for (index in 0 until count) {
            assertEquals("count=$count index=$index", index,
                StatsChartGeometry.nearestIndex(StatsChartGeometry.pointX(400f, count, index), 400f, count))
        }
    }

    @Test fun nearestPointRoundsAndClampsToEndpoints() {
        assertEquals(1, StatsChartGeometry.nearestIndex(140f, 400f, 5))
        assertEquals(0, StatsChartGeometry.nearestIndex(-100f, 400f, 5))
        assertEquals(4, StatsChartGeometry.nearestIndex(600f, 400f, 5))
    }

    @Test fun singlePointUsesCenterAndRejectsInvalidWidth() {
        assertEquals(219f, StatsChartGeometry.pointX(400f, 1, 0), 0f)
        assertEquals(0, StatsChartGeometry.nearestIndex(219f, 400f, 1))
        assertEquals(0, StatsChartGeometry.nearestIndex(-100f, 400f, 1))
        for (width in listOf(0f, 46f, -10f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertNull(StatsChartGeometry.nearestIndex(0f, width, 1))
        }
        assertNull(StatsChartGeometry.nearestIndex(Float.NaN, 400f, 1))
    }
}
