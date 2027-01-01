package de.local.spritpreise.ui

import android.Manifest
import android.content.*
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.foundation.text.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.*
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.local.spritpreise.*
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import kotlinx.coroutines.launch
import java.time.*

/** [fail]: wohin die Meldung geht, wenn keine App den Link öffnet; vor einem Blatt sähe man sie unten nicht */
fun open(ctx: Context, uri: String, fail: (String) -> Unit = { ctx.core.notice = it }) { try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri))) } catch (_: ActivityNotFoundException) { fail(tr(S.no_app)) } }
/** Auswahl des Systems öffnen; auf manchen Geräten fehlt sie */
fun <I> androidx.activity.result.ActivityResultLauncher<I>.go(ctx: Context, input: I) = try { launch(input) } catch (_: ActivityNotFoundException) { ctx.core.notice = tr(S.no_app) }
/** geo: funktioniert mit jeder Karten-App (Organic Maps, OsmAnd, Google Maps …) */
fun navigate(ctx: Context, s: Station, name: String) = try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${s.lat},${s.lng}?q=${s.lat},${s.lng}(${Uri.encode(mapLabel(name))})"))) }
    catch (_: ActivityNotFoundException) { open(ctx, "https://www.openstreetmap.org/?mlat=${s.lat}&mlon=${s.lng}#map=17/${s.lat}/${s.lng}") } // keine Karten-App: im Browser zeigen

