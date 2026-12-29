package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avirup.elmobd.R

private val colors = darkColorScheme(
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
private val type = Typography(
    headlineLarge = style(34, true), headlineMedium = style(28, true), headlineSmall = style(25, true),
    titleLarge = style(20, true), titleMedium = style(18, true), titleSmall = style(16, true),
    bodyLarge = style(18), bodyMedium = style(16), bodySmall = style(15),
    labelLarge = style(17, true), labelMedium = style(14), labelSmall = style(13)
)
internal val buttonShape = RoundedCornerShape(10.dp)
private val shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp))

@Composable
internal fun ScannerTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, typography = type, shapes = shapes) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
}

@Composable
internal fun Action(label: String, modifier: Modifier = Modifier, secondary: Boolean = false, icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
    val size = modifier.heightIn(min = 48.dp)
    if (secondary) OutlinedButton(onClick, size, enabled, shape = buttonShape, contentPadding = padding) {
        Text(label, color = MaterialTheme.colorScheme.onSurface)
    } else Button(onClick, size, enabled, shape = buttonShape, contentPadding = padding) {
        icon?.let { Picture(it, null, 20, LocalContentColor.current) }
        Text(label, if (icon == null) Modifier else Modifier.padding(start = 8.dp))
    }
}

@Composable
internal fun Section(text: String) =
    Text(text, Modifier.padding(top = 22.dp, bottom = 8.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align, style = MaterialTheme.typography.bodySmall)

@Composable
internal fun InfoRow(label: String, value: String) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1.25f), textAlign = TextAlign.End, style = MaterialTheme.typography.titleSmall)
    }
    HorizontalDivider()
}

// A line that opens something.
@Composable
internal fun LinkRow(label: String, note: String? = null, onClick: () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (note != null) Note(note)
        }
        Picture(R.drawable.ic_chevron_right, null, 19, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
internal fun Picture(icon: Int, description: String?, size: Int = 24, tint: Color = MaterialTheme.colorScheme.onSurface) =
    Icon(painterResource(icon), description, Modifier.size(size.dp), tint)

// Every screen but Home: a title with a way back, and a list below it.
@Composable
internal fun Page(title: String, back: () -> Unit, list: LazyListState = rememberLazyListState(),
                  header: @Composable () -> Unit = {}, action: @Composable () -> Unit = {},
                  footer: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) =
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Picture(R.drawable.ic_arrow_left, "Back") }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            action()
        }
        HorizontalDivider()
        header()
        LazyColumn(Modifier.fillMaxWidth().weight(1f), list, PaddingValues(bottom = 24.dp), content = content)
        footer()
    }
