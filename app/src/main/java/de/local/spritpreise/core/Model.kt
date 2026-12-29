package de.local.spritpreise.core

import kotlinx.serialization.Serializable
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
    /** Reiter beim Öffnen der App: 0 = Orte, 1 = Favoriten */
    val start: Int = 0,
    /** Hintergrund der Widgets */
    val widgets: Backdrop = Backdrop.FULL,
    /** Tankstellen zeigen, die den gewählten Kraftstoff nicht führen */
    val showLacking: Boolean = false,
    /** Hinweis „Schließt in …“ so viele Minuten vorher, 0 = aus */
    val closingSoon: Int = 30,
    /** Ruhezeit für Alarme, Minuten ab Mitternacht */
    val quiet: Boolean = false, val quietFrom: Int = 22 * 60, val quietTo: Int = 7 * 60,
) {
    fun quietAt(minute: Int) = quiet && if (quietFrom <= quietTo) minute in quietFrom until quietTo else minute >= quietFrom || minute < quietTo
}

private val PLAUSIBLE = 1.0..60.0
const val MAX_FILL = 500.0
/** Tankfüllung mit Gesamtkilometerstand; beim Startpunkt sind die Liter 0 */
@Serializable data class Fill(val at: Long, val km: Int, val liters: Double)

@Serializable
data class Vehicle(
    val id: String, val name: String, val fuel: Fuel = Fuel.E10, val liters: Int = 40,
    /** von Hand eingetragener Verbrauch, gilt auch bei [auto], solange noch nichts gemessen ist */
    val consumption: Double = 7.0,
    val auto: Boolean = false, val fills: List<Fill> = emptyList(),
) {
    /** Verbrauch über die letzten zehn Tankfüllungen: Die älteste dient nur als Anfangsstand, ihre Liter wurden davor verfahren */
    val measured: Double? get() { val l = fills.takeLast(11); return if (l.size < 2 || l.last().km <= l.first().km) null else (l.drop(1).sumOf { it.liters } * 100 / (l.last().km - l.first().km)).takeIf { it in PLAUSIBLE } }
    val per100 get() = if (auto) measured ?: consumption else consumption
    /** Was gegen den neuen Eintrag spricht, null = nichts */
    fun problem(km: Int, liters: Double?): String? { val last = fills.lastOrNull() ?: return null
        if (km <= last.km) return tr(S.car_problem_km, thousands(last.km)); return if (liters == null || liters <= 0 || liters > MAX_FILL) tr(S.car_problem_liters) else null }
    /** Auffälliger Verbrauch seit dem letzten Eintrag: Tippfehler oder Teilbetankung, das weiß nur der Nutzer */
    fun doubt(km: Int, liters: Double): String? { val last = fills.lastOrNull() ?: return null; val use = liters * 100 / (km - last.km); return if (use in PLAUSIBLE) null else tr(S.car_problem_use, num(use)) }
}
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

class Entry(val s: Station, val km: Double, val open: Boolean)

/** Geschlossene und preislose Tankstellen bleiben sichtbar, stehen aber hinten. */
fun arrange(list: List<Entry>, set: Settings): List<Entry> {
    val f = set.fuel
    val cmp = when (set.sort) {
        Sort.DISTANCE -> compareBy<Entry> { it.km }
        Sort.PRICE -> compareBy<Entry> { it.s.price(f) == null }.thenBy { !it.open }.thenBy { it.s.price(f) }.thenBy { it.km }
        Sort.TOTAL -> compareBy<Entry> { it.s.price(f) == null }.thenBy { !it.open }.thenBy { e -> e.s.price(f)?.let { effectivePrice(it, e.km, set.liters, set.consumption) } }
    }
    return list.filter { (set.showLacking || !it.s.lacks(f)) && (!set.onlyOpen || it.open) && (set.brands.isEmpty() || it.s.brandKey in set.brands) }.sortedWith(cmp)
}

/** 0 = günstig, 1 = mittel, 2 = teuer: Drittel nach Rang, damit ein einzelner Ausreißer nicht alle anderen „teuer“ macht */
fun level(price: Int?, prices: List<Int>): Int? {
    if (price == null || prices.isEmpty()) return null
    if (prices.max() - prices.min() < 10) return if (price <= prices.max()) 0 else 2
    return (prices.count { it < price } * 3 / prices.size).coerceIn(0, 2)
}

fun cents(tenths: Int) = "${num(tenths / 10.0)} ct"

/** Alarm: meldet einmal beim Unterschreiten und erst wieder, wenn der Preis zwischendurch über der Grenze lag. */
fun Alarm.check(price: Int?): Pair<Alarm, Boolean> = when {
    price == null -> this to false
    price > limit -> copy(armed = true) to false
    armed -> copy(armed = false) to true
    else -> this to false
}
