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
import androidx.core.location.LocationManagerCompat
import java.time.LocalDateTime
import java.util.UUID
import kotlin.coroutines.resume

@Serializable class PlaceCache(val at: Long, val lat: Double, val lng: Double, val radius: Int, val stations: List<Station>)
/** nur die Kennung einer Sicherung */
@Serializable private class Format(val format: String = "")
@Serializable private class Backup(val format: String, val data: AppData)

/** Ladezustand eines Orts oder der Favoriten */
data class Load(val busy: Boolean = false, val error: String? = null, /** Limit erreicht: automatischer Start zu diesem Zeitpunkt */ val waitUntil: Long = 0, val badKey: Boolean = false, /** Limit als Karte zeigen, nicht nur in der Statuszeile */ val card: Boolean = false)

const val FRESH = 5 * 60_000L
/** Dieselbe Ansicht lädt frühestens nach dieser Zeit erneut */
const val MIN_GAP = 60_000L
/** So lange gelten Ausnahmen von den Öffnungszeiten aus der Einzelabfrage */
const val EXTRAS = 7 * DAY

/** Gesamter App-Zustand. Compose-Zustände werden nur auf dem Hauptthread geändert, Dateien nur auf [io]. */
class Core(private val ctx: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private val io = Dispatchers.IO.limitedParallelism(1)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dir = File(ctx.filesDir, "daten").apply { mkdirs() }
    private val prefs = ctx.getSharedPreferences("zugang", Context.MODE_PRIVATE)

    init {
        Api.gate = RateGate(prefs.getString("abfragen", "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }) { l -> prefs.edit().putString("abfragen", l.joinToString(",")).apply() }
        scope.launch(io) { ctx.deleteDatabase("verlauf.db") } // Preisverlauf bis Version 1.1
    }

    val photos = Photos(ctx)
    /** Die letzte Änderung ließ sich nicht speichern, z. B. weil der Speicher voll ist */
    var unsaved by mutableStateOf(false); private set
    /** Die gespeicherten Daten waren unlesbar; eine Kopie bleibt liegen, bevor neue sie ersetzen */
    var damaged by mutableStateOf(false); private set
    fun seen(text: Int) { if (text == S.unsaved) unsaved = false else damaged = false }
    var data by mutableStateOf(read("app", AppData.serializer()) ?: AppData().also { val f = File(dir, "app.json"); if (f.exists()) { damaged = true; runCatching { f.copyTo(File(dir, "app.defekt.json"), true) } } }); private set
    /** wie [damaged], gilt aber auch nach einem Neustart, bis eine Sicherung eingelesen oder die Anzahl der Stände neu bestätigt ist: Bis dahin gelten nur die Vorgaben, und danach darf kein alter Stand gelöscht werden */
    var broken by mutableStateOf(prefs.getBoolean("defekt", false)); private set
    fun broken(on: Boolean) { broken = on; prefs.edit().putBoolean("defekt", on).apply() }
    init { if (damaged) broken(true) }
    init { Api.gate.strict = data.settings.strict }
    val backups = Backups(ctx, this)
    init { scope.launch(io) { val used = data.photos; if (!damaged && !File(dir, "app.defekt.json").exists()) photos.tidy(used) }; scope.launch { runCatching { backups.check() } } }
    /** Der gespeicherte API-Key ließ sich nicht mehr entschlüsseln und muss neu eingetragen werden */
    var keyLost by mutableStateOf(false); private set
    /** Der Keystore dieses Geräts versagt ganz: Der Key liegt unverschlüsselt, die Einstellungen sagen es */
    var keyBare by mutableStateOf(false); private set
    var key by mutableStateOf(readKey()); private set
    /** Bis 1.10 stand er unverschlüsselt da; so bleibt es nur, wenn der Keystore des Geräts versagt */
    private fun readKey(): String { prefs.getString("key", null)?.let { k -> storeKey(k); return k }; val s = prefs.getString("schluessel", null) ?: return ""; return Vault.open(s)?.toString(Charsets.UTF_8) ?: "".also { keyLost = true } }
    private fun storeKey(k: String, repair: Boolean = false) { val s = if (k.isEmpty()) null else Vault.close(k.toByteArray()) ?: if (repair && Vault.repair()) Vault.close(k.toByteArray()) else null; keyBare = k.isNotEmpty() && s == null; prefs.edit().apply { if (s != null) { putString("schluessel", s); remove("key") } else { remove("schluessel"); if (k.isEmpty()) remove("key") else putString("key", k) } }.apply() }
    /** Der Keystore antwortet manchmal erst später wieder: beim Öffnen der App und im Hintergrund erneut versuchen */
    fun retryKey(): Boolean { if (!keyLost || key.isNotBlank()) return false; keyLost = false; val k = readKey(); if (k.isEmpty()) return false; key = k; Refresh.schedule(ctx, this); return true }
    /** Der Keystore hat einen neuen Schlüssel bekommen */
    internal fun resealKey() { if (key.isNotBlank()) storeKey(key) }
    val demo get() = key == DEMO_KEY
    /** Der Key wurde ungeprüft übernommen, etwa ohne Internet: [prove] holt die Prüfung nach */
    var keyOpen by mutableStateOf(prefs.getBoolean("key_offen", key.isNotBlank() && !demo) /* bis 1.11 nicht vermerkt: einmal nachprüfen */); private set
    /** Der Server hat den Key abgelehnt */
    var keyBad by mutableStateOf(prefs.getBoolean("key_falsch", false)); private set
    private fun judge(open: Boolean, bad: Boolean) { if (open == keyOpen && bad == keyBad && prefs.contains("key_offen")) return; keyOpen = open; keyBad = bad; prefs.edit().putBoolean("key_offen", open).putBoolean("key_falsch", bad).apply() }
    init { Api.verdict = { k, ok -> scope.launch { if (k == key) judge(false, !ok) } } }
    private var proof: Job? = null
    /** Prüft einen ungeprüften Key einmal, sobald das Limit nebenbei eine Anfrage übrig lässt */
    private fun prove() { if (!keyOpen || demo || proof?.isActive == true) return; val k = key
        proof = scope.launch { while (visible && keyOpen && key == k) { val w = Api.gate.peek(SystemClock.elapsedRealtime(), Rate.SPARE)
            if (w > 0 || sync?.isActive == true || urgent > 0) delay(maxOf(w, 1000)) else { try { Api.prices(k, listOf("474e5046-deaf-4f9b-9a32-9797b778f047"), Rate.SPARE) } catch (e: ApiException) { if (e.wait > 0) continue }; break } } } }
    val official = mutableStateMapOf<String, Official>().apply { read("zeiten", serializer<Map<String, Official>>())?.let(::putAll) }
    val caches = mutableStateMapOf<String, PlaceCache>().apply { data.places.forEach { p -> read("ort_${p.id}", PlaceCache.serializer())?.let { put(p.id, it) } } }
    val loads = mutableStateMapOf<String, Load>()
    /** Orte der Orts-Widgets nach Widget-Nummer */
    val widgets = mutableStateMapOf<Int, String>().apply { prefs.all.forEach { (k, v) -> if (k.startsWith("widget_") && v is String) k.removePrefix("widget_").toIntOrNull()?.let { put(it, v) } } }
    /** Kraftstoff je Widget-Nummer; ohne Eintrag gilt der Standard der App */
    val widgetFuels = mutableStateMapOf<Int, Fuel>().apply { prefs.all.forEach { (k, v) -> if (k.startsWith("kraftstoff_")) k.removePrefix("kraftstoff_").toIntOrNull()?.let { n -> Fuel.entries.firstOrNull { it.name == v }?.let { put(n, it) } } } }
    /** [place] null: Favoriten-Widget oder entfernt */
    fun setWidget(id: Int, place: String?, fuel: Fuel?) {
        if (place == null) widgets.remove(id) else widgets[id] = place; if (fuel == null) widgetFuels.remove(id) else widgetFuels[id] = fuel
        prefs.edit().apply { if (place == null) remove("widget_$id") else putString("widget_$id", place); if (fuel == null) remove("kraftstoff_$id") else putString("kraftstoff_$id", fuel.name) }.apply(); Refresh.schedule(ctx, this)
    }

    // ---- Kraftstoff und Fahrzeug ----
    /** vorübergehend gewählter Kraftstoff, null = Standard */
    private var picked by mutableStateOf<Fuel?>(null)
    val fuel get() = picked ?: data.fuel
    fun pick(f: Fuel) { picked = f }
    /** Kurze Meldung, die im Bildschirm erscheinen soll */
    var notice by mutableStateOf<String?>(null)
    /** Hinweis auf gesperrte Benachrichtigungen geschlossen, gilt bis zum nächsten Start */
    var muteSeen by mutableStateOf(false)
    /** Laufende Prüfung einer Eingabe; liegt hier, damit Drehen sie nicht abbricht */
    class Check { var busy by mutableStateOf(false); private set
        var err by mutableStateOf<String?>(null); var until by mutableLongStateOf(0); private var job: Job? = null
        fun run(scope: CoroutineScope, f: suspend () -> Unit) { if (busy) return; busy = true; err = null
            job = own(scope) { me -> try { f() } finally { if (job === me) { busy = false; until = 0 } } }; job?.start() }
        fun stop() { job?.cancel(); job = null; busy = false; until = 0; err = null } }
    val check = Check()
    /** Ortung für einen neuen Ort oder Startpunkt; [spot] ist das noch nicht verwendete Ergebnis */
    val fix = Check(); var fixed by mutableStateOf<Pair<Double, Double>?>(null)
    fun fix() { fixed = null; fix.run(scope) { try { fixed = locate() } catch (e: ApiException) { fix.err = e.message } } }
    /** Einstellungen, wie sie gerade gelten: mit dem gezeigten Kraftstoff und den Werten des Fahrzeugs */
    val view get() = data.settings.let { it.copy(fuel = fuel, liters = data.liters, consumption = data.per100, sort = if (it.sort == Sort.TOTAL && origin(shownPlace) == null) Sort.PRICE else it.sort) }
    fun origin(p: Place?) = data.origin(p, mayLocate())
    /** Position für die Anfahrt erneuern; misslingt es, gilt die letzte bekannte */
    suspend fun relocate() { val (a, b) = locate(); settings { if (it.origin?.gps == false) it else it.copy(origin = Origin("", a, b, true)) } }
    /** Verlassen der App (elapsedRealtime), 0 = im Vordergrund */
    private var left = 0L
    /** Beim ersten Einschalten entsteht ein Fahrzeug aus den bisherigen Werten */
    fun useVehicles(on: Boolean) = update { d -> d.copy(settings = d.settings.copy(vehicles = on), vehicles = if (on && d.vehicles.isEmpty()) listOf(Vehicle(UUID.randomUUID().toString(), tr(S.car_mine), d.settings.fuel, d.settings.liters, d.settings.consumption)) else d.vehicles) }
    fun addVehicle(): String { val id = UUID.randomUUID().toString(); update { d -> d.copy(vehicles = d.vehicles + Vehicle(id, generateSequence(d.vehicles.size + 1) { it + 1 }.map { tr(S.car_n, it) }.first { n -> d.vehicles.none { it.name == n } }, d.fuel, d.liters, Math.round(d.per100 * 10) / 10.0)) }; return id }
    /** Ausdrückliche Wahl beendet auch das vorübergehende Umschalten */
    fun selectVehicle(id: String) { picked = null; update { it.copy(vehicle = id) } }
    fun standard(f: Fuel) { picked = null; settings { it.copy(fuel = f) } }
    fun changeVehicle(id: String, f: (Vehicle) -> Vehicle) = update { d -> d.copy(vehicles = d.vehicles.map { if (it.id == id) f(it) else it }) }
    /** Ohne Fahrzeug gelten wieder die einfachen Werte */
    fun removeVehicle(id: String) = update { d -> val l = d.vehicles.filter { it.id != id }; d.copy(vehicles = l, vehicle = d.vehicle.takeIf { it != id }, settings = if (l.isEmpty()) d.settings.copy(vehicles = false) else d.settings) }

    // ---- Ausgeblendete Tankstellen ----
    fun hide(s: Station) = update { d -> if (d.hides(s.id)) d else d.copy(hidden = d.hidden + Hidden(s.id, d.name(s), s.address)) }
    fun unhide(id: String) = update { d -> d.copy(hidden = d.hidden.filter { it.id != id }) }
    /** Durchschnitt der geöffneten Tankstellen in der Umgebung von [s]; null, wenn es keinen Vergleich gibt */
    fun meanAround(s: Station, fuel: Fuel): Int? = average(pricesAround(s, fuel))
    /** Preise der geöffneten Tankstellen in der Umgebung von [s], sofern etwa gleich alt; leer, wenn es keinen Vergleich gibt */
    fun pricesAround(s: Station, fuel: Fuel): List<Int> { val now = LocalDateTime.now(BERLIN); val ms = System.currentTimeMillis()
        val c = (listOfNotNull(shownPlace?.let { caches[it.id] }) + caches.values).firstOrNull { c -> kotlin.math.abs(c.at - s.at) < HOUR / 2 && c.stations.any { it.id == s.id } } ?: return emptyList()
        return c.stations.filter { !data.hides(it.id) && openInfo(it, data.hours[it.id], official[it.id], now, ms).open }.mapNotNull { it.price(fuel) }.takeIf { it.size > 1 }.orEmpty() }
    /** Orte, die auch im Hintergrund aktuell bleiben sollen: mit Alarm oder Widget */
    private fun watched() = data.places.map { it.id }.filter { it in data.placeAlarms || it in widgets.values }
    /** Gibt es im Hintergrund etwas zu tun? */
    val watching get() = data.favs.isNotEmpty() || watched().isNotEmpty()

    private fun <T> read(name: String, s: KSerializer<T>): T? = runCatching { json.decodeFromString(s, AtomicFile(File(dir, "$name.json")).readFully().decodeToString()) }.getOrNull()
    private fun <T> write(name: String, s: KSerializer<T>, v: T) { scope.launch(io) { save(name, s, v) } }
    private fun <T> save(name: String, s: KSerializer<T>, v: T) {
        val f = AtomicFile(File(dir, "$name.json")); val bytes = json.encodeToString(s, v).toByteArray()
        val ok = runCatching { val o = f.startWrite(); try { o.write(bytes); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o); throw e } }.isSuccess; if (name == "app") unsaved = !ok
    }

    fun update(f: (AppData) -> AppData) {
        val old = data; val new = f(old); if (new == old) return
        data = new; write("app", AppData.serializer(), new); backups.changed(old, new)
        if (new.fuel != old.fuel || new.car?.id != old.car?.id) picked = null
        publishShortcuts(ctx, new)
        if (new.settings.strict != old.settings.strict) { Api.gate.strict = new.settings.strict; forced.clear(); start() } // Wartezeiten neu berechnen
        if (old.settings.auto && !new.settings.auto) { asks.keys.filter { it !in wishes && it !in watch && !(it == FAVS && workers > 0) }.forEach(asks::remove); if (pausedUntil > 0) wake.trySend(Unit) }
        if (new.settings.background != old.settings.background || new.favs.isEmpty() != old.favs.isEmpty() || new.placeAlarms.keys != old.placeAlarms.keys || new.places.size != old.places.size) Refresh.schedule(ctx, this)
        if (new.favs != old.favs || new.names != old.names || new.settings != old.settings || new.fuel != old.fuel || new.hours != old.hours || widgets.isNotEmpty() && (new.places != old.places || new.hidden != old.hidden)) scope.launch { runCatching { refreshWidget(ctx) } }
    }
    fun settings(f: (Settings) -> Settings) = update { it.copy(settings = f(it.settings)) }

    /** [sure]: Der Server hat den Key schon angenommen */
    fun changeKey(k: String, sure: Boolean = true) {
        val wasDemo = demo; key = k.trim(); storeKey(key, true); keyLost = false; judge(!sure, false)
        stopLoading()
        if (wasDemo != demo) { // erfundene Demo-Preise nie mit echten mischen
            nearby.clear(); scans.clear(); caches.keys.toList().forEach(::dropCache); if (widgets.isNotEmpty()) scope.launch { runCatching { refreshWidget(ctx) } }
            update { d -> d.copy(favs = d.favs.map { it.copy(e5 = null, e10 = null, diesel = null, isOpen = false, at = 0, changes = emptyMap()) }) }
        }
        Refresh.schedule(ctx, this)
    }
    private fun stopLoading() { sync?.cancel(); sync = null; asks.clear(); wishes.clear(); cards.clear(); carded.clear(); forced.clear(); loads.clear(); checked = null; failed = 0 }
    private fun dropCache(id: String) { caches.remove(id); scope.launch(io) { AtomicFile(File(dir, "ort_$id.json")).delete() } }

    // ---- Orte ----
    fun addPlace(name: String, lat: Double, lng: Double, radius: Int, gps: Boolean = false): Place {
        data.places.firstOrNull { if (gps) it.gps else !it.gps && distanceKm(it.lat, it.lng, lat, lng) < .05 }?.let { p -> update { it.copy(selected = p.id) }; return p }
        val p = Place(UUID.randomUUID().toString(), name, lat, lng, radius, gps)
        update { it.copy(places = if (gps) listOf(p) + it.places else it.places + p, selected = p.id) }; return p
    }
    fun changePlace(p: Place) { val old = data.places.firstOrNull { it.id == p.id } ?: return
        update { d -> d.copy(places = d.places.map { if (it.id == p.id) p else it }) }
        if (old.radius != p.radius) { ask(p.id, System.currentTimeMillis()); wish(p.id); limitCard(); start() } }
    fun removePlace(id: String) {
        asks.remove(id); wishes -= id; cards -= id; forced -= id; loads.remove(id); dropCache(id)
        update { d -> val i = d.places.indexOfFirst { it.id == id }; val l = d.places.filter { it.id != id }; d.copy(places = l, placeAlarms = d.placeAlarms - id, selected = if (d.selected == id) l.getOrNull(i.coerceIn(0, maxOf(0, l.size - 1)))?.id else d.selected) }
    }

    // ---- Abfragelimit ----
    /** Führt [block] aus; ist das Limit erreicht, meldet [onWait] den Zeitpunkt des nächsten Versuchs (true beim ersten Warten) und es geht dann von selbst weiter. Hat Vorrang vor [sync]. */
    suspend fun <T> patient(onWait: (Long, Boolean) -> Unit, block: suspend () -> T): T {
        var first = true
        while (true) try { return block() } catch (e: ApiException) {
            if (e.wait == 0L) throw e
            onWait(System.currentTimeMillis() + e.wait, first); first = false
            // Nur bei erschöpftem Limit hat dies Vorrang; wer bloß auf dieselbe Tankstelle wartet, hält niemanden auf
            val full = Api.gate.peek(SystemClock.elapsedRealtime(), Rate.QUICK) > 0
            if (full) urgent++; try { delay(e.wait + 50) } finally { if (full) urgent-- }
        }
    }

    // ---- Preise aller Orte und Favoriten ----
    private var sync: Job? = null
    /** wartende Abfragen der Detailseite und Key-Prüfung */
    private var urgent = 0
    /** laufende Hintergrundabfragen (Widget, Preisalarm) */
    private var workers = 0
    private var front: Any? = null; private var visible = false; private var favsFirst = false
    /** Was geladen werden soll: Orts-ID oder [FAVS] und der Zeitpunkt, nach dem die Preise abgefragt sein müssen. In der Regel nur die gezeigte Ansicht. */
    private val asks = HashMap<String, Long>()
    /** davon vom Nutzer selbst ausgelöst und wann: gilt nach einem kurzen Wechsel der Ansicht weiter, solange dort alte Preise stehen */
    private val wishes = HashMap<String, Long>()
    /** Hier zeigt eine Karte das erreichte Limit */
    private val cards = HashSet<String>()
    /** Hier hat der Nutzer das Limit für die nächste Anfrage übergangen */
    private val forced = HashSet<String>()
    /** Nur vom Hintergrund verlangt: strikt im Minutentakt, auch wenn die Ansicht gerade offen ist */
    private val calm = HashSet<String>()
    private fun ask(id: String, t: Long) { asks[id] = t; calm -= id }
    private fun wish(id: String) { wishes[id] = System.currentTimeMillis() }
    /** Orte für Alarme und Widgets im Hintergrund */
    private val watch = HashSet<String>()
    private val viewed get() = if (favsFirst) FAVS else shownPlace?.id
    /** zuletzt gewählter Ort, bleibt über Neustarts erhalten */
    private val shownPlace get() = data.places.firstOrNull { it.id == data.selected } ?: data.places.firstOrNull()

    /** App im Vordergrund? Nur dann werden Orte abgefragt. Drehen zählt nicht als erneutes Öffnen. */
    fun foreground(on: Boolean, rotating: Boolean = false, /** das meldende Fenster */ who: Any = this) { if (on) front = who else if (front !== who) return /* ein schon ersetztes Fenster meldet sich verspätet ab */ else front = null; visible = on; if (!rotating) backups.schedule(!on)
        // Nach längerer Pause beginnt die App wieder mit dem eigenen Kraftstoff
        if (on) { if (left > 0 && SystemClock.elapsedRealtime() - left > HOUR / 4) picked = null; left = 0 } else if (!rotating) left = SystemClock.elapsedRealtime()
        if (on && data.settings.widgets != Backdrop.FULL) scope.launch { runCatching { refreshWidget(ctx) } }; if (!on && !rotating) { checked = null; carded.clear(); forced.clear()
            // Was noch wartet, verfällt; sonst lüde es Stunden später beim nächsten Öffnen oder drängte sich im Hintergrund vor
            asks.keys.filter { it !in watch && !(it == FAVS && workers > 0) }.forEach(asks::remove); wishes.clear(); cards.clear(); if (pausedUntil > 0) wake.trySend(Unit) } }
    /** Ort, der seit dem Öffnen der App oder dem letzten Ortswechsel schon automatisch geprüft wurde */
    private var checked: String? = null
    /** Hier zeigte sich die Karte zum Limit schon ohne Zutun des Nutzers, geschlossen bleibt sie geschlossen */
    private val carded = HashSet<String>()
    /** Ansicht geöffnet oder gewechselt: Automatisch lädt nur sie, einmal je Öffnen oder Ortswechsel und nur bei Preisen über 5 Minuten. */
    fun show(favs: Boolean) {
        favsFirst = favs; val v = viewed; only(v); val now = System.currentTimeMillis()
        val old = if (v == FAVS) data.favs.any { !fresh(it.at) } else shownPlace?.let(::stale) == true
        // Ein verworfener Wunsch lebt nur kurz und nur dann wieder auf, wenn die Preise nicht mehr gelten, sonst lüde jede Rückkehr neu
        if (v != null && v !in asks && (!old || now - (wishes[v] ?: 0) !in 0 until FRESH)) wishes -= v
        fun card() { if (v != FAVS && caches[v] == null && carded.add(v!!)) limitCard() }
        if (v != null && v in wishes && v !in asks) { ask(v, now); card() }
        else if (v != null && data.settings.auto && (if (v == FAVS) now - failed !in 0 until MIN_GAP /* nach einem Fehler nicht sofort nachlegen */ else v != checked)) {
            if (old) { ask(v, maxOf(asks[v] ?: 0, if (v == FAVS && data.favs.size <= 10) now else now - FRESH)); // bis zehn Favoriten kosten zusammen nur eine Anfrage
                card() }
            if (v != FAVS) checked = v
        }
        start()
    }
    /** Wartende Abfragen anderer Ansichten verwerfen; [checked] vergessen, damit der Ort bei der Rückkehr wieder an die Reihe kommt */
    private fun only(v: String?) { asks.keys.filter { it != v && !(it == FAVS && workers > 0) }.forEach { if (it !in watch) asks.remove(it); cards -= it; forced -= it; if (it == checked) checked = null } }
    /** Nutzer hat einen Ort hinzugefügt oder ausgewählt, zu dem es noch keine Preise gibt */
    fun want(id: String) { if (caches[id] == null) { ask(id, System.currentTimeMillis()); wish(id); if (quickWait(id) > 0) cards += id }; start() }
    /** Aktualisieren-Knopf: lädt die gezeigte Ansicht */
    fun refresh() { val v = viewed ?: return; if (loads[v]?.busy == true) return; ask(v, System.currentTimeMillis()); wish(v); limitCard(); start() }
    /** „Trotzdem laden“: Die nächste Anfrage dieser Ansicht übergeht das Limit */
    fun force() { val v = viewed ?: return; if (data.settings.strict || loads[v]?.busy == true) return; ask(v, maxOf(asks[v] ?: 0, System.currentTimeMillis())); wish(v); forced += v; cards -= v; start() }
    /** Im Hintergrund laden, was älter als [age] ist; [only] = nur dieser Ort oder [FAVS]. true bei Erfolg */
    suspend fun refreshBackground(only: String? = null, age: Long = MIN_GAP): Boolean = withContext(Dispatchers.Main.immediate) {
        if (key.isBlank() && !retryKey()) return@withContext true
        val ids = if (only != null) listOf(only) else listOf(FAVS).filter { data.favs.isNotEmpty() } + watched(); val since = System.currentTimeMillis() - age; val before = ids.associateWith { loads[it] }
        ids.forEach { if (it !in asks) calm += it; asks[it] = maxOf(asks[it] ?: 0, since); if (it != FAVS) watch += it }; workers++
        // Während des Ladens kann ein neuer Durchlauf begonnen haben, daher bis zum Ende nachsehen
        try { start(); while (ids.any { it in asks } && sync?.isActive == true) sync?.join() } finally { workers--; if (workers == 0) { watch.forEach { if (it != viewed || !visible) asks.remove(it) }; watch.clear(); if (FAVS in calm && !(visible && viewed == FAVS)) asks.remove(FAVS) } }
        ids.none { it in asks || loads[it].let { l -> l?.error != null && l !== before[it] } } // ein alter Fehler zählt nicht
    }
    /** Hat [id] noch frische Preise, lohnt sich eine erneute Anfrage erst in so vielen ms */
    private fun rest(id: String): Long { val now = System.currentTimeMillis()
        val at = if (id == FAVS) data.favs.minOfOrNull { it.at } else data.places.firstOrNull { it.id == id }?.let { p -> caches[id]?.takeIf { !moved(it, p) }?.at }
        return at?.let { MIN_GAP - (now - it) }?.takeIf { it in 1..MIN_GAP } ?: 0 }
    /** Wartezeit für eine vom Nutzer veranlasste Anfrage: Neues sofort, dasselbe erst nach einer Minute */
    private fun quickWait(id: String) = if (id in forced) 0 else maxOf(Api.gate.peek(SystemClock.elapsedRealtime(), Rate.QUICK), rest(id))
    /** Gehört der Schritt zur gezeigten Ansicht? Alles andere läuft im Hintergrundtakt. */
    private fun mine(s: Step) = visible && viewed.let { v -> v != null && v in asks && v !in calm && (v in s.places || v == FAVS && s.favs.isNotEmpty()) }
    private fun rate(s: Step) = if (!mine(s)) Rate.STEADY else if (viewed in forced) Rate.FORCE else Rate.QUICK
    private fun waitFor(s: Step) = if (mine(s)) quickWait(viewed!!) else Api.gate.peek(SystemClock.elapsedRealtime(), Rate.STEADY)
    private fun limitCard() { val v = viewed; if (v != null && quickWait(v) > 0) cards += v }
    /** Karte schließen; eine wartende Abfrage läuft weiter. Ein Fehler betrifft alles, was mit abgefragt werden sollte. */
    fun dismiss(id: String) { cards -= id; val l = loads[id] ?: return; if (l.waitUntil > 0) loads[id] = l.copy(card = false) else if (l.error != null) loads.keys.filter { loads[it]?.error == l.error }.forEach(loads::remove) }

    /** Angezeigte Fehler verwerfen, z. B. weil sie in der vorigen Sprache dastehen */
    fun dropErrors() { loads.keys.filter { loads[it]?.error != null }.forEach(loads::remove); check.err = null; fix.err = null; backups.retell() }

    private fun fresh(at: Long) = System.currentTimeMillis() - at in 0 until FRESH
    private fun moved(c: PlaceCache, p: Place) = c.radius != p.radius || distanceKm(c.lat, c.lng, p.lat, p.lng) > .3
    private fun stale(p: Place) = caches[p.id].let { it == null || moved(it, p) || !fresh(it.at) }
    private fun duePlaces(): List<Place> = data.places.filter { p -> if (!visible && p.id !in watch) return@filter false; val ask = asks[p.id]; val c = caches[p.id]; ask != null && (c == null || moved(c, p) || c.at <= ask || c.at > System.currentTimeMillis()) }.sortedBy { it.id != shownPlace?.id }
    private fun dueFavs(): List<Station> { val ask = asks[FAVS] ?: return emptyList(); return data.favs.filter { it.at <= ask || it.at > System.currentTimeMillis() }.sortedBy { it.at } }

    /** Was ansteht, wird bei jedem Aufruf neu bestimmt: Ortswechsel und inzwischen Geladenes zählen sofort. */
    private fun start() {
        if (key.isBlank()) return
        if (sync?.isActive == true) {
            // Beim Warten neu entscheiden: Ein anderer Ort oder „Trotzdem laden“ kann sofort an der Reihe sein
            if (pausedUntil > 0) { val s = steps(); val w = s.firstOrNull()?.let(::waitFor) ?: 0; announce(s, if (w > 0) System.currentTimeMillis() + w else 0); wake.trySend(Unit) }
            // Neuer Wunsch, während noch eine Anfrage läuft: Entweder liefert sie ihn mit oder er kommt gleich danach
            running?.let { r -> asks.keys.forEach { id -> val w = if (id in r.places || id == FAVS && r.favs.isNotEmpty()) 0 else if (id == viewed && visible) quickWait(id) else MIN_GAP
                loads[id] = if (w == 0L) Load(busy = true) else Load(waitUntil = System.currentTimeMillis() + w, card = id in cards) } }
            return }
        sync = own(scope) { me -> try { run() } finally { if (sync === me || sync == null) idle() } }; sync?.start()
    }
    /** Favoriten, die eine Umkreissuche nicht mehr geliefert hat */
    private val missing = HashSet<String>()
    /** Veraltetes in der Nähe kommt ohne zusätzliche Anfrage mit; der eigene Standort nicht, weil er erst bestimmt werden müsste */
    private fun steps(): List<Step> { val p = duePlaces(); val f = dueFavs(); if (!visible) return plan(p, f, true, missing)
        return plan(p, f, favsFirst, missing, data.places.filter { it !in p && !it.gps && stale(it) }, data.favs.filter { it !in f && !fresh(it.at) }) }
    /** Ende der laufenden Wartezeit, 0 = es wird nicht gewartet */
    private var pausedUntil = 0L
    private var running: Step? = null
    /** beendet das Warten vorzeitig */
    private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    private suspend fun run() = coroutineScope {
        var located = false; var locating: Job? = null; var hint: Pair<String, String>? = null
        suspend fun position(id: String): Boolean = try { val (a, b) = locate(); data.places.firstOrNull { it.id == id }?.let { if (viewed == id && distanceKm(it.lat, it.lng, a, b) > .3) ask(id, System.currentTimeMillis()) }; update { d -> d.copy(places = d.places.map { if (it.id == id) it.copy(lat = a, lng = b) else it }, settings = d.settings.let { s -> if (s.origin?.gps == true) s.copy(origin = Origin("", a, b, true)) else s }) }; true } catch (e: ApiException) { if (visible && shownPlace?.id == id) hint = id to tr(S.gps_last, "${e.message}"); false }
        missing.clear()
        while (true) {
            // Eigenen Standort einmal je Durchlauf bestimmen; ein Ortswechsel beendet das Warten darauf
            val gps = duePlaces().firstOrNull { it.gps && visible && it.id == viewed } // im Hintergrund gilt die letzte bekannte Position
            if (gps != null && !located) { located = true; locating = launch { position(gps.id) } }
            if (gps != null && locating?.isActive == true && viewed == gps.id) { announce(steps(), 0); withTimeoutOrNull(200) { locating.join() }; continue }
            val steps = steps()
            if (steps.isEmpty()) { done(); break }
            val wait = waitFor(steps[0]); val rate = rate(steps[0])
            if (wait > 0 || urgent > 0 && rate != Rate.FORCE) {
                pausedUntil = System.currentTimeMillis() + maxOf(wait, 300); announce(steps, pausedUntil)
                try { withTimeoutOrNull(maxOf(wait, 300) + 100) { wake.receive() } } finally { pausedUntil = 0 }
                if (!visible && workers == 0) break
                continue
            }
            announce(steps, 0)
            val step = steps[0]; running = step; val shown = viewed; try { fetch(steps[0], rate) } catch (e: ApiException) {
                if (e.wait > 0) continue
                // Nicht wiederholen, der nächste Anlass startet neu. Was inzwischen zusätzlich verlangt wurde, kommt noch dran.
                asks.keys.filter { it in steps[0].places || it == FAVS && steps[0].favs.isNotEmpty() }.forEach { asks.remove(it); wishes -= it; cards -= it; forced -= it; if (it == FAVS) failed = System.currentTimeMillis(); loads[it] = Load(error = e.message, badKey = e.badKey) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { viewed?.let { loads[it] = Load(error = tr(S.err_other, e.why())) }; asks.clear(); wishes.clear(); cards.clear(); break } finally { if (running === step) running = null /* nach einem Key-Wechsel läuft schon die nächste */; if (rate == Rate.FORCE) forced.remove(shown) }
            hint?.let { (id, t) -> if (caches[id] != null && loads[id]?.busy != true && duePlaces().none { it.id == id }) { loads[id] = Load(error = t); hint = null } }
        }
        locating?.cancel()
        hint?.let { (id, t) -> if (loads[id]?.error == null && caches[id] != null) loads[id] = Load(error = t) }
    }
    /** Nichts mehr unterwegs: Warteanzeigen entfernen, Fehler bleiben stehen */
    private fun idle() { pausedUntil = 0; loads.keys.filter { loads[it]?.error == null }.forEach(loads::remove) }

    /** Ladezustand für alles Anstehende. [until] 0 = der erste Schritt läuft jetzt; weitere folgen sofort, solange das Limit es zulässt, sonst im Minutenabstand. */
    private fun announce(steps: List<Step>, until: Long) {
        val new = HashMap<String, Load>(); val room = if (until == 0L) maxOf(1, Api.gate.room(SystemClock.elapsedRealtime())) else 0
        steps.forEachIndexed { n, s -> (s.places + if (s.favs.isEmpty()) emptySet() else setOf(FAVS)).forEach { id -> if (id in asks)
            // Bei mehreren Schritten zählt für die Favoriten der letzte, weil erst dann alle aktuell sind
            new[id] = if (until == 0L && (n == 0 || n < room && mine(s))) Load(busy = true) else Load(waitUntil = if (until == 0L) System.currentTimeMillis() + maxOf(1, n - room + 1) * MIN_GAP else until + n * MIN_GAP, card = id in cards) } }
        loads.keys.filter { it !in new && loads[it]?.error == null }.forEach { loads.remove(it); cards -= it }
        new.forEach { (id, l) -> if (loads[id] != l) loads[id] = l }
    }

    private suspend fun fetch(s: Step, rate: Rate) { load(s, rate); cured(); prove() }
    /** Zeitpunkt der letzten gescheiterten Abfrage der Favoriten: Der Fehler verschwindet erst, wenn alle jünger sind */
    private var failed = 0L
    private fun cured() { if (loads[FAVS]?.error != null && data.favs.all { it.at >= failed }) loads.remove(FAVS) }
    private suspend fun load(s: Step, rate: Rate) {
        if (s.radius == null) { fetchPrices(s.favs.toList(), rate); done(); return }
        val k = key; val found = Api.list(k, s.lat, s.lng, s.radius, rate); if (key != k) return
        val list = found.map { it.first }; learn(found)
        val now = System.currentTimeMillis()
        // Auch Orte übernehmen, die nur nebenbei vollständig im Kreis liegen
        for (p in data.places) if (s.covers(p) && (!p.gps || p.id in s.places)) {
            val c = PlaceCache(now, p.lat, p.lng, p.radius, list.filter { distanceKm(p.lat, p.lng, it.lat, it.lng) <= p.radius }.sortedBy { distanceKm(p.lat, p.lng, it.lat, it.lng) })
            caches[p.id] = c; write("ort_${p.id}", PlaceCache.serializer(), c); loads.remove(p.id); wishes -= p.id }
        val new = list.associateBy { it.id }; missing += s.favs - new.keys
        update { d -> d.copy(favs = d.favs.map { f -> new[f.id] ?: f }) }
        done(); observed(list, data.places.filter { s.covers(it) && (!it.gps || it.id in s.places) })
        if (widgets.isNotEmpty()) scope.launch { runCatching { refreshWidget(ctx) } }
    }
    /** Öffnungszeiten aus der Umkreissuche merken */
    private fun learn(found: List<Pair<Station, Official?>>) {
        val new = found.mapNotNull { (s, o) -> if (o == null) null else mergeHours(official[s.id], o).takeIf { it != official[s.id] }?.let { s.id to it } }
        // Abgeleitetes „rund um die Uhr“ ist widerlegt, sobald die Tankstelle geschlossen gemeldet wird
        val wrong = found.mapNotNull { (s, o) -> s.id.takeIf { o == null && !s.isOpen && official[it]?.derived == true } }
        wrong.forEach { id -> official[id]!!.let { if (it.at > 0) official[id] = it.copy(wholeDay = false, derived = false) else official.remove(id) } }
        if (new.isNotEmpty() || wrong.isNotEmpty()) { official.putAll(new); write("zeiten", serializer<Map<String, Official>>(), official.toMap()) }
    }
    /** Erfüllte Wünsche streichen */
    private fun done() {
        // Wurde die Uhr inzwischen zurückgestellt, läge der Wunsch sonst noch in der Zukunft
        val t = System.currentTimeMillis(); asks.keys.toList().forEach { if (asks[it]!! > t) asks[it] = t - 1000 }
        val p = duePlaces().mapTo(HashSet()) { it.id }; val f = dueFavs().isNotEmpty()
        (asks.keys + cards).toSet().filter { if (it == FAVS) !f else (visible || it in watch) && it !in p }.forEach { asks.remove(it); wishes -= it; cards -= it; forced -= it }
    }

    /** Alarme mit neuen Preisen prüfen */
    internal fun observed(list: List<Station>, places: List<Place> = emptyList()) {
        if (demo) return
        if (!mayNotify(ctx)) return // sonst wäre der Alarm verbraucht, ohne dass jemand ihn sieht
        val now = LocalDateTime.now(BERLIN); val quiet = data.settings.quietAt(now.hour * 60 + now.minute) // Treffer bleiben scharf und melden sich nach der Ruhezeit
        fun open(s: Station) = s.isOpen && openInfo(s, data.hours[s.id], official[s.id], now, System.currentTimeMillis()).open // auch eigene Zeiten und Sonderschließungen
        val hits = mutableListOf<Pair<Station, Alarm>>(); val by = list.associateBy { it.id }
        update { d -> d.copy(alarms = d.alarms.mapValues { (id, a) -> val s = by[id]?.takeIf(::open) ?: return@mapValues a; val (n, hit) = a.check(s.price(a.fuel)); if (hit && quiet) return@mapValues a; if (hit) hits += s to a; n }) }
        hits.forEach { (s, a) -> notifyAlarm(ctx, s, a, data.name(s)) }
        // Umkreis-Alarme: Es zählt die günstigste geöffnete Tankstelle
        val found = mutableListOf<Triple<Station, Alarm, Place>>()
        for (p in places) { val a = data.placeAlarms[p.id] ?: continue
            val s = list.filter { !data.hides(it.id) && it.price(a.fuel) != null && open(it) && distanceKm(p.lat, p.lng, it.lat, it.lng) <= p.radius }.minByOrNull { it.price(a.fuel)!! } ?: continue
            val (n, hit) = a.check(s.price(a.fuel)); if (hit && quiet) continue
            if (n != a) update { d -> d.copy(placeAlarms = d.placeAlarms + (p.id to n)) }; if (hit) found += Triple(s, a, p) }
        found.forEach { (s, a, p) -> notifyAlarm(ctx, s, a, data.name(s), p) }
    }

    // ---- Favoriten ----
    fun isFav(id: String) = data.favs.any { it.id == id }
    fun toggleFav(s: Station) = update { d -> if (d.favs.any { it.id == s.id }) d.copy(favs = d.favs.filter { it.id != s.id }, alarms = d.alarms - s.id) else d.copy(favs = d.favs + s) }
    fun setAlarm(s: Station, a: Alarm?) = update { d -> d.copy(alarms = if (a == null) d.alarms - s.id else d.alarms + (s.id to a), favs = if (a != null && d.favs.none { it.id == s.id }) d.favs + s else d.favs) }

    /** Falschen Status melden; beim Limit nennt [onWait] die Wartezeit und die Meldung geht danach raus, auch wenn die Seite schon geschlossen ist */
    suspend fun complain(id: String, type: String, onWait: (Long) -> Unit) { val k = key; patient({ t, first -> if (first) onWait(t) }) { Api.complain(k, id, type) } }
    fun setPlaceAlarm(id: String, a: Alarm?) = update { d -> d.copy(placeAlarms = if (a == null) d.placeAlarms - id else d.placeAlarms + (id to a)) }

    /**
     * Aktualisiert Preise und Zeiten für die Detailseite mit einer einzigen Abfrage. Beim Limit meldet [onWait] die Wartezeit, bis der Aufrufer abbricht oder mit [force] neu beginnt.
     * Fehlen nur die Ausnahmen von den Öffnungszeiten, geschieht das still und erst, wenn eine Anfrage übrig ist.
     */
    suspend fun refreshStation(id: String, user: Boolean, force: Boolean, onLoad: () -> Unit, onDone: () -> Unit, onWait: (Long, Boolean) -> Unit) {
        val asked = System.currentTimeMillis(); if (key.isBlank()) return
        fun age(t: Long) = System.currentTimeMillis() - t
        fun hours() = official[id] == null
        fun extras() = official[id]?.let { age(it.at) in 0 until EXTRAS } != true
        fun prices() = station(id).let { s -> s != null && if (user) s.at <= asked else data.settings.auto && age(s.at) !in 0 until FRESH }
        // Auch eine wartende Anfrage zählt, sonst nähme diese Seite dem Ort die nächste freie weg
        fun coming() = (running ?: if (pausedUntil > 0) steps().firstOrNull() else null)?.let { r -> val s = station(id); id in r.favs || r.radius != null && s != null && distanceKm(r.lat, r.lng, s.lat, s.lng) <= r.radius } == true
        // Läuft schon eine Anfrage, die diese Tankstelle mitbringt, deren Ergebnis abwarten
        details[id]?.takeIf { it.isActive }?.let { onLoad(); it.join() }
        if (!user && (hours() || prices())) { delay(300); while (coming()) { val t = pausedUntil; if (running == null && t > 0) onWait(t, false) else onLoad(); delay(300) } }
        if (hours() || prices()) patient(onWait) {
            // Beim Warten kann eine andere Abfrage alles schon geliefert haben
            if (station(id) == null || !hours() && !prices()) return@patient
            val rest = if (user && !force && !hours()) MIN_GAP - age(station(id)!!.at) else 0; if (rest in 1..MIN_GAP) throw ApiException("", wait = rest)
            onLoad(); val rate = if (force) Rate.FORCE else Rate.QUICK
            if (extras()) detail(id, rate) else (details[id]?.takeIf { it.isActive } ?: scope.async { fetchPrices(listOf(id), rate) }.also { details[id] = it }).await()
        }
        onDone()
        // Beim strengen Limit holt nur der Aktualisieren-Knopf die Ausnahmen, sonst fehlte die Anfrage dem nächsten Ort
        while (!data.settings.strict && extras() && station(id) != null) {
            val w = Api.gate.peek(SystemClock.elapsedRealtime(), Rate.SPARE)
            if (w > 0 || sync?.isActive == true) delay(maxOf(w, 1000)) else { try { detail(id, Rate.SPARE) } catch (e: ApiException) { if (e.wait == 0L) return } }
        }
    }
    /** laufende Einzelabfragen; sie überleben das Schließen der Detailseite und werden nie doppelt gestellt */
    private val details = HashMap<String, Deferred<Unit>>()
    private suspend fun detail(id: String, rate: Rate) = (details[id]?.takeIf { it.isActive } ?: scope.async { loadDetail(id, rate) }.also { details[id] = it }).await()
    private suspend fun loadDetail(id: String, rate: Rate) {
        val k = key; val (o, p) = Api.detail(k, id, rate); if (key != k) return
        official[id] = o; write("zeiten", serializer<Map<String, Official>>(), official.toMap()); if (p != null) merge(listOf(id), mapOf(id to p))
    }
    /** höchstens zehn Tankstellen */
    private suspend fun fetchPrices(ids: List<String>, rate: Rate) { val k = key; val p = Api.prices(k, ids, rate); if (key == k) merge(ids, p) } // Key inzwischen gewechselt: Demo und echt nicht mischen

    private fun merge(ids: List<String>, p: Map<String, PriceInfo>) {
        val now = System.currentTimeMillis()
        fun merge(s: Station): Station { if (s.id !in ids) return s; val i = p[s.id]
            return if (i?.open == true) s.priced(i.e5, i.e10, i.diesel).copy(isOpen = true, at = now) else if (i?.keep == true) s.copy(isOpen = false, at = now) else s.priced(null, null, null).copy(isOpen = false, at = now) }
        val seen = ids.mapNotNull { station(it)?.let(::merge) }
        update { d -> d.copy(favs = d.favs.map(::merge)) }
        caches.toMap().forEach { (id, c) -> if (c.stations.any { it.id in ids }) { val n = PlaceCache(c.at, c.lat, c.lng, c.radius, c.stations.map(::merge)); caches[id] = n; write("ort_$id", PlaceCache.serializer(), n) } }
        if (widgets.isNotEmpty()) scope.launch { runCatching { refreshWidget(ctx) } }
        cured(); observed(seen)
    }

    /** jüngster bekannter Stand einer Tankstelle */
    fun station(id: String): Station? = (caches.values.flatMap { it.stations } + data.favs + nearby.values).filter { it.id == id }.maxByOrNull { it.at }

    // ---- Tankstelle beim Eintragen ----
    /** Tankstellen aus der Suche beim Eintragen, an keinen Ort gebunden */
    private val nearby = mutableStateMapOf<String, Station>()
    /** Alle bekannten Tankstellen, jeweils mit dem jüngsten Stand */
    private fun known() = (caches.values.flatMap { it.stations } + data.favs + nearby.values).groupBy { it.id }.values.map { l -> l.maxBy { it.at } }
    /** [stations] in Laufweite, nächste zuerst; [at] = eindeutig die, an der man steht */
    class Here(val stations: List<Station>, val at: Station?)
    /** Bestimmt die Tankstelle am Standort. Kennt die App dort keine oder nur alte Preise, folgt eine Umkreissuche, sofern das Limit es zulässt. null = Standort unbekannt, nur ungefähr freigegeben oder zu ungenau: Dann wird nichts automatisch eingetragen */
    suspend fun here(wait: Long = 45_000): Here? { var l = precise(wait) ?: return null
        fun near() = known().map { it to distanceKm(l.latitude, l.longitude, it.lat, it.lng) * 1000 }.filter { it.second <= 300 }.sortedBy { it.second }
        // Nur wo alle Tankstellen bekannt sind, ist die nächste sicher die richtige: Es könnte eine unbekannte direkt daneben stehen
        fun covered() = caches.values.any { distanceKm(it.lat, it.lng, l.latitude, l.longitude) + .3 <= it.radius } || scans.any { distanceKm(it.first, it.second, l.latitude, l.longitude) <= .6 }
        val now = SystemClock.elapsedRealtime(); val recent = scans.any { now - it.third < FRESH && distanceKm(it.first, it.second, l.latitude, l.longitude) <= .6 }
        fun ready() = recent || covered() && near().firstOrNull()?.let { it.second <= 120 && !fresh(it.first.at) } != true
        if (!ready()) await(l.latitude, l.longitude)
        if (!recent && (!covered() || near().firstOrNull()?.let { it.second <= 120 && !fresh(it.first.at) } == true)) { around(l.latitude, l.longitude); l = precise(wait) ?: return null } // inzwischen kann man weitergefahren sein
        val sure = covered()
        val n = near(); val a = n.firstOrNull()?.first?.takeIf { sure && !data.hides(it.id) && unmistakable(n.map { x -> x.second.toDouble() }, l.accuracy.toDouble()) }
        return Here(n.map { it.first }, a) }
    /** Ergebnis der laufenden Suche beim Eintragen; sie übersteht Drehen, damit keine Anfrage doppelt anfällt */
    var spot by mutableStateOf<Here?>(null); private set
    /** Mittelpunkte der Umkreissuchen beim Eintragen mit Zeitpunkt */
    private val scans = mutableListOf<Triple<Double, Double, Long>>()
    private var seeking: Job? = null; private val asked = HashMap<String, Long>()
    fun seek() { seeking?.cancel(); spot = null; seeking = scope.launch { spot = here() } }
    /** Eintragsfenster geschlossen */
    fun stopSeeking() { seeking?.cancel(); seeking = null }
    val searching get() = seeking?.isActive == true
    /** Preis einer selbst gewählten Tankstelle erneuern, höchstens einmal je Minute */
    fun freshen(s: Station) { val now = SystemClock.elapsedRealtime(); if (fresh(s.at) || now - (asked[s.id] ?: -MIN_GAP) < MIN_GAP) return; asked[s.id] = now; scope.launch { await(s.lat, s.lng); if (station(s.id)?.let { fresh(it.at) } != true) around(s.lat, s.lng) } }
    /** Läuft schon eine Umkreissuche, die diesen Punkt mitbringt, deren Ergebnis abwarten */
    private suspend fun await(lat: Double, lng: Double) { while (running?.let { it.radius != null && distanceKm(it.lat, it.lng, lat, lng) + .3 <= it.radius } == true) delay(200) }
    /** Preise rund um einen Punkt laden, still und nur bei eingeschalteter automatischer Aktualisierung; läuft wie alles über das Abfragelimit */
    suspend fun around(lat: Double, lng: Double) { val r = rounds?.takeIf { it.third.isActive && distanceKm(it.first, it.second, lat, lng) <= .3 } ?: Triple(lat, lng, scope.async { search(lat, lng) }).also { rounds = it }; r.third.await() }
    /** laufende Suche: Sie überlebt das Schließen des Fensters und wird nicht doppelt gestellt */
    private var rounds: Triple<Double, Double, Deferred<Unit>>? = null
    private suspend fun search(lat: Double, lng: Double) { if (key.isBlank() || !data.settings.auto) return; val k = key
        try { val found = Api.list(k, coarse(lat), coarse(lng), 1.0, Rate.QUICK); if (key != k) return; learn(found); scans += Triple(lat, lng, SystemClock.elapsedRealtime()); val new = found.associate { it.first.id to it.first }; nearby.putAll(new)
            update { d -> d.copy(favs = d.favs.map { new[it.id] ?: it }) }; observed(new.values.toList()) } catch (_: ApiException) {} }
    /** Günstigste geöffnete Tankstelle des zuletzt angesehenen Orts, sonst der Favoriten, sofern der Preis noch gilt */
    fun cheapest(f: Fuel): Station? { val now = LocalDateTime.now(BERLIN); val ms = System.currentTimeMillis()
        return listOf(shownPlace?.let { caches[it.id] }?.stations.orEmpty(), data.favs).firstNotNullOfOrNull { l -> l.filter { !data.hides(it.id) && it.price(f) != null && current(it) && openInfo(it, data.hours[it.id], official[it.id], now, ms).open }.minByOrNull { it.price(f)!! } } }
    /** Der Preis ist jung genug, um ihn beim Eintragen vorzuschlagen. Bei geschlossenen Tankstellen ist nur der Status jung, erfundene Demo-Preise zählen nie. */
    fun current(s: Station) = !demo && s.isOpen && System.currentTimeMillis() - s.at in 0 until HOUR / 2

    // ---- Sicherung (bewusst ohne API-Key) ----
    fun encode(d: AppData) = json.encodeToString(AppData.serializer(), d)
    fun encodeBackup(d: AppData) = json.encodeToString(Backup.serializer(), Backup(FORMAT, d.copy(favs = d.favs.map(::bare))))
    /** ohne Preise, die nach dem Einlesen veraltet wären */
    private fun bare(s: Station) = s.copy(e5 = null, e10 = null, diesel = null, isOpen = false, at = 0, changes = emptyMap())
    /** Inhalt einer Sicherung, null = unbrauchbar */
    fun decode(text: String): AppData? = runCatching { json.decodeFromString(Backup.serializer(), text) }.getOrNull()?.takeIf { it.format == FORMAT && valid(it.data) }?.data
    /** Warum [decode] ablehnt: zu neu für diese App oder keine Sicherung */
    fun refusal(text: String): String { val f = runCatching { json.decodeFromString(Format.serializer(), text).format }.getOrNull(); return tr(if ((f?.removePrefix("spritpreise-")?.takeIf { it != f }?.toIntOrNull() ?: 0) > 1) S.err_newer else S.err_backup) }
    suspend fun backup(): String { val d = data; return withContext(io) { encodeBackup(d) } }
    suspend fun restore(text: String) = scope.async { load(text) }.await()
    private suspend fun load(text: String) {
        val d = withContext(Dispatchers.Default) { decode(text) } ?: throw ApiException(refusal(text))
        stopLoading(); caches.keys.toList().forEach(::dropCache)
        // Preise neu abfragen statt alte (oder Demo-)Preise als aktuell zu zeigen
        // Wer hier schon einen Ordner gewählt hat, behält seine Einstellungen zur Sicherung; in einer leeren App sind es nur die Vorgaben
        update { now -> d.copy(settings = if (backups.folder == null) d.settings else if (broken || Keep.empty(now)) d.settings.copy(backup = d.settings.backup || now.settings.backup) else now.settings.let { d.settings.copy(backup = it.backup, backupEvery = it.backupEvery, backupKeep = it.backupKeep) }, webs = d.webs.filterValues { webAddress(it) == it }, favs = d.favs.map(::bare)) }; Refresh.schedule(ctx, this)
        damaged = false; withContext(io) { }; if (unsaved) throw ApiException(tr(S.unsaved)); broken(false) // Schreibvorgang abwarten
    }
    private fun valid(d: AppData): Boolean {
        fun uuid(s: String) = s.length == 36 && runCatching { UUID.fromString(s) }.isSuccess
        fun pos(a: Double, b: Double) = a in -90.0..90.0 && b in -180.0..180.0
        return d.places.map { it.id }.let { it.size == it.toSet().size } && d.favs.map { it.id }.let { it.size == it.toSet().size } &&
            d.places.all { uuid(it.id) && pos(it.lat, it.lng) && it.radius in 1..25 } && d.favs.all { uuid(it.id) && pos(it.lat, it.lng) } &&
            d.hours.values.all { w -> w.days.size == 8 && w.days.all { l -> l.all { it.from in 0..1439 && it.to in 0..1440 } } } &&
            d.vehicles.map { it.id }.let { it.size == it.toSet().size } && d.vehicles.all { v -> uuid(v.id) && v.liters in 1..500 && v.consumption in .1..100.0 && v.fills.all { it.km in 0..9_999_999 && it.liters in 0.0..MAX_FILL && it.at in 0..4_102_444_800_000 && (it.cost ?: 0) in 0..1_000_000 && (it.note?.length ?: 0) <= 10 * MAX_NOTE && (it.photo == null || Photos.valid(it.photo)) } && v.fills.zipWithNext().all { (a, b) -> a.km < b.km && b.liters > 0 } } &&
            d.hidden.map { it.id }.let { it.size == it.toSet().size } && d.hidden.all { uuid(it.id) } &&
            (d.settings.origin?.let { pos(it.lat, it.lng) } ?: true) &&
            d.settings.let { it.backupKeep in Keep.COUNT && (it.start in 0..1 || it.start == 3) && it.background in 0..24 && it.closingSoon in 0..240 && it.quietFrom in 0..1439 && it.quietTo in 0..1439 && it.liters in 1..500 && it.consumption in .1..100.0 }
    }

    // ---- Standort, ohne Google-Dienste ----
    /** Der genaue Standort ist freigegeben, nicht bloß der ungefähre */
    fun mayLocateExactly() = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    /** Genau und von gerade eben: Eine ältere Position kann von der vorigen Tankstelle stammen */
    private fun exact(l: Location) = l.hasAccuracy() && l.accuracy <= PRECISE && SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos < 10_000_000_000
    /** Ortet, bis eine Position [exact] ist, höchstens [wait] ms; null = nicht gelungen */
    @SuppressLint("MissingPermission")
    private suspend fun precise(wait: Long): Location? { if (!mayLocateExactly()) return null; val m = ctx.getSystemService(LocationManager::class.java); if (!LocationManagerCompat.isLocationEnabled(m)) return null
        val use = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { it in m.allProviders && m.isProviderEnabled(it) }
        use.mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.filter(::exact).minByOrNull { it.accuracy }?.let { return it }
        return withTimeoutOrNull(wait) { suspendCancellableCoroutine { c -> val on = object : androidx.core.location.LocationListenerCompat { override fun onLocationChanged(l: Location) { if (exact(l) && c.isActive) { m.removeUpdates(this); c.resume(l) } } }
            c.invokeOnCancellation { m.removeUpdates(on) }; use.forEach { runCatching { m.requestLocationUpdates(it, 1000L, 0f, on, android.os.Looper.getMainLooper()) } } } } }
    fun mayLocate() = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION).any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Auf rund 100 m gerundet: genügt für die Umkreissuche und verrät dem Server weniger. */
    suspend fun locate(): Pair<Double, Double> { val l = position(); return coarse(l.latitude) to coarse(l.longitude) }
    private fun coarse(d: Double) = Math.round(d * 1000) / 1000.0
    @SuppressLint("MissingPermission")
    private suspend fun position(): Location {
        if (!mayLocate()) throw ApiException(tr(S.gps_denied))
        val m = ctx.getSystemService(LocationManager::class.java)
        if (!LocationManagerCompat.isLocationEnabled(m)) throw ApiException(tr(S.gps_off))
        val use = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { it in m.allProviders && m.isProviderEnabled(it) }
        val last = use.mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.elapsedRealtimeNanos }
        val fresh = last?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 60_000_000_000 }
        // Alle Quellen gleichzeitig fragen, die erste Antwort gewinnt (ohne Netzwerkortung bleibt nur GPS)
        return fresh ?: withTimeoutOrNull(30_000) { firstOf(use) { p -> one(m, p) } } ?: last?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 900_000_000_000 }
            ?: throw ApiException(tr(S.gps_fail))
    }
    private suspend fun <T : Any> firstOf(keys: List<String>, f: suspend (String) -> T?): T? = coroutineScope {
        val done = CompletableDeferred<T?>(); val all = keys.map { k -> launch { f(k)?.let(done::complete) } }
        val end = launch { all.joinAll(); done.complete(null) }
        done.await().also { all.forEach { j -> j.cancel() }; end.cancel() }
    }
    @SuppressLint("MissingPermission")
    private suspend fun one(m: LocationManager, p: String): Location? = suspendCancellableCoroutine { c ->
        val s = CancellationSignal(); c.invokeOnCancellation { s.cancel() }
        try { LocationManagerCompat.getCurrentLocation(m, p, s, androidx.core.content.ContextCompat.getMainExecutor(ctx)) { if (c.isActive) c.resume(it) } } catch (e: Exception) { if (c.isActive) c.resume(null) }
    }

    /** Stürzt die Kartenbibliothek beim Start wiederholt ab, wird sie ausgeschaltet statt die App unbenutzbar zu machen. */
    fun mapStarting(): Boolean {
        val n = prefs.getInt("map", 0); if (n >= 2) { prefs.edit().putInt("map", 0).commit(); settings { it.copy(showMap = false) }; return false }
        prefs.edit().putInt("map", n + 1).commit(); return true
    }
    fun mapOk() { if (prefs.getInt("map", 0) != 0) prefs.edit().putInt("map", 0).apply() }

    companion object { const val FAVS = "favs"; private const val FORMAT = "spritpreise-1"
        /** Noch nicht gestarteter Auftrag: erst merken, dann starten. Sonst kann er schon zu Ende sein, bevor er gemerkt ist, und hält sich beim Aufräumen für abgelöst */
        private fun own(scope: CoroutineScope, f: suspend (Job) -> Unit) = scope.launch(start = CoroutineStart.LAZY) { f(coroutineContext.job) } }
}