@Composable fun DetailScreen(core: Core, nav: Nav, id: String) {
    val visit = remember(id) { nav.visits.getOrPut(id) { Nav.Visit() } }; val s = core.station(id) ?: visit.last; SideEffect { visit.last = s }; val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val cs = MaterialTheme.colorScheme
    if (s == null) { LaunchedEffect(Unit) { nav.visits.remove(id, visit); nav.detail = null }; return }
    val now = ticking(30_000); val own = core.data.hours[id]; val off = core.official[id]; val info = openInfo(s, own, off, LocalDateTime.now(BERLIN), now)
    var fuel by rememberSaveable { mutableStateOf(core.fuel) }; var load by visit::load; var menu by remember { mutableStateOf(false) }
    var edit by rememberSaveable { mutableStateOf(false) }; var alarm by rememberSaveable { mutableStateOf(false) }; var report by rememberSaveable { mutableStateOf(false) }; var rename by rememberSaveable { mutableStateOf(false) }; var web by rememberSaveable { mutableStateOf(false) }; val name = core.data.name(s)
    val snack = nav.snack; val tb = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(); val fav = core.isFav(id)
    var job by visit::job; OnOpened { menu = false; edit = false; alarm = false; report = false; rename = false; web = false }
    fun reload(user: Boolean, force: Boolean = false) {
        // Ein still wartender Auftrag (weder lädt er noch zeigt er eine Wartezeit) macht einem neuen Platz
        if (job?.isActive == true) { if (load.busy) return; if (load.waitUntil > 0 && !force) { if (user) load = load.copy(card = true); return }; job?.cancel() }
        load = Load()
        job = core.scope.launch { try { core.refreshStation(id, user, force, { load = Load(busy = true, card = load.card) }, { load = Load() }) { t, first -> load = Load(waitUntil = t, card = load.card || first && user) } } catch (e: ApiException) { load = Load(error = e.message, badKey = e.badKey) } }
    }
    // Einmal je Öffnen und nach jeder Rückkehr in die App; Drehen zählt nicht. Verlassen beendet das Warten.
    val act = androidx.activity.compose.LocalActivity.current
    androidx.lifecycle.compose.LifecycleStartEffect(id) { if (!visit.asked) { visit.asked = true; reload(false) }; onStopOrDispose { if (act?.isChangingConfigurations != true) { visit.asked = false; job?.cancel(); load = Load() } } }
    OnGone { nav.visits.remove(id, visit) }
    val roll = rememberScrollState(); val notes = reveal(core, load) { roll.animateScrollTo(0) }
    Scaffold(Modifier.nestedScroll(tb.nestedScrollConnection), snackbarHost = { SnackbarHost(snack) }, topBar = {
        MediumFlexibleTopAppBar({ Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, subtitle = { val flat by remember { derivedStateOf { tb.state.collapsedFraction > .5f } }; Text((if (name != s.title) "${s.title} · " else "") + s.address, maxLines = if (flat) 1 else 2, overflow = TextOverflow.Ellipsis) }, scrollBehavior = tb, windowInsets = TopAppBarDefaults.windowInsets.add(WindowInsets(left = side(0.dp, false), right = side(0.dp, false))), // Kopf in einer Linie mit dem Inhalt
            navigationIcon = { IconButton({ nav.detail = null }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_arrow_back, tr(S.back)) } }, actions = {
                RefreshButton(load.busy) { reload(true); notes.up() }
                IconToggleButton(fav, { val a = core.data.alarms[id]; core.toggleFav(s); if (fav) core.scope.launch { if (snack.showSnackbar(tr(S.fav_removed), tr(S.undo), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) { if (!core.isFav(id)) core.toggleFav(s); a?.let { core.setAlarm(s, it) } } } }) { Ic(if (fav) R.ic_star_fill else R.ic_star, if (fav) tr(S.fav_remove) else tr(S.fav_add), tint = if (fav) cs.primary else cs.onSurfaceVariant) }
                IconButton({ menu = true }) { Ic(R.ic_more_vert, tr(S.more)) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(tr(S.rename)) }, { menu = false; rename = true }, leadingIcon = { Ic(R.ic_edit) })
                    DropdownMenuItem({ Text(tr(S.share)) }, { menu = false; val t = (if (core.demo) tr(S.share_demo) + "\n" else "") + "$name, ${s.address}\n" + Fuel.entries.mapNotNull { f -> s.price(f)?.let { "${f.label}: ${euro(it)} €" } }.joinToString("") { "$it\n" } + (if (s.at > 0) tr(S.as_of, stamp(s.at)) + "\n" else "") + "https://www.openstreetmap.org/?mlat=${s.lat}&mlon=${s.lng}#map=17/${s.lat}/${s.lng}"
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null)) }, leadingIcon = { Ic(R.ic_share) })
                    val hides = core.data.hides(id); DropdownMenuItem({ Text(tr(if (hides) S.unhide else S.hide)) }, { menu = false; if (hides) core.unhide(id) else { core.hide(s); nav.detail = null; nav.selected = null
                        core.scope.launch { snack.currentSnackbarData?.dismiss(); if (snack.showSnackbar(tr(if (fav) S.hidden_fav else S.hidden_done, name), tr(S.undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) core.unhide(id) } } }, leadingIcon = { Ic(if (hides) R.ic_visibility else R.ic_visibility_off) })
                    DropdownMenuItem({ Text(tr(S.report_status)) }, { menu = false; report = true }, leadingIcon = { Ic(R.ic_flag) }, enabled = !core.demo && now - s.at < FRESH)
                } })
    }) { pad ->
        Column(Modifier.imePadding().verticalScroll(roll).padding(pad).padding(horizontal = side(16.dp, false)).padding(bottom = 32.dp)) {
            LoadCard(core, load, nav, notes, { load = if (load.waitUntil > 0) load.copy(card = false) else Load() }, if (core.data.settings.strict) null else ({ reload(true, true) })) { reload(true) }
            FlowRow(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                LocalLevels.current.let { val clock = LocalDateTime.now(BERLIN); val soon = core.data.settings.closingSoon; val l = if (!info.open) 2 else if (info.closing(clock, soon) != null) 1 else 0; if (info.known) Pill(info.label(clock, soon), it.bg[l], it.fg[l], R.ic_schedule) else Pill(info.text, cs.surfaceContainerHigh, cs.onSurfaceVariant, R.ic_schedule) }
                val old = s.at > 0 && now - s.at > HOUR; Pill(if (core.demo) tr(S.demo_prices) else if (s.at == 0L) tr(S.no_prices) else tr(S.as_of, stamp(s.at)) + if (old) tr(S.outdated) else "", if (old || core.demo) cs.errorContainer else cs.surfaceContainerHigh, if (old || core.demo) cs.onErrorContainer else cs.onSurfaceVariant)
            }
            val big = large(); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Fuel.entries.forEach { f -> val on = f == fuel
                Surface(selected = on, onClick = { fuel = f }, modifier = Modifier.weight(1f).semantics { role = Role.RadioButton }, shape = RoundedCornerShape(if (on) 32.dp else 16.dp), color = if (on) cs.primaryContainer else cs.surfaceContainer) { Column(Modifier.padding(4.dp, 14.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text(if (big) f.short else f.label, Modifier.semantics { contentDescription = f.label }, maxLines = 1, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant); PriceText(s.price(f), MaterialTheme.typography.headlineSmallEmphasized) } } } }
            val mean = remember(s, fuel, now, core.data.hidden, core.data.hours) { if (info.open) core.meanAround(s, fuel) else null }; PriceNotes(s, core.view.copy(fuel = fuel), mean, now, cs.onSurfaceVariant, Modifier.padding(start = 8.dp, top = 12.dp), true)
            val pair: @Composable (Modifier) -> Unit = { half ->
                Button({ navigate(ctx, s, name) }, modifier = half.heightIn(min = 56.dp), colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Ic(R.ic_navigation, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.route)) }
                val a = core.data.alarms[id]; FilledTonalButton({ alarm = true }, modifier = half.heightIn(min = 56.dp).semantics { if (a != null) contentDescription = tr(S.alarm_from, a.fuel.label, euro(a.limit)) }, enabled = !core.demo, shapes = ButtonDefaults.shapes()) { Ic(if (a == null) R.ic_notifications else R.ic_notifications_active, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(if (a == null) tr(S.alarm) else "${a.fuel.short} ≤ ${euro(a.limit)}", maxLines = 1) }
            }
            if (big) Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) { pair(Modifier.fillMaxWidth()) } else Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) { pair(Modifier.weight(1f)) }
            core.data.car?.let { v -> OutlinedButton({ nav.fillAt = id; nav.fill = v.id }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) { Ic(R.ic_local_gas_station, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.fill_here)) } }
            if (core.data.alarms[id] != null) MuteCard(Modifier.padding(top = 12.dp))
            Section(tr(S.hours))
            val week = own ?: off?.week()
            Surface(shape = segment(0, 1), color = cs.surfaceContainer) { Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (own != null) Pill(tr(S.hours_own), cs.tertiaryContainer, cs.onTertiaryContainer, R.ic_edit, Modifier.padding(bottom = 8.dp))
                val today = dayIndex(LocalDate.now(BERLIN))
                when { week != null -> week.grouped().forEach { (n, t, r) -> HourLine(n, t, today in r) }
                    off != null && off.times.isNotEmpty() -> off.times.forEach { HourLine(it.text, "${it.start.take(5)}–${it.end.take(5)}", false) }
                    off != null -> Text(tr(S.hours_none), color = cs.onSurfaceVariant)
                    load.error != null -> Text(tr(S.hours_fail), color = cs.error)
                    load.waitUntil > 0 -> Text(tr(S.hours_wait, seconds(load.waitUntil)), color = cs.onSurfaceVariant)
                    !load.busy -> Text(tr(S.hours_missing), color = cs.onSurfaceVariant)
                    else -> LoadingIndicator(Modifier.align(Alignment.CenterHorizontally)) }
                if (own == null) off?.overrides?.filter { o -> overrideRange(o)?.let { it.endInclusive > LocalDateTime.now(BERLIN) } != false }?.forEach { Text(tr(S.hours_special, it), Modifier.padding(top = 8.dp), cs.error, style = MaterialTheme.typography.bodyMedium) }
                if (own != null && off?.week() != null) Text(tr(S.hours_operator) + off.week()!!.grouped().joinToString(" · ") { "${it.first} ${it.second}" }, Modifier.padding(top = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) { FilledTonalButton({ edit = true }, shapes = ButtonDefaults.shapes()) { Ic(R.ic_edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.edit)) }
                    if (own != null) TextButton({ core.update { it.copy(hours = it.hours - id) }; core.scope.launch { if (snack.showSnackbar(tr(S.hours_removed), tr(S.undo), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) core.update { it.copy(hours = it.hours + (id to own)) } } }) { Text(tr(S.reset)) } } } }
            Section(tr(S.web))
            val site = core.data.web(s); val ownSite = id in core.data.webs
            if (site == null) Segment(0, 1, onClick = { web = true }) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.web_add)); Text(tr(S.web_none), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }; Ic(R.ic_add) } }
            else Segment(0, 1, onClick = { open(ctx, site) }) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_open_in_new, null, Modifier.size(20.dp), cs.primary); Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { Text(webLabel(site), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (ownSite) tr(S.web_own) else tr(S.web_brand), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                IconButton({ web = true }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_edit, tr(S.web_change)) } } }
            Section(tr(S.note))
            var note by rememberSaveable { mutableStateOf(core.data.notes[id].orEmpty()) }
            TextField(note, { note = it.take(500); core.update { d -> d.copy(notes = if (note.isBlank()) d.notes - id else d.notes + (id to note)) } }, Modifier.fillMaxWidth(), placeholder = { Text(tr(S.note_hint)) }, shape = RoundedCornerShape(24.dp), colors = TextFieldDefaults.colors(focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent))
            Source()
        }
    }
    if (edit) HoursEditor(own == null && off?.week() == null, own ?: off?.week() ?: Week(List(8) { listOf(Span(360, 1320)) }), { edit = false }) { w -> core.update { it.copy(hours = it.hours + (id to w)) }; edit = false }
    if (web) WebDialog(core, s) { web = false }
    if (rename) RenameDialog(core, s) { rename = false }
    if (alarm) AlarmDialog(core, core.data.alarms[id], fuel, tr(S.alarm), tr(S.now), { s.price(it) }, if (core.isFav(id)) null else tr(S.alarm_adds_fav), { alarm = false }) { core.setAlarm(s, it) }
    if (report) { val type = if (s.isOpen) "wrongStatusClosed" else "wrongStatusOpen"
        AlertDialog({ report = false }, { TextButton({ report = false; core.scope.launch { val t = try { core.complain(id, type) { t -> core.scope.launch { snack.showSnackbar(tr(S.report_wait, (t - System.currentTimeMillis() + 999) / 1000)) } }; tr(S.report_sent) } catch (e: ApiException) { e.message!! }; snack.currentSnackbarData?.dismiss(); snack.showSnackbar(t) } }) { Text(tr(S.report)) } }, dismissButton = { TextButton({ report = false }) { Text(tr(S.cancel)) } }, icon = { Ic(R.ic_flag) }, title = { Text(if (s.isOpen) tr(S.report_closed) else tr(S.report_open)) },
            text = { Roll { Text(tr(S.report_text, if (s.isOpen) tr(S.open_low) else tr(S.closed_low))) } }) }
}

