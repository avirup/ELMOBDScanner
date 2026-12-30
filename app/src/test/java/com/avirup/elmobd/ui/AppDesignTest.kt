package com.avirup.elmobd.ui

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.avirup.elmobd.ui.design.AppPreset
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.design.recordInk
import kotlin.test.Test
import kotlin.test.assertTrue

class AppDesignTest {
    @Test fun everyPresetHasReadableActionsAndLabels() {
        fun check(a: Color, b: Color, minimum: Float = 4.5f) {
            val light = maxOf(a.luminance(), b.luminance())
            val dark = minOf(a.luminance(), b.luminance())
            assertTrue((light + .05f) / (dark + .05f) >= minimum, "$a on $b")
        }
        for (preset in AppPreset.entries) with(preset.colors) {
            check(onSurface, surface)
            check(onSurfaceVariant, surface)
            check(primary, surface)
            check(onPrimary, primary)
            check(recordInk, primary, 3f)
            check(onPrimaryContainer, primaryContainer)
            check(onErrorContainer, errorContainer)
            check(outline, surfaceContainerHigh, 3f)
        }
    }

    @Test fun groupedItemsKeepOnlyOutsideCornersFromTheTheme() {
        val shape = RoundedCornerShape(13.dp)
        val square = CornerSize(0.dp)
        assertEquals(shape.topStart, groupShape(shape, 0, 3).topStart)
        assertEquals(square, groupShape(shape, 0, 3).bottomStart)
        assertEquals(square, groupShape(shape, 1, 3).topEnd)
        assertEquals(square, groupShape(shape, 1, 3).bottomStart)
        assertEquals(shape.bottomEnd, groupShape(shape, 2, 3).bottomEnd)
        assertEquals(shape.bottomEnd, groupShape(shape, 0, 1).bottomEnd)
        assertEquals(shape.topStart, groupShape(shape, 0, 1).topStart)
    }

    @Test fun summariesSplitOnlyWhenBothPanesFit() {
        assertFalse(splitSummary(390.dp, 844.dp, 1f))
        assertFalse(splitSummary(571.dp, 360.dp, 1f))
        assertTrue(splitSummary(572.dp, 360.dp, 1f))
        assertFalse(splitSummary(600.dp, 360.dp, 1.3f))
        assertTrue(splitSummary(840.dp, 390.dp, 1.3f))
        assertFalse(splitSummary(840.dp, 390.dp, 2f))
    }

    @Test fun chartControlsWrapBeforeZoomTargetsShrink() {
        assertTrue(splitChartControls(256.dp, 1f))
        assertFalse(splitChartControls(326.dp, 1f))
        assertTrue(splitChartControls(326.dp, 1.3f))
        assertTrue(splitChartControls(326.dp, 2f))
        assertFalse(splitChartControls(536.dp, 2f))
    }

    @Test fun actionsAllowAtLeastTheMinimumTouchHeight() {
        assertTrue(Layout.target.value >= 48)
        assertTrue(listOf(Layout.action, Layout.field, Layout.footer, Layout.tile).all { it >= Layout.target })
    }
}
