package com.avirup.elmobd.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.avirup.elmobd.ui.design.AppPreset
import com.avirup.elmobd.ui.design.Layout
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
            check(onPrimaryContainer, primaryContainer)
            check(onErrorContainer, errorContainer)
            check(outline, surfaceContainerHigh, 3f)
        }
    }

    @Test fun actionsAllowAtLeastTheMinimumTouchHeight() {
        assertTrue(Layout.target.value >= 48)
        assertTrue(listOf(Layout.action, Layout.footer, Layout.tile).all { it >= Layout.target })
    }
}
