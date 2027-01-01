package de.local.spritpreise.core

import kotlinx.serialization.Serializable
import kotlin.math.ceil
import java.time.*
import java.time.temporal.ChronoUnit

/** Minuten ab Mitternacht; [to] ≤ [from] heißt: endet am Folgetag. 0–1440 = durchgehend. */
@Serializable data class Span(val from: Int, val to: Int) { val end get() = if (to <= from) to + 1440 else to }

/** Index 0–6 = Montag–Sonntag, 7 = Feiertag. Leere Liste = geschlossen. */
@Serializable data class Week(val days: List<List<Span>>)

private val DAY_IDS = intArrayOf(S.day_0, S.day_1, S.day_2, S.day_3, S.day_4, S.day_5, S.day_6, S.day_7)
fun dayName(i: Int) = tr(DAY_IDS[i])
/** nur Montag bis Sonntag */
private fun dayShort(i: Int) = tr(S.days_short).split(",")[i]
val ALWAYS = Week(List(8) { listOf(Span(0, 1440)) })

private fun minutes(t: String): Int? {
    val p = t.trim().split(":"); val h = p.getOrNull(0)?.toIntOrNull() ?: return null; val m = p.getOrNull(1)?.toIntOrNull() ?: 0
    return (h * 60 + m).takeIf { h in 0..24 && m in 0..59 && it <= 1440 }
}

private val DAYS = listOf("montag" to 0, "dienstag" to 1, "mittwoch" to 2, "donnerstag" to 3, "freitag" to 4, "samstag" to 5, "sonntag" to 6, "sonnabend" to 5, "feiertag" to 7)
/** Ganzer Name, auch mit Endung („montags“, „Feiertagen“), oder Abkürzung ab zwei Buchstaben; „Mo Winterzeit“ gilt als unbekannt */
private fun day(t: String): Int? { val w = t.filter(Char::isLetter).takeIf { it.length > 1 } ?: return null; return DAYS.firstOrNull { (n, _) -> n.startsWith(w) || w.startsWith(n) && w.drop(n.length) in listOf("s", "e", "en") }?.second }

/** „Mo-Fr“, „Samstag, Sonntag, Feiertag“, „täglich ausser Sonn- und Feiertagen“ … – null, wenn etwas Unbekanntes vorkommt. */
internal fun parseDays(text: String): Set<Int>? {
    val t = text.lowercase().replace("ß", "ss").replace("sonn-", "sonntag,").trim()
    val i = t.indexOf("ausser")
    if (i >= 0) return (parseDays(t.substring(0, i).ifBlank { "täglich" }) ?: return null) - (parseDays(t.substring(i + 6)) ?: return null)
    val out = sortedSetOf<Int>()
    for (raw in t.split(",", "&", "/", "+", " und ", ";")) {
        val s = raw.trim().trimEnd('.', ':'); if (s.isEmpty()) continue
        val r = s.split("-", "–", " bis ").map { it.trim() }.filter { it.isNotEmpty() }
        when {
            s.startsWith("täglich") || s == "tgl" || s.startsWith("alle tage") -> out += 0..7
            s.startsWith("werktag") -> out += 0..5
            s.startsWith("wochenende") -> out += 5..6
            r.size == 2 -> { val a = day(r[0]) ?: return null; val b = day(r[1]) ?: return null; if (a <= b) out += a..b else { out += a..6; out += 0..b } }
            r.size == 1 -> out += day(r[0]) ?: return null
            else -> return null
        }
    }
    return out.takeIf { it.isNotEmpty() }
}

/** Betreiberangaben als Wochenplan; null, wenn nicht eindeutig lesbar. */
fun Official.week(): Week? {
    if (wholeDay) return ALWAYS
    if (times.isEmpty()) return null
    val d = List(8) { mutableListOf<Span>() }; var holiday = false
    for (t in times) {
        val days = parseDays(t.text) ?: return null; val a = minutes(t.start) ?: return null; val b = minutes(t.end) ?: return null
        val span = if (a == b || a == 0 && b >= 1439) Span(0, 1440) else Span(a % 1440, b)
        days.forEach { d[it] += span }; if (7 in days) holiday = true
        if ("ausser" in t.text.lowercase().replace("ß", "ss") && "fei" in t.text.lowercase()) holiday = true
    }
    if (!holiday) d[7] += d[6]
    return Week(d.map { l -> l.sortedBy { it.from } })
}

