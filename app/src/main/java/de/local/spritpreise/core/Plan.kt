package de.local.spritpreise.core

import kotlin.math.*

/** Größter Umkreis der API in km und Reserve für gerundete Koordinaten */
const val MAX_RADIUS = 25.0
private const val REACH = MAX_RADIUS - .15

/** Eine Anfrage. [radius] null: Preisabfrage für [favs] (höchstens zehn), sonst Umkreissuche. */
class Step(val lat: Double, val lng: Double, val radius: Double?, val places: Set<String>, val favs: Set<String>) {
    /** Liegt der ganze Umkreis von [p] in dieser Umkreissuche? */
    fun covers(p: Place) = radius != null && distanceKm(lat, lng, p.lat, p.lng).let { it + p.radius + .07 <= radius || it < .001 && p.radius <= radius + .001 }
}

private class Target(val id: String, val lat: Double, val lng: Double, val r: Double) { val place get() = r > 0 }
private fun Target.within(lat: Double, lng: Double) = distanceKm(lat, lng, this.lat, this.lng).let { it + r <= REACH || place && it < .001 }

/**
 * Verteilt die verlangten Orte und Favoriten auf möglichst wenige Anfragen. [spare] und [spareFavs] kommen nur mit, wenn sie in einen Kreis passen, und lösen nie eine eigene Anfrage aus. Der erste Ort der Liste (oder mit [favsFirst] die Favoriten) steckt immer in der ersten.
 * Der Mittelpunkt ist frei: Gesucht ist der Kreis, der das Wichtigste vollständig und dazu möglichst viel anderes enthält. [single] sind Favoriten, die nur einzeln abgefragt werden sollen.
 */
fun plan(places: List<Place>, favs: List<Station>, favsFirst: Boolean = false, single: Set<String> = emptySet(), spare: List<Place> = emptyList(), spareFavs: List<Station> = emptyList()): List<Step> {
    val p = places.mapTo(mutableListOf()) { Target(it.id, it.lat, it.lng, it.radius.toDouble()) }
    val f = favs.filter { it.id !in single }.mapTo(mutableListOf()) { Target(it.id, it.lat, it.lng, 0.0) }; val rest = favs.map { it.id }.filterTo(mutableListOf()) { it in single }
    val s = (spare.map { Target(it.id, it.lat, it.lng, it.radius.toDouble()) } + spareFavs.filter { it.id !in single }.map { Target(it.id, it.lat, it.lng, 0.0) }).toMutableList()
    val steps = mutableListOf<Step>()
    fun ids(l: List<String>) = Step(0.0, 0.0, null, emptySet(), l.toSet())
    while (p.isNotEmpty() || f.isNotEmpty() || rest.isNotEmpty()) {
        val step = if (f.isNotEmpty() && (favsFirst && steps.isEmpty() || p.isEmpty())) {
            // Alle Favoriten in einem Kreis lohnt sich ab dem elften oder wenn dabei ein Ort mitkommt, sonst genügt die kleine Preisabfrage
            val all = circle(f, p + f + s)?.takeIf { it.places.isNotEmpty() || f.size > 10 }
            all ?: if (f.size <= 10) ids(f.map { it.id }) else circle(f.take(1), p + f + s)?.takeIf { it.favs.size > 10 } ?: ids(f.take(10).map { it.id })
        } else if (p.isNotEmpty()) circle(p.take(1), p + f + s)!! else ids(rest.take(10))
        steps += step; p.removeAll { it.id in step.places }; f.removeAll { it.id in step.favs }; rest.removeAll(step.favs); s.removeAll { it.id in step.places || it.id in step.favs }
    }
    return steps
}

/** Kreis um alle [must] und möglichst viele von [all], ein Ort zählt dabei wie zehn Favoriten; null, wenn [must] nicht in einen Kreis passt */
private fun circle(must: List<Target>, all: List<Target>): Step? {
    val o = must[0]; val ky = PI * 6371 / 180; val kx = ky * cos(Math.toRadians(o.lat)) // ebene Koordinaten in km um das erste Ziel
    class C(val x: Double, val y: Double) { val lat = o.lat + y / ky; val lng = o.lng + x / kx }
    val near = all.filter { distanceKm(o.lat, o.lng, it.lat, it.lng) < 2 * MAX_RADIUS }; val at = near.map { C((it.lng - o.lng) * kx, (it.lat - o.lat) * ky) }
    // Der beste Mittelpunkt liegt auf einem Ziel oder dort, wo sich die Grenzen zweier Ziele schneiden
    val points = at.toMutableList(); val lim = near.map { REACH - .15 - it.r }
    for (i in at.indices) for (j in 0 until i) { val a = lim[i]; val b = lim[j]; if (a <= 0 || b <= 0) continue
        val dx = at[j].x - at[i].x; val dy = at[j].y - at[i].y; val d = hypot(dx, dy); if (d < 1e-6 || d > a + b || d < abs(a - b)) continue
        val m = (a * a - b * b + d * d) / (2 * d); val h = sqrt((a * a - m * m).coerceAtLeast(0.0))
        for (s in listOf(h, -h)) points += C(at[i].x + (m * dx - s * dy) / d, at[i].y + (m * dy + s * dx) / d) }
    val best = points.filter { c -> must.all { it.within(c.lat, c.lng) } }.maxByOrNull { c -> near.sumOf { if (it.within(c.lat, c.lng)) (if (it.place) 10 else 1) else 0.toInt() } } ?: return null
    val set = near.indices.filter { near[it].within(best.lat, best.lng) }
    fun need(c: C) = set.maxOf { distanceKm(c.lat, c.lng, near[it].lat, near[it].lng) + near[it].r }
    // Kreis so klein wie möglich ziehen, damit der Server nicht mehr als nötig liefert
    var x = best.x; var y = best.y; var small = best
    for (n in 1..400) { val k = set.maxBy { hypot(at[it].x - x, at[it].y - y) + near[it].r }; val d = hypot(at[k].x - x, at[k].y - y) + near[k].r; if (d < 1e-6) break
        x += (at[k].x - x) / (n + 1); y += (at[k].y - y) / (n + 1); val c = C(x, y); if (need(c) < need(small)) small = c }
    if (set.any { !near[it].within(small.lat, small.lng) }) small = best
    for (i in set) if (need(at[i]) <= need(small) + .01 && set.all { near[it].within(at[i].lat, at[i].lng) }) small = at[i]
    // Reserve, weil die Mitte beim Abfragen auf drei Nachkommastellen gerundet wird
    val r = need(small); val own = set.size == 1 && near[set[0]].place
    return Step(small.lat, small.lng, if (own) minOf(MAX_RADIUS, r + .1) else minOf(MAX_RADIUS, ceil((r + .1) * 10) / 10), set.filter { near[it].place }.mapTo(HashSet()) { near[it].id }, set.filter { !near[it].place }.mapTo(HashSet()) { near[it].id })
}
