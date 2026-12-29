package de.local.spritpreise.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.*
import androidx.compose.animation.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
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
    var t by rememberSaveable { mutableStateOf("") }; var err by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var until by remember { mutableLongStateOf(0) }; val scope = rememberCoroutineScope()
    fun save() { val k = UUID_RE.find(t)?.value; if (k == null) { err = tr(S.key_format); return }
        busy = true; scope.launch { try { try { core.patient({ t, _ -> until = t }) { until = 0; Api.prices(k, listOf("474e5046-deaf-4f9b-9a32-9797b778f047"), Rate.QUICK) } } catch (e: ApiException) { if (e.badKey) { err = e.message; return@launch } }
            core.changeKey(k); onDone() } finally { busy = false; until = 0 } } }
    OutlinedTextField(t, { t = it; err = null }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text(tr(S.key_label)) }, placeholder = { Text("xxxxxxxx-xxxx-…") }, singleLine = true, isError = err != null, supportingText = err?.let { { Text(it) } }, leadingIcon = { Ic(R.ic_key) }, shape = segment(0, 1),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Password, ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }))
    Button({ save() }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp), !busy && t.isNotBlank(), colors = buttonColors()) { if (until > 0) Text(tr(S.key_wait, seconds(until))) else if (busy) LoadingIndicator(Modifier.size(28.dp)) else Text(tr(S.key_check)) }
}

@Composable fun Welcome(core: Core) { val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp)); Surface(Modifier.size(128.dp), MaterialShapes.Cookie9Sided.toShape(), cs.primaryContainer) { Box(contentAlignment = Alignment.Center) { Ic(R.ic_local_gas_station, null, Modifier.size(56.dp)) } }
        Text("Spritpreise", Modifier.padding(top = 24.dp).semantics { heading() }, style = MaterialTheme.typography.displaySmallEmphasized)
        Text(tr(S.welcome), Modifier.padding(vertical = 12.dp), cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(tr(S.welcome_text), Modifier.padding(bottom = 16.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        KeyField(core) {}
        OutlinedButton({ open(ctx, SIGNUP) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp), shapes = ButtonDefaults.shapes()) { Ic(R.ic_open_in_new, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.key_get)) }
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
@Composable private fun Confirm(title: String, text: String, yes: String, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(onClose, { TextButton({ onClose(); onYes() }) { Text(yes) } }, dismissButton = { TextButton(onClose) { Text(tr(S.cancel)) } }, title = { Text(title) }, text = { Text(text) })

@Composable fun SettingsScreen(core: Core, nav: Nav) {
    val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val motion = MaterialTheme.motionScheme; val saved = rememberSaveableStateHolder()
    fun say(t: String) { scope.launch { nav.snack.currentSnackbarData?.dismiss(); nav.snack.showSnackbar(t) } }
    AnimatedContent(nav.page, transitionSpec = { val dir = if (targetState != null) 1 else -1
        (fadeIn(motion.defaultEffectsSpec()) + slideInHorizontally(motion.defaultSpatialSpec()) { dir * it / 8 }) togetherWith fadeOut(motion.fastEffectsSpec()) using null }, label = "seite") { page -> saved.SaveableStateProvider(page?.name ?: "") {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding().verticalScroll(rememberScrollState()).padding(16.dp, 12.dp, 16.dp, 24.dp), Arrangement.spacedBy(2.dp)) {
            if (page == null) { Text(tr(S.settings), Modifier.padding(start = 4.dp, bottom = 16.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized)
                Page.entries.forEachIndexed { i, p -> Segment(i, Page.entries.size, onClick = { nav.page = p }) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(p.icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(16.dp))
                    Column { Text(tr(p.title), style = MaterialTheme.typography.titleMedium); Sub(if (p == Page.CARS) (core.data.car?.let { "${it.name} · " } ?: "") + "${core.data.fuel.label} · ${tr(S.per_100, num(core.data.per100))}" else tr(p.text)) } } } }
            } else { Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) { IconButton({ nav.page = null }, modifier = Modifier.offset(x = (-8).dp), shapes = IconButtonDefaults.shapes()) { Ic(R.ic_arrow_back, tr(S.back)) }; Text(tr(page.title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmallEmphasized) }
                when (page) { Page.PRICES -> PricesPage(core, nav); Page.ALARMS -> AlarmsPage(core); Page.CARS -> CarsPage(core); Page.LOOK -> LookPage(core); Page.WIDGETS -> WidgetsPage(core); Page.DATA -> DataPage(core, ::say) } }
        } } }
    if (nav.keyEdit) ModalBottomSheet({ nav.keyEdit = false }, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) { Text(tr(S.key_edit), Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized); KeyField(core) { nav.keyEdit = false; say(tr(S.key_saved)) }; TextButton({ open(ctx, SIGNUP) }, Modifier.fillMaxWidth()) { Text(tr(S.key_get)) } } }
}

