package de.local.spritpreise.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.animation.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import de.local.spritpreise.Nav
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import kotlinx.coroutines.*
import java.time.LocalDate

private val UUID_RE = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private const val SIGNUP = "https://onboarding.tankerkoenig.de"

/** Eingabe samt Prüfung am Server (über die ältere Preisabfrage, denn die Umkreissuche der Version 4 nimmt auch falsche Keys an); bei fehlender Verbindung wird der Key trotzdem übernommen. */
@Composable private fun KeyField(core: Core, onDone: () -> Unit) {
    var t by rememberSaveable { mutableStateOf("") }; val c = core.check; OnGone { c.stop() }; val busy = c.busy; val until = c.until
    fun save() { val k = UUID_RE.find(t)?.value; if (k == null) { c.err = tr(S.key_format); return }
        c.run(core.scope) { try { core.patient({ t, _ -> c.until = t }) { c.until = 0; Api.prices(k, listOf("474e5046-deaf-4f9b-9a32-9797b778f047"), Rate.QUICK) } } catch (e: ApiException) { if (e.badKey) { c.err = e.message; return@run } }
            core.changeKey(k); onDone() } }
    OutlinedTextField(t, { t = it; c.err = null }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text(tr(S.key_label)) }, placeholder = { Text("xxxxxxxx-xxxx-…") }, singleLine = true, isError = c.err != null, supportingText = c.err?.let { { Text(it) } }, leadingIcon = { Ic(R.ic_key) }, shape = segment(0, 1),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Password, ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }))
    Button({ save() }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp), !busy && t.isNotBlank(), colors = buttonColors()) { if (until > 0) Text(tr(S.key_wait, seconds(until))) else if (busy) LoadingIndicator(Modifier.size(28.dp)) else Text(tr(S.key_check), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

@Composable fun Welcome(core: Core) { val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(side(24.dp, false, 480.dp), 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp)); Surface(Modifier.size(128.dp), MaterialShapes.Cookie9Sided.toShape(), cs.primaryContainer) { Box(contentAlignment = Alignment.Center) { Ic(R.ic_local_gas_station, null, Modifier.size(56.dp)) } }
        Text("Spritpreise", Modifier.padding(top = 24.dp).semantics { heading() }, style = MaterialTheme.typography.displaySmallEmphasized)
        Text(tr(S.welcome), Modifier.padding(vertical = 12.dp), cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(tr(S.welcome_text), Modifier.padding(bottom = 16.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (core.keyLost) Text(tr(S.key_lost), Modifier.padding(bottom = 12.dp), cs.error, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        KeyField(core) {}
        OutlinedButton({ open(ctx, SIGNUP) { core.check.err = it } }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp), shapes = ButtonDefaults.shapes()) { Ic(R.ic_open_in_new, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.key_get)) }
        TextButton({ core.changeKey(DEMO_KEY) }, Modifier.padding(top = 8.dp)) { Text(tr(S.demo_try)) }
    }
}

/** Unterseiten der Einstellungen */
enum class Page(val title: Int, val text: Int, val icon: Int) {
    PRICES(S.page_prices, S.page_prices_text, R.ic_refresh), ALARMS(S.alarms, S.page_alarms_text, R.ic_notifications), CARS(S.page_cars, 0, R.ic_directions_car),
    LOOK(S.page_look, S.page_look_text, R.ic_palette), WIDGETS(S.page_widgets, S.page_widgets_text, R.ic_widgets), DATA(S.page_data, S.page_data_text, R.ic_info) }

@Composable private fun Sub(t: String, modifier: Modifier = Modifier) = Text(t, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
@Composable private fun Toggle(i: Int, n: Int, title: String, text: String, on: Boolean, more: @Composable () -> Unit = {}, onChange: (Boolean) -> Unit) = Segment(i, n, onClick = { onChange(!on) }, on = on) {
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(title); Sub(text) }; Switch(on, null, Modifier.padding(start = 12.dp)) }; more() }
/** Antippen ändert den Wert: Der Stift macht das kenntlich */
@Composable private fun Editable(content: @Composable ColumnScope.() -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f), content = content); Ic(R.ic_edit, null, Modifier.padding(start = 12.dp).size(20.dp)) }
@Composable private fun Confirm(title: String, text: String, yes: String, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(onClose, { TextButton({ onClose(); onYes() }) { Text(yes) } }, dismissButton = { TextButton(onClose) { Text(tr(S.cancel)) } }, title = { Text(title) }, text = { Roll { Text(text) } })

@Composable fun SettingsScreen(core: Core, nav: Nav) {
    val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val motion = MaterialTheme.motionScheme; val saved = rememberSaveableStateHolder()
    fun say(t: String) { core.scope.launch { nav.snack.currentSnackbarData?.dismiss(); nav.snack.showSnackbar(t) } }
    AnimatedContent(nav.page, transitionSpec = { val dir = if (targetState != null) 1 else -1
        (fadeIn(motion.defaultEffectsSpec()) + slideInHorizontally(motion.defaultSpatialSpec()) { dir * it / 8 }) togetherWith fadeOut(motion.fastEffectsSpec()) using null }, label = "seite") { page -> saved.SaveableStateProvider(page?.name ?: "") {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = side(16.dp)).padding(top = 12.dp, bottom = 24.dp), Arrangement.spacedBy(2.dp)) {
            if (page == null) { Text(tr(S.settings), Modifier.padding(start = 4.dp, bottom = 16.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized)
                Page.entries.forEachIndexed { i, p -> Segment(i, Page.entries.size, onClick = { nav.page = p }) { Row(verticalAlignment = Alignment.CenterVertically) { Surface(Modifier.size(40.dp), CircleShape, MaterialTheme.colorScheme.secondaryContainer) { Box(contentAlignment = Alignment.Center) { Ic(p.icon, null, Modifier.size(22.dp)) } }; Spacer(Modifier.width(16.dp))
                    Column { Text(tr(p.title), style = MaterialTheme.typography.titleMedium); Sub(if (p == Page.CARS && !core.data.settings.vehicles) tr(S.page_cars_text) else if (p == Page.CARS) (core.data.car?.let { "${it.name} · " } ?: "") + "${core.data.fuel.label} · ${tr(S.per_100, num(core.data.per100))}" else if (p == Page.DATA && (core.backups.error != null || core.backups.homeless || core.data.settings.backup && core.backups.undecided)) tr(S.auto_alert_short) else tr(p.text)) } } } }
            } else { Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) { IconButton({ nav.page = null }, modifier = Modifier.offset(x = (-8).dp), shapes = IconButtonDefaults.shapes()) { Ic(R.ic_arrow_back, tr(S.back)) }; Text(tr(page.title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmallEmphasized) }
                when (page) { Page.PRICES -> PricesPage(core, nav); Page.ALARMS -> AlarmsPage(core, nav); Page.CARS -> CarsPage(core, nav); Page.LOOK -> LookPage(core); Page.WIDGETS -> WidgetsPage(core); Page.DATA -> DataPage(core, ::say) } }
        } } }
    if (nav.keyEdit) ModalBottomSheet({ nav.keyEdit = false }, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) { Text(tr(S.key_edit), Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized); KeyField(core) { nav.keyEdit = false; say(tr(S.key_saved)) }; TextButton({ open(ctx, SIGNUP) { core.check.err = it } }, Modifier.fillMaxWidth()) { Text(tr(S.key_get)) } } }
}