private fun allowNotes(ctx: Context) = ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
/** Hinweis bei Alarmen ohne Erlaubnis für Benachrichtigungen */
@Composable fun MuteCard(modifier: Modifier) { val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme; val core = ctx.core
    var allowed by remember { mutableStateOf(mayNotify(ctx)) }; androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { allowed = mayNotify(ctx); onPauseOrDispose { } }
    if (!core.muteSeen && !allowed) Surface(modifier, segment(0, 1), cs.errorContainer) { val big = large(); Row(Modifier.padding(16.dp, 8.dp, 8.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.mute)); if (big) TextButton({ allowNotes(ctx) }, Modifier.offset(x = (-12).dp)) { Text(tr(S.allow)) } }; if (!big) TextButton({ allowNotes(ctx) }) { Text(tr(S.allow)) }; IconButton({ core.muteSeen = true }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_close, tr(S.notice_close)) } } } }

@Composable private fun RenameDialog(core: Core, s: Station, onClose: () -> Unit) {
    // Alter Name ist markiert: einfach lostippen ersetzt ihn
    var n by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(core.data.name(s).let { TextFieldValue(it, TextRange(0, it.length)) }) }; val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun save(t: String) { core.update { it.renamed(s, t) }; onClose() }
    AlertDialog(onClose, { TextButton({ save(n.text) }, enabled = n.text.isNotBlank()) { Text(tr(S.save)) } }, dismissButton = { if (s.id in core.data.names) TextButton({ save("") }) { Text(tr(S.reset)) }; TextButton(onClose) { Text(tr(S.cancel)) } }, icon = { Ic(R.ic_edit) }, title = { Text(tr(S.station_rename)) }, text = { Roll {
        OutlinedTextField(n, { if (it.text.length <= 40 || it.text.length < n.text.length) n = it }, Modifier.focusRequester(focus), singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { if (n.text.isNotBlank()) save(n.text) }, label = { Text(tr(S.name)) }, supportingText = { Text(tr(S.name_original, s.title)) }) } })
}

