package de.local.spritpreise.core

import kotlinx.serialization.Serializable
import java.time.*
import kotlin.math.*

const val HOUR = 3_600_000L
const val DAY = 24 * HOUR

/** Alle Preise sind ganze Zehntelcent (1,739 € = 1739), damit nie mit Rundungsfehlern gerechnet wird. */
enum class Fuel(val label: String, val short: String) { E5("Super E5", "E5"), E10("Super E10", "E10"), DIESEL("Diesel", "Diesel") }
enum class Sort(private val id: Int) { PRICE(S.price), DISTANCE(S.distance), TOTAL(S.sort_total); val label get() = tr(id) }
enum class Backdrop(private val id: Int) { FULL(S.back_full), TINT(S.back_tint), CLEAR(S.back_clear); val label get() = tr(id) }
enum class ThemeMode(private val id: Int) { SYSTEM(S.system), LIGHT(S.light), DARK(S.dark); val label get() = tr(id) }

/** Preisänderung um [amount] Zehntelcent, negativ = gesenkt */
@Serializable data class Change(val amount: Int, val at: Long)

private const val UNBRANDED = "Freie Tankstelle"

@Serializable
data class Station(
    val id: String, val name: String, val brand: String = "", val street: String = "", val houseNumber: String = "",
    val postCode: String = "", val place: String = "", val lat: Double, val lng: Double,
    val e5: Int? = null, val e10: Int? = null, val diesel: Int? = null, val isOpen: Boolean = false,
    /** Zeitpunkt der Preisabfrage (ms) */
    val at: Long = 0,
    /** letzte Preisänderung je Kraftstoff, soweit die Umkreissuche sie geliefert hat */
    val changes: Map<Fuel, Change> = emptyMap(),
) {
    /** Neue Preise aus einer Abfrage ohne Angabe zur letzten Änderung: Die bisherige gilt nur bei gleichem Preis weiter */
    fun priced(e5: Int?, e10: Int?, diesel: Int?) = copy(e5 = e5, e10 = e10, diesel = diesel).let { n -> n.copy(changes = changes.filterKeys { n.price(it) == price(it) }) }
    fun price(f: Fuel) = when (f) { Fuel.E5 -> e5; Fuel.E10 -> e10; Fuel.DIESEL -> diesel }
    val title get() = brand.ifBlank { name }.ifBlank { tr(S.unbranded) }
    /** für den Markenfilter, unabhängig von der Sprache */
    val brandKey get() = brand.ifBlank { name }.ifBlank { UNBRANDED }.uppercase()
    val streetLine get() = "$street $houseNumber".trim()
    val address get() = listOf(streetLine, "$postCode $place".trim()).filter { it.isNotBlank() }.joinToString(", ")
}

@Serializable
data class Place(
    val id: String, val name: String, val lat: Double, val lng: Double, val radius: Int = 5,
    /** „Mein Standort“: Koordinaten werden beim Aktualisieren neu bestimmt */
    val gps: Boolean = false,
)

/** Startpunkt für den Preis mit Anfahrt; bei [gps] die letzte bekannte Position */
@Serializable data class Origin(val name: String, val lat: Double, val lng: Double, val gps: Boolean = false) { val label get() = if (gps) tr(S.my_location) else name }

@Serializable data class Alarm(val fuel: Fuel, val limit: Int, val armed: Boolean = true)