@Composable private fun PricesPage(core: Core, nav: Nav) { val set = core.data.settings; val cs = MaterialTheme.colorScheme
    Segment(0, 4, onClick = { nav.keyEdit = true }) { Editable { Text(tr(S.key)); Text(if (core.demo) tr(S.key_demo) else tr(S.key_own, core.key.takeLast(4)) + if (core.keyBare) "\n" + tr(S.key_bare) else "", color = if (core.demo) cs.error else cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) } }
    Toggle(1, 4, tr(S.auto), tr(if (set.auto) S.auto_on else S.auto_off), set.auto) { on -> core.settings { it.copy(auto = on) } }
    Toggle(2, 4, tr(S.strict), tr(if (set.strict) S.strict_on else S.strict_off), set.strict) { on -> core.settings { it.copy(strict = on) } }
    Segment(3, 4) { Text(tr(S.bg)); Sub(tr(S.bg_text), Modifier.padding(bottom = 8.dp)); Choice(listOf(0, 1, 2, 4), set.background, { if (it == 0) tr(S.off) else tr(S.n_h, it) }, Modifier.fillMaxWidth(), tr(S.bg)) { h -> core.settings { it.copy(background = h) } } }
}

@Composable private fun AlarmsPage(core: Core, nav: Nav) { val set = core.data.settings; var pick by rememberSaveable { mutableIntStateOf(0) }; OnOpened { pick = 0 } // Ruhezeit: 1 = Beginn, 2 = Ende
    if (core.data.alarms.isNotEmpty() || core.data.placeAlarms.isNotEmpty()) MuteCard(Modifier.padding(bottom = 8.dp))
    Toggle(0, 1, tr(S.quiet), tr(S.quiet_text), set.quiet, { if (set.quiet) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { val a = tr(S.quiet_from, clock(set.quietFrom)); val b = tr(S.quiet_to, clock(set.quietTo))
        OutlinedButton({ pick = 1 }, Modifier.semantics { contentDescription = a }) { Text(clock(set.quietFrom)) }; Text(tr(S.until), Modifier.padding(horizontal = 12.dp)); OutlinedButton({ pick = 2 }, Modifier.semantics { contentDescription = b }) { Text(clock(set.quietTo)) } } }) { on -> core.settings { it.copy(quiet = on) } }
    Hint(tr(S.alarms_how, tr(S.page_prices)))
    Segment(0, 1, Modifier.padding(bottom = 8.dp), { nav.page = Page.PRICES }) { Text(tr(S.bg)); Sub(if (set.background == 0) tr(S.off) else tr(S.n_h, set.background)) }
    // Viele Hersteller bremsen Apps im Hintergrund stärker als Android selbst
    val ctx = LocalContext.current; fun free() = ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    var free by remember { mutableStateOf(free()) }; androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { free = free(); onPauseOrDispose { } }
    if (!free) Segment(0, 1, onClick = { try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: android.content.ActivityNotFoundException) { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))) } }) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.battery)); Sub(tr(S.battery_text)) }; Ic(R.ic_open_in_new, null, Modifier.padding(start = 12.dp).size(20.dp)) } }
    if (pick > 0) { val v = if (pick == 1) set.quietFrom else set.quietTo; val st = rememberTimePickerState(v / 60, v % 60, true)
        AlertDialog({ pick = 0 }, { TextButton({ val m = st.hour * 60 + st.minute; core.settings { if (pick == 1) it.copy(quietFrom = m) else it.copy(quietTo = m) }; pick = 0 }) { Text(tr(S.apply)) } }, dismissButton = { TextButton({ pick = 0 }) { Text(tr(S.cancel)) } }, title = { Text(tr(if (pick == 1) S.quiet_from_q else S.quiet_to_q)) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { TimePicker(st) } }) }
}