@Composable private fun WebDialog(core: Core, s: Station, onClose: () -> Unit) {
    val own = core.data.webs[s.id]; var t by rememberSaveable { mutableStateOf(own.orEmpty()) }; val u = webAddress(t); val brand = brandSite(s)
    fun save() { if (u != null) { core.update { it.copy(webs = it.webs + (s.id to u)) }; onClose() } }
    AlertDialog(onClose, { TextButton({ save() }, enabled = u != null) { Text(tr(S.save)) } }, dismissButton = { if (own != null) TextButton({ core.update { it.copy(webs = it.webs - s.id) }; onClose() }) { Text(if (brand != null) tr(S.reset) else tr(S.remove)) }; TextButton(onClose) { Text(tr(S.cancel)) } }, icon = { Ic(R.ic_open_in_new) }, title = { Text(tr(S.web_station)) }, text = { Roll {
        OutlinedTextField(t, { t = it }, singleLine = true, isError = t.isNotBlank() && u == null, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Uri, ImeAction.Done), keyboardActions = KeyboardActions { save() }, label = { Text(tr(S.address)) }, placeholder = { Text(tr(S.web_example)) },
            supportingText = { Text(if (t.isNotBlank() && u == null) tr(S.web_invalid) else if (brand != null) tr(S.web_replaces, webLabel(brand)) else tr(S.only_here)) }) } })
}

