package de.local.spritpreise.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.*
import android.os.*
import android.util.AtomicFile
import androidx.compose.runtime.*
import de.local.spritpreise.*
import de.local.spritpreise.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime
import java.util.UUID
import kotlin.coroutines.resume

@Serializable class PlaceCache(val at: Long, val lat: Double, val lng: Double, val radius: Int, val stations: List<Station>)
@Serializable private class Backup(val format: String, val data: AppData, val history: List<List<String>> = emptyList())

/** Ladezustand eines Orts oder der Favoriten */
data class Load(val busy: Boolean = false, val error: String? = null, /** Limit erreicht: automatischer Start zu diesem Zeitpunkt */ val waitUntil: Long = 0, val badKey: Boolean = false)

const val FRESH = 5 * 60_000L
private const val MIN_GAP = 60_000L

/** Gesamter App-Zustand. Compose-Zustände werden nur auf dem Hauptthread geändert, Dateien nur auf [io]. */
class Core(private val ctx: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private val io = Dispatchers.IO.limitedParallelism(1)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dir = File(ctx.filesDir, "daten").apply { mkdirs() }
    private val prefs = ctx.getSharedPreferences("zugang", Context.MODE_PRIVATE)
    val db = Db(ctx)
    private val gate = RateGate(3, 60_000)
    private var pruned = 0L
    private val favLock = Mutex()

    var data by mutableStateOf(read("app", AppData.serializer()) ?: AppData()); private set
    var key by mutableStateOf(prefs.getString("key", "").orEmpty()); private set
    val demo get() = key == DEMO_KEY
    val official = mutableStateMapOf<String, Official>().apply { read("zeiten", serializer<Map<String, Official>>())?.let(::putAll) }
    val caches = mutableStateMapOf<String, PlaceCache>().apply { data.places.forEach { p -> read("ort_${p.id}", PlaceCache.serializer())?.let { put(p.id, it) } } }
    val loads = mutableStateMapOf<String, Load>()
    private val jobs = HashMap<String, Job>()
    /** wächst mit jeder Aufzeichnung, damit offene Diagramme neu laden */
    var historyVersion by mutableIntStateOf(0); private set

    private fun <T> read(name: String, s: KSerializer<T>): T? = runCatching { json.decodeFromString(s, AtomicFile(File(dir, "$name.json")).readFully().decodeToString()) }.getOrNull()
    private fun <T> write(name: String, s: KSerializer<T>, v: T) { scope.launch(io) { save(name, s, v) } }
    private fun <T> save(name: String, s: KSerializer<T>, v: T) {
        val f = AtomicFile(File(dir, "$name.json")); val bytes = json.encodeToString(s, v).toByteArray()
        runCatching { val o = f.startWrite(); try { o.write(bytes); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o) } }
    }

    fun update(f: (AppData) -> AppData) {
        val old = data; val new = f(old); if (new == old) return
        data = new; write("app", AppData.serializer(), new)
        if (new.settings.background != old.settings.background || new.favs.isEmpty() != old.favs.isEmpty()) Refresh.schedule(ctx, this)
        if (new.favs != old.favs || new.names != old.names || new.settings != old.settings) scope.launch { runCatching { refreshWidget(ctx) } }
    }
    fun settings(f: (Settings) -> Settings) = update { it.copy(settings = f(it.settings)) }

    fun changeKey(k: String) {
        val wasDemo = demo; key = k.trim(); prefs.edit().putString("key", key).apply()
        if (wasDemo != demo) { // erfundene Demo-Preise nie mit echten mischen
            jobs.values.forEach { it.cancel() }; jobs.clear(); caches.keys.toList().forEach(::dropCache); loads.clear()
            update { d -> d.copy(favs = d.favs.map { it.copy(e5 = null, e10 = null, diesel = null, at = 0) }) }
        } else loads.keys.toList().forEach { loads.remove(it) }
        Refresh.schedule(ctx, this)
    }
    private fun dropCache(id: String) { caches.remove(id); scope.launch(io) { AtomicFile(File(dir, "ort_$id.json")).delete() } }

    // ---- Orte ----
    fun addPlace(name: String, lat: Double, lng: Double, radius: Int, gps: Boolean = false): Place {
        data.places.firstOrNull { if (gps) it.gps else !it.gps && distanceKm(it.lat, it.lng, lat, lng) < .05 }?.let { p -> update { it.copy(selected = p.id) }; return p }
        val p = Place(UUID.randomUUID().toString(), name, lat, lng, radius, gps)
        update { it.copy(places = if (gps) listOf(p) + it.places else it.places + p, selected = p.id) }; return p
    }
    fun changePlace(p: Place) { val old = data.places.firstOrNull { it.id == p.id } ?: return
        update { d -> d.copy(places = d.places.map { if (it.id == p.id) p else it }) }
        if (old.radius != p.radius) refreshPlace(p.id, force = true) }
    fun removePlace(id: String) {
        jobs.remove(id)?.cancel(); loads.remove(id); dropCache(id)
        update { d -> val i = d.places.indexOfFirst { it.id == id }; val l = d.places.filter { it.id != id }; d.copy(places = l, selected = if (d.selected == id) l.getOrNull(i.coerceIn(0, maxOf(0, l.size - 1)))?.id else d.selected) }
    }

    /** Lädt einen Ort. Ohne [force] nur, wenn die Daten älter als 5 Minuten sind; auch mit [force] höchstens einmal pro Minute. */
    fun refreshPlace(id: String, force: Boolean = false) {
        if (key.isBlank() || jobs[id]?.isActive == true) return
        fun need(): Boolean { val p = data.places.firstOrNull { it.id == id } ?: return false; val c = caches[id] ?: return true; val age = System.currentTimeMillis() - c.at
            return age < 0 || c.radius != p.radius || age >= if (force) MIN_GAP else FRESH }
        if (!need()) return
        jobs[id] = scope.launch {
            try {
                while (true) { // Limit eingehalten: warten und dann automatisch laden
                    val wait = gate.take(SystemClock.elapsedRealtime()); if (wait == 0L) break
                    loads[id] = Load(waitUntil = System.currentTimeMillis() + wait); delay(wait + 50)
                    // Wer inzwischen einen anderen Ort ansieht, braucht diese Abfrage nicht mehr
                    if (data.selected != id) { loads.remove(id); return@launch }
                }
                loads[id] = Load(busy = true)
                var p = data.places.firstOrNull { it.id == id } ?: return@launch
                var hint: String? = null
                if (p.gps) try { val l = locate(); p = p.copy(lat = l.first, lng = l.second); update { d -> d.copy(places = d.places.map { if (it.id == id) p.copy(name = it.name, radius = it.radius) else it }) } } catch (e: ApiException) { hint = "${e.message} Gezeigt wird die Umgebung der letzten bekannten Position." }
                val list = Api.list(key, p.lat, p.lng, p.radius); val now = System.currentTimeMillis()
                val c = PlaceCache(now, p.lat, p.lng, p.radius, list); caches[id] = c; write("ort_$id", PlaceCache.serializer(), c)
                val new = list.associateBy { it.id }; update { d -> d.copy(favs = d.favs.map { f -> new[f.id]?.takeIf { it.at >= f.at } ?: f }) }
                if (hint == null) loads.remove(id) else loads[id] = Load(error = hint); observed(list)
                // Umkreis während des Ladens geändert: noch einmal mit dem neuen Wert
                if (data.places.any { it.id == id && it.radius != p.radius }) scope.launch { jobs[id]?.join(); refreshPlace(id, force = true) }
            } catch (e: ApiException) { loads[id] = Load(error = e.message, badKey = e.badKey) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { loads[id] = Load(error = "Unerwarteter Fehler: ${e.message}") }
        }
    }

    /** Neue Preise in den Verlauf schreiben und Alarme prüfen */
    internal suspend fun observed(list: List<Station>) {
        if (demo) return
        withContext(io) { runCatching { db.record(list); val now = System.currentTimeMillis(); if (now - pruned > DAY) { db.prune(data.favs.map { it.id }, now); pruned = now } } }; historyVersion++
        if (!mayNotify(ctx)) return // sonst wäre der Alarm verbraucht, ohne dass jemand ihn sieht
        val now = LocalDateTime.now(BERLIN); val hits = mutableListOf<Pair<Station, Alarm>>(); val by = list.associateBy { it.id }
        update { d -> d.copy(alarms = d.alarms.mapValues { (id, a) -> val s = by[id]?.takeIf { it.isOpen && d.hours[id]?.at(now)?.open != false } ?: return@mapValues a; val (n, hit) = a.check(s.price(a.fuel)); if (hit) hits += s to a; n }) }
        hits.forEach { (s, a) -> notifyAlarm(ctx, s, a, data.name(s)) }
    }

    // ---- Favoriten ----
    fun isFav(id: String) = data.favs.any { it.id == id }
    fun toggleFav(s: Station) = update { d -> if (d.favs.any { it.id == s.id }) d.copy(favs = d.favs.filter { it.id != s.id }, alarms = d.alarms - s.id) else d.copy(favs = d.favs + s) }
    fun setAlarm(s: Station, a: Alarm?) = update { d -> d.copy(alarms = if (a == null) d.alarms - s.id else d.alarms + (s.id to a), favs = if (a != null && d.favs.none { it.id == s.id }) d.favs + s else d.favs) }

    /** true, wenn es nichts zu tun gab oder die Abfrage gelang. Läuft im App-Scope, damit ein Reiterwechsel nichts halb Fertiges hinterlässt. */
    suspend fun refreshFavs(force: Boolean): Boolean = scope.async { favLock.withLock {
        val ids = data.favs.map { it.id }; if (ids.isEmpty() || key.isBlank()) return@withLock true
        val age = System.currentTimeMillis() - data.favs.minOf { it.at }; if (age in 0 until if (force) MIN_GAP else FRESH) return@withLock true
        loads[FAVS] = Load(busy = true); val err = fetchPrices(ids); if (err == null) loads.remove(FAVS) else loads[FAVS] = Load(error = err.message, badKey = err.badKey); err == null
    } }.await()

    /** Aktualisiert eine einzelne Tankstelle für die Detailseite */
    suspend fun refreshStation(id: String, force: Boolean): String? = scope.async { favLock.withLock {
        val age = System.currentTimeMillis() - (station(id)?.at ?: return@withLock null)
        if (key.isBlank() || age in 0 until if (force) MIN_GAP else FRESH) null else fetchPrices(listOf(id))?.message
    } }.await()

    /** Fragt in Zehnerblöcken ab und übernimmt jeden Block sofort; gibt einen Fehler zurück */
    private suspend fun fetchPrices(ids: List<String>): ApiException? {
        val k = key
        try {
            ids.chunked(10).forEachIndexed { n, block ->
                if (n > 0) delay(1500)
                val p = Api.prices(k, block); if (key != k) return null // Key inzwischen gewechselt: Demo und echt nicht mischen
                val now = System.currentTimeMillis()
                fun merge(s: Station): Station { if (s.id !in block) return s; val i = p[s.id]
                    return if (i?.open == true) s.copy(e5 = i.e5, e10 = i.e10, diesel = i.diesel, isOpen = true, at = now) else if (i?.keep == true) s.copy(isOpen = false, at = now) else s.copy(e5 = null, e10 = null, diesel = null, isOpen = false, at = now) }
                val seen = block.mapNotNull { station(it)?.let(::merge) }
                update { d -> d.copy(favs = d.favs.map(::merge)) }
                caches.toMap().forEach { (id, c) -> if (c.stations.any { it.id in block }) caches[id] = PlaceCache(c.at, c.lat, c.lng, c.radius, c.stations.map(::merge)) }
                observed(seen)
            }
            return null
        } catch (e: ApiException) { return e }
    }

    /** jüngster bekannter Stand einer Tankstelle */
    fun station(id: String): Station? = (caches.values.flatMap { it.stations } + data.favs).filter { it.id == id }.maxByOrNull { it.at }

    suspend fun loadOfficial(id: String) {
        if (key.isBlank() || official[id]?.let { System.currentTimeMillis() - it.at in 0 until 7 * DAY } == true) return
        official[id] = Api.detail(key, id, System.currentTimeMillis())
        write("zeiten", serializer<Map<String, Official>>(), official.toMap())
    }
    suspend fun history(id: String, f: Fuel, from: Long) = withContext(io) { runCatching { db.load(id, f, from) }.getOrDefault(emptyList()) }
    suspend fun clearHistory() { withContext(io) { runCatching { db.clear() } }; historyVersion++ }

    // ---- Sicherung (bewusst ohne API-Key) ----
    suspend fun backup(): String { val d = data; return withContext(io) { json.encodeToString(Backup.serializer(), Backup(FORMAT, d, db.export(d.favs.map { it.id }))) } }
    suspend fun restore(text: String) = scope.async { load(text) }.await()
    private suspend fun load(text: String) {
        val b = withContext(Dispatchers.Default) { runCatching { json.decodeFromString(Backup.serializer(), text) }.getOrNull()?.takeIf { it.format == FORMAT && valid(it.data) } }
            ?: throw ApiException("Das ist keine Spritpreise-Sicherung.")
        jobs.values.forEach { it.cancel() }; jobs.clear(); loads.clear(); caches.keys.toList().forEach(::dropCache)
        // Preise neu abfragen statt alte (oder Demo-)Preise als aktuell zu zeigen
        update { b.data.copy(favs = b.data.favs.map { it.copy(e5 = null, e10 = null, diesel = null, isOpen = false, at = 0) }) }; Refresh.schedule(ctx, this)
        withContext(io) { runCatching { db.import(b.history) } }.onFailure { throw ApiException("Der Preisverlauf in der Datei ist beschädigt. Alles andere wurde übernommen.") }; historyVersion++
    }
    private fun valid(d: AppData): Boolean {
        fun uuid(s: String) = s.length == 36 && runCatching { UUID.fromString(s) }.isSuccess
        fun pos(a: Double, b: Double) = a in -90.0..90.0 && b in -180.0..180.0
        return d.places.map { it.id }.let { it.size == it.toSet().size } && d.favs.map { it.id }.let { it.size == it.toSet().size } &&
            d.places.all { uuid(it.id) && pos(it.lat, it.lng) && it.radius in 1..25 } && d.favs.all { uuid(it.id) && pos(it.lat, it.lng) } &&
            d.hours.values.all { w -> w.days.size == 8 && w.days.all { l -> l.all { it.from in 0..1439 && it.to in 0..1440 } } } &&
            d.settings.let { it.background in 0..24 && it.liters in 1..500 && it.consumption in .1..100.0 }
    }

    // ---- Standort, ohne Google-Dienste ----
    fun mayLocate() = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION).any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Auf rund 100 m gerundet: genügt für die Umkreissuche und verrät dem Server weniger. */
    @SuppressLint("MissingPermission")
    suspend fun locate(): Pair<Double, Double> {
        if (!mayLocate()) throw ApiException("Für „Mein Standort“ fehlt die Berechtigung. Orte funktionieren auch ohne.")
        val m = ctx.getSystemService(LocationManager::class.java)
        if (!m.isLocationEnabled) throw ApiException("Der Standort ist in den Schnelleinstellungen ausgeschaltet.")
        val use = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { it in m.allProviders && m.isProviderEnabled(it) }
        val last = use.mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.elapsedRealtimeNanos }
        val fresh = last?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 60_000_000_000 }
        // Alle Quellen gleichzeitig fragen, die erste Antwort gewinnt (ohne Netzwerkortung bleibt nur GPS)
        val l = fresh ?: withTimeoutOrNull(30_000) { firstOf(use) { p -> one(m, p) } } ?: last?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 900_000_000_000 }
            ?: throw ApiException("Standort nicht gefunden. Im Freien klappt es meist besser, ebenso mit der Berechtigung „Genau“.")
        fun r(d: Double) = Math.round(d * 1000) / 1000.0
        return r(l.latitude) to r(l.longitude)
    }
    private suspend fun <T : Any> firstOf(keys: List<String>, f: suspend (String) -> T?): T? = coroutineScope {
        val done = CompletableDeferred<T?>(); val all = keys.map { k -> launch { f(k)?.let(done::complete) } }
        val end = launch { all.joinAll(); done.complete(null) }
        done.await().also { all.forEach { j -> j.cancel() }; end.cancel() }
    }
    @SuppressLint("MissingPermission")
    private suspend fun one(m: LocationManager, p: String): Location? = suspendCancellableCoroutine { c ->
        val s = CancellationSignal(); c.invokeOnCancellation { s.cancel() }
        try { m.getCurrentLocation(p, s, ctx.mainExecutor) { if (c.isActive) c.resume(it) } } catch (e: Exception) { if (c.isActive) c.resume(null) }
    }

    /** Stürzt die Kartenbibliothek beim Start wiederholt ab, wird sie ausgeschaltet statt die App unbenutzbar zu machen. */
    fun mapStarting(): Boolean {
        val n = prefs.getInt("map", 0); if (n >= 2) { prefs.edit().putInt("map", 0).commit(); settings { it.copy(showMap = false) }; return false }
        prefs.edit().putInt("map", n + 1).commit(); return true
    }
    fun mapOk() { if (prefs.getInt("map", 0) != 0) prefs.edit().putInt("map", 0).apply() }

    companion object { const val FAVS = "favs"; private const val FORMAT = "spritpreise-1" }
}
