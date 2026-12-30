package com.avirup.elmobd.ui.design

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avirup.elmobd.R

// Preserve the original Material defaults for the independent instrument screens.
private val originalColors = darkColorScheme(
    background = Color(0xFF0C1315), onBackground = Color(0xFFF1F6F5), surface = Color(0xFF172426), onSurface = Color(0xFFF1F6F5),
    primary = Color(0xFF80E8CA), onPrimary = Color(0xFF09231D), primaryContainer = Color(0xFF184D40), onPrimaryContainer = Color(0xFFA6F6E0),
    secondary = Color(0xFFB5D4CF), onSecondary = Color(0xFF132C29), secondaryContainer = Color(0xFF22433D), onSecondaryContainer = Color(0xFFCCF6EC),
    surfaceVariant = Color(0xFF243335), onSurfaceVariant = Color(0xFFA4B6B8), surfaceTint = Color(0xFF80E8CA),
    surfaceContainerLow = Color(0xFF131F21), surfaceContainer = Color(0xFF192729), surfaceContainerHigh = Color(0xFF1C2D30),
    surfaceContainerHighest = Color(0xFF26393B), outline = Color(0xFF526262), outlineVariant = Color(0xFF293536), error = Color(0xFFFF998B),
    errorContainer = Color(0xFF43231F), onErrorContainer = Color(0xFFFFC2B8), tertiary = Color(0xFFFFC66D)
)
private val body = FontFamily(Font(R.font.barlow_medium))
private val heading = FontFamily(Font(R.font.barlow_semibold))
private fun style(size: Int, title: Boolean = false) =
    TextStyle(fontFamily = if (title) heading else body, fontSize = size.sp, lineHeight = (size + 5).sp)
private val originalType = Typography(
    headlineLarge = style(34, true), headlineMedium = style(28, true), headlineSmall = style(25, true),
    titleLarge = style(20, true), titleMedium = style(18, true), titleSmall = style(16, true),
    bodyLarge = style(18), bodyMedium = style(16), bodySmall = style(15),
    labelLarge = style(17, true), labelMedium = style(14), labelSmall = style(13)
)
private val shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp))


internal object Layout {
    val fine = 4.dp
    val related = 8.dp
    val gap = 12.dp
    val inset = 16.dp
    val heading = 20.dp
    val section = 24.dp
    val target = 48.dp
    val action = 56.dp
    val field = 60.dp
    val header = 64.dp
    val footer = 64.dp
    val tile = 112.dp
    val measurement = 112.dp
    val tileWidth = 144.dp
    val paneWidth = 280.dp
}

internal val recordInk = Color(0xFFAF241F)
internal val connectedInk = Color(0xFF80E8CA)

internal enum class AppPreset(val key: String, val description: String, accent: Color, ink: Color,
                              selected: Color, selectedInk: Color) {
    Mint("mint", "Default", connectedInk, Color(0xFF09231D), Color(0xFF1C5145), Color(0xFFA6F6E0)),
    Glacier("glacier", "Cool blue", Color(0xFF93CFFF), Color(0xFF092336), Color(0xFF163F60), Color(0xFFCBE8FF)),
    Iris("iris", "Violet", Color(0xFFC4B1FF), Color(0xFF23173D), Color(0xFF423266), Color(0xFFE9DFFF));

    val colors = originalColors.copy(
        primary = accent, onPrimary = ink, primaryContainer = selected, onPrimaryContainer = selectedInk,
        surfaceTint = accent, onSurfaceVariant = Color(0xFFAFC0C3), surfaceContainerHigh = Color(0xFF1E3032),
        outline = Color(0xFF849899), outlineVariant = Color(0xFF314143),
        errorContainer = Color(0xFF482826), onErrorContainer = Color(0xFFFFBBB0),
        tertiary = Color(0xFFFFCA80)
    )

    companion object {
        fun resolve(key: String?) = entries.firstOrNull { it.key == key } ?: Mint
    }
}

internal fun AppPreset.scheme(dashboard: Boolean) = if (dashboard) originalColors else colors

private val appType = originalType.copy(
    headlineLarge = style(32, true).copy(lineHeight = 38.sp),
    headlineMedium = style(27, true).copy(lineHeight = 33.sp),
    titleLarge = style(21, true).copy(lineHeight = 27.sp),
    labelLarge = style(18, true).copy(lineHeight = 24.sp),
    bodyMedium = style(16).copy(lineHeight = 22.sp),
    bodySmall = style(16).copy(lineHeight = 22.sp)
)

@Composable
internal fun ScannerTheme(dashboard: Boolean = false, preset: AppPreset = AppPreset.Mint, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = preset.scheme(dashboard),
        typography = if (dashboard) originalType else appType,
        shapes = shapes
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}