@Composable private fun PricesPage(core: Core, nav: Nav) { val set = core.data.settings; val cs = MaterialTheme.colorScheme
    Segment(0, 4, onClick = { nav.keyEdit = true }) { Text(tr(S.key)); Text(if (core.demo) tr(S.key_demo) else tr(S.key_own, core.key.takeLast(4)), color = if (core.demo) cs.error else cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
    Toggle(1, 4, tr(S.auto), tr(if (set.auto) S.auto_on else S.auto_off), set.auto) { on -> core.settings { it.copy(auto = on) } }
    Toggle(2, 4, tr(S.strict), tr(if (set.strict) S.strict_on else S.strict_off), set.strict) { on -> core.settings { it.copy(strict = on) } }
    Segment(3, 4) { Text(tr(S.bg)); Sub(tr(S.bg_text), Modifier.padding(bottom = 8.dp)); Choice(listOf(0, 1, 2, 4), set.background, { if (it == 0) tr(S.off) else tr(S.n_h, it) }, Modifier.fillMaxWidth(), tr(S.bg)) { h -> core.settings { it.copy(background = h) } } }
}

@Composable private fun AlarmsPage(core: Core) { val set = core.data.settings; var pick by rememberSaveable { mutableIntStateOf(0) } // Ruhezeit: 1 = Beginn, 2 = Ende
    if (core.data.alarms.isNotEmpty() || core.data.placeAlarms.isNotEmpty()) MuteCard(Modifier.padding(bottom = 8.dp))
    Toggle(0, 1, tr(S.quiet), tr(S.quiet_text), set.quiet, { if (set.quiet) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { val a = tr(S.quiet_from, clock(set.quietFrom)); val b = tr(S.quiet_to, clock(set.quietTo))
        OutlinedButton({ pick = 1 }, Modifier.semantics { contentDescription = a }) { Text(clock(set.quietFrom)) }; Text(tr(S.until), Modifier.padding(horizontal = 12.dp)); OutlinedButton({ pick = 2 }, Modifier.semantics { contentDescription = b }) { Text(clock(set.quietTo)) } } }) { on -> core.settings { it.copy(quiet = on) } }
    Hint(tr(S.alarms_how, tr(S.page_prices)))
    if (pick > 0) { val v = if (pick == 1) set.quietFrom else set.quietTo; val st = rememberTimePickerState(v / 60, v % 60, true)
        AlertDialog({ pick = 0 }, { TextButton({ val m = st.hour * 60 + st.minute; core.settings { if (pick == 1) it.copy(quietFrom = m) else it.copy(quietTo = m) }; pick = 0 }) { Text(tr(S.apply)) } }, dismissButton = { TextButton({ pick = 0 }) { Text(tr(S.cancel)) } }, title = { Text(tr(if (pick == 1) S.quiet_from_q else S.quiet_to_q)) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { TimePicker(st) } }) }
}

@Composable private fun Tank(liters: Int, set: (Int) -> Unit) = Stepper(tr(S.tank), tr(S.liters_n, liters), { set((liters - 5).coerceAtLeast(5)) }) { set((liters + 5).coerceAtMost(200)) }
@Composable private fun Use(per100: Double, set: (Double) -> Unit) { val v = Math.round(per100 * 10); Stepper(tr(S.use), tr(S.per_100, num(per100)), { set(((v - 1) / 10.0).coerceAtLeast(2.0)) }) { set(((v + 1) / 10.0).coerceAtMost(30.0)) } }

@Composable private fun CarsPage(core: Core) { val d = core.data; val set = d.settings; val cs = MaterialTheme.colorScheme; var edit by rememberSaveable { mutableStateOf<String?>(null) }
    Toggle(0, 1, tr(S.cars), tr(if (set.vehicles) S.cars_on else S.cars_off), set.vehicles) { core.useVehicles(it) }
    if (!set.vehicles) { Section(tr(S.values))
        Segment(0, 3) { Text(tr(S.fuel_mine)); Sub(tr(S.fuel_mine_text), Modifier.padding(bottom = 8.dp)); Choice(Fuel.entries, set.fuel, { it.label }, Modifier.fillMaxWidth(), tr(S.fuel_mine)) { core.standard(it) } }
        Segment(1, 3) { Tank(set.liters) { l -> core.settings { it.copy(liters = l) } } }
        Segment(2, 3) { Use(set.consumption) { u -> core.settings { it.copy(consumption = u) } } }
    } else { Section(tr(S.cars_mine)); val n = d.vehicles.size + 1
        d.vehicles.forEachIndexed { i, v -> val on = v.id == d.car?.id; Segment(i, n, Modifier.semantics { selected = on }, { core.selectVehicle(v.id) }, if (on) cs.secondaryContainer else cs.surfaceContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (on) R.ic_check else R.ic_directions_car); Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) { Text(v.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Sub("${v.fuel.label} · ${tr(S.liters_n, v.liters)} · ${tr(S.per_100, num(v.per100))}") }; IconButton({ edit = v.id }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_edit, tr(S.car_edit, v.name)) } } } }
        Segment(n - 1, n, onClick = { edit = core.addVehicle() }) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_add); Spacer(Modifier.width(16.dp)); Text(tr(S.car_add)) } }
        Sub(tr(S.cars_note), Modifier.padding(8.dp, 12.dp))
    }
    d.vehicles.firstOrNull { it.id == edit }?.let { VehicleSheet(core, it) { edit = null } }
}

