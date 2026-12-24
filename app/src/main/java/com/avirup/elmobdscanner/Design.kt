package com.avirup.elmobdscanner

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val colors = darkColorScheme(
    background = Color(0xFF0C1315), surface = Color(0xFF172426),
    onBackground = Color(0xFFF1F6F5), onSurface = Color(0xFFF1F6F5),
    primary = Color(0xFF80E8CA), onPrimary = Color(0xFF09231D),
    secondary = Color(0xFFB5D4CF), onSecondary = Color(0xFF132C29),
    secondaryContainer = Color(0xFF22433D), onSecondaryContainer = Color(0xFFCCF6EC),
    primaryContainer = Color(0xFF184D40), onPrimaryContainer = Color(0xFFA6F6E0),
    surfaceVariant = Color(0xFF243335), surfaceTint = Color(0xFF80E8CA),
    surfaceContainerLow = Color(0xFF131F21), surfaceContainer = Color(0xFF192729),
    surfaceContainerHigh = Color(0xFF1C2D30), surfaceContainerHighest = Color(0xFF26393B),
    onSurfaceVariant = Color(0xFFA4B6B8), outline = Color(0xFF526262),
    outlineVariant = Color(0xFF293536), error = Color(0xFFFF998B)
)

private val body = FontFamily(Font(R.font.barlow_medium))
private val heading = FontFamily(Font(R.font.barlow_semibold))
private fun style(size: Int, title: Boolean = false) = TextStyle(
    fontFamily = if (title) heading else body, fontSize = size.sp,
    lineHeight = (size + 5).sp
)
private val type = Typography(
    headlineMedium = style(28, true), titleSmall = style(16, true), labelSmall = style(13),
    headlineLarge = style(34, true), headlineSmall = style(25, true),
    titleLarge = style(20, true), titleMedium = style(18, true),
    bodyLarge = style(18), bodyMedium = style(16), bodySmall = style(15),
    labelLarge = style(17, true), labelMedium = style(14)
)

@Composable
internal fun ScannerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = type,
        shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp),
            large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(20.dp))) {
        Surface(Modifier.fillMaxSize(), color = colors.background, content = content)
    }
}

@Composable
internal fun Action(label: String, secondary: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
    val size = Modifier.heightIn(min = 48.dp)
    if (secondary) {
        OutlinedButton(onClick, size, shape = shape, contentPadding = padding) {
            Text(label, color = colors.onSurface)
        }
    } else Button(onClick, size, shape = shape, contentPadding = padding) { Text(label) }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text, Modifier.padding(top = 22.dp, bottom = 8.dp), colors.primary, style = type.labelLarge)
}

@Composable
internal fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = colors.onSurfaceVariant, style = type.bodyMedium)
        Text(value, Modifier.weight(1.25f), colors.onSurface, style = type.titleSmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
    HorizontalDivider()
}

@Composable
internal fun ToolIcon(icon: Int, description: String? = null, size: Int = 24,
                      tint: Color = colors.onSurface) {
    Icon(painterResource(icon), description, Modifier.size(size.dp), tint)
}
