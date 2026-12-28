package de.local.spritpreise.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import de.local.spritpreise.core.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val DAYF = DateTimeFormatter.ofPattern("EE", Locale.GERMANY); private val DATEF = DateTimeFormatter.ofPattern("d.M.", Locale.GERMANY); private val FULL = DateTimeFormatter.ofPattern("EE d.M., HH:mm", Locale.GERMANY)

/** Stufendiagramm: durchgezogen = beobachtet, gepunktet = Lücke ohne Abfrage. Antippen oder Wischen zeigt Einzelwerte. */
@Composable fun PriceChart(s: List<Seg>, from: Long, to: Long, desc: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val tm = rememberTextMeasurer(); val small = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    var x by remember(s, from) { mutableStateOf<Float?>(null) }; var width by remember { mutableFloatStateOf(1f) }; var axis by remember { mutableFloatStateOf(0f) }
    val at = x?.let { from + ((it - axis) / (width - axis).coerceAtLeast(1f)).coerceIn(0f, 1f).toDouble().times(to - from).toLong() }
    val hit = at?.let { t -> s.minByOrNull { if (t in it.a..it.b) 0 else minOf(kotlin.math.abs(it.a - t), kotlin.math.abs(it.b - t)) } }
    Column(modifier) {
        Text(if (hit == null || at == null) "Diagramm berühren für Einzelwerte" else "${euro(hit.price)} € · ${local(at.coerceIn(hit.a, hit.b)).format(FULL)}", style = MaterialTheme.typography.labelLarge, color = if (hit == null) cs.onSurfaceVariant else cs.primary)
        Canvas(Modifier.fillMaxWidth().height(180.dp).padding(top = 8.dp).semantics { contentDescription = desc }
            .pointerInput(s) { detectTapGestures { x = it.x } }.pointerInput(s) { detectHorizontalDragGestures(onDragStart = { x = it.x }) { c, _ -> x = c.position.x } }) {
            if (s.isEmpty()) return@Canvas
            var lo = s.minOf { it.price }; var hi = s.maxOf { it.price }; val pad = maxOf(10, (hi - lo) / 8); lo -= pad; hi += pad
            val step = listOf(10, 20, 50, 100, 200, 500, 1000).first { (hi - lo) / it <= 4 || it == 1000 }
            val labelW = tm.measure("0,00", small).size.width + 8.dp.toPx(); width = size.width; axis = labelW
            val bottom = size.height - 18.dp.toPx()
            fun px(t: Long) = labelW + (size.width - labelW) * ((t - from).toDouble() / (to - from)).toFloat()
            fun py(p: Int) = bottom - bottom * (p - lo) / (hi - lo).toFloat()
            var g = (lo + step - 1) / step * step
            while (g <= hi) { drawLine(cs.outlineVariant, Offset(labelW, py(g)), Offset(size.width, py(g)), 1.dp.toPx()); val t = tm.measure("%d,%02d".format(g / 1000, g % 1000 / 10), small); drawText(t, topLeft = Offset(0f, (py(g) - t.size.height / 2).coerceAtLeast(0f))); g += step }
            val days = (to - from) / DAY.toDouble(); var last = -1f
            if (days <= 1.01) { var z = local(from).truncatedTo(ChronoUnit.HOURS).plusHours(1); while (z.toInstant().toEpochMilli() < to) { if (z.hour % 6 == 0) { val t = tm.measure("${z.hour} Uhr", small); val c = px(z.toInstant().toEpochMilli()) - t.size.width / 2; if (c > last && c > labelW - 4 && c + t.size.width < size.width) { drawText(t, topLeft = Offset(c, bottom + 3.dp.toPx())); last = c + t.size.width + 8.dp.toPx() } }; z = z.plusHours(1) } }
            else { var z = local(from).truncatedTo(ChronoUnit.DAYS).plusDays(1); while (z.toInstant().toEpochMilli() < to) { val t = tm.measure(z.format(if (days <= 8) DAYF else DATEF), small); val c = px(z.toInstant().toEpochMilli()); if (c > last && c + t.size.width < size.width) { drawText(t, topLeft = Offset(c, bottom + 3.dp.toPx())); last = c + t.size.width + 12.dp.toPx() }; z = z.plusDays(1) } }
            val line = Path(); val gap = Path(); val area = Path()
            s.forEachIndexed { i, e -> val a = px(e.a); val b = maxOf(px(e.b), a + 1); val y = py(e.price); val p = s.getOrNull(i - 1)
                if (p != null && e.a - p.b < 1000) line.lineTo(a, y) else { if (p != null) { gap.moveTo(px(p.b), py(p.price)); gap.lineTo(a, y) }; line.moveTo(a, y) }
                line.lineTo(b, y); area.addRect(Rect(a, y, b, bottom)) }
            drawPath(area, Brush.verticalGradient(listOf(cs.primary.copy(.28f), cs.primary.copy(.03f)), 0f, bottom))
            drawPath(gap, cs.outline, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f)))); drawPath(line, cs.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (hit != null && at != null) { val c = Offset(px(at.coerceIn(hit.a, hit.b)), py(hit.price)); drawLine(cs.outline, Offset(c.x, 0f), Offset(c.x, bottom), 1.dp.toPx()); drawCircle(cs.surface, 7.dp.toPx(), c); drawCircle(cs.primary, 5.dp.toPx(), c) }
        }
    }
}

/** Abweichung vom Tagesmittel je Stunde: Balken nach unten = günstiger */
@Composable fun HourBars(p: List<Double?>, best: Pair<Int, Int>?, modifier: Modifier = Modifier) {
    val lv = LocalLevels.current; val cs = MaterialTheme.colorScheme; val tm = rememberTextMeasurer(); val small = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    Canvas(modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = "Preis nach Tageszeit" + (best?.let { ", meist am günstigsten von ${it.first} bis ${it.second} Uhr" } ?: "") }) {
        val h = size.height - 18.dp.toPx(); val v = p.filterNotNull(); if (v.isEmpty()) return@Canvas; val lo = v.min(); val r = (v.max() - lo).coerceAtLeast(1.0); val w = size.width / 24
        p.forEachIndexed { i, d -> if (d != null) { val bar = (h * (.18 + .82 * (d - lo) / r)).toFloat(); drawRoundRect(if (best != null && i in best.first until best.second) cs.primary else cs.outlineVariant, Offset(i * w + w * .12f, h - bar), Size(w * .76f, bar), CornerRadius(w * .3f)) }
            if (i % 6 == 0) drawText(tm.measure("$i Uhr", small), topLeft = Offset(i * w, h + 3.dp.toPx())) }
    }
}

@Composable fun Sparkline(s: List<Seg>, from: Long, to: Long, modifier: Modifier = Modifier) { val c = MaterialTheme.colorScheme.primary
    Canvas(modifier) { if (s.isEmpty()) return@Canvas; val lo = s.minOf { it.price }; val r = (s.maxOf { it.price } - lo).coerceAtLeast(1)
        fun px(t: Long) = size.width * ((t - from).toDouble() / (to - from)).toFloat()
            fun py(p: Int) = if (r == 1) size.height / 2 else size.height * (.95f - .9f * (p - lo) / r)
        val path = Path(); s.forEachIndexed { i, e -> if (i == 0) path.moveTo(px(e.a), py(e.price)) else path.lineTo(px(e.a), py(e.price)); path.lineTo(maxOf(px(e.b), px(e.a) + 1), py(e.price)) }
        drawPath(path, c, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
