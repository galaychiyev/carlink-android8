package com.carlink.ui.settings

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTileWidthTest {
    private val headUnitRow = 600.dp // device pane of a 1024x600 head unit
    private val gap = 16.dp

    @Test
    fun `two tiles share the row`() {
        assertEquals(292f, deviceTileWidth(headUnitRow, 2, gap).value, 0.5f)
    }

    @Test
    fun `with more phones two tiles stay fully visible and the next one peeks in`() {
        for (count in 3..6) {
            val width = deviceTileWidth(headUnitRow, count, gap)
            val shown = width * 2 + gap * 2
            assertTrue("$count tiles: $width", shown < headUnitRow && width >= DashboardDimens.TileMinWidth)
        }
    }
}