@Composable private fun Tank(liters: Int, set: (Int) -> Unit) = Stepper(tr(S.tank), tr(S.liters_n, liters), { set((liters - 5).coerceAtLeast(5)) }) { set((liters + 5).coerceAtMost(200)) }
@Composable private fun Use(per100: Double, set: (Double) -> Unit) { val v = Math.round(per100 * 10); Stepper(tr(S.use), tr(S.per_100, num(per100)), { set(((v - 1) / 10.0).coerceAtLeast(2.0)) }) { set(((v + 1) / 10.0).coerceAtMost(30.0)) } }

@Composable private fun CarsPage(core: Core, nav: Nav) { val d = core.data; val set = d.settings; val cs = MaterialTheme.colorScheme; var edit by rememberSaveable { mutableStateOf<String?>(null) }; OnOpened { edit = null }
    val n0 = if (set.vehicles) 2 else 1; Toggle(0, n0, tr(S.cars), tr(if (set.vehicles) S.cars_on else S.cars_off), set.vehicles) { core.useVehicles(it) }
    if (set.vehicles) Toggle(1, 2, tr(S.book), tr(S.book_text), set.carTab) { on -> core.settings { it.copy(carTab = on) } }
    if (!set.vehicles) { Section(tr(S.values))
        Segment(0, 3) { Text(tr(S.fuel_mine)); Sub(tr(S.fuel_mine_text), Modifier.padding(bottom = 8.dp)); Choice(Fuel.entries, set.fuel, { it.label }, Modifier.fillMaxWidth(), tr(S.fuel_mine), { it.short }) { core.standard(it) } }
        Segment(1, 3) { Tank(set.liters) { l -> core.settings { it.copy(liters = l) } } }
        Segment(2, 3) { Use(set.consumption) { u -> core.settings { it.copy(consumption = u) } } }
    } else { Section(tr(S.cars_mine)); val n = d.vehicles.size + 1
        d.vehicles.forEachIndexed { i, v -> val on = v.id == d.car?.id; Segment(i, n, Modifier.semantics { selected = on }, { core.selectVehicle(v.id) }, if (on) cs.secondaryContainer else cs.surfaceContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (on) R.ic_check else R.ic_directions_car); Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) { Text(v.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Sub("${v.fuel.label} · ${tr(S.liters_n, v.liters)} · ${tr(S.per_100, num(v.per100))}") }; IconButton({ edit = v.id }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_edit, tr(S.car_edit, v.name)) } } } }
        Segment(n - 1, n, onClick = { edit = core.addVehicle() }) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_add); Spacer(Modifier.width(16.dp)); Text(tr(S.car_add)) } }
        Sub(tr(S.cars_note), Modifier.padding(8.dp, 12.dp))
    }
    d.vehicles.firstOrNull { it.id == edit }?.let { VehicleSheet(core, nav, it) { edit = null } }
}

