package de.local.spritpreise.core

/**
 * Auswertung des Tankbuchs ohne Zutun des Nutzers. Getankt ist nicht verbraucht: Nach einer Teiltankung fehlt Kraftstoff, der erst später nachkommt.
 * Deshalb werden Strecken zusammengefasst, bis die getankte Menge zu dem passt, was das Fahrzeug darauf üblicherweise braucht. Kosten, Liter und Kilometer zählen immer sofort.
 */
class Section(val legs: List<Leg>) {
    val km = legs.sumOf { it.km }; val liters = legs.sumOf { it.end.liters }; val per100 = liters * 100 / km; val end = legs.last().end
}

/** [prior]: von Hand eingetragener Verbrauch, zählt nur, solange es kaum Messwerte gibt; [usual]: übliche Tankmenge */
class Book(fills: List<Fill>, private val prior: Double, usual: Int) {
    private val all = fills.zipWithNext { a, b -> Leg(a, b) }; private val legs = all.filter { !it.end.gap }
    /** So viel passt höchstens in den Tank, großzügig geschätzt */
    private val tank = 1.5 * maxOf(usual.toDouble(), fills.maxOfOrNull { it.liters } ?: 0.0)
    /** Abschnitte mit belastbarem Verbrauch, älteste zuerst */
    val sections: List<Section>
    /** Tankfüllungen, vor denen vermutlich eine fehlt und zu denen der Nutzer noch nichts gesagt hat */
    val missing: List<Fill>
    /** Kilometerstände der Teiltankungen */
    val partial: Set<Int>
    /** Hier war die vorige Füllung wohl unvollständig, ohne dass ein Eintrag davor das ausgleicht */
    val vague: Set<Int>
    /** Seit der letzten Teiltankung ist noch nicht genug nachgetankt */
    val open: Boolean
    private val byEnd: Map<Int, Section>
    /** Abschnitt, der mit dieser Tankfüllung endet */
    fun section(f: Fill) = byEnd[f.km]

    private fun around(i: Int) = legs.subList(maxOf(0, i - 5), minOf(legs.size, i + 6))
    /**
     * Üblicher Verbrauch rund um Strecke [i], damit Sommer, Winter und geänderte Fahrweise nicht als Teiltankung gelten. Die Strecke selbst zählt nur mit, solange es kaum andere gibt.
     * Teiltankungen gleichen sich im Mittelwert aus, vergessene Füllungen ziehen ihn herunter: Dann zählt der Mittelwert der mittleren Hälfte.
     */
    private fun usual(i: Int): Double { val others = around(i) - legs[i]; return usual(if (others.sumOf { it.km } >= SURE) others else around(i), false) }
    private fun usual(w: List<Leg>, middle: Boolean): Double { val km = w.sumOf { it.km }; if (km == 0) return prior; val rest = (SURE - km).coerceAtLeast(0)
        val mean = w.sumOf { it.end.liters } * 100 / km; val typical = if (w.size < 4) mean else { val cut = km / 4.0; var at = 0.0; var sum = 0.0; var n = 0.0
            w.sortedBy { it.per100 }.forEach { g -> val part = (minOf(at + g.km, km - cut) - maxOf(at, cut)).coerceAtLeast(0.0); sum += g.per100 * part; n += part; at += g.km }; if (middle) sum / n else maxOf(mean, sum / n) }
        return (typical * km + prior * rest) / (km + rest) }

