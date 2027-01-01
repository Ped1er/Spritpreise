package de.local.spritpreise.data

import android.os.SystemClock
import de.local.spritpreise.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.net.*

/** [message] ist direkt für die Anzeige gedacht. [wait] > 0: Abfragelimit, in so vielen ms wieder möglich. [unsent]: hat den Server nie erreicht. */
open class ApiException(message: String, val badKey: Boolean = false, val wait: Long = 0, val unsent: Boolean = false, /** HTTP-Fehler */ val code: Int = 0) : Exception(message)
class PriceInfo(val open: Boolean, val e5: Int?, val e10: Int?, val diesel: Int?, /** geschlossen gemeldet: alte Preise behalten */ val keep: Boolean)
class Found(val name: String, val detail: String, val lat: Double, val lng: Double)

// Demo-Key aus der öffentlichen Tankerkönig-Dokumentation: liefert keine echten Preise.
// Einen eigenen Key gibt es kostenlos auf https://onboarding.tankerkoenig.de
const val DEMO_KEY = "00000000-0000-0000-0000-000000000002"

private val json = Json { ignoreUnknownKeys = true; isLenient = true }
private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.price(k: String) = num(k)?.takeIf { it > 0 }?.let { Math.round(it * 1000).toInt() }

private val ENTITIES = listOf("&quot;" to "\"", "&#39;" to "'", "&#039;" to "'", "&apos;" to "'", "&lt;" to "<", "&gt;" to ">", "&amp;" to "&")
/** Tankerkönig liefert manche Namen mit HTML-Zeichen, z. B. „tank &amp;amp; go“ */
private fun JsonObject.text(k: String) = ENTITIES.fold(str(k)) { t, (a, b) -> t.replace(a, b) }

private fun root(body: String): JsonObject {
    val o = runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull() ?: throw ApiException(tr(S.err_answer), code = 200)
    if ("ok" in o && !o.bool("ok")) { val m = o.str("message"); throw ApiException(if ("key" in m.lowercase()) tr(S.err_key, m) else tr(S.err_says, m.ifBlank { tr(S.err_unknown) }), "key" in m.lowercase()) }
    return o
}

private fun station(o: JsonObject, now: Long): Station? {
    val id = o.str("id").ifBlank { return null }
    return Station(id, o.text("name"), o.text("brand"), o.text("street"), o.str("houseNumber"), o.str("postCode").let { if (it.all(Char::isDigit) && it.isNotEmpty()) it.padStart(5, '0') else it }, o.str("place"),
        o.num("lat") ?: return null, o.num("lng") ?: return null, o.price("e5"), o.price("e10"), o.price("diesel"), o.bool("isOpen"), now)
}
private fun field(body: String, name: String) = root(body)[name] ?: throw ApiException(tr(S.err_answer), code = 200)
internal fun parseStations(body: String, now: Long) = (field(body, "stations") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> station(o, now) } }.distinctBy { it.id }

