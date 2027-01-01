package de.local.spritpreise

import kotlinx.coroutines.launch
import android.content.Intent
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.local.spritpreise.core.*
import de.local.spritpreise.ui.*
import de.local.spritpreise.ui.R
import kotlin.coroutines.cancellation.CancellationException

/** Ansichtszustand, übersteht Drehen und Designwechsel */
class Nav(private val kept: SavedStateHandle) : ViewModel() {
    /** übersteht auch, dass Android die App im Hintergrund beendet */
    private fun <T> keep(key: String, start: T) = object : kotlin.properties.ReadWriteProperty<Any?, T> { private val s = mutableStateOf(kept.get<T>(key) ?: start)
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = s.value
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: T) { s.value = value; kept[key] = value } }
    var tab by keep("reiter", 0); var detail by keep<String?>("details", null)
    /** gewählte Tankstelle; [jump] zählt hoch, wenn die Liste dorthin blättern soll, [focus], wenn die Karte sie zeigen soll */
    var selected by keep<String?>("auswahl", null); var jump by keep("blaettern", 0); var focus by mutableIntStateOf(0); var keyEdit by keep("key", false)
    /** geöffnete Unterseite der Einstellungen */
    var page: Page? get() = Page.entries.firstOrNull { it.name == pageName }; set(v) { pageName = v?.name }
    private var pageName by keep<String?>("seite", null)
    /** Statistik im Reiter „Fahrzeug“ geöffnet */
    var stats by keep("statistik", false)
    /** Der Start-Tab ist schon gewählt */
    var started by keep("gestartet", false)
    /** Sprache der gemerkten Meldungen */
    var tongue by keep("sprache", "")
    /** siehe [LocalOpened] */
    var opened by keep("geoeffnet", 0)
    /** Tankfüllung eintragen: Fahrzeug und, falls von dort geöffnet, die Tankstelle */
    var fill by keep<String?>("tanken", null); var fillAt by keep<String?>("tankstelle", null)
    /** offene Aufträge eines Shortcuts an die Ortsansicht: Suche öffnen, günstigste Tankstelle wählen */
    var find by keep("suchen", false); var cheap by mutableStateOf(false)
    val snack = SnackbarHostState()
    /** Ausschnitt der Karte, übersteht Drehen und den Wechsel hell/dunkel */
    val view = MapMemory()
    /** Ladezustand der offenen Detailseiten: Drehen soll nichts verwerfen und nichts neu auslösen */
    class Visit { var load by mutableStateOf(de.local.spritpreise.data.Load()); var job: kotlinx.coroutines.Job? = null; var asked = false; /** zuletzt gezeigte Tankstelle, falls sie niemand mehr kennt */ var last: de.local.spritpreise.core.Station? = null }
    val visits = HashMap<String, Visit>()
}

class MainActivity : ComponentActivity() {
    private val nav: Nav by viewModels()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); (application as App).apply { relabel() }.tags.let { if (nav.tongue != it) { if (nav.tongue.isNotEmpty()) { core.dropErrors(); nav.visits.values.forEach { v -> if (v.load.error != null) v.load = de.local.spritpreise.data.Load() } }; nav.tongue = it } }; Refresh.schedule(this, core, androidx.work.ExistingPeriodicWorkPolicy.KEEP); if (!nav.started) { nav.started = true; nav.tab = core.data.home }; if (state == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handle(intent)
        setContent {
            val mode = core.data.settings.theme; val sys = androidx.compose.foundation.isSystemInDarkTheme(); val dark = if (mode == ThemeMode.SYSTEM) sys else mode == ThemeMode.DARK
            LaunchedEffect(dark) { val s = SystemBarStyle.auto(0, 0) { dark }; enableEdgeToEdge(s, s) }
            AppTheme(mode) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { if (core.key.isBlank()) Welcome(core) else CompositionLocalProvider(LocalOpened provides nav.opened) { Main(nav) } } }
        }
    }
    override fun onStart() { super.onStart(); core.retryKey() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    private fun handle(i: Intent) { if (i.action == SHORTCUT) i.getStringExtra("shortcut")?.let(::shortcut)
        if (i.action == "station") i.getStringExtra("station")?.takeIf { core.station(it) != null }?.let { clear(); nav.detail = it; nav.opened++; nav.keyEdit = false }
        if (i.action == "place") i.getStringExtra("place")?.takeIf { p -> core.data.places.any { it.id == p } }?.let { p -> clear(); nav.detail = null; nav.selected = null; nav.tab = 0; nav.opened++; nav.keyEdit = false; core.update { it.copy(selected = p) } } }
    private fun clear() { core.stopSeeking(); nav.fill = null; nav.fillAt = null; nav.find = false; nav.cheap = false; nav.stats = false }
    /** Gibt es das Ziel nicht mehr, öffnet sich nur die App */
    private fun shortcut(key: String) { val d = core.data; val id = key.substringAfter(':', ""); if (core.key.isBlank()) return
        val car = if (key.substringBefore(':') != "fill") null else if (id.isEmpty()) d.car else if (d.car != null) d.vehicles.firstOrNull { it.id == id } else null
        if (car != null && nav.fill == car.id) return // schon offen: Eingaben behalten
        if (car == null && Shortcut.all(d).none { it.key == key } && !(key.startsWith("station:") && core.station(id) != null)) return
        fun go(tab: Int) { nav.detail = null; nav.selected = null; nav.tab = tab }
        clear(); nav.opened++; nav.keyEdit = false
        when (key.substringBefore(':')) {
            "fill" -> if (car != null) { go(if (d.carTab) 3 else nav.tab); if (car.id != d.car?.id) core.selectVehicle(car.id); nav.fill = car.id }
            "favs" -> go(1); "book" -> if (d.carTab) go(3) else if (d.car != null) { go(2); nav.page = Page.CARS }
            "search" -> { go(0); nav.find = true }; "cheap" -> { go(0); (d.places.firstOrNull { it.id == d.selected } ?: d.places.firstOrNull())?.let { p -> if (core.loads[p.id]?.let { it.error != null && it.waitUntil <= 0 } == true) core.dismiss(p.id) } // ein alter Fehler soll keinen neuen Versuch verhindern
                 nav.cheap = d.places.isNotEmpty(); nav.find = d.places.isEmpty() }
            "here" -> { go(0); val p = d.places.firstOrNull { it.gps }; if (p == null) nav.find = true else core.update { it.copy(selected = p.id) } }
            "place" -> if (d.places.any { it.id == id }) { go(0); core.update { it.copy(selected = id) } }
            "station" -> if (core.station(id) != null) nav.detail = id } }
}

