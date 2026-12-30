package com.avirup.elmobd.ui

import com.avirup.elmobd.ui.design.AppPreset
import com.avirup.elmobd.ui.design.ThemeStore
import com.avirup.elmobd.ui.design.scheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.test.*

class ThemeStoreTest {
    @Test fun onlyBundledKeysResolveAndBackReturnsToSettings() {
        assertEquals(listOf("mint", "glacier", "iris"), AppPreset.entries.map { it.key })
        assertEquals(AppPreset.Mint, AppPreset.resolve(null))
        assertEquals(AppPreset.Mint, AppPreset.resolve("unknown"))
        assertEquals(Screen.Settings, Screen.Appearance.parent)
        for (preset in AppPreset.entries) assertEquals(preset, AppPreset.resolve(preset.key))
    }

    @Test fun dashboardAndSafetyColoursStayFixed() {
        val mint = AppPreset.Mint
        for (preset in AppPreset.entries) {
            assertSame(mint.scheme(true), preset.scheme(true))
            assertSame(preset.colors, preset.scheme(false))
            assertEquals(mint.colors.error, preset.colors.error)
            assertEquals(mint.colors.tertiary, preset.colors.tertiary)
            assertEquals(mint.colors.errorContainer, preset.colors.errorContainer)
        }
        assertEquals(3, AppPreset.entries.map { it.colors.primary }.distinct().size)
    }

    @Test fun failedSaveRestoresTheLastSuccessfulChoice() = runBlocking {
        val writer = CoroutineScope(Job())
        try {
            val written = CompletableDeferred<String>()
            val store = ThemeStore(writer, "mint") { key ->
                if (key == "iris") false else written.complete(key)
            }
            store.choose(AppPreset.Glacier)
            val key = withTimeout(5000) { written.await() }
            assertEquals("glacier", key)
            store.choose(AppPreset.Iris)
            val restored = withTimeout(5000) { store.state.first { it.failed } }
            assertEquals(AppPreset.Glacier, restored.preset)
            store.acknowledge()
            assertFalse(store.state.value.failed)
            assertEquals(restored.preset, ThemeStore(writer, key) { true }.state.value.preset)
        } finally {
            writer.cancel()
        }
    }

    @Test fun lateFailureDoesNotOverwriteANewerTap() = runBlocking {
        val writer = CoroutineScope(Job())
        val release = java.util.concurrent.CountDownLatch(1)
        try {
            val started = CompletableDeferred<Unit>()
            val written = CompletableDeferred<String>()
            val store = ThemeStore(writer, null) { key ->
                if (key == "glacier") {
                    started.complete(Unit)
                    release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    false
                } else written.complete(key)
            }
            store.choose(AppPreset.Glacier)
            withTimeout(5000) { started.await() }
            store.choose(AppPreset.Iris)
            release.countDown()
            assertEquals("iris", withTimeout(5000) { written.await() })
            assertEquals(AppPreset.Iris, store.state.value.preset)
            assertFalse(store.state.value.failed)
        } finally {
            release.countDown()
            writer.cancel()
        }
    }
}
