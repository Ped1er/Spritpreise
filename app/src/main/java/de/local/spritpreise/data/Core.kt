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
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime
import java.util.UUID
import kotlin.coroutines.resume

@Serializable class PlaceCache(val at: Long, val lat: Double, val lng: Double, val radius: Int, val stations: List<Station>)
@Serializable private class Backup(val format: String, val data: AppData)

/** Ladezustand eines Orts oder der Favoriten */
data class Load(val busy: Boolean = false, val error: String? = null, /** Limit erreicht: automatischer Start zu diesem Zeitpunkt */ val waitUntil: Long = 0, val badKey: Boolean = false, /** Limit als Fehlerkarte zeigen, nicht nur in der Statuszeile */ val card: Boolean = false)

const val FRESH = 5 * 60_000L
const val MIN_GAP = 60_000L

/** Gesamter App-Zustand. Compose-Zustände werden nur auf dem Hauptthread geändert, Dateien nur auf [io]. */
class Core(private val ctx: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private val io = Dispatchers.IO.limitedParallelism(1)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dir = File(ctx.filesDir, "daten").apply { mkdirs() }
    private val prefs = ctx.getSharedPreferences("zugang", Context.MODE_PRIVATE)

    init {
        Api.gate = RateGate(MIN_GAP, prefs.getLong("abfrage", -1).takeIf { it >= 0 }) { t -> prefs.edit().putLong("abfrage", t ?: -1).apply() }
        scope.launch(io) { ctx.deleteDatabase("verlauf.db") } // Preisverlauf bis Version 1.1
    }

    var data by mutableStateOf(read("app", AppData.serializer()) ?: AppData()); private set
    var key by mutableStateOf(prefs.getString("key", "").orEmpty()); private set
    val demo get() = key == DEMO_KEY
    val official = mutableStateMapOf<String, Official>().apply { read("zeiten", serializer<Map<String, Official>>())?.let(::putAll) }
    val caches = mutableStateMapOf<String, PlaceCache>().apply { data.places.forEach { p -> read("ort_${p.id}", PlaceCache.serializer())?.let { put(p.id, it) } } }
    val loads = mutableStateMapOf<String, Load>()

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
        stopLoading()
        if (wasDemo != demo) { // erfundene Demo-Preise nie mit echten mischen
            caches.keys.toList().forEach(::dropCache)
            update { d -> d.copy(favs = d.favs.map { it.copy(e5 = null, e10 = null, diesel = null, at = 0) }) }
        }
        Refresh.schedule(ctx, this)
    }
    private fun stopLoading() { sync?.cancel(); sync = null; asks.clear(); wishes.clear(); cards.clear(); loads.clear(); checked = null }
    private fun dropCache(id: String) { caches.remove(id); scope.launch(io) { AtomicFile(File(dir, "ort_$id.json")).delete() } }

    // ---- Orte ----
    fun addPlace(name: String, lat: Double, lng: Double, radius: Int, gps: Boolean = false): Place {
        data.places.firstOrNull { if (gps) it.gps else !it.gps && distanceKm(it.lat, it.lng, lat, lng) < .05 }?.let { p -> update { it.copy(selected = p.id) }; return p }
        val p = Place(UUID.randomUUID().toString(), name, lat, lng, radius, gps)
        update { it.copy(places = if (gps) listOf(p) + it.places else it.places + p, selected = p.id) }; return p
    }
    fun changePlace(p: Place) { val old = data.places.firstOrNull { it.id == p.id } ?: return
        update { d -> d.copy(places = d.places.map { if (it.id == p.id) p else it }) }
        if (old.radius != p.radius) { asks[p.id] = System.currentTimeMillis(); wishes += p.id; limitCard(); start() } }
    fun removePlace(id: String) {
        asks.remove(id); wishes -= id; cards -= id; loads.remove(id); dropCache(id)
        update { d -> val i = d.places.indexOfFirst { it.id == id }; val l = d.places.filter { it.id != id }; d.copy(places = l, selected = if (d.selected == id) l.getOrNull(i.coerceIn(0, maxOf(0, l.size - 1)))?.id else d.selected) }
    }

    // ---- Abfragelimit ----
    /** Führt [block] aus; ist das Limit erreicht, meldet [onWait] den Zeitpunkt des nächsten Versuchs (true beim ersten Warten) und es geht dann von selbst weiter. Hat Vorrang vor [sync]. */
    suspend fun <T> patient(onWait: (Long, Boolean) -> Unit, block: suspend () -> T): T {
        var first = true
        while (true) try { return block() } catch (e: ApiException) {
            if (e.wait == 0L) throw e
            onWait(System.currentTimeMillis() + e.wait, first); first = false
            urgent++; try { delay(e.wait + 50) } finally { urgent-- }
        }
    }

    // ---- Preise aller Orte und Favoriten ----
    private var sync: Job? = null
    /** wartende Abfragen der Detailseite und Key-Prüfung */
    private var urgent = 0
    /** laufende Hintergrundabfragen (Widget, Preisalarm) */
    private var workers = 0
    private var visible = false; private var favsFirst = false
    /** Was geladen werden soll: Orts-ID oder [FAVS] und der Zeitpunkt, nach dem die Preise abgefragt sein müssen. In der Regel nur die gezeigte Ansicht. */
    private val asks = HashMap<String, Long>()
    /** davon vom Nutzer selbst ausgelöst: gilt nach einem kurzen Wechsel der Ansicht weiter */
    private val wishes = HashSet<String>()
    /** Hier zeigt eine Karte das erreichte Limit */
    private val cards = HashSet<String>()
    private val viewed get() = if (favsFirst) FAVS else shownPlace?.id
    /** zuletzt gewählter Ort, bleibt über Neustarts erhalten */
    private val shownPlace get() = data.places.firstOrNull { it.id == data.selected } ?: data.places.firstOrNull()

    /** App im Vordergrund? Nur dann werden Orte abgefragt. Drehen zählt nicht als erneutes Öffnen. */
    fun foreground(on: Boolean, rotating: Boolean = false) { visible = on; if (!on && !rotating) { checked = null; wishes.clear() } }
    /** Ort, der seit dem Öffnen der App oder dem letzten Ortswechsel schon automatisch geprüft wurde */
    private var checked: String? = null
    /** Ansicht geöffnet oder gewechselt: Automatisch lädt nur sie, einmal je Öffnen oder Ortswechsel und nur bei Preisen über 5 Minuten. */
    fun show(favs: Boolean) {
        favsFirst = favs; val v = viewed; only(v)
        if (v != null && v in wishes && v !in asks) { asks[v] = System.currentTimeMillis(); limitCard() }
        else if (v != null && data.settings.auto && (v == FAVS || v != checked)) {
            val now = System.currentTimeMillis()
            if (if (v == FAVS) data.favs.any { !fresh(it.at) } else shownPlace!!.let { stale(it) }) { asks[v] = maxOf(asks[v] ?: 0, if (v == FAVS && data.favs.size <= 10) now else now - FRESH); // bis zehn Favoriten kosten zusammen nur eine Anfrage
                if (caches[v] == null && v != FAVS) limitCard() }
            if (v != FAVS) checked = v
        }
        start()
    }
    /** Wartende Abfragen anderer Ansichten verwerfen; [checked] vergessen, damit der Ort bei der Rückkehr wieder an die Reihe kommt */
    private fun only(v: String?) { asks.keys.filter { it != v && !(it == FAVS && workers > 0) }.forEach { asks.remove(it); cards -= it; if (it == checked) checked = null } }
    /** Nutzer hat einen Ort hinzugefügt oder ausgewählt, zu dem es noch keine Preise gibt */
    fun want(id: String) { if (caches[id] == null) { asks[id] = System.currentTimeMillis(); wishes += id; if (Api.gate.peek(SystemClock.elapsedRealtime()) > 0) cards += id }; start() }
    /** Aktualisieren-Knopf: lädt die gezeigte Ansicht */
    fun refresh() { val v = viewed ?: return; if (loads[v]?.busy == true) return; asks[v] = System.currentTimeMillis(); wishes += v; limitCard(); start() }
    /** Favoriten im Hintergrund, true bei Erfolg */
    suspend fun refreshFavs(): Boolean = withContext(Dispatchers.Main.immediate) {
        asks[FAVS] = maxOf(asks[FAVS] ?: 0, System.currentTimeMillis() - MIN_GAP); workers++
        try { start(); sync?.join() } finally { workers-- }
        asks[FAVS] == null && loads[FAVS]?.error == null
    }
    private fun limitCard() { val v = viewed; if (v != null && Api.gate.peek(SystemClock.elapsedRealtime()) > 0) cards += v }
    /** Karte schließen; eine wartende Abfrage läuft weiter. Ein Fehler betrifft alles, was mit abgefragt werden sollte. */
    fun dismiss(id: String) { cards -= id; val l = loads[id] ?: return; if (l.waitUntil > 0) loads[id] = l.copy(card = false) else if (l.error != null) loads.keys.filter { loads[it]?.error == l.error }.forEach(loads::remove) }

    private fun fresh(at: Long) = System.currentTimeMillis() - at in 0 until FRESH
    private fun moved(c: PlaceCache, p: Place) = c.radius != p.radius || distanceKm(c.lat, c.lng, p.lat, p.lng) > .3
    private fun stale(p: Place) = caches[p.id].let { it == null || moved(it, p) || !fresh(it.at) }
    private fun duePlaces(): List<Place> = if (!visible) emptyList() else data.places.filter { p -> val ask = asks[p.id]; val c = caches[p.id]; ask != null && (c == null || moved(c, p) || c.at <= ask || c.at > System.currentTimeMillis()) }.sortedBy { it.id != shownPlace?.id }
    private fun dueFavs(): List<Station> { val ask = asks[FAVS] ?: return emptyList(); return data.favs.filter { it.at <= ask || it.at > System.currentTimeMillis() }.sortedBy { it.at } }

    /** Was ansteht, wird bei jedem Aufruf neu bestimmt: Ortswechsel und inzwischen Geladenes zählen sofort. */
    private fun start() {
        if (key.isBlank()) return
        if (sync?.isActive == true) { if (pausedUntil > 0) announce(steps(), pausedUntil)
            // Neuer Wunsch, während noch eine Anfrage läuft: Entweder liefert sie ihn mit oder er ist eine Minute später dran
            running?.let { r -> asks.keys.forEach { id -> loads[id] = if (id in r.places || id == FAVS && r.favs.isNotEmpty()) Load(busy = true) else Load(waitUntil = System.currentTimeMillis() + MIN_GAP + 1000, card = id in cards) } }
            return }
        sync = scope.launch { try { run() } finally { if (sync === coroutineContext[Job] || sync == null) idle() } }
    }
    /** Favoriten, die eine Umkreissuche nicht mehr geliefert hat */
    private val missing = HashSet<String>()
    /** Veraltetes in der Nähe kommt ohne zusätzliche Anfrage mit; der eigene Standort nicht, weil er erst bestimmt werden müsste */
    private fun steps(): List<Step> { val p = duePlaces(); val f = dueFavs(); if (!visible) return plan(p, f, true, missing)
        return plan(p, f, favsFirst, missing, data.places.filter { it !in p && !it.gps && stale(it) }, data.favs.filter { it !in f && !fresh(it.at) }) }
    /** Ende der laufenden Wartezeit, 0 = es wird nicht gewartet */
    private var pausedUntil = 0L
    private var running: Step? = null

    private suspend fun run() = coroutineScope {
        var located = false; var locating: Job? = null; var hint: Pair<String, String>? = null
        suspend fun position(id: String): Boolean = try { val (a, b) = locate(); data.places.firstOrNull { it.id == id }?.let { if (viewed == id && distanceKm(it.lat, it.lng, a, b) > .3) asks[id] = System.currentTimeMillis() }; update { d -> d.copy(places = d.places.map { if (it.id == id) it.copy(lat = a, lng = b) else it }) }; true } catch (e: ApiException) { if (visible && shownPlace?.id == id) hint = id to "${e.message} Gezeigt wird die Umgebung der letzten bekannten Position."; false }
        missing.clear()
        while (true) {
            // Eigenen Standort einmal je Durchlauf bestimmen; ein Ortswechsel beendet das Warten darauf
            val gps = duePlaces().firstOrNull { it.gps }
            if (gps != null && !located) { located = true; locating = launch { position(gps.id) } }
            if (gps != null && locating?.isActive == true && viewed == gps.id) { announce(steps(), 0); withTimeoutOrNull(1000) { locating.join() }; continue }
            val steps = steps()
            if (steps.isEmpty()) { done(); break }
            val wait = Api.gate.peek(SystemClock.elapsedRealtime())
            if (wait > 0 || urgent > 0) {
                pausedUntil = System.currentTimeMillis() + maxOf(wait, 300); announce(steps, pausedUntil)
                try { delay(maxOf(wait, 300) + 100) } finally { pausedUntil = 0 }
                if (!visible && workers == 0) break
                continue
            }
            announce(steps, 0)
            running = steps[0]; try { fetch(steps[0]) } catch (e: ApiException) {
                if (e.wait > 0) continue
                // Nicht wiederholen, der nächste Anlass startet neu. Was inzwischen zusätzlich verlangt wurde, kommt noch dran.
                asks.keys.filter { it in steps[0].places || it == FAVS && steps[0].favs.isNotEmpty() }.forEach { asks.remove(it); wishes -= it; cards -= it; loads[it] = Load(error = e.message, badKey = e.badKey) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { viewed?.let { loads[it] = Load(error = "Unerwarteter Fehler: ${e.message}") }; asks.clear(); wishes.clear(); cards.clear(); break } finally { running = null }
            hint?.let { (id, t) -> if (caches[id] != null && loads[id]?.busy != true && duePlaces().none { it.id == id }) { loads[id] = Load(error = t); hint = null } }
        }
        locating?.cancel()
        hint?.let { (id, t) -> if (loads[id]?.error == null && caches[id] != null) loads[id] = Load(error = t) }
    }
    /** Nichts mehr unterwegs: Warteanzeigen entfernen, Fehler bleiben stehen */
    private fun idle() { pausedUntil = 0; loads.keys.filter { loads[it]?.error == null }.forEach(loads::remove) }

    /** Ladezustand für alles Anstehende: Schritt n ist n Minuten nach dem ersten dran. [until] 0 = der erste Schritt läuft jetzt. */
    private fun announce(steps: List<Step>, until: Long) {
        val new = HashMap<String, Load>()
        steps.forEachIndexed { n, s -> (s.places + if (s.favs.isEmpty()) emptySet() else setOf(FAVS)).forEach { id -> if (id in asks)
            // Bei mehreren Schritten zählt für die Favoriten der letzte, weil erst dann alle aktuell sind
            new[id] = if (until == 0L && n == 0) Load(busy = true) else Load(waitUntil = (if (until == 0L) System.currentTimeMillis() else until) + n * (MIN_GAP + 1000), card = id in cards) } }
        loads.keys.filter { it !in new && loads[it]?.error == null }.forEach { loads.remove(it); cards -= it }
        new.forEach { (id, l) -> if (loads[id] != l) loads[id] = l }
    }

    private suspend fun fetch(s: Step) {
        if (s.radius == null) { fetchPrices(s.favs.toList()); done(); return }
        val k = key; val list = Api.list(k, s.lat, s.lng, s.radius); if (key != k) return
        val now = System.currentTimeMillis()
        // Auch Orte übernehmen, die nur nebenbei vollständig im Kreis liegen
        for (p in data.places) if (s.covers(p) && (!p.gps || p.id in s.places)) {
            val c = PlaceCache(now, p.lat, p.lng, p.radius, list.filter { distanceKm(p.lat, p.lng, it.lat, it.lng) <= p.radius }.sortedBy { distanceKm(p.lat, p.lng, it.lat, it.lng) })
            caches[p.id] = c; write("ort_${p.id}", PlaceCache.serializer(), c); loads.remove(p.id); wishes -= p.id }
        val new = list.associateBy { it.id }; missing += s.favs - new.keys
        update { d -> d.copy(favs = d.favs.map { f -> new[f.id] ?: f }) }
        done(); observed(list)
    }
    /** Erfüllte Wünsche streichen */
    private fun done() {
        val p = duePlaces().mapTo(HashSet()) { it.id }; val f = dueFavs().isNotEmpty()
        if (!f && loads[FAVS]?.error != null) loads.remove(FAVS)
        (asks.keys + cards).toSet().filter { if (it == FAVS) !f else visible && it !in p }.forEach { asks.remove(it); wishes -= it; cards -= it }
    }

    /** Alarme mit neuen Preisen prüfen */
    internal fun observed(list: List<Station>) {
        if (demo) return
        if (!mayNotify(ctx)) return // sonst wäre der Alarm verbraucht, ohne dass jemand ihn sieht
        val now = LocalDateTime.now(BERLIN); val hits = mutableListOf<Pair<Station, Alarm>>(); val by = list.associateBy { it.id }
        update { d -> d.copy(alarms = d.alarms.mapValues { (id, a) -> val s = by[id]?.takeIf { it.isOpen && d.hours[id]?.at(now)?.open != false } ?: return@mapValues a; val (n, hit) = a.check(s.price(a.fuel)); if (hit) hits += s to a; n }) }
        hits.forEach { (s, a) -> notifyAlarm(ctx, s, a, data.name(s)) }
    }

    // ---- Favoriten ----
    fun isFav(id: String) = data.favs.any { it.id == id }
    fun toggleFav(s: Station) = update { d -> if (d.favs.any { it.id == s.id }) d.copy(favs = d.favs.filter { it.id != s.id }, alarms = d.alarms - s.id) else d.copy(favs = d.favs + s) }
    fun setAlarm(s: Station, a: Alarm?) = update { d -> d.copy(alarms = if (a == null) d.alarms - s.id else d.alarms + (s.id to a), favs = if (a != null && d.favs.none { it.id == s.id }) d.favs + s else d.favs) }

    /** Aktualisiert Preise und bei Bedarf Öffnungszeiten für die Detailseite, immer mit einer einzigen Abfrage. Wartet beim Limit, bis der Aufrufer abbricht. */
    suspend fun refreshStation(id: String, user: Boolean, onLoad: () -> Unit, onWait: (Long, Boolean) -> Unit) {
        val asked = System.currentTimeMillis()
        patient(onWait) {
            val now = System.currentTimeMillis(); val hours = official[id]?.let { now - it.at in 0 until 30 * DAY } != true; val s = station(id)
            // Beim Warten kann eine andere Abfrage alles schon geliefert haben
            if (s != null && key.isNotBlank() && (hours || if (user) s.at <= asked else data.settings.auto && now - s.at !in 0 until FRESH)) { onLoad(); scope.async { if (hours) loadDetail(id) else fetchPrices(listOf(id)) }.await() }
        }
    }
    private suspend fun loadDetail(id: String) {
        val k = key; val (o, p) = Api.detail(k, id); if (key != k) return
        official[id] = o; write("zeiten", serializer<Map<String, Official>>(), official.toMap()); if (p != null) merge(listOf(id), mapOf(id to p))
    }
    /** höchstens zehn Tankstellen */
    private suspend fun fetchPrices(ids: List<String>) { val k = key; val p = Api.prices(k, ids); if (key == k) merge(ids, p) } // Key inzwischen gewechselt: Demo und echt nicht mischen

    private fun merge(ids: List<String>, p: Map<String, PriceInfo>) {
        val now = System.currentTimeMillis()
        fun merge(s: Station): Station { if (s.id !in ids) return s; val i = p[s.id]
            return if (i?.open == true) s.copy(e5 = i.e5, e10 = i.e10, diesel = i.diesel, isOpen = true, at = now) else if (i?.keep == true) s.copy(isOpen = false, at = now) else s.copy(e5 = null, e10 = null, diesel = null, isOpen = false, at = now) }
        val seen = ids.mapNotNull { station(it)?.let(::merge) }
        update { d -> d.copy(favs = d.favs.map(::merge)) }
        caches.toMap().forEach { (id, c) -> if (c.stations.any { it.id in ids }) caches[id] = PlaceCache(c.at, c.lat, c.lng, c.radius, c.stations.map(::merge)) }
        observed(seen)
    }

    /** jüngster bekannter Stand einer Tankstelle */
    fun station(id: String): Station? = (caches.values.flatMap { it.stations } + data.favs).filter { it.id == id }.maxByOrNull { it.at }


    // ---- Sicherung (bewusst ohne API-Key) ----
    suspend fun backup(): String { val d = data; return withContext(io) { json.encodeToString(Backup.serializer(), Backup(FORMAT, d)) } }
    suspend fun restore(text: String) = scope.async { load(text) }.await()
    private suspend fun load(text: String) {
        val b = withContext(Dispatchers.Default) { runCatching { json.decodeFromString(Backup.serializer(), text) }.getOrNull()?.takeIf { it.format == FORMAT && valid(it.data) } }
            ?: throw ApiException("Das ist keine Spritpreise-Sicherung.")
        stopLoading(); caches.keys.toList().forEach(::dropCache)
        // Preise neu abfragen statt alte (oder Demo-)Preise als aktuell zu zeigen
        update { b.data.copy(webs = b.data.webs.filterValues { webAddress(it) == it }, favs = b.data.favs.map { it.copy(e5 = null, e10 = null, diesel = null, isOpen = false, at = 0) }) }; Refresh.schedule(ctx, this)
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