@Serializable
data class Settings(
    /** Mein Kraftstoff: Damit startet die App */
    val fuel: Fuel = Fuel.E10, val sort: Sort = Sort.PRICE, val onlyOpen: Boolean = false, val brands: Set<String> = emptySet(),
    val liters: Int = 40, val consumption: Double = 7.0, val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Abstand der Hintergrundabfragen in Stunden, 0 = aus */
    val background: Int = 0, val showMap: Boolean = true,
    /** beim Öffnen und Wechseln von selbst aktualisieren, sonst nur auf Knopfdruck */
    val auto: Boolean = true,
    /** ausnahmslos höchstens eine Anfrage pro Minute, auch für neue Orte und ohne „Trotzdem laden“ */
    val strict: Boolean = false,
    /** Kraftstoff, Tankmenge und Verbrauch kommen vom gewählten Fahrzeug statt von hier */
    val vehicles: Boolean = false,
    /** Reiter beim Öffnen der App: 0 = Orte, 1 = Favoriten, 3 = Fahrzeug */
    val start: Int = 0,
    /** eigener Reiter mit Tankbuch, sofern Fahrzeuge eingeschaltet sind */
    val carTab: Boolean = true,
    /** Von hier aus zählt die Anfahrt, null = von „Mein Standort“, falls es ihn gibt */
    val origin: Origin? = null,
    /** Hintergrund der Widgets */
    val widgets: Backdrop = Backdrop.FULL,
    /** Tankstellen zeigen, die den gewählten Kraftstoff nicht führen */
    val showLacking: Boolean = false,
    /** Hinweis „Schließt in …“ so viele Minuten vorher, 0 = aus */
    val closingSoon: Int = 30,
    /** Shortcuts am App-Symbol in dieser Reihenfolge, siehe [Shortcut] */
    val shortcuts: List<String> = Shortcut.DEFAULT,
    /** Ruhezeit für Alarme, Minuten ab Mitternacht */
    val quiet: Boolean = false, val quietFrom: Int = 22 * 60, val quietTo: Int = 7 * 60,
    /** Automatische Sicherung; der Ordner selbst gehört zum Gerät und steht nicht hier. [backupKeep]: Anzahl der behaltenen Stände */
    val backup: Boolean = false, val backupEvery: Every = Every.WEEK, val backupKeep: Int = 8,
) {
    fun quietAt(minute: Int) = quiet && if (quietFrom <= quietTo) minute in quietFrom until quietTo else minute >= quietFrom || minute < quietTo
}

private val PLAUSIBLE = 1.0..60.0
const val MAX_FILL = 500.0
const val MAX_NOTE = 300
/** Eintrag im Tankbuch mit Gesamtkilometerstand; der Kilometerstand ist je Fahrzeug eindeutig und ordnet die Einträge */
@Serializable data class Fill(val at: Long, val km: Int, /** beim ersten Eintrag auch 0 */ val liters: Double, /** bezahlter Betrag in Cent */ val cost: Int? = null,
    /** Davor fehlt eine Tankfüllung: Die Strecke bis hierher zählt nicht für den Verbrauch */ val gap: Boolean = false,
    /** ID und Name der Tankstelle; ohne ID selbst eingetragen */ val station: String? = null, val name: String? = null,
    /** Der Nutzer hat bestätigt, dass davor keine Tankfüllung fehlt */ val sure: Boolean = false,
    /** freiwillig: eigene Notiz und Name des Belegfotos */ val note: String? = null, val photo: String? = null) {
    val day: LocalDate get() = Instant.ofEpochMilli(at).atZone(BERLIN).toLocalDate()
    /** Euro je Liter */
    val price get() = cost?.takeIf { liters > 0 }?.let { it / 100.0 / liters }
}
/** Strecke zwischen zwei Einträgen, verbraucht wurde die Menge von [end] */
class Leg(val start: Fill, val end: Fill) { val km = end.km - start.km; val per100 = end.liters * 100 / km }
/** Zusammenfassung mehrerer Einträge, der Strecken [all] und der ausgewerteten Abschnitte, die mit ihnen enden. Für den Verbrauch zählen nur die Abschnitte. */
class Sums(fills: List<Fill>, all: List<Leg>, sections: List<Section>) {
    private val known = sections.sumOf { it.km }
    val cost = fills.sumOf { (it.cost ?: 0).toLong() }; val liters = fills.sumOf { it.liters }; val km = all.sumOf { it.km }
    val per100 = if (known > 0) sections.sumOf { it.liters } * 100 / known else null
    /** Durchschnitt in Euro je Liter und Kosten in Cent je 100 km, nur aus Einträgen mit Betrag */
    val price = fills.filter { it.price != null }.let { l -> if (l.isEmpty()) null else l.sumOf { it.cost!!.toLong() } / 100.0 / l.sumOf { it.liters } }
    val costPer100 = sections.filter { s -> s.legs.all { it.end.cost != null } }.let { l -> if (l.isEmpty()) null else l.sumOf { s -> s.legs.sumOf { it.end.cost!!.toLong() } } * 100.0 / l.sumOf { it.km } }
}