/** Änderungen gelten sofort */
@Composable fun VehicleSheet(core: Core, nav: Nav, v: Vehicle, onClose: () -> Unit) = ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(true)) {
    val high = MaterialTheme.colorScheme.surfaceContainerHigh; var name by rememberSaveable { mutableStateOf(v.name) }; var ask by rememberSaveable { mutableStateOf(false) }
    fun change(f: (Vehicle) -> Vehicle) = core.changeVehicle(v.id, f)
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(2.dp)) {
        FlowRow(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 12.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) { Text(tr(S.car), style = MaterialTheme.typography.headlineSmallEmphasized); Button(onClose, colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Text(tr(S.done)) } }
        OutlinedTextField(name, { name = it.take(30); if (name.isNotBlank()) change { c -> c.copy(name = name.trim()) } }, Modifier.fillMaxWidth().padding(bottom = 12.dp), label = { Text(tr(S.name)) }, isError = name.isBlank(), singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words))
        Segment(0, 3, color = high) { Text(tr(S.fuel), Modifier.padding(bottom = 8.dp)); Choice(Fuel.entries, v.fuel, { it.label }, Modifier.fillMaxWidth(), tr(S.fuel), { it.short }) { f -> change { it.copy(fuel = f) } } }
        Segment(1, 3, color = high) { Tank(v.liters) { l -> change { it.copy(liters = l) } } }
        Segment(2, 3, color = high) { Text(tr(S.use), Modifier.padding(bottom = 8.dp)); Choice(listOf(false, true), v.auto, { tr(if (it) S.use_auto else S.use_manual) }, Modifier.fillMaxWidth(), tr(S.use)) { a -> change { it.copy(auto = a) } }
            Spacer(Modifier.height(12.dp)); if (!v.auto) Use(v.consumption) { u -> change { it.copy(consumption = u) } } else Fills(core, nav, v, onClose) }
        TextButton({ ask = true }, Modifier.padding(top = 8.dp)) { Ic(R.ic_delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.car_delete)) }
    }
    if (ask) Confirm(tr(S.car_delete_q, v.name), tr(S.car_delete_text), tr(S.delete), { ask = false }) { onClose(); core.removeVehicle(v.id) }
}

/** Berechneter Verbrauch mit den letzten Einträgen des Tankbuchs */
@Composable private fun Fills(core: Core, nav: Nav, v: Vehicle, onLeave: () -> Unit) { val m = v.measured; if (m != null && v.book.open) Sub(tr(S.partial_open), Modifier.padding(bottom = 8.dp)); var edit by rememberSaveable { mutableStateOf<Int?>(null) }
    if (m != null) Text(tr(S.use_result, num(m), v.counted), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium) else Sub(tr(S.use_until, num(v.consumption)), Modifier.padding(bottom = 8.dp))
    if (v.fills.isEmpty()) Sub(tr(S.fill_first))
    Button({ onLeave(); nav.fillAt = null; nav.fill = v.id }, ButtonDefaults.shapes(), Modifier.padding(vertical = 8.dp), colors = buttonColors()) { Text(tr(S.fill_add)) }
    val l = (if (core.data.carTab) v.fills.takeLast(3) else v.fills).asReversed(); l.forEachIndexed { i, f -> FillRow(v, f, i, l.size, MaterialTheme.colorScheme.surfaceContainerLow, Modifier.padding(bottom = 2.dp)) { edit = f.km } }
    v.fills.firstOrNull { it.km == edit }?.let { FillDialog(core, v, it) { edit = null } }
}

@Composable private fun LookPage(core: Core) { val set = core.data.settings; val ctx = LocalContext.current; val act = androidx.activity.compose.LocalActivity.current
    // Ab Android 13 steht die Sprache auch in den Systemeinstellungen der App
    val lang = de.local.spritpreise.Language.chosen(ctx)
    Segment(0, 4) { Text(tr(S.language)); Sub(tr(S.language_text), Modifier.padding(bottom = 8.dp)); Choice(listOf("", "de", "en"), lang, { when (it) { "de" -> "Deutsch"; "en" -> "English"; else -> tr(S.system) } }, Modifier.fillMaxWidth(), tr(S.language)) { t -> if (t != lang) act?.let { de.local.spritpreise.Language.choose(it, t) } } }
    Segment(1, 4) { Text(tr(S.theme), Modifier.padding(bottom = 8.dp)); Choice(ThemeMode.entries, set.theme, { it.label }, Modifier.fillMaxWidth(), tr(S.theme)) { m -> core.settings { it.copy(theme = m) } } }
    Segment(2, 4) { Text(tr(S.start_tab)); Sub(tr(S.start_tab_text), Modifier.padding(bottom = 8.dp)); Choice(if (core.data.carTab) listOf(0, 1, 3) else listOf(0, 1), core.data.home, { tr(when (it) { 0 -> S.places; 1 -> S.widget_favs; else -> S.book }) }, Modifier.fillMaxWidth(), tr(S.start_tab)) { t -> core.settings { it.copy(start = t) } } }
    Toggle(3, 4, tr(S.map), tr(S.map_text), set.showMap) { on -> core.settings { it.copy(showMap = on) } }
    Section(tr(S.stations))
    Toggle(0, 2, tr(S.lacking), tr(S.lacking_text), set.showLacking) { on -> core.settings { it.copy(showLacking = on) } }
    Segment(1, 2) { Text(tr(S.soon)); Sub(tr(S.soon_text), Modifier.padding(bottom = 8.dp)); Choice(listOf(0, 15, 30, 60), set.closingSoon, { if (it == 0) tr(S.off) else tr(S.n_min, it) }, Modifier.fillMaxWidth(), tr(S.soon)) { m -> core.settings { it.copy(closingSoon = m) } } }
    Section(tr(S.hidden)); val l = core.data.hidden
    if (l.isEmpty()) Segment(0, 1) { Sub(tr(S.hidden_none)) } else l.forEachIndexed { i, h -> Segment(i, l.size) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(h.name); Sub(h.address) }; IconButton({ core.unhide(h.id) }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_visibility, "${tr(S.unhide)}: ${h.name}") } } } }
}