/** Bundesweite Feiertage; regionale sind ohne sicheres Bundesland nicht bestimmbar. */
fun isHoliday(d: LocalDate): Boolean {
    if (d.monthValue to d.dayOfMonth in setOf(1 to 1, 5 to 1, 10 to 3, 12 to 25, 12 to 26)) return true
    val y = d.year; val a = y % 19; val b = y / 100; val c = y % 100
    val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7; val m = (a + 11 * h + 22 * l) / 451; val n = h + l - 7 * m + 114
    val easter = LocalDate.of(y, n / 31, n % 31 + 1)
    return ChronoUnit.DAYS.between(easter, d) in setOf(-2L, 1L, 39L, 50L)
}
fun dayIndex(d: LocalDate) = if (isHoliday(d)) 7 else d.dayOfWeek.value - 1

/** [change]: nächster Wechsel; null = durchgehend geöffnet bzw. in den nächsten Tagen geschlossen */
class OpenAt(val open: Boolean, val change: LocalDateTime?)

fun Week.at(now: LocalDateTime): OpenAt {
    val base = now.toLocalDate().minusDays(1).atStartOfDay()
    val spans = (0L..9L).flatMap { i -> days[dayIndex(base.toLocalDate().plusDays(i))].map { (i * 1440 + it.from) to (i * 1440 + it.end) } }.sortedBy { it.first }
    val merged = mutableListOf<Pair<Long, Long>>()
    // 23:59 → 00:00 ist in den Betreiberdaten eine durchgehende Öffnung
    for (s in spans) { val l = merged.lastOrNull(); if (l != null && s.first <= l.second + 1) merged[merged.lastIndex] = l.first to maxOf(l.second, s.second) else merged += s }
    val t = ChronoUnit.MINUTES.between(base, now)
    merged.firstOrNull { t >= it.first && t < it.second }?.let { return OpenAt(true, if (it.second - t > 7 * 1440) null else base.plusMinutes(it.second)) }
    return OpenAt(false, merged.firstOrNull { it.first > t }?.let { base.plusMinutes(it.first) })
}

/** Angabe des Betreibers, immer deutsch */
private const val CLOSED = "geschlossen"
private val RANGE = Regex("""(\d{2}\.\d{2}\.\d{4}), (\d{2}:\d{2}:\d{2}) - (\d{2}\.\d{2}\.\d{4}), (\d{2}:\d{2}:\d{2})""")
private val STAMP = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")
/** Zeitraum einer Sonderregelung wie „13.04.2017, 15:00:00 - 13.11.2017, 15:00:00: geschlossen“; null, wenn nicht lesbar */
fun overrideRange(t: String): ClosedRange<LocalDateTime>? = RANGE.find(t)?.destructured?.let { (a, b, c, d) -> runCatching { LocalDateTime.parse("$a $b", STAMP)..LocalDateTime.parse("$c $d", STAMP) }.getOrNull() }

/** Tankstellen und Preise gibt es nur in Deutschland, daher unabhängig von der Zeitzone des Geräts */
val BERLIN: ZoneId = ZoneId.of("Europe/Berlin")

class OpenInfo(val open: Boolean, val text: String, val own: Boolean, /** nächster Ladenschluss, falls bekannt */ val closes: LocalDateTime? = null, /** false: noch nie abgefragt, [open] sagt dann nichts aus */ val known: Boolean = true) {
    /** Minuten bis zum Ladenschluss, wenn es höchstens [limit] sind */
    fun closing(now: LocalDateTime, limit: Int): Int? = closes?.takeIf { open && limit > 0 }?.let { ceil(ChronoUnit.SECONDS.between(now.atZone(BERLIN), it.atZone(BERLIN)) / 60.0).toInt() }?.takeIf { it in 1..limit }
    fun label(now: LocalDateTime, limit: Int) = closing(now, limit)?.let { tr(S.closes_in, it, clock(closes!!.hour * 60 + closes.minute)) } ?: text
}

/** Neue Zeiten aus der Umkreissuche übernehmen; Ausnahmen kennt nur die Einzelabfrage, die auch leere Angaben genauer beschreibt. */
fun mergeHours(old: Official?, new: Official): Official = when {
    old == null -> new
    old.at > 0 && new.wholeDay && !old.wholeDay && old.times.isEmpty() -> old
    old.at > 0 && old.wholeDay && !old.derived && new.derived -> old
    else -> new.copy(overrides = old.overrides, at = old.at)
}

