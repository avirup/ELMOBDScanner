package com.avirup.elmobd.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.avirup.elmobd.engine.Capability
import com.avirup.elmobd.ui.design.Layout
import org.json.JSONArray

internal val Capability.listKey get() = "$ecu ${measurement.id}"

internal fun liveOrders(context: Context) = context.getSharedPreferences("live-order", Context.MODE_PRIVATE)

// Keep temporarily absent readings in their original slots during discovery.
internal fun mergeOrder(saved: List<String>, visible: List<String>): List<String> {
    val keys = visible.toSet()
    val next = visible.iterator()
    return saved.map { if (it in keys) next.next() else it } + next.asSequence().toList()
}

internal fun <T> moved(values: List<T>, from: Int, to: Int): List<T> =
    values.toMutableList().apply { add(to, removeAt(from)) }

internal class LiveOrder(context: Context, private val car: String?, private val list: LazyListState,
                         values: List<Capability>) {
    private val prefs = liveOrders(context)
    private fun saved(): List<String> = runCatching {
        val array = JSONArray(prefs.getString(car ?: "", "[]") ?: "[]")
        List(array.length()) { array.getString(it) }.distinct()
    }.getOrDefault(emptyList())
    private val ranks = saved().withIndex().associate { it.value to it.index }
    var rows by mutableStateOf(values.sortedBy { ranks[it.listKey] ?: Int.MAX_VALUE })
        private set
    private var original = rows
    var active by mutableStateOf<String?>(null)
        private set
    private var top by mutableFloatStateOf(0f)
    private fun item(key: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    fun translation(key: String) = if (active == key) top - (item(key)?.offset?.toFloat() ?: top) else 0f

    fun start(key: String) {
        if (active != null) return
        val info = item(key) ?: return
        original = rows
        top = info.offset.toFloat()
        active = key
    }

    private fun move(from: Int, to: Int) {
        // When the first visible item moves, keep the viewport anchored by index.
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        rows = moved(rows, from, to)
    }

    fun step(key: String, direction: Int): Boolean {
        val from = rows.indexOfFirst { it.listKey == key }
        if (active != null || from < 0 || from + direction !in rows.indices) return false
        move(from, from + direction)
        save()
        return true
    }

    fun drag(delta: Float) { top += delta }

    suspend fun follow(edge: Float) {
        val key = active ?: return
        val info = item(key) ?: return
        val layout = list.layoutInfo
        val from = rows.indexOfFirst { it.listKey == key }
        if (top == info.offset.toFloat()) return
        val direction = if (top > info.offset) 1 else -1
        val neighbour = rows.getOrNull(from + direction) ?: return
        val target = item(neighbour.listKey)
        // Move halfway to the new slot even when the neighbour has a longer label.
        if (target != null && target.index == info.index + direction &&
            (top - info.offset) * direction > target.size / 2f) {
            move(from, from + direction)
            return
        }
        val over = if (direction > 0) top + info.size - layout.viewportEndOffset + edge
            else layout.viewportStartOffset + edge - top
        if (over > 0) list.scrollBy(direction * minOf(over, edge) / 4f)
    }

    fun finish(cancel: Boolean) {
        if (active == null) return
        active = null
        if (cancel) rows = original else if (rows != original) save()
    }

    private fun save() {
        val id = car ?: return
        val updated = mergeOrder(saved(), rows.map { it.listKey })
        prefs.edit().putString(id, JSONArray(updated).toString()).apply()
    }
}

@Composable
internal fun MovableReading(order: LiveOrder, value: Capability, index: Int, count: Int, content: @Composable RowScope.() -> Unit) {
    val key = value.listKey
    val active = order.active == key
    val edge = with(LocalDensity.current) { 36.dp.toPx() }
    if (active) LaunchedEffect(order, key) {
        while (order.active == key) {
            withFrameNanos { }
            order.follow(edge)
        }
    }
    val colors = MaterialTheme.colorScheme
    val shape = if (active) MaterialTheme.shapes.large else groupShape(index, count)
    val lift = if (active) Modifier.zIndex(1f).graphicsLayer { translationY = order.translation(key) }
        .border(1.dp, colors.primary, shape) else Modifier
    Column(lift.clip(shape).background(if (active) colors.surfaceContainerHigh else colors.surface)) {
        if (index > 0) CardDivider()
        GripRow(order, value, active, content)
    }
}

@Composable
private fun GripRow(order: LiveOrder, value: Capability, active: Boolean, content: @Composable RowScope.() -> Unit) {
    val key = value.listKey
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        val ink = if (active) colors.primary else colors.onSurfaceVariant
        Canvas(Modifier.size(Layout.target, 56.dp).semantics {
            contentDescription = "Reorder ${value.measurement.name}"
            customActions = listOf(
                CustomAccessibilityAction("Move up") { order.step(key, -1) },
                CustomAccessibilityAction("Move down") { order.step(key, 1) }
            )
        }.pointerInput(order, key) {
            try {
                detectDragGesturesAfterLongPress(
                    onDragStart = { order.start(key) },
                    onDragCancel = { if (order.active == key) order.finish(true) },
                    onDragEnd = { if (order.active == key) order.finish(false) }
                ) { change, amount ->
                    change.consume()
                    if (order.active == key) order.drag(amount.y)
                }
            } finally {
                if (order.active == key) order.finish(true)
            }
        }) {
            for (x in listOf(20, 27)) for (y in -1..1)
                drawCircle(ink, 1.8.dp.toPx(), Offset(x.dp.toPx(), center.y + y * 7.dp.toPx()))
        }
        content()
    }
}
