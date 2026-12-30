package de.local.spritpreise.core

import java.time.*
import java.time.temporal.ChronoUnit

/** Zeitraum, beide Tage zählen mit */
data class Days(val from: LocalDate, val to: LocalDate) {
    operator fun contains(d: LocalDate) = d in from..to
    val days get() = ChronoUnit.DAYS.between(from, to) + 1
    /** Endet der Zeitraum am Monatsletzten, tut es auch der verschobene */
    fun back(months: Long): Days { val t = to.minusMonths(months); return Days(from.minusMonths(months), if (to == YearMonth.from(to).atEndOfMonth()) YearMonth.from(t).atEndOfMonth() else t) }
}
enum class Range(private val id: Int, val months: Long = 0) { M3(S.range_3, 3), M6(S.range_6, 6), M12(S.range_12, 12), YEAR(S.range_year), ALL(S.range_all), FREE(S.range_free); val label get() = tr(id) }

/** Zeitraum mit denen zum Vergleich, null = keiner. [before] fehlt, wenn er sich mit [lastYear] überschnitte */
data class Frame(val span: Days, val before: Days? = null, val lastYear: Days? = null) {
    companion object {
        /** Die Monate zählen als ganze Kalendermonate samt dem laufenden, verglichen wird bis zum gleichen Tag. [first], [last]: Tage der ersten und letzten Tankfüllung */
        fun of(r: Range, today: LocalDate, first: LocalDate?, last: LocalDate?, free: Days?): Frame = when (r) {
            Range.ALL -> Frame(Days(minOf(first ?: today, today), maxOf(last ?: today, today)))
            Range.YEAR -> Days(today.withDayOfYear(1), today).let { Frame(it, null, it.back(12)) }
            Range.FREE -> (free ?: Days(today, today)).let { s -> val whole = s.from.dayOfMonth == 1 && s.to == YearMonth.from(s.to).atEndOfMonth(); val before = if (whole) s.back(ChronoUnit.MONTHS.between(YearMonth.from(s.from), YearMonth.from(s.to)) + 1) else Days(s.from.minusDays(s.days), s.from.minusDays(1))
                val year = s.back(12).takeIf { it.to < s.from }; Frame(s, before.takeIf { year == null || it.from > year.to || it.to < year.from }, year) }
            else -> Days(today.withDayOfMonth(1).minusMonths(r.months - 1), today).let { s -> Frame(s, if (r == Range.M12) null else s.back(r.months), s.back(12)) } }
    }
}

enum class Grain { WEEK, MONTH, QUARTER, YEAR }
/** Abschnitt des Verlaufs; am Rand auf den Zeitraum gekürzt */
data class Bucket(val step: Grain, val span: Days)
/** So fein, dass die Balken auch auf einem Handy breit genug zum Antippen bleiben */
fun buckets(s: Days): List<Bucket> { val months = ChronoUnit.MONTHS.between(YearMonth.from(s.from), YearMonth.from(s.to)) + 1
    val step = if (s.days <= 62) Grain.WEEK else if (months <= 18) Grain.MONTH else if (months <= 48) Grain.QUARTER else Grain.YEAR
    var d = when (step) { Grain.WEEK -> s.from.with(DayOfWeek.MONDAY); Grain.MONTH -> s.from.withDayOfMonth(1); Grain.QUARTER -> s.from.withDayOfMonth(1).withMonth((s.from.monthValue - 1) / 3 * 3 + 1); Grain.YEAR -> s.from.withDayOfYear(1) }
    val out = mutableListOf<Bucket>(); while (d <= s.to) { val next = when (step) { Grain.WEEK -> d.plusWeeks(1); Grain.MONTH -> d.plusMonths(1); Grain.QUARTER -> d.plusMonths(3); Grain.YEAR -> d.plusYears(1) }; out += Bucket(step, Days(maxOf(d, s.from), minOf(next.minusDays(1), s.to))); d = next }
    return out }

/** Tankfüllung samt Fahrzeug, denn der Kilometerstand ist nur je Fahrzeug eindeutig */
data class Tanked(val car: Vehicle, val fill: Fill)
/** Messwert mit den Tankfüllungen, aus denen er entstand */
class Point(val day: LocalDate, val value: Double, val from: List<Tanked>)
/** Tankstelle im Tankbuch, [name] null = ohne Angabe */
class Visits(val name: String?, val fills: List<Tanked>) { val sums = Sums(fills.map { it.fill }, emptyList(), emptyList()) }
class Records(val cheapest: Tanked?, val dearest: Tanked?, /** Verbrauch und Fahrzeug */ val lowest: Point?, val longest: Pair<Leg, Vehicle>?) { val any get() = listOf(cheapest, lowest, longest).any { it != null } }