    init {
        val done = mutableListOf<Section>(); val ask = mutableListOf<Fill>(); val part = HashSet<Int>(); val odd = HashSet<Int>()
        var run = mutableListOf<Pair<Leg, Double>>() // offener Abschnitt mit dem üblichen Verbrauch je Strecke
        var last: Pair<Section, Double>? = null // voriger Abschnitt derselben lückenlosen Folge und sein Verhältnis zum Üblichen
        var fresh = true; var i = -1
        fun need(l: List<Pair<Leg, Double>>) = l.sumOf { (g, u) -> g.km * u / 100 }
        fun close(l: List<Pair<Leg, Double>>, ratio: Double) { val s = Section(l.map { it.first }); done += s; last = s to ratio; l.dropLast(1).forEach { part += it.first.end.km }; fresh = false }
        fun reset() { run.forEach { part += it.first.end.km }; run = mutableListOf(); last = null; fresh = true }
        val overall = usual(legs, true)
        /**
         * Strecke [k] mit so wenig, dass eine Füllung fehlen kann: gemessen an der Zeit ringsum und an der danach, damit eine Phase mit Anhänger nicht alles Folgende verdächtig macht.
         * Solange danach noch kaum etwas kam, steht dafür das ganze Tankbuch. Auch daran muss die Strecke auffallen, sonst wäre eine normale Fahrt zwischen lauter Anhängerfahrten verdächtig.
         */
        fun lost(k: Int, u: Double): Boolean { val after = legs.subList(k + 1, minOf(legs.size, k + 6)); return legs[k].per100 < overall * CLEAR && legs[k].per100 < minOf(u, if (after.sumOf { it.km } >= SURE) usual(after, false) else overall) * LOST }
        for (leg in all) { if (leg.end.gap) { reset(); continue }
            i++; val u = usual(i); run += leg to u; val want = need(run); val got = run.sumOf { it.first.end.liters }; val ratio = got / want
            // Nach dem Tanken ist mindestens das Getankte im Tank: Fehlt mehr, als dann noch hineinpasst, kann es keine Teiltankung sein. Auch die Strecke selbst muss auffallen, sonst summieren sich nach einer Zeit mit Anhänger oder viel Stadtverkehr bloß Schwankungen.
            if (lost(i, u) && want - got > tank - leg.end.liters) { if (leg.end.sure) { close(run, ratio); run = mutableListOf(); continue } // laut Nutzer fehlt nichts: Dann war es wirklich so wenig
                run.removeAt(run.lastIndex); reset(); ask += leg.end; continue }
            val before = last
            if (run.size == 1 && ratio > MANY) {
                // Mehr getankt als verbraucht: Die Füllung davor war nicht voll. Zusammen mit ihr stimmt es wieder.
                if (before != null && before.second < 1 - NEAR) { done.removeAt(done.lastIndex); part += before.first.end.km; val l = before.first.legs + leg; val s = Section(l); done += s; last = s to 1.0; run = mutableListOf(); fresh = false; continue }
                if (fresh && ratio > ODD) { odd += leg.end.km; run = mutableListOf(); fresh = false; continue }
            }
            val low = if (run.size > 1) .9 else if (around(i).sumOf { it.km } < SURE) .75 else .85
            // Der Rückstand bleibt über mehrere normale Füllungen gleich: Vermutlich fehlt am Anfang eine
            if (run.size >= 4 && lost(i - run.size + 1, run[0].second) && ratio < .97 && run.drop(1).all { (g, x) -> g.per100 / x in .92..1.15 }) { val rest = run.drop(1); val (g, x) = run[0]; run = mutableListOf(); last = null; if (g.end.sure) close(listOf(g to x), g.per100 / x) else ask += g.end; rest.forEach { close(listOf(it), it.first.per100 / it.second) }; continue }
            if (ratio >= low || run.size >= LONG) { close(run, ratio); run = mutableListOf() }
        }
        open = run.isNotEmpty(); run.forEach { part += it.first.end.km }
        sections = done; missing = ask; partial = part; vague = odd; byEnd = done.associateBy { it.end.km }
    }
    /** Mehr getankt, als seit dem Eintrag davor überhaupt hineinpassen kann */
    fun tooMuch(f: Fill): Boolean { val i = legs.indexOfFirst { it.end.km == f.km }; if (i < 0) return false; val leg = legs[i]
        return f.liters > leg.km * prior.coerceAtLeast(3.0) * 1.5 / 100 + if (leg.start.liters > 0) tank - leg.start.liters else tank / 4 }

    private companion object {
        /** Ab so vielen Kilometern zählen nur noch Messwerte */ const val SURE = 1500
        const val MANY = 1.2; const val ODD = 1.35; const val NEAR = .08; /** Darunter kann eine Füllung fehlen */ const val LOST = .65; /** und so weit unter dem Schnitt des ganzen Tankbuchs */ const val CLEAR = .8
        /** Über so viele Strecken gleicht sich ein Rückstand im Schnitt aus */ const val LONG = 6
    }
}