@Serializable
data class Vehicle(
    val id: String, val name: String, val fuel: Fuel = Fuel.E10, val liters: Int = 40,
    /** von Hand eingetragener Verbrauch, gilt auch bei [auto], solange noch nichts gemessen ist */
    val consumption: Double = 7.0,
    val auto: Boolean = false, val fills: List<Fill> = emptyList(),
) {
    /** Strecken zwischen den Einträgen, auch die mit Fehlendem davor */
    val legs by lazy { fills.zipWithNext { a, b -> Leg(a, b) } }
    /** Auswertung mit automatisch erkannten Teiltankungen */
    val book by lazy { Book(fills, consumption, liters) }
    /** die jüngsten Abschnitte mit zusammen wenigstens zehn Tankfüllungen */
    private val recent get() = book.sections.asReversed().let { l -> var n = 0; l.takeWhile { s -> (n < 10).also { n += s.legs.size } } }
    /** Verbrauch über die letzten zehn Tankfüllungen */
    val measured: Double? get() = Sums(emptyList(), emptyList(), recent).per100?.takeIf { it in PLAUSIBLE }
    /** So viele Tankfüllungen stecken in [measured] */
    val counted get() = recent.sumOf { it.legs.size }
    /** Verbrauch bis zur letzten Tankfüllung, null = unbekannt, z. B. nach einer Teiltankung oder weil davor eine fehlt */
    val latest get() = fills.lastOrNull()?.let { book.section(it) }?.per100
    val per100 get() = if (auto) measured ?: consumption else consumption
    val total get() = Sums(fills, legs, book.sections)
    /** übliche Strecke zwischen zwei Tankfüllungen, nur zur Orientierung beim Eintragen */
    val usualKm get() = legs.filter { !it.end.gap }.takeLast(9).map { it.km }.sorted().let { if (it.size < 2) null else it[it.size / 2] }
    /** neueste zuerst */
    fun months(): List<Pair<YearMonth, Sums>> { val l = legs.groupBy { YearMonth.from(it.end.day) }; val s = book.sections.groupBy { YearMonth.from(it.end.day) }; return fills.groupBy { YearMonth.from(it.day) }.map { (m, f) -> m to Sums(f, l[m].orEmpty(), s[m].orEmpty()) }.sortedByDescending { it.first } }
    /** [old]: bisheriger Eintrag, den [f] ersetzt */
    fun put(f: Fill, old: Fill?) = copy(fills = (fills.filter { it != old && it.km != f.km } + f).sortedBy { it.km })
    /** Eintrag speichern und die Angaben beim folgenden anpassen: Ein nachgetragener ist vermutlich der bisher vergessene */
    fun enter(f: Fill, old: Fill?) = put(f, old).follow(this, f).let { v -> if (old != null) v else v.copy(fills = v.fills.mapIndexed { i, x -> if (i > 0 && v.fills[i - 1].km == f.km) x.copy(gap = false) else x }) }
    /** Eintrag löschen; was davor fehlte, fehlt danach vor dem folgenden */
    fun without(f: Fill): Vehicle { val i = fills.indexOf(f); return copy(fills = (fills - f).mapIndexed { n, x -> if (n == i) x.copy(gap = i > 0 && (x.gap || f.gap)) else x }).follow(this, null) }
    /** „Davor fehlt nichts“ gilt nur, solange davor noch derselbe Eintrag steht */
    private fun follow(was: Vehicle, new: Fill?): Vehicle {
        fun before(l: List<Fill>) = l.zipWithNext { x, y -> y.km to x.km }.toMap()
        val a = before(was.fills); val b = before(fills)
        return copy(fills = fills.map { if (it.sure && it.km != new?.km && a[it.km] != b[it.km]) it.copy(sure = false) else it }) }
    private fun around(f: Fill, old: Fill?) = fills.filter { it != old }.let { l -> l.lastOrNull { it.km < f.km } to l.firstOrNull { it.km > f.km } }
    /** Was gegen den Eintrag spricht, null = nichts */
    fun problem(f: Fill, old: Fill? = null): String? { val (before, after) = around(f, old)
        if (fills.any { it != old && it.km == f.km }) return tr(S.fill_same)
        if (before != null && before.day > f.day || after != null && after.day < f.day) return tr(S.fill_order)
        if (before == null && after != null && after.liters <= 0) return tr(S.fill_start_liters, thousands(after.km)) // wird vom Startpunkt zur gewöhnlichen Tankfüllung
        return if (f.liters < 0 || f.liters > MAX_FILL || f.liters == 0.0 && (before != null || f.cost != null)) tr(S.car_problem_liters) else null }
    /** Auffälliges, das nur der Nutzer klären kann. Teiltankungen sind in Ordnung, solange die Mengen möglich sind. */
    fun doubt(f: Fill, old: Fill? = null): String? { val (before, after) = around(f, old); val v = put(f.copy(sure = false), old) // auch die Strecke danach ändert sich
        val much = listOfNotNull(before?.takeIf { !f.gap }?.let { Leg(it, f) }, after?.takeIf { !it.gap }?.let { Leg(f, it) }).firstOrNull { it.per100 !in PLAUSIBLE && v.book.tooMuch(it.end) }
        return listOfNotNull(much?.let { tr(S.car_problem_use, num(it.per100)) }, if (v.lacks(f)) tr(S.fill_missing_text, num(f.liters, 2), thousands(f.km - before!!.km)) else null,
            f.price?.takeIf { it !in .5..5.0 }?.let { tr(S.fill_price_odd, num(it, 3)) }).joinToString(" ").ifEmpty { null } }
    /** Fehlt vor [f] vermutlich eine Tankfüllung? */
    fun lacks(f: Fill) = book.missing.any { it.km == f.km }
}
fun money(cents: Number) = "%,.2f €".format(loc, cents.toDouble() / 100)
fun date(d: LocalDate): String = d.format(java.time.format.DateTimeFormatter.ofPattern(if (point == ',') "dd.MM.yyyy" else "d MMM yyyy", loc))
fun month(m: YearMonth): String = m.format(java.time.format.DateTimeFormatter.ofPattern("LLLL yyyy", loc))
fun thousands(n: Int) = "%,d".format(loc, n)