@Composable private fun WidgetsPage(core: Core) { val set = core.data.settings
    Segment(0, 1) { Text(tr(S.backdrop)); Sub(tr(when (set.widgets) { Backdrop.FULL -> S.backdrop_full; Backdrop.TINT -> S.backdrop_tint; Backdrop.CLEAR -> S.backdrop_clear }), Modifier.padding(bottom = 8.dp)); Choice(Backdrop.entries, set.widgets, { it.label }, Modifier.fillMaxWidth(), tr(S.backdrop)) { b -> core.settings { it.copy(widgets = b) } } }
    Hint(tr(S.widgets_how)); TileHint(core.data.settings.vehicles); Shortcuts(core)
}

/** Ab Android 13 lässt sich die Kachel direkt hinzufügen, davor nur in den Schnelleinstellungen selbst */
@Composable private fun TileHint(vehicles: Boolean) { val ctx = LocalContext.current; var note by rememberSaveable { mutableIntStateOf(0) }; Section(tr(S.tile)); val add = if (android.os.Build.VERSION.SDK_INT >= 33) { { de.local.spritpreise.addTile(ctx) { r -> note = when (r) { 0, 2 -> 0; 1 -> S.tile_there; else -> S.tile_how } } } } else null
    Segment(0, 1, onClick = add) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.fill_add)); Sub(tr(if (note != 0) note else if (add != null) S.tile_add else S.tile_how)); if (!vehicles) Sub(tr(S.tile_cars)) }; if (add != null) Ic(R.ic_add) } } }

/** Auswahl und Reihenfolge der Shortcuts am App-Symbol */
@Composable private fun Shortcuts(core: Core) { val high = MaterialTheme.colorScheme.onSurfaceVariant; val on = Shortcut.chosen(core.data); val off = Shortcut.all(core.data).filter { a -> on.none { it.key == a.key } }
    // Gewähltes, das es gerade nicht gibt (z. B. bei ausgeschalteten Fahrzeugen), bleibt gemerkt
    fun save(l: List<String>) = core.settings { s -> s.copy(shortcuts = l + s.shortcuts.filter { k -> on.none { it.key == k } && k !in l }) }
    Section(tr(S.sc)); Sub(tr(S.sc_text), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp))
    if (on.isEmpty()) Segment(0, 1) { Sub(tr(S.sc_none)) }
    on.forEachIndexed { i, x -> key(x.key) { Segment(i, on.size) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(shortcutIcon(x.kind)); Spacer(Modifier.width(16.dp)); Text(x.label, Modifier.weight(1f)); var menu by remember { mutableStateOf(false) }
        fun move(by: Int) { menu = false; save(on.map { it.key }.toMutableList().apply { add(i + by, removeAt(i)) }) }
        Box { IconButton({ menu = true }) { Ic(R.ic_more_vert, tr(S.options_of, x.label)) }; DropdownMenu(menu, { menu = false }) {
            if (i > 0) DropdownMenuItem({ Text(tr(S.forward)) }, { move(-1) }, leadingIcon = { Ic(R.ic_arrow_upward) }); if (i < on.lastIndex) DropdownMenuItem({ Text(tr(S.backward)) }, { move(1) }, leadingIcon = { Ic(R.ic_arrow_downward) })
            DropdownMenuItem({ Text(tr(S.remove)) }, { menu = false; core.settings { s -> s.copy(shortcuts = s.shortcuts - x.key) } }, leadingIcon = { Ic(R.ic_delete) }) } } } } } }
    if (off.isNotEmpty()) { Section(tr(S.sc_more)); off.forEachIndexed { i, x -> key(x.key) { val add = tr(S.sc_add, x.label); Segment(i, off.size, Modifier.semantics { onClick(add) { save(on.map { it.key } + x.key); true } }, { save(on.map { it.key } + x.key) }) { Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Ic(shortcutIcon(x.kind), tint = high); Spacer(Modifier.width(16.dp)); Text(x.label, Modifier.weight(1f)); Ic(R.ic_add) } } } } }
}
fun shortcutIcon(k: Shortcut.Kind) = when (k) { Shortcut.Kind.FILL -> R.ic_add; Shortcut.Kind.FAVS -> R.ic_star_fill; Shortcut.Kind.HERE -> R.ic_my_location; Shortcut.Kind.BOOK -> R.ic_directions_car; Shortcut.Kind.CHEAP -> R.ic_arrow_downward; Shortcut.Kind.SEARCH -> R.ic_search; Shortcut.Kind.PLACE -> R.ic_location_on; Shortcut.Kind.STATION -> R.ic_local_gas_station }