private val FUELS = mapOf("super e5" to Fuel.E5, "super e10" to Fuel.E10, "diesel" to Fuel.DIESEL)
/** Zeitstempel mit kurzer Zeitzone, z. B. „2026-12-29T20:32:57+01“ */
private fun instant(t: String) = runCatching { java.time.OffsetDateTime.parse(t.replace(Regex("[+-]\\d\\d$"), "$0:00")).toInstant().toEpochMilli() }.getOrNull()
private val DAYS = mapOf("mon" to "Mo", "tue" to "Di", "wed" to "Mi", "thu" to "Do", "fri" to "Fr", "sat" to "Sa", "sun" to "So", "hol" to "Feiertag")
/** Umkreissuche der Version 4: Tankstellen samt Öffnungszeiten. Ohne Zeiten und geöffnet heißt rund um die Uhr (mit der Einzelabfrage verglichen, 12/2026). */
internal fun parseSearch(body: String, now: Long): List<Pair<Station, Official?>> = (field(body, "stations") as? JsonArray).orEmpty().mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null; val c = o["coords"] as? JsonObject ?: return@mapNotNull null
    val fuels = (o["fuels"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }; fun price(vararg n: String) = fuels.firstOrNull { it.str("name").lowercase() in n }?.price("price")
    val open = o.bool("isOpen")
    val s = Station(o.str("id").ifBlank { return@mapNotNull null }, o.text("name"), o.text("brand"), o.text("street"), "", o.str("postalCode"), o.text("place"), c.num("lat") ?: return@mapNotNull null, c.num("lng") ?: return@mapNotNull null,
        price("super e5"), price("super e10"), price("diesel"), open, now, fuels.mapNotNull { f -> val c = f["lastChange"] as? JsonObject ?: return@mapNotNull null; val at = instant(c.str("timestamp")) ?: return@mapNotNull null
            val a = Math.round((c.num("amount") ?: 0.0) * 1000).toInt(); FUELS[f.str("name").lowercase()]?.takeIf { a != 0 }?.let { it to Change(a, at) } }.toMap())
    val raw = o["openingTimes"] as? JsonArray
    val times = raw.orEmpty().mapNotNull { it as? JsonObject }.flatMap { t -> val d = (t["days"] as? JsonArray).orEmpty().mapNotNull { DAYS[(it as? JsonPrimitive)?.contentOrNull] }.joinToString(", ")
        if (d.isEmpty()) emptyList() else (t["times"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { RawTime(d, it.str("open"), it.str("close")) } }
    s to when { times.isNotEmpty() -> Official(times = times); raw != null && raw.isEmpty() && open -> Official(wholeDay = true, derived = true); else -> null }
}.distinctBy { it.first.id }
internal fun parsePrices(body: String) = (field(body, "prices") as? JsonObject).orEmpty().mapNotNull { (id, v) ->
    val o = v as? JsonObject ?: return@mapNotNull null; val st = o.str("status")
    id to PriceInfo(st == "open", o.price("e5"), o.price("e10"), o.price("diesel"), st == "closed") }.toMap()
internal fun parseOfficial(body: String, now: Long): Official {
    val s = root(body)["station"] as? JsonObject ?: throw ApiException(tr(S.err_no_details))
    return Official(s.bool("wholeDay"), (s["openingTimes"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> RawTime(o.str("text"), o.str("start"), o.str("end")) } },
        (s["overrides"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, now)
}
/** Die Detailabfrage enthält auch die aktuellen Preise */
internal fun parseDetailPrices(body: String): PriceInfo? = (root(body)["station"] as? JsonObject)?.let { PriceInfo(it.bool("isOpen"), it.price("e5"), it.price("e10"), it.price("diesel"), !it.bool("isOpen")) }
internal fun parsePlaces(body: String) = (root(body)["features"] as? JsonArray).orEmpty().mapNotNull { f ->
    val p = (f as? JsonObject)?.get("properties") as? JsonObject ?: return@mapNotNull null
    val c = ((f["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }?.takeIf { it.size >= 2 } ?: return@mapNotNull null
    if (p.str("countrycode") != "DE") return@mapNotNull null
    val street = listOf(p.str("street"), p.str("housenumber")).filter { it.isNotBlank() }.joinToString(" ")
    val name = p.str("name").ifBlank { street }.ifBlank { return@mapNotNull null }.let { if (it == p.str("postcode") && p.str("city").isNotBlank()) "$it ${p.str("city")}" else it }
    Found(name, listOf(street, "${p.str("postcode")} ${p.str("city")}".trim(), p.str("county"), p.str("state")).filter { it.isNotBlank() && it != name }.distinct().joinToString(", "), c[1], c[0])
}.distinctBy { it.name + it.detail }

/** Wie großzügig eine Anfrage ist: Mindestabstand zur letzten und höchste Zahl in [RateGate.WINDOW] */
enum class Rate(val gap: Long, val max: Int) {
    /** vom Nutzer veranlasst: bis zu drei sofort hintereinander, im Schnitt bleibt es bei einer pro Minute */
    QUICK(0, 3),
    /** Hintergrund: strikt eine pro Minute */
    STEADY(60_000, 3),
    /** verzichtbar: lässt immer eine schnelle Anfrage übrig */
    SPARE(0, 2),
    /** Nutzer hat das Limit ausdrücklich übergangen */
    FORCE(0, Int.MAX_VALUE),
}

/** Zählt alle Anfragen an Tankerkönig. [saved] stammt aus dem letzten App-Start, damit ein Neustart das Limit nicht umgeht. */
class RateGate(saved: List<Long> = emptyList(), private val save: (List<Long>) -> Unit = {}) {
    private val stamps = saved.sorted().toMutableList()
    /** Einstellung des Nutzers: Für alles gilt eine Minute Abstand, auch für [Rate.QUICK] und [Rate.FORCE] */
    @Volatile var strict = false
    /** 0 = jetzt erlaubt (und verbraucht), sonst Wartezeit in ms */
    @Synchronized fun take(now: Long, rate: Rate): Long { val w = peek(now, rate); if (w == 0L) add(now); return w }
    /** wie [take], ohne zu verbrauchen */
    @Synchronized fun peek(now: Long, rate: Rate): Long {
        stamps.removeAll { now - it !in 0 until WINDOW } // liegt einer in der Zukunft, wurde das Gerät neu gestartet
        val gap = stamps.lastOrNull()?.let { (if (strict) Rate.STEADY.gap else rate.gap) - (now - it) } ?: 0; val full = if (stamps.size >= rate.max) WINDOW - (now - stamps[stamps.size - rate.max]) else 0
        return maxOf(0, gap, full)
    }
    /** So viele schnelle Anfragen sind sofort möglich */
    @Synchronized fun room(now: Long): Int { val w = peek(now, Rate.QUICK); return if (strict) (if (w == 0L) 1 else 0) else (Rate.QUICK.max - stamps.size).coerceAtLeast(0) }
    @Synchronized fun add(t: Long) { stamps += t; stamps.sort(); save(stamps.toList()) }
    /** Anfrage von [start] ist fertig: Es zählt ihr Ende, damit auch bei langsamer Verbindung der volle Abstand bleibt */
    @Synchronized fun done(start: Long, end: Long) { stamps.remove(start); add(end) }
    /** Anfrage von [start] hat den Server nie erreicht */
    @Synchronized fun free(start: Long) { if (stamps.remove(start)) save(stamps.toList()) }
    companion object { const val WINDOW = 180_000L }
}

/** Text bis zu einer Größe, die nie den Arbeitsspeicher sprengt; null, wenn es mehr ist */
fun java.io.InputStream.text(max: Int = 20_000_000): String? = bytes(max)?.toString(Charsets.UTF_8)
fun java.io.InputStream.bytes(max: Int): ByteArray? { val out = java.io.ByteArrayOutputStream(); val b = ByteArray(16_384)
    while (true) { val n = read(b); if (n < 0) return out.toByteArray(); if (out.size() + n > max) return null; out.write(b, 0, n) } }

object Api {
    private const val BASE = "https://creativecommons.tankerkoenig.de/json/"
    /** Umkreissuche mit Öffnungszeiten */
    private const val V4 = "https://creativecommons.tankerkoenig.de/api/v4/"
    /** rund 100 m genau: genügt für die Umkreissuche und verrät keine Hausadresse */
    private fun near(d: Double) = Math.round(d * 1000) / 1000.0
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun call(url: String, post: String? = null): String = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        // Abbruch (z. B. neue Sucheingabe) beendet auch eine hängende Verbindung
        val h = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { runCatching { c.disconnect() } } }
        try {
            c.connectTimeout = 12_000; c.readTimeout = 15_000; c.setRequestProperty("User-Agent", "Spritpreise (Android)")
            if (post != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded"); c.outputStream.use { it.write(post.toByteArray()) } }
            val code = c.responseCode
            if (code == 429 || code == 503) throw ApiException(tr(S.err_busy), code = code)
            if (code !in 200..299) throw ApiException(tr(S.err_code, code), code = code)
            c.inputStream.use { it.text() } ?: throw ApiException(tr(S.err_answer), code = code)
        } catch (e: ApiException) { throw e } catch (e: CancellationException) { throw e } catch (e: Exception) {
            ensureActive()
            throw ApiException(unsent = e is UnknownHostException || e is ConnectException || e is NoRouteToHostException, message = if (e is SocketTimeoutException) tr(S.err_timeout) else tr(S.err_offline))
        } finally { h.cancel() }
    }

    lateinit var gate: RateGate
    /** Jede Tankerkönig-Abfrage läuft hier durch und wird gezählt; ist das Limit von [rate] erreicht: [ApiException] mit [ApiException.wait] */
    private suspend fun tk(rate: Rate, url: String, post: String? = null): String {
        val start = SystemClock.elapsedRealtime(); val wait = gate.take(start, rate); if (wait > 0) throw ApiException(tr(S.err_limit, (wait + 999) / 1000), wait = wait)
        var sent = true
        try { return call(url, post) } catch (e: ApiException) { sent = !e.unsent; throw e }
        finally { if (sent) gate.done(start, SystemClock.elapsedRealtime()) else gate.free(start) }
    }

    /** So lange (elapsedRealtime) gilt Version 4 nach einem Fehler als gestört */
    @Volatile private var broken = 0L
    /** Tankstellen im Umkreis mit Öffnungszeiten. Antwortet Version 4 nicht wie erwartet, hilft die ältere Suche ohne Zeiten aus. */
    suspend fun list(key: String, lat: Double, lng: Double, radius: Double, rate: Rate): List<Pair<Station, Official?>> {
        val q = "lat=${near(lat)}&lng=${near(lng)}&rad=${radius.coerceIn(1.0, MAX_RADIUS)}&apikey=${enc(key)}"; var r = rate
        if (SystemClock.elapsedRealtime() >= broken) try { return parseSearch(tk(rate, "${V4}stations/search?$q"), System.currentTimeMillis()) } catch (e: ApiException) {
            if (e.wait > 0 || e.unsent) throw e
            // Überlastet, Limit oder keine Antwort: nicht sofort nachlegen, aber der nächste Versuch nimmt die ältere Suche
            val busy = e.code == 0 || e.code == 429 || e.code == 503; broken = SystemClock.elapsedRealtime() + if (busy) HOUR / 6 else HOUR; if (busy) throw e
            if (rate != Rate.STEADY) r = Rate.FORCE // Ersatz für die gescheiterte Anfrage; im Hintergrund und beim strengen Limit wartet er eine Minute
        }
        // Ein falscher Key wird hier mit verständlicher Meldung abgelehnt; dann ist nicht Version 4 schuld
        return try { judged(key) { parseStations(tk(r, "${BASE}list.php?$q&sort=dist&type=all"), System.currentTimeMillis()).map { it to null } } } catch (e: ApiException) { if (e.badKey) broken = 0; throw e }
    }
    /** Erfährt, ob der Server einen Key annimmt; die Umkreissuche der Version 4 prüft ihn nicht und zählt deshalb nicht */
    @Volatile var verdict: (String, Boolean) -> Unit = { _, _ -> }
    private suspend fun <T> judged(key: String, f: suspend () -> T): T = try { f().also { verdict(key, true) } } catch (e: ApiException) { if (e.badKey) verdict(key, false); throw e }
    /** höchstens 10 Tankstellen je Aufruf */
    suspend fun prices(key: String, ids: List<String>, rate: Rate) = judged(key) { parsePrices(tk(rate, "${BASE}prices.php?ids=${enc(ids.take(10).joinToString(","))}&apikey=${enc(key)}")) }
    /** Öffnungszeiten, Ausnahmen und Preise in einer Abfrage */
    suspend fun detail(key: String, id: String, rate: Rate): Pair<Official, PriceInfo?> = judged(key) { val body = tk(rate, "${BASE}detail.php?id=${enc(id)}&apikey=${enc(key)}"); parseOfficial(body, System.currentTimeMillis()) to parseDetailPrices(body) }
    suspend fun complain(key: String, id: String, type: String) = judged<Unit>(key) { root(tk(Rate.QUICK, "${BASE}complaint.php", "apikey=${enc(key)}&id=${enc(id)}&type=${enc(type)}")) }
    /** Ortssuche über Photon (OpenStreetMap), auf Deutschland begrenzt */
    suspend fun search(q: String) = parsePlaces(call("https://photon.komoot.io/api/?q=${enc(q)}&lang=de&limit=12&bbox=5.8,47.2,15.1,55.1"))
}