/** Änderungen gelten sofort */
@Composable private fun VehicleSheet(core: Core, v: Vehicle, onClose: () -> Unit) = ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(true)) {
    val high = MaterialTheme.colorScheme.surfaceContainerHigh; var name by rememberSaveable { mutableStateOf(v.name) }; var ask by rememberSaveable { mutableIntStateOf(0) } // 1 = Fahrzeug löschen, 2 = neu beginnen
    fun change(f: (Vehicle) -> Vehicle) = core.changeVehicle(v.id, f)
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(2.dp)) {
        Text(tr(S.car), Modifier.padding(start = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized)
        OutlinedTextField(name, { name = it.take(30); if (name.isNotBlank()) change { c -> c.copy(name = name.trim()) } }, Modifier.fillMaxWidth().padding(bottom = 12.dp), label = { Text(tr(S.name)) }, isError = name.isBlank(), singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words))
        Segment(0, 3, color = high) { Text(tr(S.fuel), Modifier.padding(bottom = 8.dp)); Choice(Fuel.entries, v.fuel, { it.label }, Modifier.fillMaxWidth(), tr(S.fuel)) { f -> change { it.copy(fuel = f) } } }
        Segment(1, 3, color = high) { Tank(v.liters) { l -> change { it.copy(liters = l) } } }
        Segment(2, 3, color = high) { Text(tr(S.use), Modifier.padding(bottom = 8.dp)); Choice(listOf(false, true), v.auto, { tr(if (it) S.use_auto else S.use_manual) }, Modifier.fillMaxWidth(), tr(S.use)) { a -> change { it.copy(auto = a) } }
            Spacer(Modifier.height(12.dp)); if (!v.auto) Use(v.consumption) { u -> change { it.copy(consumption = u) } } else Fills(v, { f -> change(f) }) { ask = 2 } }
        TextButton({ ask = 1 }, Modifier.padding(top = 8.dp)) { Ic(R.ic_delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.car_delete)) }
    }
    if (ask == 1) Confirm(tr(S.car_delete_q, v.name), tr(S.car_delete_text), tr(S.delete), { ask = 0 }) { onClose(); core.removeVehicle(v.id) }
    if (ask == 2) Confirm(tr(S.start_over_q), tr(S.start_over_text), tr(S.start_over), { ask = 0 }) { change { it.copy(fills = emptyList()) } }
}

