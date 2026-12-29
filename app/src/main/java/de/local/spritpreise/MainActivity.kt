package de.local.spritpreise

import android.content.Intent
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.local.spritpreise.core.*
import de.local.spritpreise.ui.*
import de.local.spritpreise.ui.R
import kotlin.coroutines.cancellation.CancellationException

/** Ansichtszustand, übersteht Drehen und Designwechsel */
class Nav : ViewModel() {
    var tab by mutableIntStateOf(0); var detail by mutableStateOf<String?>(null)
    /** gewählte Tankstelle; [jump] zählt hoch, wenn die Liste dorthin blättern soll, [focus], wenn die Karte sie zeigen soll */
    var selected by mutableStateOf<String?>(null); var jump by mutableIntStateOf(0); var focus by mutableIntStateOf(0); var keyEdit by mutableStateOf(false)
    /** geöffnete Unterseite der Einstellungen */
    var page by mutableStateOf<Page?>(null)
    /** Der Start-Tab ist schon gewählt */
    var started = false
    val snack = SnackbarHostState()
}

class MainActivity : ComponentActivity() {
    private val nav: Nav by viewModels()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); (application as App).relabel(); Refresh.schedule(this, core, androidx.work.ExistingPeriodicWorkPolicy.KEEP); if (!nav.started) { nav.started = true; nav.tab = core.data.home }; if (state == null) handle(intent)
        setContent {
            val mode = core.data.settings.theme; val sys = androidx.compose.foundation.isSystemInDarkTheme(); val dark = if (mode == ThemeMode.SYSTEM) sys else mode == ThemeMode.DARK
            LaunchedEffect(dark) { val s = SystemBarStyle.auto(0, 0) { dark }; enableEdgeToEdge(s, s) }
            AppTheme(mode) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { if (core.key.isBlank()) Welcome(core) else Main(nav) } }
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    private fun handle(i: Intent) { if (i.action == "station") i.getStringExtra("station")?.takeIf { core.station(it) != null }?.let { nav.detail = it }
        if (i.action == "place") i.getStringExtra("place")?.takeIf { p -> core.data.places.any { it.id == p } }?.let { p -> nav.detail = null; nav.selected = null; nav.tab = 0; core.update { it.copy(selected = p) } } }
}

@Composable private fun ComponentActivity.Main(nav: Nav) {
    val core = core; val motion = MaterialTheme.motionScheme
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) { core.foreground(true); onStopOrDispose { core.foreground(false, isChangingConfigurations) } }
    LifecycleResumeEffect(core.data.selected, nav.tab, core.key, core.data.settings.auto) { if (nav.tab < 2) core.show(nav.tab == 1); onPauseOrDispose { } }
    val home = core.data.home; LaunchedEffect(core.data.carTab) { if (nav.tab == 3 && !core.data.carTab) nav.tab = 0 }
    BackHandler(nav.detail == null && nav.tab != home) { nav.tab = home }
    BackHandler(nav.detail == null && nav.tab == 0 && nav.selected != null) { nav.selected = null }
    BackHandler(nav.detail == null && nav.tab == 2 && nav.page != null) { nav.page = null }
    Box {
        Scaffold(Modifier.covered(nav.detail != null), snackbarHost = { if (nav.detail == null) SnackbarHost(nav.snack) }, contentWindowInsets = WindowInsets(0), bottomBar = {
            ShortNavigationBar { listOfNotNull(Triple(tr(S.places), R.ic_map, 0), Triple(tr(S.widget_favs), if (nav.tab == 1) R.ic_star_fill else R.ic_star, 1), if (core.data.carTab) Triple(tr(S.car), R.ic_directions_car, 3) else null, Triple(tr(S.settings), R.ic_settings, 2)).forEach { (t, i, n) -> ShortNavigationBarItem(nav.tab == n, { if (n == 2) nav.page = null; nav.tab = n }, { Ic(i) }, { Text(t) }) } }
        }) { pad ->
            Box(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize()) {
                // Bleibt im Hintergrund erhalten, damit Karte und Listenposition nicht verloren gehen
                val places = updateTransition(nav.tab == 0, "orte"); val alpha by places.animateFloat({ if (targetState) tween(IN, OUT) else tween(OUT) }, "Deckkraft") { if (it) 1f else 0f }; val shift by places.animateFloat({ tween(OUT + IN, easing = GLIDE) }, "Versatz") { if (it) 0f else -1f }
                Box(Modifier.covered(nav.tab != 0).graphicsLayer { this.alpha = alpha; translationX = shift * size.width / SHIFT }) { PlacesScreen(core, nav) }
                // Erst blendet der alte Reiter aus, dann der neue ein: Nie liegen zwei halb durchsichtige Ebenen übereinander
                val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                AnimatedContent(nav.tab, transitionSpec = { val dir = if (ORDER.indexOf(targetState) > ORDER.indexOf(initialState)) 1 else -1
                    (fadeIn(tween(IN, OUT)) + slideInHorizontally(tween(OUT + IN, easing = GLIDE)) { dir * it / SHIFT }) togetherWith (fadeOut(tween(OUT)) + slideOutHorizontally(tween(OUT + IN, easing = GLIDE)) { -dir * it / SHIFT }) using null }, label = "Reiter") { t -> saved.SaveableStateProvider(t) { when (t) {
                    1 -> Surface(Modifier.fillMaxSize()) { FavScreen(core, nav) }; 2 -> Surface(Modifier.fillMaxSize()) { SettingsScreen(core, nav) }; 3 -> Surface(Modifier.fillMaxSize()) { CarScreen(core) }; else -> Box(Modifier.fillMaxSize()) } } }
            }
        }
        var back by remember { mutableFloatStateOf(0f) }
        PredictiveBackHandler(nav.detail != null) { f -> try { f.collect { back = it.progress }; nav.detail = null } catch (_: CancellationException) { back = 0f } }
        AnimatedContent(nav.detail, transitionSpec = { (fadeIn(motion.defaultEffectsSpec()) + slideInHorizontally(motion.defaultSpatialSpec()) { it / 4 }) togetherWith (fadeOut(motion.fastEffectsSpec()) + slideOutHorizontally(motion.defaultSpatialSpec()) { it / 4 }) using null }, label = "Details") { id ->
            if (id != null) { LaunchedEffect(id) { back = 0f }
                Surface(Modifier.fillMaxSize().graphicsLayer { val s = 1 - back * .1f; scaleX = s; scaleY = s; clip = back > 0; shape = RoundedCornerShape(28.dp) }) {
                    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder(); holder.SaveableStateProvider(id) { DetailScreen(core, nav, id) } } }
            else Box(Modifier.fillMaxSize())
        }
    }
}
/** Reiterwechsel: Dauer von Aus- und Einblenden in ms, Versatz als Bruchteil der Breite */
private const val OUT = 80; private const val IN = 220; private const val SHIFT = 12
private val GLIDE = CubicBezierEasing(.05f, .7f, .1f, 1f)
/** Verdeckte Ebenen für Vorlesehilfen ausblenden */
private fun Modifier.covered(yes: Boolean) = if (yes) clearAndSetSemantics { } else this
/** Reihenfolge der Reiter in der Leiste, für die Richtung der Animation */
private val ORDER = listOf(0, 1, 3, 2)
