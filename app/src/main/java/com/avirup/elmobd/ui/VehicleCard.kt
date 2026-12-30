package com.avirup.elmobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.design.connectedInk

// Both halves scroll together when a short screen or large text needs more room.
@Composable
internal fun VehiclePage(title: String, back: () -> Unit, action: @Composable () -> Unit,
                         summary: @Composable () -> Unit, body: @Composable (Dp) -> Unit) =
    CardPage(title, back, action = action) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth > maxHeight && maxWidth >= 568.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val page = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)
            val available = maxHeight - Layout.inset
            if (wide) Row(page, horizontalArrangement = Arrangement.spacedBy(Layout.gap)) {
                Column(Modifier.weight(1f)) { summary() }
                Column(Modifier.weight(1f)) { body(available) }
            } else Column(page, verticalArrangement = Arrangement.spacedBy(Layout.gap)) {
                summary()
                // Estimate the card only for tile sizing. Never constrain its actual height.
                body(available - 340.dp - Layout.gap)
            }
        }
    }

@Composable
internal fun VehicleCard(car: GarageCar, subtitle: String, action: @Composable () -> Unit = {},
                         content: @Composable () -> Unit) = PlainCard {
    Column(Modifier.padding(Layout.inset)) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                VehicleName(car.name, car.status)
                Note(subtitle, Modifier.padding(top = Layout.fine))
            }
            action()
        }
        CarPicture(Modifier.padding(vertical = Layout.related), 108.dp)
        HorizontalDivider()
        Spacer(Modifier.height(Layout.gap))
        content()
    }
}

@Composable
internal fun VehicleName(name: String, status: CarStatus, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Layout.related)) {
        Text(name, Modifier.weight(1f, fill = false),
            style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.headlineSmall)
        Canvas(Modifier.size(Layout.gap).semantics { contentDescription = status.description }) {
            when (status) {
                CarStatus.Connected -> drawCircle(connectedInk)
                CarStatus.Away -> drawCircle(colors.onSurfaceVariant, radius = size.minDimension / 2 - 1.dp.toPx(),
                    style = Stroke(2.dp.toPx()))
                CarStatus.Recognising -> drawArc(colors.tertiary, -90f, 180f, useCenter = true)
            }
        }
    }
}

@Composable
internal fun CarPicture(modifier: Modifier = Modifier, height: Dp = 92.dp) =
    Image(painterResource(R.drawable.car_side), null, modifier.fillMaxWidth().height(height))

@Composable
internal fun VehicleMetrics(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 268.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(Layout.gap)) {
                first()
                second()
            }
        } else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Layout.gap)) {
            Column(Modifier.weight(1f)) { first() }
            androidx.compose.material3.VerticalDivider()
            Column(Modifier.weight(1f)) { second() }
        }
    }
}
