package com.avirup.elmobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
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

@Composable
internal fun VehiclePage(title: String, back: () -> Unit, action: @Composable () -> Unit,
                         summary: @Composable () -> Unit, body: @Composable (Dp) -> Unit) =
    CardPage(title, back, action = action) {
        SummaryLayout(Modifier.weight(1f).fillMaxWidth(), 316.dp, summary = summary, body = body)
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
        // Low enough for the whole Garage page to fit a 360 × 780 dp phone.
        CarPicture(Modifier.padding(bottom = Layout.fine), 88.dp)
        HorizontalDivider()
        Spacer(Modifier.height(Layout.related))
        content()
    }
}

@Composable
internal fun VehicleName(name: String, status: CarStatus, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Layout.related)) {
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

// One picture for every car, so it must not look like a particular model.
@Composable
internal fun CarPicture(modifier: Modifier = Modifier, height: Dp = 92.dp) =
    Image(painterResource(R.drawable.car_hatchback), null, modifier.fillMaxWidth().height(height))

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
