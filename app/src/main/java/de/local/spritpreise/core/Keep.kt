package de.local.spritpreise.core

import java.time.*
import java.time.format.DateTimeFormatter

/** So oft wird automatisch gesichert, jeweils nur nach Änderungen */
enum class Every(private val id: Int, /** Mindestabstand in ms */ val gap: Long) { CHANGE(S.every_change, 0), DAY(S.every_day, 24 * HOUR), WEEK(S.every_week, 7 * 24 * HOUR), MONTH(S.every_month, 30 * 24 * HOUR); val label get() = tr(id) }

/** Namen, Auswahl und Vergleich der automatisch gesicherten Stände */
object Keep {
    val COUNT = 1..999
    /** So lange nach der letzten Änderung wird gesichert, bei immer neuen Änderungen aber spätestens [LATEST] nach der ersten; so entsteht aus schnell aufeinander folgenden ein einziger Stand */
    const val QUIET = 5 * 60_000L; const val LATEST = 30 * 60_000L
    /** Nach dem Verlassen der App kommt meist nichts mehr nach */
    const val LEFT = 60_000L

    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    /** „b“ kennzeichnet die zweite der beiden gleichen Stunden im Herbst. Bei verschlüsselten folgen Kennung des Schlüssels und des Passworts. Manche Dateianbieter hängen bei gleichen Namen eine Zahl an. */
    private val NAME = Regex("""Spritpreise-Auto-(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2})(b?)-([0-9a-f]{8})(?:(?: ?\(\d+\))?\.json|-([0-9a-f]{8})-([0-9a-f]{4})(?: ?\(\d+\))?\.spritbak)""")
    fun name(at: Long, id: String, lock: Lock? = null): String { val t = Instant.ofEpochMilli(at).atZone(BERLIN)
        return "Spritpreise-Auto-${t.format(STAMP)}${if (t != t.withEarlierOffsetAtOverlap()) "b" else ""}-$id" + if (lock == null) ".json" else "-${lock.id}-${lock.tag}${Seal.END}" }
    /** Zeitpunkt und Kennung der Installation, null = keine automatische Sicherung */
    fun parse(name: String): Pair<Long, String>? = NAME.matchEntire(name)?.destructured?.let { (t, b, id) -> runCatching { LocalDateTime.parse(t, STAMP).atZone(BERLIN).let { if (b.isEmpty()) it.withEarlierOffsetAtOverlap() else it.withLaterOffsetAtOverlap() }.toInstant().toEpochMilli() to id }.getOrNull() }
    /** Kennung des Schlüssels und des Passworts, null = unverschlüsselt */
    fun lock(name: String): Pair<String, String>? = NAME.matchEntire(name)?.destructured?.let { (_, _, _, key, tag) -> if (key.isEmpty()) null else key to tag }

    /** Wartezeit bis zur nächsten Sicherung; [since]: erste noch nicht gesicherte Änderung, [last]: vorige Sicherung, 0 = keine */
    fun wait(now: Long, since: Long, last: Long, every: Every, left: Boolean = false): Long {
        val soon = minOf(now + if (left) LEFT else QUIET, since + LATEST); val due = if (last in 1..now) last + every.gap else 0
        return (maxOf(soon, due) - now).coerceAtLeast(0) }

    /**
     * Welche Stände weg können, damit höchstens [keep] bleiben. Statt der ältesten fallen die weg, deren Lücke im Verhältnis zu ihrem Alter am wenigsten auffällt:
     * Jüngere liegen dadurch dicht, ältere immer weiter auseinander, und viele Änderungen an einem Tag verdrängen die alten nicht. Der älteste fällt erst weg, wenn auch der nächste schon ein Jahr alt ist.
     */
    fun surplus(times: List<Long>, keep: Int, now: Long): List<Long> { val l = times.sorted().toMutableList(); val out = mutableListOf<Long>(); val n = keep.coerceAtLeast(1)
        val newest = (n / 2).coerceIn(1, 3) // die jüngsten bleiben immer
        while (l.size > n) { val i = if (n == 1 || l[1] < now - 365 * 24 * HOUR) 0 else (1..l.size - 1 - newest).minBy { (l[it + 1] - l[it - 1]).toDouble() / (now - l[it]).coerceAtLeast(60_000) }; out += l.removeAt(i) }
        return out }

    /** Was als Änderung zählt: neue Preise, Standort und die gerade gezeigte Auswahl nicht */
    fun content(d: AppData) = d.copy(selected = null, vehicle = null, favs = d.favs.map { Station(it.id, "", lat = 0.0, lng = 0.0) }, places = d.places.map { if (it.gps) it.copy(name = "", lat = 0.0, lng = 0.0) else it },
        alarms = d.alarms.mapValues { it.value.copy(armed = true) }, placeAlarms = d.placeAlarms.mapValues { it.value.copy(armed = true) }, settings = d.settings.copy(origin = d.settings.origin?.let { if (it.gps) Origin("", 0.0, 0.0, true) else it }))
    /** Ohne Orte, Favoriten und Fahrzeuge gibt es nichts zu verlieren */
    fun empty(d: AppData) = d.places.isEmpty() && d.favs.isEmpty() && d.vehicles.isEmpty()
}