/** Auswertung der eigenen Einträge von [cars] im Zeitraum [span]. Strecken und Abschnitte zählen an dem Tag, an dem sie enden. */
class Stats(val cars: List<Vehicle>, val span: Days) {
    /** neueste zuerst, ohne Startpunkte */
    val fills = cars.flatMap { c -> c.fills.filter { it.liters > 0 && it.day in span }.map { Tanked(c, it) } }.sortedWith(compareByDescending<Tanked> { it.fill.day }.thenByDescending { it.fill.km })
    private val legs = cars.flatMap { c -> c.legs.filter { it.end.day in span }.map { it to c } }
    private val sections = cars.flatMap { c -> c.book.sections.filter { it.end.day in span }.map { it to c } }
    val sums = Sums(fills.map { it.fill }, legs.map { it.first }, sections.map { it.first })
    fun part(s: Days) = Stats(cars, s)
    /** Strecken, vor deren Ende Tankfüllungen fehlen und die in den Zeitraum reichen: Kosten und Liter sind dann unvollständig */
    private val holes = cars.any { c -> c.legs.any { (it.end.gap || c.lacks(it.end)) && it.end.day >= span.from && it.start.day <= span.to } }
    /** Längste Strecke, die schon über einen Monat vor dem Zeitraum begann, aber ganz in ihm zählt */
    val early = legs.map { it.first }.filter { it.start.day < span.from.minusMonths(1) }.maxByOrNull { it.km }
    /** Einträge ohne Betrag fehlen in den Kosten */
    val unpaid = fills.count { it.fill.cost == null }

    /** bezahlter Literpreis je Füllung, älteste zuerst */
    fun prices(c: Vehicle) = fills.filter { it.car == c && it.fill.price != null }.asReversed().map { Point(it.fill.day, it.fill.price!!, listOf(it)) }
    fun uses(c: Vehicle) = sections.filter { it.second == c }.map { (s, _) -> Point(s.end.day, s.per100, s.legs.map { Tanked(c, it.end) }.asReversed()) }

    /** Besuchte Tankstellen, die häufigsten zuerst. Ohne ID eingetragene zählen zur gleichnamigen mit ID. */
    fun stations(): List<Visits> { val ids = fills.filter { it.fill.station != null && it.fill.name != null }.associate { it.fill.name!! to it.fill.station!! }
        return fills.groupBy { it.fill.station ?: it.fill.name?.let { n -> ids[n] ?: "name:$n" } }.map { (_, l) -> Visits(l.firstNotNullOfOrNull { it.fill.name }, l) }.sortedWith(compareBy<Visits> { it.name == null }.thenByDescending { it.fills.size }.thenByDescending { it.sums.cost }) }

    fun records(): Records { val p = fills.filter { it.fill.price != null }; val l = legs.filter { (g, c) -> !g.end.gap && !c.lacks(g.end) }
        return Records(p.takeIf { it.size >= ENOUGH }?.minBy { it.fill.price!! }, p.takeIf { it.size >= ENOUGH }?.maxBy { it.fill.price!! },
            sections.takeIf { it.size >= ENOUGH }?.minBy { it.first.per100 }?.let { (s, c) -> Point(s.end.day, s.per100, s.legs.map { Tanked(c, it.end) }.asReversed()) }, l.takeIf { it.size >= ENOUGH }?.maxBy { it.first.km }) }

    /** Unterschiede zu [then] in Prozent, null = nicht vergleichbar. Summen zählen nur, wenn das Tankbuch jedes beteiligten Fahrzeugs damals schon geführt wurde und keine Tankfüllung fehlt; Mittelwerte bei genug Einträgen und nur für ein Fahrzeug, sonst verschöbe sie schon die andere Mischung. */
    inner class Against(then: Stats) {
        private val used = (fills + then.fills).map { it.car.id }.toSet().let { u -> cars.filter { it.id in u } }; private val some = fills.size >= ENOUGH && then.fills.size >= ENOUGH
        private val covered = some && !holes && !then.holes && used.all { it.fills.first().day <= then.span.from.plusDays(minOf(14, then.span.days / 20)) }
        private fun percent(a: Double?, b: Double?) = if (a == null || b == null || b <= 0) null else Math.round((a / b - 1) * 100).toInt()
        val cost = if (covered && unpaid == 0 && then.unpaid == 0) percent(sums.cost.toDouble(), then.sums.cost.toDouble()) else null
        val liters = if (covered) percent(sums.liters, then.sums.liters) else null; val km = if (covered) percent(sums.km.toDouble(), then.sums.km.toDouble()) else null
        val price = if (used.size == 1 && fills.size - unpaid >= ENOUGH && then.fills.size - then.unpaid >= ENOUGH) percent(sums.price, then.sums.price) else null
        val per100 = if (used.size == 1 && sections.size >= ENOUGH && then.sections.size >= ENOUGH) percent(sums.per100, then.sums.per100) else null
        val any get() = listOf(cost, liters, km, price, per100).any { it != null }
    }
    companion object { /** So viele Werte braucht ein Vergleich oder Rekord */ const val ENOUGH = 3 }
}
