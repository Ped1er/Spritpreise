package de.local.spritpreise.core

import java.time.*

/** Beobachtung: von [t0] bis [t1] wurde immer derselbe Preis gesehen; 0 = geschlossen oder kein Preis. */
class Obs(val t0: Long, val t1: Long, val price: Int)
/** Abschnitt mit bekanntem Preis */
class Seg(val a: Long, val b: Long, val price: Int)

const val HOUR = 3_600_000L
const val DAY = 24 * HOUR
/** So lange gilt ein gesehener Preis ohne neue Abfrage als bekannt; danach entsteht eine Lücke. */
const val HOLD = 6 * HOUR

fun segments(obs: List<Obs>, from: Long, now: Long): List<Seg> = obs.mapIndexedNotNull { i, o ->
    val b = minOf(o.t1 + HOLD, obs.getOrNull(i + 1)?.t0 ?: now, now)
    Seg(maxOf(o.t0, from), b, o.price).takeIf { o.price > 0 && b >= from && it.b >= it.a }
}

class Stats(val min: Int, val minAt: Long, val max: Int, val avg: Int, val coverage: Long)
fun stats(s: List<Seg>): Stats? {
    if (s.isEmpty()) return null
    val lo = s.minBy { it.price }; val dur = s.sumOf { it.b - it.a }
    val avg = if (dur == 0L) s.map { it.price }.average() else s.sumOf { it.price.toDouble() * (it.b - it.a) } / dur
    return Stats(lo.price, lo.a, s.maxOf { it.price }, Math.round(avg).toInt(), dur)
}

/**
 * Durchschnittliche Abweichung vom Tagesmittel je Stunde (Zehntelcent). So verfälschen allgemein teure Tage das Bild nicht.
 * Nur Tage mit mindestens 12 h Daten zählen; Stunden mit weniger als [minDays] Tagen bleiben null. Ohne genug Daten null.
 */
fun hourProfile(s: List<Seg>, zone: ZoneId, minDays: Int = 3): List<Double?>? {
    class Cell(var ms: Long = 0, var sum: Double = 0.0)
    val days = HashMap<LocalDate, Array<Cell>>()
    for (g in s) { var t = g.a
        while (t < g.b) {
            val z = Instant.ofEpochMilli(t).atZone(zone); val end = minOf(g.b, (t / HOUR + 1) * HOUR)
            days.getOrPut(z.toLocalDate()) { Array(24) { Cell() } }[z.hour].let { it.ms += end - t; it.sum += g.price.toDouble() * (end - t) }; t = end
        } }
    val full = days.values.filter { d -> d.sumOf { it.ms } >= 12 * HOUR }
    if (full.size < minDays) return null
    val dev = List(24) { mutableListOf<Double>() }
    for (d in full) { val mean = d.sumOf { it.sum } / d.sumOf { it.ms }; d.forEachIndexed { h, c -> if (c.ms > 0) dev[h] += c.sum / c.ms - mean } }
    return dev.map { if (it.size >= minDays) it.average() else null }.takeIf { p -> p.count { it != null } >= 12 }
}

/** Längster zusammenhängender Block um das Minimum, der höchstens 0,5 ct teurer ist: Start- und Endstunde (exklusiv) */
fun cheapestHours(p: List<Double?>): Pair<Int, Int>? {
    val i = p.indices.filter { p[it] != null }.minByOrNull { p[it]!! } ?: return null
    if (p.filterNotNull().max() - p[i]!! < 5) return null
    var a = i; var b = i
    while (a > 0 && (p[a - 1] ?: 1e9) <= p[i]!! + 5) a--
    while (b < 23 && (p[b + 1] ?: 1e9) <= p[i]!! + 5) b++
    return a to b + 1
}

/** Einordnung des aktuellen Preises gegenüber den letzten Tagen; null ohne ausreichende Daten */
fun verdict(price: Int, st: Stats?): Pair<Int, String>? {
    if (st == null || st.coverage < 2 * DAY || st.max - st.min < 20) return null
    val d = price - st.avg
    return when { d <= -15 -> 0 to "Günstig: ${cents(-d)} unter dem 7-Tage-Schnitt"; d >= 15 -> 2 to "Teuer: ${cents(d)} über dem 7-Tage-Schnitt"; else -> 1 to "Etwa im 7-Tage-Schnitt" }
}
fun cents(tenths: Int) = "%.1f ct".format(java.util.Locale.GERMANY, tenths / 10.0)