/** ausgeblendete Tankstelle, Name und Adresse nur für die Liste in den Einstellungen */
@Serializable data class Hidden(val id: String, val name: String, val address: String = "")

@Serializable
data class AppData(
    val places: List<Place> = emptyList(), val selected: String? = null, val favs: List<Station> = emptyList(),
    val hours: Map<String, Week> = emptyMap(), val notes: Map<String, String> = emptyMap(),
    val alarms: Map<String, Alarm> = emptyMap(), val settings: Settings = Settings(),
    /** eigene Tankstellennamen; Marke und Filter bleiben davon unberührt */
    val names: Map<String, String> = emptyMap(),
    /** eigene Webadressen; ohne Eintrag gilt die Seite der Marke */
    val webs: Map<String, String> = emptyMap(),
    /** Alarme für die günstigste Tankstelle im Umkreis, je Orts-ID */
    val placeAlarms: Map<String, Alarm> = emptyMap(),
    val vehicles: List<Vehicle> = emptyList(), /** gewähltes Fahrzeug */ val vehicle: String? = null,
    val hidden: List<Hidden> = emptyList(),
) {
    /** gewähltes Fahrzeug, null = Fahrzeuge ausgeschaltet */
    val car get() = if (settings.vehicles) vehicles.firstOrNull { it.id == vehicle } ?: vehicles.firstOrNull() else null
    val fuel get() = car?.fuel ?: settings.fuel
    val liters get() = car?.liters ?: settings.liters
    val per100 get() = car?.per100 ?: settings.consumption
    val carTab get() = car != null && settings.carTab
    /** Start-Tab, sofern es ihn gerade gibt */
    val home get() = settings.start.takeIf { it != 3 || carTab } ?: 0
    /** Startpunkt der Anfahrt beim Ort [p], null = unbekannt: Die Mitte eines gesuchten Ortes sagt nichts darüber, wo der Nutzer losfährt */
    fun origin(p: Place?, located: Boolean): Origin? { val o = settings.origin; if (o != null && !o.gps) return o
        return p?.takeIf { it.gps }?.here() ?: if (located) o ?: places.firstOrNull { it.gps }?.here() else null }
    private fun Place.here() = Origin("", lat, lng, true)
    /** Namen aller Belegfotos */
    val photos get() = vehicles.flatMap { v -> v.fills.mapNotNull { it.photo } }.toSet()
    fun hides(id: String) = hidden.any { it.id == id }
    fun name(s: Station) = names[s.id] ?: s.title
    fun web(s: Station) = webs[s.id] ?: brandSite(s)
    /** Leer oder gleich der Marke heißt: wieder der ursprüngliche Name */
    fun renamed(s: Station, n: String): AppData { val t = n.trim(); return copy(names = if (t.isEmpty() || t == s.title) names - s.id else names + (s.id to t)) }
}