@Composable private fun ComponentActivity.Main(nav: Nav) {
    val core = core; val motion = MaterialTheme.motionScheme
    val window = remember { Any() }; androidx.lifecycle.compose.LifecycleStartEffect(Unit) { core.foreground(true, who = window); onStopOrDispose { core.foreground(false, isChangingConfigurations, window) } }
    LifecycleResumeEffect(core.data.selected, nav.tab, core.key, core.data.settings.auto) { if (nav.tab < 2) core.show(nav.tab == 1); onPauseOrDispose { } }
    val trouble = if (core.unsaved) S.unsaved else if (core.damaged) S.damaged else 0
    LaunchedEffect(trouble) { if (trouble != 0) { nav.snack.currentSnackbarData?.dismiss(); nav.snack.showSnackbar(tr(trouble), withDismissAction = true, duration = SnackbarDuration.Long); core.seen(trouble) } }
    val home = core.data.home; LaunchedEffect(core.data.carTab) { if (nav.tab == 3 && !core.data.carTab) nav.tab = 0 }
    BackHandler(nav.detail == null && nav.tab != home) { nav.tab = home }
    BackHandler(nav.detail == null && nav.tab == 0 && nav.selected != null) { nav.selected = null }
    BackHandler(nav.detail == null && nav.tab == 2 && nav.page != null) { nav.page = null }
    BackHandler(nav.detail == null && nav.tab == 3 && nav.stats) { nav.stats = false }
    LaunchedEffect(Unit) { if (core.backups.hint()) core.scope.launch { nav.snack.showSnackbar(tr(S.seal_hint), withDismissAction = true, duration = SnackbarDuration.Long) } }
    val lost = core.backups.error != null || core.backups.homeless || core.data.settings.backup && core.backups.undecided && core.backups.window == null /* wird gerade gefragt */; LaunchedEffect(lost) { if (lost && !core.backups.told) { core.backups.told = true; core.scope.launch { nav.snack.showSnackbar(tr(S.auto_alert), withDismissAction = true, duration = SnackbarDuration.Long) } } }
    LaunchedEffect(core.notice) { core.notice?.let { t -> core.notice = null; core.scope.launch { nav.snack.currentSnackbarData?.dismiss(); nav.snack.showSnackbar(t) } } }
    PasswordWindow(core.backups) { t -> core.scope.launch { nav.snack.currentSnackbarData?.dismiss(); nav.snack.showSnackbar(t) } }
    val rail = windowWidth() >= WIDE; val tabs = listOfNotNull(Triple(tr(S.places), R.ic_map, 0), Triple(tr(S.widget_favs), if (nav.tab == 1) R.ic_star_fill else R.ic_star, 1), if (core.data.carTab) Triple(tr(S.book), R.ic_directions_car, 3) else null, Triple(tr(S.settings), R.ic_settings, 2))
    fun go(n: Int) { if (n == 2) nav.page = null; if (n == 3) nav.stats = false; nav.tab = n }
    Box {
        // Auf breiten Bildschirmen steht die Leiste links, dort fehlt eher Höhe als Breite
        Row(Modifier.covered(nav.detail != null)) {
        if (rail) NavigationRail(Modifier.fillMaxHeight(), containerColor = MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) { tabs.forEach { (t, i, n) -> NavigationRailItem(nav.tab == n, { go(n) }, { Ic(i) }, label = { TabName(t) }) } } }
        Scaffold(Modifier.weight(1f).then(if (rail) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)).windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)) else Modifier), snackbarHost = { if (nav.detail == null) SnackbarHost(nav.snack, Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))) }, contentWindowInsets = WindowInsets(0), bottomBar = {
            if (!rail) ShortNavigationBar { tabs.forEach { (t, i, n) -> ShortNavigationBarItem(nav.tab == n, { go(n) }, { Ic(i) }, { TabName(t) }) } }
        }) { pad ->
            Box(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize()) {
                // Bleibt im Hintergrund erhalten, damit Karte und Listenposition nicht verloren gehen
                val places = updateTransition(nav.tab == 0, "orte"); val alpha by places.animateFloat({ if (targetState) tween(IN, OUT) else tween(OUT) }, "Deckkraft") { if (it) 1f else 0f }; val shift by places.animateFloat({ tween(OUT + IN, easing = GLIDE) }, "Versatz") { if (it) 0f else -1f }
                Box(Modifier.covered(nav.tab != 0).graphicsLayer { this.alpha = alpha; translationX = shift * size.width / SHIFT }) { PlacesScreen(core, nav) }
                // Erst blendet der alte Reiter aus, dann der neue ein: Nie liegen zwei halb durchsichtige Ebenen übereinander
                val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                AnimatedContent(nav.tab, transitionSpec = { val dir = if (ORDER.indexOf(targetState) > ORDER.indexOf(initialState)) 1 else -1
                    (fadeIn(tween(IN, OUT)) + slideInHorizontally(tween(OUT + IN, easing = GLIDE)) { dir * it / SHIFT }) togetherWith (fadeOut(tween(OUT)) + slideOutHorizontally(tween(OUT + IN, easing = GLIDE)) { -dir * it / SHIFT }) using null }, label = "Reiter") { t -> saved.SaveableStateProvider(t) { when (t) {
                    1 -> Surface(Modifier.fillMaxSize()) { FavScreen(core, nav) }; 2 -> Surface(Modifier.fillMaxSize()) { SettingsScreen(core, nav) }; 3 -> Surface(Modifier.fillMaxSize()) { CarScreen(core, nav) }; else -> Box(Modifier.fillMaxSize()) } } }
            }
        } }
        var back by remember { mutableFloatStateOf(0f) }
        PredictiveBackHandler(nav.detail != null) { f -> try { f.collect { back = it.progress }; nav.detail = null } catch (_: CancellationException) { back = 0f } }
        AnimatedContent(nav.detail, transitionSpec = { (fadeIn(motion.defaultEffectsSpec()) + slideInHorizontally(motion.defaultSpatialSpec()) { it / 4 }) togetherWith (fadeOut(motion.fastEffectsSpec()) + slideOutHorizontally(motion.defaultSpatialSpec()) { it / 4 }) using null }, label = "Details") { id ->
            if (id != null) { LaunchedEffect(id) { back = 0f }
                Surface(Modifier.fillMaxSize().graphicsLayer { val s = 1 - back * .1f; scaleX = s; scaleY = s; clip = back > 0; shape = RoundedCornerShape(28.dp) }) {
                    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder(); holder.SaveableStateProvider(id) { DetailScreen(core, nav, id) } } }
            else Box(Modifier.fillMaxSize())
        }
        core.data.vehicles.firstOrNull { it.id == nav.fill }?.let { v -> key(v.id, nav.fillAt) { val text = tr(S.fill_done)
            FillDialog(core, v, null, nav.fillAt, { core.scope.launch { nav.snack.currentSnackbarData?.dismiss(); nav.snack.showSnackbar(text) } }) { nav.fill = null; nav.fillAt = null } } }
    }
}
/** Beschriftung eines Reiters: wächst nur wenig mit der Schriftgröße, sonst ragen die Namen ineinander */
@Composable private fun TabName(t: String) { val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale; Text(t, maxLines = 1, softWrap = false, fontSize = 12.sp * minOf(scale, 1.15f) / scale, letterSpacing = 0.sp) }
/** Reiterwechsel: Dauer von Aus- und Einblenden in ms, Versatz als Bruchteil der Breite */
private const val OUT = 80; private const val IN = 220; private const val SHIFT = 12
private val GLIDE = CubicBezierEasing(.05f, .7f, .1f, 1f)
/** Verdeckte Ebenen für Vorlesehilfen ausblenden */
private fun Modifier.covered(yes: Boolean) = if (yes) clearAndSetSemantics { } else this
/** Reihenfolge der Reiter in der Leiste, für die Richtung der Animation */
private val ORDER = listOf(0, 1, 3, 2)