@Composable private fun DataPage(core: Core, say: (String) -> Unit) { val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme; var pending by rememberSaveable { mutableStateOf<String?>(null) }; var ask by rememberSaveable { mutableStateOf(false) }; var choose by rememberSaveable { mutableStateOf(false) }
    var bare by rememberSaveable { mutableStateOf(false) }; var all by rememberSaveable { mutableStateOf(true) }; var seal by rememberSaveable { mutableStateOf(true) }
    OnOpened { pending = null; ask = false; choose = false; bare = false }
    val auto = core.backups; val set = core.data.settings; val photos = core.data.photos
    fun save(u: android.net.Uri?) { if (u != null) core.scope.launch { say(try { auto.export(u, all && photos.isNotEmpty(), seal && auto.sealed); tr(S.backup_saved) } catch (e: CancellationException) { throw e } catch (e: Exception) { tr(S.backup_failed, e.why()) }) } }
    val plain = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { save(it) }; val zip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { save(it) }; val safe = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { save(it) }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) pending = u.toString() }
    // Läuft unabhängig von dieser Seite zu Ende
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) core.scope.launch { if (auto.choose(u)) { if (!auto.undecided && auto.last > 0) say(tr(S.backup_saved)) } else if (auto.error == null) say(tr(S.auto_failed, auto.reason.ifEmpty { tr(S.err_unknown) })) } }
    fun pickFolder() = try { folder.launch(null) } catch (_: android.content.ActivityNotFoundException) { say(tr(S.auto_no_picker)) }
    fun sync() { core.scope.launch { if (Keep.empty(core.data)) say(tr(S.auto_nothing)) else if (auto.run(true)) say(tr(S.auto_done)) } }
    val file = "Spritpreise-${tr(S.backup)}-${LocalDate.now()}"
    Section(tr(S.auto_backup)); val n = if (set.backup && auto.folder != null) 5 else if (auto.folder != null) 2 else 1
    // Beim Umstieg von 1.10 einmal fragen, danach entscheidet der Schalter
    if (auto.unasked && set.backup) Surface(Modifier.fillMaxWidth().padding(bottom = 6.dp), segment(0, 1), cs.primaryContainer) { Column(Modifier.padding(16.dp, 12.dp)) { Text(tr(S.seal_new)); FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) { TextButton({ if (auto.sealed) auto.encrypt(true) else auto.ask(Ask.SET) }, shape = RoundedCornerShape(4.dp), contentPadding = PaddingValues(0.dp)) { Text(tr(if (auto.sealed) S.seal_do else S.seal_set)) }; TextButton({ auto.encrypt(false) }, shape = RoundedCornerShape(4.dp), contentPadding = PaddingValues(0.dp)) { Text(tr(S.seal_without)) } } } }
    val key = set.backup && auto.undecided || auto.stuck
    if (key) Surface(Modifier.fillMaxWidth().padding(bottom = 6.dp), segment(0, 1), cs.errorContainer) { Column(Modifier.padding(16.dp, 12.dp)) { Text(tr(if (auto.stuck) auto.stuckText else S.seal_missing)); TextButton({ auto.ask(if (auto.stuck) Ask.OPEN else Ask.SET) }, colors = ButtonDefaults.textButtonColors(contentColor = cs.onErrorContainer), shape = RoundedCornerShape(4.dp), contentPadding = PaddingValues(0.dp)) { Text(tr(if (auto.stuck) S.seal_enter else S.seal_set)) } } }
    val trouble = if (key && !auto.plain) null else if (auto.homeless) tr(S.auto_homeless) else auto.error?.let { if (it == REST) tr(S.seal_rest) else tr(S.auto_failed, reasonOf(it)) }
    if (trouble != null) Surface(Modifier.fillMaxWidth().padding(bottom = 6.dp), segment(0, 1), cs.errorContainer) { Column(Modifier.padding(16.dp, 12.dp)) { Text(trouble); val pick = auto.folder == null || auto.error == GONE || auto.error == NO_ACCESS
        // Einen anderen Ordner nur anbieten, wo er hilft; laufendes Umstellen braucht keinen Knopf
        if (pick || set.backup && auto.error != REST) TextButton({ if (pick) pickFolder() else sync() }, enabled = pick || !auto.busy, colors = ButtonDefaults.textButtonColors(contentColor = cs.onErrorContainer), shape = RoundedCornerShape(4.dp), contentPadding = PaddingValues(0.dp)) { Text(tr(if (pick) S.auto_pick else S.auto_now)) } } }
    Toggle(0, n, tr(S.auto_do), if (!set.backup) tr(S.auto_text) else if (auto.busy) tr(S.auto_busy) else if (auto.last > 0) tr(S.auto_last, "${date(local(auto.last).toLocalDate())}, ${local(auto.last).toLocalTime().let { clock(it.hour * 60 + it.minute) }}") else tr(S.auto_never), set.backup) { on -> if (on && auto.folder == null) pickFolder() else { core.settings { it.copy(backup = on) }; if (on) core.scope.launch { auto.run(true) } } }
    if (n == 5) { Segment(1, n, onClick = { pickFolder() }) { Editable { Text(tr(S.auto_folder)); Sub(auto.folder.orEmpty()) } }
        Segment(2, n) { Text(tr(S.auto_every)); Sub(tr(if (set.backupEvery == Every.CHANGE) S.auto_every_change else S.auto_every_text), Modifier.padding(bottom = 8.dp)); BoxWithConstraints { val each = if (maxWidth < 330.dp * LocalDensity.current.fontScale) 2 else 4; Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Every.entries.chunked(each).forEach { row -> Choice(row, set.backupEvery, { it.label }, Modifier.fillMaxWidth(), tr(S.auto_every)) { e -> core.settings { it.copy(backupEvery = e) } } } } } }
        Segment(3, n) { var t by rememberSaveable(set.backupKeep) { mutableStateOf(set.backupKeep.toString()) }; val bad = t.toIntOrNull() !in Keep.COUNT; val focus = LocalFocusManager.current
            // Erst nach dem Bestätigen: Beim Tippen von 30 stünde sonst kurz eine 3 da, und eine Sicherung löschte bis auf drei Stände alles
            fun apply() { if (!bad) { core.broken(false); core.settings { it.copy(backupKeep = t.toInt()) }; focus.clearFocus() } }
            Text(tr(S.auto_keep)); Sub(tr(S.auto_keep_text), Modifier.padding(bottom = 8.dp)); OutlinedTextField(t, { x -> t = x.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(), label = { Text(tr(S.auto_count)) }, isError = bad, supportingText = if (bad) { { Text(tr(S.auto_count_bad, Keep.COUNT.last)) } } else null, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { apply() })
            if (!bad && (t.toInt() != set.backupKeep || core.broken)) Button({ apply() }, Modifier.padding(top = 4.dp)) { Text(tr(S.apply)) }
            if (set.backupEvery == Every.CHANGE && set.backupKeep < MANY) AssistChip({ core.broken(false); core.settings { it.copy(backupKeep = MANY) } }, { Text(tr(S.auto_many, MANY), Modifier.padding(vertical = 6.dp)) }, Modifier.padding(top = 4.dp)) } }
    if (n > 1) Segment(n - 1, n) { if (n == 5) TextButton(::sync, enabled = !auto.busy, shape = RoundedCornerShape(4.dp), contentPadding = PaddingValues(0.dp)) { Text(tr(S.auto_now)) }; TextButton({ choose = true }, enabled = !auto.busy, shape = RoundedCornerShape(4.dp), contentPadding = PaddingValues(0.dp)) { Text(tr(S.auto_restore)) } }
    Section(tr(S.backup_manual))
    Segment(0, 2, onClick = { if (auto.exporting) {} else { all = true; seal = auto.sealed; ask = true } }) { Text(tr(S.backup_save)); Sub(tr(if (auto.exporting) S.auto_busy else S.backup_save_text)) }
    Segment(1, 2, onClick = { load.go(ctx, arrayOf("*/*")) }) { Text(tr(S.backup_load)); Sub(tr(S.backup_load_text)) }
    Section(tr(S.seal)); val k = if (auto.sealed) 3 else 1
    Toggle(0, k, tr(S.seal_auto), tr(if (auto.sealed) if (auto.plain) S.seal_off else S.seal_on else S.seal_none), auto.sealed && !auto.plain) { on -> if (!on) bare = true else if (auto.sealed) core.scope.launch { auto.encrypt(true).join(); if (auto.behind && !auto.stuck) say(tr(S.seal_rest)) } else auto.ask(Ask.SET) }
    if (k == 3) { Segment(1, k, onClick = { auto.ask(if (auto.stuck) Ask.OPEN else Ask.CHANGE) }) { Text(tr(S.seal_change)) }; Segment(2, k, onClick = { auto.ask(Ask.TEST) }) { Text(tr(S.seal_check)); Sub(tr(S.seal_check_text)) } }
    Section(tr(S.inside)); val parts = listOf(S.inside_all to S.backup_text, S.inside_auto to S.inside_auto_text, S.inside_manual to S.inside_manual_text, S.inside_csv to S.inside_csv_text, S.inside_never to S.inside_never_text)
    parts.forEachIndexed { i, (a, b) -> Segment(i, parts.size, Modifier.semantics(mergeDescendants = true) {}) { Text(tr(a), style = MaterialTheme.typography.titleSmall); Sub(tr(b)) } }
    Section(tr(S.about))
    Segment(0, 1) { Text("Spritpreise " + remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }, style = MaterialTheme.typography.titleMedium); Sub(tr(S.about_text), Modifier.padding(vertical = 8.dp))
        listOf(S.about_repo to "https://github.com/Ped1er/Spritpreise", S.about_prices to "https://creativecommons.tankerkoenig.de", S.about_map to "https://openfreemap.org", S.about_data to "https://www.openstreetmap.org/copyright").forEach { (t, u) -> TextButton({ open(ctx, u) }, shape = RoundedCornerShape(4.dp), contentPadding = PaddingValues(0.dp)) { Text(tr(t)) } } }
    /** Fehlt das Passwort, fragt ein Fenster danach und versucht es noch einmal */
    fun loaded() = core.data.photos.count { !core.photos.has(it) }.let { if (it == 0) tr(S.backup_loaded) else tr(S.backup_loaded_part, it) }
    fun restore(f: suspend (String?) -> Unit) { core.scope.launch { try { f(null); say(loaded()) } catch (e: LockedException) { auto.ask(Ask.LOAD) { p -> f(p); say(loaded()) } } catch (e: ApiException) { say(e.message!!) } catch (e: CancellationException) { throw e } catch (e: Exception) { say(tr(S.file_failed, e.why())) } } }
    pending?.let { t -> Confirm(tr(S.backup_q), tr(S.backup_q_text), tr(S.replace), { pending = null }) { restore { p -> auto.import(android.net.Uri.parse(t), p) } } }
    if (ask && auto.window == null) { val size = remember(photos) { core.photos.size(photos) }; AlertDialog({ ask = false }, { TextButton({ ask = false; if (seal && auto.sealed) safe.go(ctx, file + Seal.END) else if (all && photos.isNotEmpty()) zip.go(ctx, "$file.zip") else plain.go(ctx, "$file.json") }) { Text(tr(S.save)) } }, dismissButton = { TextButton({ ask = false }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.backup_save)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { @Composable fun Line(on: Boolean, title: String, text: String, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = change).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title, color = cs.onSurface); Sub(text) }; Switch(on, null) }
            if (photos.isNotEmpty()) Line(all, tr(S.photos_with), tr(S.photos_text, photos.size, num((size / 1e6).coerceAtLeast(.1)))) { all = it }
            Line(seal && auto.sealed, tr(S.seal), tr(if (seal && auto.sealed) S.seal_file_on else S.seal_file_off)) { on -> seal = on; if (on && !auto.sealed) auto.ask(Ask.HAND) } } }) }
    if (bare) Confirm(tr(S.seal_off_q), tr(S.seal_off_text), tr(S.seal_off_do), { bare = false }) { auto.encrypt(false) }
    if (choose) States(auto, { choose = false }) { s -> restore { p -> auto.restore(s, p) } }
}
/** So viele Stände empfiehlt die App beim Sichern nach jeder Änderung */
private const val MANY = 30