@Composable private fun HourLine(n: String, t: String, today: Boolean) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { val st = if (today) MaterialTheme.typography.bodyLargeEmphasized else MaterialTheme.typography.bodyLarge; val c = if (today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface; Text(n, Modifier.weight(1f), c, style = st); Text(t, color = c, style = st) }

/** [price]: derzeitiger Preis zum Vergleich, [now] seine Bezeichnung; [onSave] mit null löscht den Alarm */
@Composable fun AlarmDialog(core: Core, old: Alarm?, start: Fuel, title: String, now: String, price: (Fuel) -> Int?, note: String?, onClose: () -> Unit, onSave: (Alarm?) -> Unit) {
    val ctx = LocalContext.current; var fuel by rememberSaveable { mutableStateOf(old?.fuel ?: start) }
    fun suggest(f: Fuel) = ((price(f) ?: 1700) - 30) / 10 * 10 + 9
    var limit by rememberSaveable { mutableIntStateOf(old?.limit ?: suggest(start)) }; var bg by rememberSaveable { mutableStateOf(true) }; val needBg = core.data.settings.background == 0
    var denied by rememberSaveable { mutableStateOf(false) }
    fun store() { onSave(Alarm(fuel, limit)); if (needBg && bg) core.settings { it.copy(background = 1) } }
    fun save() { store(); onClose() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) save() else { store(); denied = true } }
    // Der Alarm ist gespeichert, nützt so aber nichts: Das bleibt stehen, bis es gelesen ist
    if (denied) { AlertDialog(onClose, { TextButton({ allowNotes(ctx); onClose() }) { Text(tr(S.allow)) } }, dismissButton = { TextButton(onClose) { Text(tr(S.close)) } }, icon = { Ic(R.ic_warning) }, title = { Text(tr(S.alarm_saved)) }, text = { Roll { Text(tr(S.alarm_muted)) } }); return }
    fun canAsk() = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
    AlertDialog(onClose, { Button({ if (!mayNotify(ctx) && canAsk()) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else save() }, colors = buttonColors()) { Text(tr(S.save)) } }, dismissButton = { if (old != null) TextButton({ onSave(null); onClose() }) { Text(tr(S.delete)) }; TextButton(onClose) { Text(tr(S.cancel)) } }, icon = { Ic(R.ic_notifications_active) }, title = { Text(title) }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Choice(Fuel.entries, fuel, { it.short }, Modifier.fillMaxWidth(), tr(S.fuel)) { if (it != fuel) { fuel = it; limit = suggest(it) } }
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            FilledTonalIconButton({ limit = (limit - 10).coerceAtLeast(509) }, shapes = IconButtonDefaults.shapes()) { Text("−", Modifier.semantics { contentDescription = tr(S.cent_less) }, style = MaterialTheme.typography.titleLarge) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(tr(S.at_most), style = MaterialTheme.typography.labelMedium); PriceText(limit, MaterialTheme.typography.displaySmallEmphasized); price(fuel)?.let { Text("$now ${euro(it)}", style = MaterialTheme.typography.bodySmall) } }
            FilledTonalIconButton({ limit = (limit + 10).coerceAtMost(3999) }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_add, tr(S.cent_more)) } }
        if (needBg) Row(Modifier.toggleable(bg, role = Role.Switch) { bg = it }, verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(tr(S.alarm_hourly)); Text(tr(S.alarm_hourly_text), style = MaterialTheme.typography.bodySmall) }; Switch(bg, null) }
        if (note != null) Text(note, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
        if (!mayNotify(ctx) && !canAsk()) Text(tr(S.alarm_muted), Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    } })
}

