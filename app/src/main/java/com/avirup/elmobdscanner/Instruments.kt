package com.avirup.elmobdscanner

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.util.Locale
import kotlin.math.*

private val white = Color(0xFFF2F7FA)
private val muted = Color(0xFFADBDCC)
private val red = Color(0xFFFF5A47)
private val track = Color(0xFF283741)

private fun Signal.fresh(now: Long, age: Long): Boolean =
    updated > 0 && now - updated <= age && current.toDoubleOrNull()?.isFinite() == true

internal fun AdapterLink.stationaryForEdit(now: Long): Boolean {
    if (recording || reconnecting || pendingStart || scanning) return false
    if (!active) return true
    val speed = window.signals["010D"] ?: return false
    return ecuResponding && speed.fresh(now, 2500) && speed.current.toDoubleOrNull() == 0.0
}

private fun AdapterLink.gear(now: Long, ratios: List<Double>): Pair<String, Int> {
    val rpm = window.signals["010C"]
    val speed = window.signals["010D"]
    val unknown = "—" to 0
    if (rpm == null || speed == null || !rpm.fresh(now, 2000) || !speed.fresh(now, 2000)) return unknown
    val recent = speed.points.takeLast(2)
    if (recent.size != 2 || now - recent.first().ms > 4000) return unknown
    val gears = recent.map { point ->
        val paired = rpm.points.minByOrNull { abs(it.ms - point.ms) } ?: return unknown
        if (abs(paired.ms - point.ms) > 800) return unknown
        matchedGear(paired.value, point.value, ratios) ?: return unknown
    }
    val g = gears.last()
    val revs = rpm.current.toDouble()
    if (gears.first() != g || matchedGear(revs, speed.current.toDouble(), ratios) != g) return unknown
    val map = window.signals["010B"]?.takeIf { it.fresh(now, 2500) }?.current?.toDoubleOrNull()
    val shift = when {
        map == null -> 0
        g < ratios.size && revs >= 2600 && map in 32.0..72.0 && revs * ratios[g] / ratios[g-1] >= 1400 -> 1
        g > 1 && revs < 1350 && map > 62 -> -1
        else -> 0
    }
    return g.toString() to shift
}

