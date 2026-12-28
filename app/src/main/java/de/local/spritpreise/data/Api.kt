package de.local.spritpreise.data

import de.local.spritpreise.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.net.*

/** [message] ist direkt für die Anzeige gedacht. */
class ApiException(message: String, val badKey: Boolean = false) : Exception(message)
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

private fun root(body: String): JsonObject {
    val o = runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull() ?: throw ApiException("Unerwartete Antwort vom Server. Bitte später noch einmal versuchen.")
    if ("ok" in o && !o.bool("ok")) { val m = o.str("message"); throw ApiException(if ("key" in m.lowercase()) "Der API-Key wurde nicht akzeptiert: $m" else "Tankerkönig meldet: ${m.ifBlank { "unbekannter Fehler" }}", "key" in m.lowercase()) }
    return o
}

private fun station(o: JsonObject, now: Long): Station? {
    val id = o.str("id").ifBlank { return null }
    return Station(id, o.str("name"), o.str("brand"), o.str("street"), o.str("houseNumber"), o.str("postCode").let { if (it.all(Char::isDigit) && it.isNotEmpty()) it.padStart(5, '0') else it }, o.str("place"),
        o.num("lat") ?: return null, o.num("lng") ?: return null, o.price("e5"), o.price("e10"), o.price("diesel"), o.bool("isOpen"), now)
}
internal fun parseStations(body: String, now: Long) = (root(body)["stations"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> station(o, now) } }
internal fun parsePrices(body: String) = (root(body)["prices"] as? JsonObject).orEmpty().mapNotNull { (id, v) ->
    val o = v as? JsonObject ?: return@mapNotNull null; val st = o.str("status")
    id to PriceInfo(st == "open", o.price("e5"), o.price("e10"), o.price("diesel"), st == "closed") }.toMap()
internal fun parseOfficial(body: String, now: Long): Official {
    val s = root(body)["station"] as? JsonObject ?: throw ApiException("Zu dieser Tankstelle gibt es keine Angaben.")
    return Official(s.bool("wholeDay"), (s["openingTimes"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> RawTime(o.str("text"), o.str("start"), o.str("end")) } },
        (s["overrides"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, now)
}
internal fun parsePlaces(body: String) = (root(body)["features"] as? JsonArray).orEmpty().mapNotNull { f ->
    val p = (f as? JsonObject)?.get("properties") as? JsonObject ?: return@mapNotNull null
    val c = ((f["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }?.takeIf { it.size >= 2 } ?: return@mapNotNull null
    if (p.str("countrycode") != "DE") return@mapNotNull null
    val street = listOf(p.str("street"), p.str("housenumber")).filter { it.isNotBlank() }.joinToString(" ")
    val name = p.str("name").ifBlank { street }.ifBlank { return@mapNotNull null }.let { if (it == p.str("postcode") && p.str("city").isNotBlank()) "$it ${p.str("city")}" else it }
    Found(name, listOf(street, "${p.str("postcode")} ${p.str("city")}".trim(), p.str("county"), p.str("state")).filter { it.isNotBlank() && it != name }.distinct().joinToString(", "), c[1], c[0])
}.distinctBy { it.name + it.detail }

/** Tankerkönig erlaubt im Mittel eine Umkreissuche pro Minute; [size] kurz aufeinanderfolgende sind möglich. */
class RateGate(private val size: Int, private val refill: Long) {
    private var tokens = size.toDouble(); private var last = Long.MIN_VALUE
    /** 0 = jetzt erlaubt (und verbraucht), sonst Wartezeit in ms */
    @Synchronized fun take(now: Long): Long {
        if (last != Long.MIN_VALUE) tokens = minOf(size.toDouble(), tokens + (now - last).coerceAtLeast(0) / refill.toDouble()); last = now
        if (tokens >= .999999) { tokens = (tokens - 1).coerceAtLeast(0.0); return 0 }
        return Math.ceil((1 - tokens) * refill).toLong()
    }
}

object Api {
    private const val BASE = "https://creativecommons.tankerkoenig.de/json/"
    /** rund 100 m genau: genügt für die Umkreissuche und verrät keine Hausadresse */
    private fun near(d: Double) = Math.round(d * 1000) / 1000.0
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun call(url: String, post: String? = null): String = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        // Abbruch (z. B. neue Sucheingabe) beendet auch eine hängende Verbindung
        val h = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { runCatching { c.disconnect() } } }
        try {
            c.connectTimeout = 12_000; c.readTimeout = 15_000; c.setRequestProperty("User-Agent", "Spritpreise/1.0 (Android)")
            if (post != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded"); c.outputStream.use { it.write(post.toByteArray()) } }
            val code = c.responseCode
            if (code == 429 || code == 503) throw ApiException("Der Server nimmt gerade keine Abfragen an. Bitte in einigen Minuten erneut versuchen.")
            if (code !in 200..299) throw ApiException("Der Server antwortet mit Fehler $code.")
            c.inputStream.use { it.readBytes().decodeToString() }
        } catch (e: ApiException) { throw e } catch (e: CancellationException) { throw e } catch (e: Exception) {
            ensureActive()
            throw ApiException(if (e is SocketTimeoutException) "Der Server antwortet nicht. Bitte später erneut versuchen." else "Keine Verbindung. Prüfe das Internet und ob die App die Berechtigung „Netzwerk“ hat.")
        } finally { h.cancel() }
    }

    suspend fun list(key: String, lat: Double, lng: Double, radius: Int): List<Station> { val body = call("${BASE}list.php?lat=${near(lat)}&lng=${near(lng)}&rad=${radius.coerceIn(1, 25)}&sort=dist&type=all&apikey=${enc(key)}"); return parseStations(body, System.currentTimeMillis()) }
    /** höchstens 10 Tankstellen je Aufruf */
    suspend fun prices(key: String, ids: List<String>) = parsePrices(call("${BASE}prices.php?ids=${enc(ids.take(10).joinToString(","))}&apikey=${enc(key)}"))
    suspend fun detail(key: String, id: String, now: Long) = parseOfficial(call("${BASE}detail.php?id=${enc(id)}&apikey=${enc(key)}"), now)
    suspend fun complain(key: String, id: String, type: String) { root(call("${BASE}complaint.php", "apikey=${enc(key)}&id=${enc(id)}&type=${enc(type)}")) }
    /** Ortssuche über Photon (OpenStreetMap), auf Deutschland begrenzt */
    suspend fun search(q: String) = parsePlaces(call("https://photon.komoot.io/api/?q=${enc(q)}&lang=de&limit=12&bbox=5.8,47.2,15.1,55.1"))
}