/** Verbrauch aus Gesamtkilometerstand und getankten Litern */
@Composable private fun Fills(v: Vehicle, change: ((Vehicle) -> Vehicle) -> Unit, onReset: () -> Unit) { val first = v.fills.isEmpty(); val m = v.measured
    var km by rememberSaveable { mutableStateOf("") }; var liters by rememberSaveable { mutableStateOf("") }; var err by rememberSaveable { mutableStateOf<String?>(null) }; var sure by rememberSaveable { mutableStateOf(false) } // Auffälliges wurde schon gemeldet
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun enter() { val k = km.toIntOrNull() ?: return; val l = if (first) 0.0 else number(liters); err = v.problem(k, l); if (err != null) return
        if (!sure) { err = v.doubt(k, l!!); if (err != null) { sure = true; return } }; sure = false
        change { it.copy(fills = it.fills + Fill(System.currentTimeMillis(), k, l ?: 0.0)) }; km = ""; liters = ""; focus.clearFocus() }
    if (m != null) Text(tr(S.use_result, num(m), (v.fills.size - 1).coerceAtMost(10)), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium) else Sub(tr(S.use_until, num(v.consumption)), Modifier.padding(bottom = 8.dp))
    Sub(tr(if (first) S.use_start else S.use_next), Modifier.padding(bottom = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(km, { t -> km = t.filter(Char::isDigit).take(7); err = null; sure = false }, Modifier.weight(1f), label = { Text(tr(S.odometer), maxLines = 1) }, suffix = { Text("km") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = if (first) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onDone = { enter() }))
        if (!first) OutlinedTextField(liters, { t -> liters = t.filter { it.isDigit() || it == ',' || it == '.' }.take(6); err = null; sure = false }, Modifier.weight(1f), label = { Text(tr(S.liters_filled), maxLines = 1) }, suffix = { Text("l") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { enter() }))
    }
    err?.let { Text(it, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    Button({ enter() }, ButtonDefaults.shapes(), Modifier.padding(top = 8.dp), km.isNotEmpty() && (first || liters.isNotEmpty()), colors = buttonColors()) { Text(tr(if (sure) S.enter_anyway else S.enter)) }
    if (!first) { v.fills.indices.reversed().take(5).forEach { i -> val f = v.fills[i]; Sub(if (i == 0) tr(S.entry_start, thousands(f.km)) else tr(S.entry, thousands(f.km), num(f.liters, 2), num(f.liters * 100 / (f.km - v.fills[i - 1].km))), Modifier.padding(top = 6.dp)) }
        FlowRow { TextButton({ change { it.copy(fills = it.fills.dropLast(1)) } }) { Text(tr(S.entry_undo)) }; TextButton(onReset) { Text(tr(S.start_over)) } } }
}

@Composable private fun LookPage(core: Core) { val set = core.data.settings; val ctx = LocalContext.current; val man = remember { ctx.getSystemService(android.app.LocaleManager::class.java) }
    // Die Sprache verwaltet Android selbst, sie steht auch in den Systemeinstellungen der App
    val lang = man.applicationLocales.let { if (it.isEmpty) "" else it[0].language }
    Segment(0, 4) { Text(tr(S.language)); Sub(tr(S.language_text), Modifier.padding(bottom = 8.dp)); Choice(listOf("", "de", "en"), lang, { when (it) { "de" -> "Deutsch"; "en" -> "English"; else -> tr(S.system) } }, Modifier.fillMaxWidth(), tr(S.language)) { man.applicationLocales = if (it.isEmpty()) android.os.LocaleList.getEmptyLocaleList() else android.os.LocaleList.forLanguageTags(it) } }
    Segment(1, 4) { Text(tr(S.theme), Modifier.padding(bottom = 8.dp)); Choice(ThemeMode.entries, set.theme, { it.label }, Modifier.fillMaxWidth(), tr(S.theme)) { m -> core.settings { it.copy(theme = m) } } }
    Segment(2, 4) { Text(tr(S.start_tab)); Sub(tr(S.start_tab_text), Modifier.padding(bottom = 8.dp)); Choice(listOf(0, 1), set.start, { tr(if (it == 0) S.places else S.widget_favs) }, Modifier.fillMaxWidth(), tr(S.start_tab)) { t -> core.settings { it.copy(start = t) } } }
    Toggle(3, 4, tr(S.map), tr(S.map_text), set.showMap) { on -> core.settings { it.copy(showMap = on) } }
    Section(tr(S.stations))
    Toggle(0, 2, tr(S.lacking), tr(S.lacking_text), set.showLacking) { on -> core.settings { it.copy(showLacking = on) } }
    Segment(1, 2) { Text(tr(S.soon)); Sub(tr(S.soon_text), Modifier.padding(bottom = 8.dp)); Choice(listOf(0, 15, 30, 60), set.closingSoon, { if (it == 0) tr(S.off) else tr(S.n_min, it) }, Modifier.fillMaxWidth(), tr(S.soon)) { m -> core.settings { it.copy(closingSoon = m) } } }
    Section(tr(S.hidden)); val l = core.data.hidden
    if (l.isEmpty()) Segment(0, 1) { Sub(tr(S.hidden_none)) } else l.forEachIndexed { i, h -> Segment(i, l.size) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(h.name); Sub(h.address) }; IconButton({ core.unhide(h.id) }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_visibility, "${tr(S.unhide)}: ${h.name}") } } } }
}