@Composable
internal fun InstrumentFace(tile: Tile, style: DashStyle, link: AdapterLink, garage: Garage,
                            ratios: List<Double>, now: Long, modifier: Modifier) {
    val context = LocalContext.current
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.resources.getFont(R.font.barlow_semibold)
        textAlign = Paint.Align.CENTER
    } }
    val accent = Color(when (tile.tint) {
        1 -> DashStyle.Digital.accent
        2 -> DashStyle.Sport.accent
        3 -> DashStyle.Classic.accent
        else -> style.accent
    })
    val m = tile.metric
    val signal = link.window.signals[m.command]
    val connected = link.active && link.ecuResponding && !link.reconnecting
    val age = when (m) {
        Metric.Rpm, Metric.Speed -> 2500L
        Metric.Map, Metric.Throttle, Metric.Load -> 8000L
        else -> 30000L
    }
    val value = signal?.takeIf { connected && it.fresh(now, age) }?.current?.toDoubleOrNull()
    val ratio = value?.let { ((it - m.low) / (m.high - m.low)).coerceIn(0.0, 1.0).toFloat() }
    val gear = if (connected && m == Metric.Gear) link.gear(now, ratios) else null
    val label = when (m) {
        in Metric.AirRate..Metric.Pulse -> {
            val fuel = if (m <= Metric.AirIdle) link.airFuel else link.injectorFuel
            if (!link.liveSession) "—" else when (m) {
                Metric.AirAvg, Metric.InjAvg -> fuel.average
                Metric.AirUsed, Metric.InjUsed -> fuel.litres
                Metric.AirIdle, Metric.InjIdle -> fuel.idle
                else -> if (!connected || !fuel.fresh(now)) null else when (m) {
                    Metric.Pulse -> fuel.pulse
                    Metric.AirRate, Metric.InjRate -> fuel.rate
                    else -> fuel.instant
                }
            }?.let { if (m in listOf(Metric.AirUsed,Metric.InjUsed,Metric.AirIdle,Metric.InjIdle))
                "%.3f".format(Locale.US,it) else it.display2() } ?: "—"
        }
        Metric.Vehicle -> garage.name
        Metric.Clock -> android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date())
        Metric.Duration -> if (link.liveSession) {
            val t = ((now - link.startedAt) / 1000).coerceAtLeast(0)
            "%02d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60)
        } else "—"
        Metric.Gear -> gear?.first ?: "—"
        Metric.AcTime, Metric.FanTime, Metric.AcDuty, Metric.FanDuty -> with(link.activityStats) {
            when {
                !link.liveSession || coveredMs == 0L -> "—"
                m == Metric.AcTime -> duration(acMs)
                m == Metric.FanTime -> duration(fanMs)
                m == Metric.AcDuty -> duty(acMs)
                else -> duty(fanMs)
            }
        }
        Metric.Ac, Metric.Fan -> {
            val state = if (connected && link.liveSession) link.window.accessories(now) else null
            (if (m == Metric.Ac) state?.ac else state?.fan).onOff()
        }
        Metric.Flags -> signal?.takeIf { connected && link.liveSession && now - it.updated <= 8000 }?.current ?: "—"
        else -> value?.let { "%.${m.decimals}f".format(Locale.US, it) } ?: "—"
    }
    val sport = style == DashStyle.Sport
    Canvas(modifier.semantics { contentDescription = "${m.label} $label ${m.unit}" }) {
        val w = size.width
        val h = size.height
        val d = min(w,h)
        fun text(s: String, x: Float, y: Float, height: Float, ink: Color, width: Float = w*.92f, slant: Boolean = false) {
            if (s.isBlank()) return
            paint.color = ink.toArgb()
            paint.textSkewX = if (slant) -.12f else 0f
            paint.textSize = height
            if (paint.measureText(s) > width) paint.textSize *= width / paint.measureText(s)
            drawContext.canvas.nativeCanvas.drawText(s, x, y - (paint.ascent()+paint.descent())/2, paint)
        }
        val title = if (m == Metric.Vehicle) garage.plate else m.label.uppercase()
        val styleOfFace = if (m.numeric) tile.kind else Instrument.Number
        when (styleOfFace) {
            Instrument.Dial -> {
                val radius = d*.48f
                fun pos(deg: Float, length: Float): Offset {
                    val a = Math.toRadians(deg.toDouble())
                    return center + Offset(cos(a).toFloat(), sin(a).toFloat()) * (radius * length)
                }
                drawCircle(Brush.radialGradient(listOf(Color(0xFF1B2B38),Color(0xFF081119)),center,radius),radius)
                drawCircle(Brush.linearGradient(listOf(Color(0xFFB0CCD6),track,Color(0xFF617986))),
                    radius,style=androidx.compose.ui.graphics.drawscope.Stroke(d*.006f))
                val ring = radius*.96f
                fun arc(start: Float, sweep: Float, color: Color) {
                    drawArc(color,start,sweep,false,center-Offset(ring,ring),Size(ring*2,ring*2),
                        style=androidx.compose.ui.graphics.drawscope.Stroke(d*.012f))
                }
                drawCircle(track,radius*.96f,style=androidx.compose.ui.graphics.drawscope.Stroke(d*.008f))
                if (ratio != null) arc(145f,250f*ratio,accent)
                if (m == Metric.Rpm) arc(145f + 250f*6/7,250f/7,red)
                val divisions = when(m) { Metric.Speed -> 9; Metric.Rpm -> 7; else -> 5 }
                for (i in 0..divisions*5) {
                    val f = i.toFloat() / (divisions*5)
                    val deg = 145f + f*250f
                    val major = i%5==0
                    val ink = when {
                        m == Metric.Rpm && f >= 6f/7 -> red
                        ratio != null && f <= ratio -> accent
                        major -> white
                        else -> muted
                    }
                    drawLine(ink, pos(deg,.92f),pos(deg,if(major) .81f else .87f),d*if(major) .008f else .003f)
                    if (major) {
                        val p = pos(deg,.69f)
                        val v = m.low + f*(m.high-m.low)
                        val tick = when (m) {
                            Metric.Rpm -> (v/1000).roundToInt().toString()
                            Metric.Oxygen -> "%.1f".format(Locale.US,v)
                            else -> v.roundToInt().toString()
                        }
                        text(tick,p.x,p.y,d*.068f,if (ink == red) red else white,d*.15f)
                    }
                }
                text(if(m == Metric.Rpm) "×1000 rpm" else m.label + " " + m.unit,center.x,center.y+d*.125f,d*.047f,muted,d*.44f)
                text(label,center.x,center.y+d*.276f,d*.17f,white,d*.46f)
                // The needle and hub are painted last, above numerals and ticks.
                if (ratio != null) {
                    val deg = 145f + ratio*250f
                    val needle = Path().apply {
                        val tip = pos(deg,.91f)
                        val a = pos(deg-90,.027f)
                        val b = pos(deg+90,.027f)
                        moveTo(tip.x,tip.y); lineTo(a.x,a.y); lineTo(b.x,b.y); close()
                    }
                    drawPath(needle,red)
                    drawLine(Color(0xFFFFB098),center,pos(deg,.88f),d*.003f)
                    drawLine(red,center,pos(deg,-.16f),d*.016f)
                }
                drawCircle(Color(0xFF536D7C),d*.044f)
                drawCircle(Color(0xFF0D171F),d*.034f)
            }
            Instrument.Strip -> {
                val steps = if (m == Metric.Rpm) 70 else 50
                val width = w*.92f/steps
                for (i in 0 until steps) {
                    val ink = if (m == Metric.Rpm && i>=60) red else accent
                    val lit = i < (ratio ?: 0f)*steps
                    val fill = if (lit) ink else if (ink == red) red.copy(alpha=.34f) else track
                    val x = w*.04f + width*i
                    val bottom = if (!sport && i%10==0) h*.56f else h*.51f
                    if (sport) {
                        val lean = minOf(h*.08f, w*.028f)
                        drawPath(Path().apply {
                            moveTo(x,bottom); lineTo(x+lean,h*.25f)
                            lineTo(x+lean+width*.8f,h*.25f); lineTo(x+width*.8f,bottom); close()
                        }, fill)
                    } else drawRect(fill,Offset(x,h*.27f),Size(width*.72f,bottom-h*.27f))
                }
                val n = if (m == Metric.Rpm) 7 else 4
                for (i in 0..n) {
                    val v = m.low + i.toFloat()/n*(m.high-m.low)
                    val s = when(m) {
                        Metric.Rpm -> i.toString()
                        Metric.Oxygen -> "%.2f".format(Locale.US,v)
                        else -> v.roundToInt().toString()
                    }
                    text(s,w*(.04f+.92f*i/n),h*.13f,h*.16f,if (m == Metric.Rpm && i >= 6) red else muted,w*.08f,sport)
                }
                text(if(m == Metric.Rpm) "RPM ×1000" else title,w*.24f,h*.75f,h*.21f,muted,w*.42f)
                text("$label ${m.unit}",w*.74f,h*.75f,h*.34f,accent,w*.46f,sport)
            }
            Instrument.Trend -> {
                text(title,w*.5f,h*.15f,d*.15f,muted)
                text("$label ${m.unit}",w*.5f,h*.44f,d*.32f,white,w*.9f,sport)
                if (value != null) {
                    val points = signal.points.filter { now - it.ms < 60000 }
                    val low = points.minOfOrNull { it.value } ?: value
                    val spread = ((points.maxOfOrNull { it.value } ?: value)-low).coerceAtLeast(.01)
                    var last: Offset? = null
                    var time = 0L
                    for (p in points) {
                        val pt = Offset(w*(.95f-.90f*((now-p.ms)/60000f).coerceIn(0f,1f)),
                            h*(.9f-.25f*((p.value-low)/spread).toFloat()))
                        last?.let { if (p.ms-time <= age) drawLine(accent,it,pt,2.dp.toPx()) }
                        time = p.ms
                        last = pt
                    }
                    last?.let { drawCircle(accent,2.dp.toPx(),it) }
                }
            }
            Instrument.Number -> {
                val hero = m == Metric.Speed
                val isGear = m == Metric.Gear
                if (isGear && sport) drawRoundRect(accent, cornerRadius=CornerRadius(d*.045f))
                val ink = if (isGear && sport) Color.Black else if (isGear) accent else white
                val hasUnit = !hero && m.unit.isNotEmpty()
                val sportGear = sport && isGear
                if (!hero) text(title,w*.5f,if (sportGear) h*.84f else h*.18f,
                    min(h*.19f,w*.13f),if (sportGear) ink else muted)
                val numberWidth = when {
                    isGear -> .48f
                    hasUnit -> .65f
                    else -> .9f
                }
                text(label, w*(if (hasUnit) .405f else .5f), when {
                    hero -> h*.41f
                    sportGear -> h*.4f
                    else -> h*.615f
                }, if(hero) h*.96f else h*.62f,ink,w*numberWidth,sport)
                if (hero) text(m.unit,w*.5f,h*.895f,h*.117f,muted)
                else if (hasUnit) text(m.unit,w*.85f,h*.69f,h*.205f,accent,w*.21f)
                if (gear != null && gear.second != 0) {
                    val y = if (sport) h*.4f else h*.59f
                    val dy = gear.second * d*.045f
                    drawLine(ink,Offset(w*.75f,y+dy),Offset(w*.82f,y-dy),d*.035f)
                    drawLine(ink,Offset(w*.82f,y-dy),Offset(w*.89f,y+dy),d*.035f)
                }
            }
        }
    }
}