/** Stände im Ordner, neueste zuerst; nach dem Antippen wird nachgefragt */
@Composable private fun States(auto: Backups, onClose: () -> Unit, pick: (Backups.State) -> Unit) { var id by rememberSaveable { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    val l by produceState<List<Backups.State>?>(null) { value = try { auto.states() } catch (e: CancellationException) { throw e } catch (e: Exception) { err = if (e is Told) e.message else tr(S.auto_gone); emptyList() } }
    fun at(s: Backups.State) = local(s.at).let { "${date(it.toLocalDate())}, ${clock(it.hour * 60 + it.minute)}" }
    l?.firstOrNull { it.doc == id }?.let { s -> Confirm(tr(S.backup_q), "${at(s)}\n\n${tr(S.backup_q_text)} ${tr(S.auto_restore_safe)}", tr(S.replace), { id = null }) { onClose(); pick(s) }; return }
    AlertDialog(onClose, {}, dismissButton = { TextButton(onClose) { Text(tr(S.cancel)) } }, title = { Text(tr(S.auto_restore)) }, text = { val all = l; if (all == null) LoadingIndicator() else if (all.isEmpty()) Roll { Text(err ?: tr(S.auto_empty)) } else androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(all.size) { i -> Segment(i, all.size, onClick = { id = all[i].doc }, color = MaterialTheme.colorScheme.surfaceContainerHighest) { Text(at(all[i])); listOfNotNull(if (all[i].sealed) tr(S.seal_yes) else null, if (!all[i].own) tr(S.auto_other) else null).let { if (it.isNotEmpty()) Sub(it.joinToString(" · ")) } } } } })
}