@Composable private fun HoursEditor(/** Zeiten des Betreibers unbekannt, [start] ist nur eine Vorlage */ blank: Boolean, start: Week, onClose: () -> Unit, onSave: (Week) -> Unit) {
    val days = rememberSaveable(saver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.snapshots.SnapshotStateList<List<Span>>, String>({ l -> l.joinToString("|") { d -> d.joinToString(",") { "${it.from}-${it.to}" } } }, { t -> mutableStateListOf<List<Span>>().apply { addAll(t.split("|").map { d -> if (d.isEmpty()) emptyList() else d.split(",").map { it.split("-").let { (a, b) -> Span(a.toInt(), b.toInt()) } } }) } })) { mutableStateListOf<List<Span>>().apply { addAll(start.days) } }; var discard by rememberSaveable { mutableStateOf(false) }; var open by rememberSaveable { mutableIntStateOf(-1) }; val cs = MaterialTheme.colorScheme
    var pick by rememberSaveable { mutableStateOf<Triple<Int, Int, Boolean>?>(null) } // Tag, Zeitspanne, Beginn?
    fun result() = Week(days.map { d -> d.whole().distinct().sortedBy { it.from } })
    if (discard) { AlertDialog({ discard = false }, { TextButton({ onSave(result()) }) { Text(tr(S.save)) } }, dismissButton = { TextButton(onClose) { Text(tr(S.discard)) } }, title = { Text(tr(S.hours_save)) }); return }
    ModalBottomSheet({ if (days.toList() == start.days) onClose() else discard = true }, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.padding(horizontal = 16.dp)) {
        val big = large() // sonst zerreißt es die Wörter
        FlowRow(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 12.dp), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) { Text(tr(S.hours), style = MaterialTheme.typography.headlineSmallEmphasized); Button({ onSave(result()) }, colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Text(tr(S.save)) } }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp), Arrangement.spacedBy(2.dp)) { if (blank) Text(tr(S.hours_template), Modifier.padding(8.dp, 0.dp, 8.dp, 12.dp), cs.error); days.forEachIndexed { i, l ->
            Segment(i, 8, onClick = { open = if (open == i) -1 else i }, color = if (open == i) cs.secondaryContainer else cs.surfaceContainerHigh) {
                Row(verticalAlignment = Alignment.CenterVertically) { if (l.size > 1 || big) Column(Modifier.weight(1f)) { Text(dayName(i)); Text(l.whole().label(), color = cs.onSurfaceVariant) } else { Text(dayName(i), Modifier.weight(1f)); Text(l.whole().label(), color = cs.onSurfaceVariant) }; Ic(if (open == i) R.ic_expand_less else R.ic_expand_more, null, Modifier.padding(start = 8.dp)) }
                if (open == i) { val all = l.any { it.from == 0 && it.to == 1440 }
                    Choice(listOf(0, 1, 2), if (l.isEmpty()) 0 else if (all) 2 else 1, { listOf(tr(S.shut), tr(S.times), tr(S.all_day_short))[it] }, Modifier.fillMaxWidth().padding(vertical = 8.dp), dayName(i)) { days[i] = when (it) { 0 -> emptyList(); 2 -> listOf(Span(0, 1440)); else -> if (l.isEmpty() || all) listOf(Span(360, 1320)) else l } }
                    if (!all) l.forEachIndexed { k, sp -> Row(verticalAlignment = Alignment.CenterVertically) { OutlinedButton({ pick = Triple(i, k, true) }, Modifier.semantics { contentDescription = tr(S.opens_at, clock(sp.from)) }) { Text(clock(sp.from)) }; Text(tr(S.until), Modifier.padding(horizontal = 12.dp)); OutlinedButton({ pick = Triple(i, k, false) }, Modifier.semantics { contentDescription = tr(S.closes_at, clock(sp.to)) }) { Text(clock(sp.to)) }; Spacer(Modifier.weight(1f)); if (l.size > 1) IconButton({ days[i] = l.filterIndexed { x, _ -> x != k } }) { Ic(R.ic_delete, tr(S.span_remove)) } } }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { l.singleOrNull()?.takeIf { !all }?.split()?.let { n -> TextButton({ days[i] = n }) { Text(tr(S.break_add)) } }; if (i < 5) TextButton({ for (x in 0..4) days[x] = days[i] }) { Text(tr(S.for_week)) }; TextButton({ for (x in 0..7) days[x] = days[i] }) { Text(tr(S.for_all)) } }
                } } }
            Text(tr(S.hours_note), Modifier.padding(16.dp, 12.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) } } }
    pick?.let { (d, k, begin) -> val sp = days[d].getOrNull(k) ?: return@let; val v = (if (begin) sp.from else sp.to) % 1440
        ClockDialog("${dayName(d)}: " + if (begin) tr(S.opens_low) else tr(S.closes_low), v, { pick = null }) { m -> days[d] = days[d].mapIndexed { x, o -> if (x == k) (if (begin) o.copy(from = m) else o.copy(to = if (m == 0) 1440 else m)) else o } } }
}
