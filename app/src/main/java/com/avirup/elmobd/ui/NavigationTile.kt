package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.ui.design.Layout

internal fun splitSummary(width: Dp, height: Dp, fontScale: Float) =
    width > height && (width - Layout.gap) / 2 >= Layout.paneWidth * fontScale.coerceAtLeast(1f)

// Both panes scroll together. The estimate only sizes tiles, never the summary itself.
@Composable
internal fun SummaryLayout(modifier: Modifier, estimatedHeight: Dp, wideInset: Dp = 0.dp,
                           summary: @Composable () -> Unit, body: @Composable (Dp) -> Unit) {
    BoxWithConstraints(modifier) {
        val page = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)
        val available = maxHeight - Layout.inset
        if (splitSummary(maxWidth, maxHeight, LocalDensity.current.fontScale)) {
            Row(page, horizontalArrangement = Arrangement.spacedBy(Layout.gap)) {
                Column(Modifier.weight(1f)) { summary() }
                Column(Modifier.weight(1f).padding(top = wideInset)) { body(available - wideInset) }
            }
        } else Column(page) {
            summary()
            Spacer(Modifier.height(Layout.gap))
            body(available - estimatedHeight - Layout.gap)
        }
    }
}

@Composable
internal fun NavigationTile(title: String, icon: Int, modifier: Modifier = Modifier, detail: String? = null,
                            alert: Color? = null, open: () -> Unit) {
    Surface(modifier, shape = MaterialTheme.shapes.large) {
        Column(
            Modifier.clickable(role = Role.Button, onClick = open).heightIn(min = Layout.tile).padding(Layout.related),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Layout.related, Alignment.CenterVertically)
        ) {
            Picture(icon, null, 36, alert ?: MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            detail?.let {
                Text(it, color = alert ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall.digits, textAlign = TextAlign.Center)
            }
        }
    }
}

internal data class Destination<T>(val title: String, val icon: Int, val screen: T,
                                   val detail: String? = null, val alert: Color? = null)

@Composable
internal fun <T> NavigationGrid(tiles: List<Destination<T>>, available: Dp, open: (T) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (maxWidth >= Layout.tileWidth * (2 * scale) + Layout.gap) 2 else 1
        val rows = tiles.chunked(columns)
        if (rows.isEmpty()) return@BoxWithConstraints
        val height = ((available - Layout.gap * (rows.size - 1)) / rows.size).coerceIn(Layout.tile, 176.dp)
        Column(verticalArrangement = Arrangement.spacedBy(Layout.gap)) {
            for (group in rows) {
                Row(Modifier.fillMaxWidth().heightIn(min = height).height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(Layout.gap)) {
                    for (tile in group) {
                        NavigationTile(tile.title, tile.icon, Modifier.weight(1f).fillMaxHeight(), tile.detail, tile.alert) {
                            open(tile.screen)
                        }
                    }
                }
            }
        }
    }