/**
 * Eigene Zeiten gehen immer vor. Sonst zählt die (frische) Meldung der Preisabfrage; der Zeitplan ergänzt nur das „bis wann“.
 * Bei veralteten Daten wird aus dem Zeitplan gerechnet, sofern es keine Sonderregelung gibt.
 */
fun openInfo(s: Station, own: Week?, official: Official?, now: LocalDateTime, nowMs: Long): OpenInfo {
    own?.let { val a = it.at(now); return OpenInfo(a.open, describe(a, now), true, a.change.takeIf { _ -> a.open }) }
    val special = official?.overrides.orEmpty().map { it to overrideRange(it) }.filter { (_, r) -> if (r == null) nowMs - official!!.at < 7 * DAY else now in r } // ohne lesbaren Zeitraum nur, solange die Angabe frisch ist
    if (special.any { (t, r) -> r != null && CLOSED in t.lowercase() }) return OpenInfo(false, tr(S.closed_temp), false)
    val week = if (special.isEmpty()) official?.week() else null
    // Passte der Plan zum Zeitpunkt der Abfrage zur Meldung, gilt er auch für jetzt (sonst bliebe es nach Ladenschluss „geöffnet“)
    if (week != null && (nowMs - s.at > 30 * 60_000 || week.at(now.minus(nowMs - s.at, ChronoUnit.MILLIS)).open == s.isOpen)) { val a = week.at(now); return OpenInfo(a.open, describe(a, now), false, a.change.takeIf { _ -> a.open }) }
    if (s.at == 0L) return OpenInfo(false, tr(S.status_unknown), false, known = false)
    return OpenInfo(s.isOpen, if (s.isOpen) tr(S.open) else tr(S.closed), false)
}

private fun describe(a: OpenAt, now: LocalDateTime): String {
    val c = a.change ?: return if (a.open) tr(S.open_always) else tr(S.closed)
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), c.toLocalDate())
    val at = clock(c.hour * 60 + c.minute)
    if (a.open) return tr(S.open_until, when { days == 0L || days == 1L && c.hour < 6 && ChronoUnit.HOURS.between(now, c) < 24 -> at; days == 1L -> tr(S.tomorrow, at); else -> "${dayShort(c.dayOfWeek.value - 1)} $at" })
    return tr(S.closed_opens, when (days) { 0L -> at; 1L -> tr(S.tomorrow, at); else -> "${dayShort(c.dayOfWeek.value - 1)} $at" })
}

fun clock(m: Int) = if (m == 1440) "24:00" else "%02d:%02d".format(java.util.Locale.ROOT, m / 60 % 24, m % 60)
fun List<Span>.label() = when { isEmpty() -> tr(S.closed_low); any { it.from == 0 && it.to == 1440 } -> tr(S.all_day); else -> joinToString(", ") { "${clock(it.from)}–${clock(it.to)}" } }

/** Beginn gleich Ende bedeutet beim Speichern rund um die Uhr */
fun List<Span>.whole() = map { if (it.from == it.to) Span(0, 1440) else it }
/** Mit einer Pause: mittags, sonst eine Stunde in der Mitte. null = zu kurz, oder die Pause läge erst nach Mitternacht und damit am nächsten Tag */
fun Span.split(): List<Span>? { if (from == to) return null; if (from < 720 && end > 840) return listOf(Span(from, 720), Span(840, to))
    val a = minOf(((from + end) / 2 - 15) / 30 * 30, 1350); val b = a + 60; return if (a - from >= 60 && end - b >= 60) listOf(Span(from, a), Span(b, to)) else null }

/** Aufeinanderfolgende Tage mit gleichen Zeiten zusammengefasst: („Mo–Fr“, „06:00–22:00“) */
fun Week.grouped(): List<Triple<String, String, IntRange>> {
    val out = mutableListOf<Triple<String, String, IntRange>>(); var i = 0
    while (i < 7) { var j = i; while (j < 6 && days[j + 1] == days[i]) j++
        out += Triple(if (i == j) dayName(i) else if (i == 0 && j == 6) tr(S.daily) else "${dayShort(i)}–${dayShort(j)}", days[i].label(), i..j); i = j + 1 }
    return out + Triple(dayName(7), days[7].label(), 7..7)
}