/** Öffnungszeiten laut Betreiber */
@Serializable
data class Official(val wholeDay: Boolean = false, val times: List<RawTime> = emptyList(), val overrides: List<String> = emptyList(), val at: Long = 0,
    /** [wholeDay] ist nur aus leeren Zeiten der Umkreissuche geschlossen */
    val derived: Boolean = false)
@Serializable data class RawTime(val text: String, val start: String, val end: String)

fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val a = sin(Math.toRadians(lat2 - lat1) / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(Math.toRadians(lng2 - lng1) / 2).pow(2)
    return 12742 * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

/** Straßenkilometer sind im Mittel etwa 30 % länger als die Luftlinie. */
const val ROAD_FACTOR = 1.3
/** Literpreis (Zehntelcent) einschließlich des Sprits für Hin- und Rückweg. */
fun effectivePrice(price: Int, km: Double, liters: Int, per100: Double): Double =
    price * (1 + 2 * km * ROAD_FACTOR * per100 / 100 / liters.coerceAtLeast(1))

/** Ersparnis in Euro gegenüber dem Durchschnitt [mean] bei [liters], negativ = teurer */
fun saving(price: Int, mean: Int, liters: Int) = (mean - price) * liters / 1000.0
fun savingText(price: Int, mean: Int, liters: Int): String { val e = saving(price, mean, liters); val t = num(abs(e), 2); return if (abs(e) < .01) tr(S.save_same) else tr(if (e > 0) S.save_less else S.save_more, t, liters) }
/** „vor 25 min um 2 ct gesenkt“ */
fun Change.text(now: Long): String { val min = ((now - at) / 60_000).coerceAtLeast(1)
    return tr(if (amount < 0) S.change_down else S.change_up, when { min < 60 -> tr(S.n_min, min); min < 48 * 60 -> tr(S.n_h, min / 60); else -> tr(S.n_days, min / 1440) }, "${num(abs(amount) / 10.0, if (amount % 10 == 0) 0 else 1)} ct") }

/** Führt den Kraftstoff nicht: andere Preise sind da, dieser fehlt. Ganz ohne Preise (z. B. geschlossen) ist es nur unbekannt. */
fun Station.lacks(f: Fuel) = price(f) == null && Fuel.entries.any { price(it) != null }
/** Durchschnitt der geöffneten Tankstellen in Zehntelcent */
fun average(prices: List<Int>): Int? = if (prices.isEmpty()) null else prices.average().roundToInt()

/** [km] ab der Mitte des Ortes, [trip] ab dem Startpunkt */
class Entry(val s: Station, val km: Double, val open: Boolean, val trip: Double? = null)

/** Geschlossene und preislose Tankstellen bleiben sichtbar, stehen aber hinten. */
fun arrange(list: List<Entry>, set: Settings): List<Entry> {
    val f = set.fuel
    val cmp = when (set.sort) {
        Sort.DISTANCE -> compareBy<Entry> { it.km }
        Sort.PRICE -> compareBy<Entry> { it.s.price(f) == null }.thenBy { !it.open }.thenBy { it.s.price(f) }.thenBy { it.km }
        Sort.TOTAL -> compareBy<Entry> { it.s.price(f) == null }.thenBy { !it.open }.thenBy { e -> e.s.price(f)?.let { effectivePrice(it, e.trip ?: 0.0, set.liters, set.consumption) } }
    }
    return list.filter { (set.showLacking || !it.s.lacks(f)) && (!set.onlyOpen || it.open) && (set.brands.isEmpty() || it.s.brandKey in set.brands) }.sortedWith(cmp)
}

/** 0 = günstig, 1 = mittel, 2 = teuer: Drittel nach Rang, damit ein einzelner Ausreißer nicht alle anderen „teuer“ macht */
fun level(price: Int?, prices: List<Int>): Int? {
    if (price == null || prices.isEmpty()) return null
    if (prices.max() - prices.min() < 10) return if (price <= prices.max()) 0 else 2
    // Gleiche Preise teilen sich den mittleren Rang, sonst wären viele gleich teure alle „günstig“
    return if (price <= prices.min()) 0 else ((prices.count { it < price } + (prices.count { it == price } - 1).coerceAtLeast(0) / 2.0) * 3 / prices.size).toInt().coerceIn(0, 2)
}

/** Zehntelcent; die Nachkommastelle entfällt nur, wenn sie null ist, denn nicht jeder Preis endet zwingend auf 9 */
fun cents(tenths: Int) = "${num(tenths / 10.0, if (tenths % 10 == 0) 0 else 1)} ct"

/** Alarm: meldet einmal beim Unterschreiten und erst wieder, wenn der Preis zwischendurch über der Grenze lag. */
fun Alarm.check(price: Int?): Pair<Alarm, Boolean> = when {
    price == null -> this to false
    price > limit -> copy(armed = true) to false
    armed -> copy(armed = false) to true
    else -> this to false
}

/** So ungenau (in Metern) darf der Standort höchstens sein, um eine Tankstelle automatisch einzutragen */
const val PRECISE = 50
/**
 * Steht man sicher an der nächsten Tankstelle? [near]: Entfernungen in Metern, nächste zuerst; [accuracy]: Ungenauigkeit des Standorts.
 * Liegt der Standort um [accuracy] daneben, verschiebt sich der Abstand zweier Tankstellen um bis zu das Doppelte. Selbst dann muss die nächste die nächste bleiben.
 */
fun unmistakable(near: List<Double>, accuracy: Double): Boolean { val d = near.firstOrNull() ?: return false
    return accuracy <= PRECISE && d <= 120 && d + accuracy <= 150 && (near.size < 2 || near[1] - d > maxOf(30.0, 2 * accuracy)) }