@Composable private fun WidgetsPage(core: Core) { val set = core.data.settings
    Segment(0, 1) { Text(tr(S.backdrop)); Sub(tr(when (set.widgets) { Backdrop.FULL -> S.backdrop_full; Backdrop.TINT -> S.backdrop_tint; Backdrop.CLEAR -> S.backdrop_clear }), Modifier.padding(bottom = 8.dp)); Choice(Backdrop.entries, set.widgets, { it.label }, Modifier.fillMaxWidth(), tr(S.backdrop)) { b -> core.settings { it.copy(widgets = b) } } }
    Hint(tr(S.widgets_how))
}

@Composable private fun DataPage(core: Core, say: (String) -> Unit) { val ctx = LocalContext.current; val scope = rememberCoroutineScope(); var pending by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> if (u != null) scope.launch { say(try { val t = core.backup(); withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(u, "wt")!!.use { it.write(t.toByteArray()) } }; tr(S.backup_saved) } catch (e: Exception) { tr(S.backup_failed, "${e.message}") }) } }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) scope.launch { try { pending = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() } } } catch (e: Exception) { say(tr(S.file_failed, "${e.message}")) } } }
    Section(tr(S.backup))
    Segment(0, 2, onClick = { save.launch("Spritpreise-${tr(S.backup)}-${LocalDate.now()}.json") }) { Text(tr(S.backup_save)); Sub(tr(S.backup_text)) }
    Segment(1, 2, onClick = { load.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text(tr(S.backup_load)) }
    Section(tr(S.about))
    Segment(0, 1) { Text("Spritpreise " + remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }, style = MaterialTheme.typography.titleMedium); Sub(tr(S.about_text), Modifier.padding(vertical = 8.dp))
        listOf(S.about_prices to "https://creativecommons.tankerkoenig.de", S.about_map to "https://openfreemap.org", S.about_data to "https://www.openstreetmap.org/copyright").forEach { (t, u) -> TextButton({ open(ctx, u) }, contentPadding = PaddingValues(0.dp)) { Text(tr(t)) } } }
    pending?.let { t -> Confirm(tr(S.backup_q), tr(S.backup_q_text), tr(S.replace), { pending = null }) { scope.launch { say(try { core.restore(t); tr(S.backup_loaded) } catch (e: ApiException) { e.message!! }) } } }
}
