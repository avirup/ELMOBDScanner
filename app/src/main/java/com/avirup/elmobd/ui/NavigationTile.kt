package com.avirup.elmobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import com.avirup.elmobd.ui.design.Layout

@Composable
internal fun NavigationTile(title: String, icon: Int, modifier: Modifier = Modifier, detail: String? = null, open: () -> Unit) {
    Surface(modifier, shape = MaterialTheme.shapes.large) {
        Column(
            Modifier.clickable(role = Role.Button, onClick = open).heightIn(min = Layout.tile).padding(Layout.related),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Layout.related, Alignment.CenterVertically)
        ) {
            Picture(icon, null, 36, MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            detail?.let { Note(it, align = TextAlign.Center) }
        }
    }
}
