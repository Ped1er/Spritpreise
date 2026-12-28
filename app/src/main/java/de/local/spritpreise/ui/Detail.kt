package de.local.spritpreise.ui

import android.Manifest
import android.content.*
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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

fun open(ctx: Context, uri: String) { try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri))) } catch (_: ActivityNotFoundException) { Toast.makeText(ctx, "Dafür ist keine passende App installiert.", Toast.LENGTH_LONG).show() } }
/** geo: funktioniert mit jeder Karten-App (Organic Maps, OsmAnd, Google Maps …) */
fun navigate(ctx: Context, s: Station, name: String) = try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${s.lat},${s.lng}?q=${s.lat},${s.lng}(${Uri.encode(name)})"))) }
    catch (_: ActivityNotFoundException) { open(ctx, "https://www.openstreetmap.org/?mlat=${s.lat}&mlon=${s.lng}#map=17/${s.lat}/${s.lng}") } // keine Karten-App: im Browser zeigen

private val RANGES = listOf(1 to "24 Std.", 7 to "7 Tage", 30 to "30 Tage", 90 to "90 Tage")

@Composable fun DetailScreen(core: Core, nav: Nav, id: String) {
    var last by remember { mutableStateOf<Station?>(null) }; val s = core.station(id) ?: last; SideEffect { last = s }; val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val cs = MaterialTheme.colorScheme
    if (s == null) { LaunchedEffect(Unit) { nav.detail = null }; return }
    val now = ticking(30_000); val own = core.data.hours[id]; val off = core.official[id]; val info = openInfo(s, own, off, LocalDateTime.now(BERLIN), now)
    var fuel by rememberSaveable { mutableStateOf(core.data.settings.fuel) }; var offError by remember { mutableStateOf<String?>(null) }; var menu by remember { mutableStateOf(false) }
    var edit by rememberSaveable { mutableStateOf(false) }; var alarm by rememberSaveable { mutableStateOf(false) }; var report by remember { mutableStateOf(false) }; var rename by rememberSaveable { mutableStateOf(false) }; val name = core.data.name(s)
    val snack = nav.snack; val tb = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(); val fav = core.isFav(id)
    var busy by remember { mutableStateOf(false) }
    fun reload(force: Boolean) { scope.launch { busy = true; try { core.refreshStation(id, force)?.let { snack.showSnackbar(it) } } finally { busy = false } } }
    LaunchedEffect(id) { reload(false); try { core.loadOfficial(id) } catch (e: ApiException) { offError = e.message } }
    Scaffold(Modifier.nestedScroll(tb.nestedScrollConnection), snackbarHost = { SnackbarHost(snack) }, topBar = {
        MediumFlexibleTopAppBar({ Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, subtitle = { Text((if (name != s.title) "${s.title} · " else "") + s.address, maxLines = 2, overflow = TextOverflow.Ellipsis) }, scrollBehavior = tb,
            navigationIcon = { IconButton({ nav.detail = null }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_arrow_back, "Zurück") } }, actions = {
                RefreshButton(busy) { reload(true) }
                IconToggleButton(fav, { val a = core.data.alarms[id]; core.toggleFav(s); if (fav) core.scope.launch { if (snack.showSnackbar("Aus Favoriten entfernt", "Rückgängig", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) { if (!core.isFav(id)) core.toggleFav(s); a?.let { core.setAlarm(s, it) } } } }) { Ic(if (fav) R.ic_star_fill else R.ic_star, if (fav) "Aus Favoriten entfernen" else "Zu Favoriten hinzufügen", tint = if (fav) cs.primary else cs.onSurfaceVariant) }
                IconButton({ menu = true }) { Ic(R.ic_more_vert, "Weitere Aktionen") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Umbenennen") }, { menu = false; rename = true }, leadingIcon = { Ic(R.ic_edit) })
                    DropdownMenuItem({ Text("Teilen") }, { menu = false; val t = (if (core.demo) "DEMO – keine echten Preise\n" else "") + "$name, ${s.address}\n" + Fuel.entries.mapNotNull { f -> s.price(f)?.let { "${f.label}: ${euro(it)} €" } }.joinToString("\n") + "\nStand ${stamp(s.at)}\nhttps://www.openstreetmap.org/?mlat=${s.lat}&mlon=${s.lng}#map=17/${s.lat}/${s.lng}"
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null)) }, leadingIcon = { Ic(R.ic_share) })
                    DropdownMenuItem({ Text("Falschen Status melden") }, { menu = false; report = true }, leadingIcon = { Ic(R.ic_flag) }, enabled = !core.demo && now - s.at < FRESH)
                } })
    }) { pad ->
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(pad).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            FlowRow(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                LocalLevels.current.let { Pill(info.text, it.bg[if (info.open) 0 else 2], it.fg[if (info.open) 0 else 2], R.ic_schedule) }
                val old = now - s.at > HOUR; Pill(if (core.demo) "Demo-Preise" else if (s.at == 0L) "Noch keine Preise" else "Stand ${stamp(s.at)}" + if (old) " – veraltet" else "", if (old || core.demo) cs.errorContainer else cs.surfaceContainerHigh, if (old || core.demo) cs.onErrorContainer else cs.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Fuel.entries.forEach { f -> val on = f == fuel
                Surface(selected = on, onClick = { fuel = f }, modifier = Modifier.weight(1f).semantics { role = Role.RadioButton }, shape = RoundedCornerShape(if (on) 32.dp else 16.dp), color = if (on) cs.primaryContainer else cs.surfaceContainer) { Column(Modifier.padding(4.dp, 14.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text(f.label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant); PriceText(s.price(f), MaterialTheme.typography.headlineSmallEmphasized) } } } }
            Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                Button({ navigate(ctx, s, name) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp), shapes = ButtonDefaults.shapes()) { Ic(R.ic_navigation, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Route") }
                val a = core.data.alarms[id]; FilledTonalButton({ alarm = true }, modifier = Modifier.weight(1f).heightIn(min = 56.dp), enabled = !core.demo, shapes = ButtonDefaults.shapes()) { Ic(if (a == null) R.ic_notifications else R.ic_notifications_active, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(if (a == null) "Preisalarm" else "${a.fuel.short} ≤ ${euro(a.limit)}", maxLines = 1) }
            }
            if (core.data.alarms[id] != null && !mayNotify(ctx)) Surface(Modifier.padding(top = 12.dp), segment(0, 1), cs.errorContainer) { Row(Modifier.padding(16.dp, 8.dp, 8.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) { Text("Der Alarm bleibt stumm: Benachrichtigungen sind nicht erlaubt.", Modifier.weight(1f)); TextButton({ ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }) { Text("Erlauben") } } }
            HistoryCard(core, s, fuel, now)
            Section("Öffnungszeiten")
            val week = own ?: off?.week()
            Surface(shape = segment(0, 1), color = cs.surfaceContainer) { Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (own != null) Pill("Von dir geändert", cs.tertiaryContainer, cs.onTertiaryContainer, R.ic_edit, Modifier.padding(bottom = 8.dp))
                val today = dayIndex(LocalDate.now(BERLIN))
                when { week != null -> week.grouped().forEach { (n, t, r) -> HourLine(n, t, today in r) }
                    off != null && off.times.isNotEmpty() -> off.times.forEach { HourLine(it.text, "${it.start.take(5)}–${it.end.take(5)}", false) }
                    off != null -> Text("Der Betreiber hat keine Zeiten angegeben.", color = cs.onSurfaceVariant)
                    offError != null -> Text(offError!!, color = cs.error)
                    else -> LoadingIndicator(Modifier.align(Alignment.CenterHorizontally)) }
                if (own == null) off?.overrides?.filter { o -> overrideRange(o)?.let { it.endInclusive > LocalDateTime.now(BERLIN) } != false }?.forEach { Text("Sonderregelung: $it", Modifier.padding(top = 8.dp), cs.error, style = MaterialTheme.typography.bodyMedium) }
                if (own != null && off?.week() != null) Text("Laut Betreiber: " + off.week()!!.grouped().joinToString(" · ") { "${it.first} ${it.second}" }, Modifier.padding(top = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) { FilledTonalButton({ edit = true }, shapes = ButtonDefaults.shapes()) { Ic(R.ic_edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Bearbeiten") }
                    if (own != null) TextButton({ core.update { it.copy(hours = it.hours - id) }; core.scope.launch { if (snack.showSnackbar("Eigene Zeiten entfernt", "Rückgängig", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) core.update { it.copy(hours = it.hours + (id to own)) } } }) { Text("Zurücksetzen") } } } }
            Section("Notiz")
            var note by rememberSaveable { mutableStateOf(core.data.notes[id].orEmpty()) }
            TextField(note, { note = it.take(500); core.update { d -> d.copy(notes = if (note.isBlank()) d.notes - id else d.notes + (id to note)) } }, Modifier.fillMaxWidth(), placeholder = { Text("z. B. Waschanlage, Zahlung nur mit Karte") }, shape = RoundedCornerShape(24.dp), colors = TextFieldDefaults.colors(focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent))
            Source()
        }
    }
    if (edit) HoursEditor(own ?: off?.week() ?: Week(List(8) { listOf(Span(360, 1320)) }), { edit = false }) { w -> core.update { it.copy(hours = it.hours + (id to w)) }; edit = false }
    if (rename) RenameDialog(core, s) { rename = false }
    if (alarm) AlarmDialog(core, s, fuel) { alarm = false }
    if (report) { val type = if (s.isOpen) "wrongStatusClosed" else "wrongStatusOpen"
        AlertDialog({ report = false }, { TextButton({ report = false; scope.launch { snack.showSnackbar(try { Api.complain(core.key, id, type); "Meldung übertragen" } catch (e: ApiException) { e.message!! }) } }) { Text("Melden") } }, dismissButton = { TextButton({ report = false }) { Text("Abbrechen") } }, icon = { Ic(R.ic_flag) }, title = { Text(if (s.isOpen) "Tankstelle ist geschlossen?" else "Tankstelle ist geöffnet?") },
            text = { Text("Laut Meldung ist sie gerade ${if (s.isOpen) "geöffnet" else "geschlossen"}. Stimmt das vor Ort nicht, geht über Tankerkönig ein Hinweis an die Markttransparenzstelle und den Betreiber. Bitte nur melden, wenn du sicher bist.") }) }
}

@Composable private fun RenameDialog(core: Core, s: Station, onClose: () -> Unit) {
    // Alter Name ist markiert: einfach lostippen ersetzt ihn
    var n by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(core.data.name(s).let { TextFieldValue(it, TextRange(0, it.length)) }) }; val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun save(t: String) { core.update { it.renamed(s, t) }; onClose() }
    AlertDialog(onClose, { TextButton({ save(n.text) }, enabled = n.text.isNotBlank()) { Text("Speichern") } }, dismissButton = { if (s.id in core.data.names) TextButton({ save("") }) { Text("Zurücksetzen") }; TextButton(onClose) { Text("Abbrechen") } }, icon = { Ic(R.ic_edit) }, title = { Text("Tankstelle umbenennen") }, text = {
        OutlinedTextField(n, { if (it.text.length <= 40 || it.text.length < n.text.length) n = it }, Modifier.focusRequester(focus), singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { if (n.text.isNotBlank()) save(n.text) }, label = { Text("Name") }, supportingText = { Text("Ursprünglich: ${s.title}. Gilt nur in dieser App.") }) })
}

@Composable private fun HourLine(n: String, t: String, today: Boolean) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { val st = if (today) MaterialTheme.typography.bodyLargeEmphasized else MaterialTheme.typography.bodyLarge; val c = if (today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface; Text(n, Modifier.weight(1f), c, style = st); Text(t, color = c, style = st) }

@Composable private fun HistoryCard(core: Core, s: Station, fuel: Fuel, now: Long) {
    val cs = MaterialTheme.colorScheme; var days by rememberSaveable { mutableIntStateOf(7) }
    Section("Preisverlauf ${fuel.label}")
    class H(val segs: List<Seg>, val from: Long, val to: Long, val month: List<Seg>, val profile: List<Double?>?)
    val h by produceState<H?>(null, s.id, fuel, days, core.historyVersion) { val t = System.currentTimeMillis(); val from = t - days * DAY; val obs = core.history(s.id, fuel, t - 90 * DAY); val m = segments(obs, t - 28 * DAY, t); value = H(segments(obs, from, t), from, t, m, hourProfile(m, BERLIN)) }
    Surface(shape = segment(0, 1), color = cs.surfaceContainer) { Column(Modifier.fillMaxWidth().padding(16.dp)) {
        val x = h ?: return@Column Spacer(Modifier.height(180.dp)); val st = stats(x.segs)
        if (core.demo) { Text("Im Demo-Modus wird kein Verlauf aufgezeichnet, weil die Preise erfunden sind.", color = cs.onSurfaceVariant); return@Column }
        Choice(RANGES, RANGES.first { it.first == days }, { it.second }, Modifier.fillMaxWidth(), "Zeitraum") { days = it.first }
        Spacer(Modifier.height(12.dp))
        if (st == null) Text("Für diesen Zeitraum gibt es noch keine Daten.", Modifier.padding(vertical = 24.dp), cs.onSurfaceVariant)
        else { s.price(fuel)?.let { p -> verdict(p, stats(segments7(x.month, now)))?.let { (l, t) -> LocalLevels.current.let { c -> Pill(t, c.bg[l], c.fg[l], listOf(R.ic_trending_down, R.ic_trending_flat, R.ic_trending_up)[l], Modifier.padding(bottom = 8.dp)) } } }
            PriceChart(if (days == 90) daily(x.segs) else x.segs, x.from, x.to, "Preisverlauf: tiefster ${euro(st.min)}, Durchschnitt ${euro(st.avg)}, höchster ${euro(st.max)} Euro")
            Row(Modifier.fillMaxWidth().padding(top = 12.dp)) { listOf("Tiefster" to st.min, "Durchschnitt" to st.avg, "Höchster" to st.max).forEach { (n, v) -> Column(Modifier.weight(1f)) { Text(n, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant); PriceText(v, MaterialTheme.typography.titleMediumEmphasized) } } } }
        if (x.profile != null) { val best = cheapestHours(x.profile); HorizontalDivider(Modifier.padding(vertical = 16.dp)); Text(if (best != null) "Meist am günstigsten: ${best.first}–${best.second} Uhr" else "Kaum Unterschiede im Tagesverlauf", style = MaterialTheme.typography.titleSmallEmphasized); Text("Abweichung vom Tagesmittel, letzte 4 Wochen", Modifier.padding(bottom = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall); HourBars(x.profile, best) }
        else Text(if (core.data.settings.background == 0) "Aufgezeichnet wird bei jeder Aktualisierung. Für einen lückenlosen Verlauf schalte in den Einstellungen die Hintergrundabfrage ein und speichere die Tankstelle als Favorit." else if (!core.isFav(s.id)) "Im Hintergrund werden nur Favoriten abgefragt." else "Nach etwa drei Tagen siehst du hier auch die günstigste Tageszeit.", Modifier.padding(top = 12.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    } }
}
/** Tagesmittel: über Monate ist der tägliche Zickzack sonst nicht lesbar */
private fun daily(s: List<Seg>) = s.groupBy { local(it.a).toLocalDate() }.map { (_, l) -> Seg(l.first().a, l.last().b, stats(l)!!.avg) }
private fun segments7(s: List<Seg>, now: Long) = s.filter { it.b >= now - 7 * DAY }

@Composable private fun AlarmDialog(core: Core, s: Station, start: Fuel, onClose: () -> Unit) {
    val old = core.data.alarms[s.id]; val ctx = LocalContext.current; var fuel by rememberSaveable { mutableStateOf(old?.fuel ?: start) }
    fun suggest(f: Fuel) = ((s.price(f) ?: 1700) - 30) / 10 * 10 + 9
    var limit by rememberSaveable { mutableIntStateOf(old?.limit ?: suggest(start)) }; var bg by rememberSaveable { mutableStateOf(true) }; val needBg = core.data.settings.background == 0
    fun save() { core.setAlarm(s, Alarm(fuel, limit)); if (needBg && bg) core.settings { it.copy(background = 1) }; onClose() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (!it) Toast.makeText(ctx, "Ohne Erlaubnis für Benachrichtigungen bleibt der Alarm stumm.", Toast.LENGTH_LONG).show(); save() }
    AlertDialog(onClose, { Button({ if (mayNotify(ctx)) save() else ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Speichern") } }, dismissButton = { if (old != null) TextButton({ core.setAlarm(s, null); onClose() }) { Text("Löschen") }; TextButton(onClose) { Text("Abbrechen") } }, icon = { Ic(R.ic_notifications_active) }, title = { Text("Preisalarm") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Choice(Fuel.entries, fuel, { it.short }, Modifier.fillMaxWidth(), "Kraftstoff") { fuel = it; limit = suggest(it) }
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            FilledTonalIconButton({ limit = (limit - 10).coerceAtLeast(509) }, shapes = IconButtonDefaults.shapes()) { Text("−", Modifier.semantics { contentDescription = "Einen Cent weniger" }, style = MaterialTheme.typography.titleLarge) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("höchstens", style = MaterialTheme.typography.labelMedium); PriceText(limit, MaterialTheme.typography.displaySmallEmphasized); s.price(fuel)?.let { Text("aktuell ${euro(it)}", style = MaterialTheme.typography.bodySmall) } }
            FilledTonalIconButton({ limit = (limit + 10).coerceAtMost(3999) }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_add, "Einen Cent mehr") } }
        if (needBg) Row(Modifier.clickable { bg = !bg }, verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Stündlich im Hintergrund prüfen"); Text("Sonst meldet sich der Alarm nur, wenn du selbst aktualisierst.", style = MaterialTheme.typography.bodySmall) }; Switch(bg, null) }
        if (!core.isFav(s.id)) Text("Die Tankstelle wird dabei als Favorit gespeichert.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
    } })
}

@Composable private fun HoursEditor(start: Week, onClose: () -> Unit, onSave: (Week) -> Unit) {
    val days = rememberSaveable(saver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.snapshots.SnapshotStateList<List<Span>>, String>({ l -> l.joinToString("|") { d -> d.joinToString(",") { "${it.from}-${it.to}" } } }, { t -> mutableStateListOf<List<Span>>().apply { addAll(t.split("|").map { d -> if (d.isEmpty()) emptyList() else d.split(",").map { it.split("-").let { (a, b) -> Span(a.toInt(), b.toInt()) } } }) } })) { mutableStateListOf<List<Span>>().apply { addAll(start.days) } }; var discard by rememberSaveable { mutableStateOf(false) }; var open by rememberSaveable { mutableIntStateOf(-1) }; val cs = MaterialTheme.colorScheme
    var pick by rememberSaveable { mutableStateOf<Triple<Int, Int, Boolean>?>(null) } // Tag, Zeitspanne, Beginn?
    fun result() = Week(days.map { d -> d.map { if (it.from == it.to) Span(0, 1440) else it }.distinct().sortedBy { it.from } })
    if (discard) { AlertDialog({}, { TextButton({ onSave(result()) }) { Text("Speichern") } }, dismissButton = { TextButton(onClose) { Text("Verwerfen") } }, title = { Text("Geänderte Zeiten speichern?") }); return }
    ModalBottomSheet({ if (days.toList() == start.days) onClose() else discard = true }, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) { Text("Öffnungszeiten", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmallEmphasized); Button({ onSave(result()) }, shapes = ButtonDefaults.shapes()) { Text("Speichern") } }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp), Arrangement.spacedBy(2.dp)) { days.forEachIndexed { i, l ->
            Segment(i, 8, onClick = { open = if (open == i) -1 else i }, color = if (open == i) cs.secondaryContainer else cs.surfaceContainerHigh) {
                Row(verticalAlignment = Alignment.CenterVertically) { if (l.size > 1) Column(Modifier.weight(1f)) { Text(DAY_NAMES[i]); Text(l.label(), color = cs.onSurfaceVariant) } else { Text(DAY_NAMES[i], Modifier.weight(1f)); Text(l.label(), color = cs.onSurfaceVariant) }; Ic(if (open == i) R.ic_expand_less else R.ic_expand_more, null, Modifier.padding(start = 8.dp)) }
                if (open == i) { val all = l.any { it.from == 0 && it.to == 1440 }
                    Choice(listOf(0, 1, 2), if (l.isEmpty()) 0 else if (all) 2 else 1, { listOf("Zu", "Zeiten", "24 Std.")[it] }, Modifier.fillMaxWidth().padding(vertical = 8.dp), DAY_NAMES[i]) { days[i] = when (it) { 0 -> emptyList(); 2 -> listOf(Span(0, 1440)); else -> if (l.isEmpty() || all) listOf(Span(360, 1320)) else l } }
                    if (!all) l.forEachIndexed { k, sp -> Row(verticalAlignment = Alignment.CenterVertically) { OutlinedButton({ pick = Triple(i, k, true) }, Modifier.semantics { contentDescription = "Öffnet um ${clock(sp.from)}" }) { Text(clock(sp.from)) }; Text("bis", Modifier.padding(horizontal = 12.dp)); OutlinedButton({ pick = Triple(i, k, false) }, Modifier.semantics { contentDescription = "Schließt um ${clock(sp.to)}" }) { Text(clock(sp.to)) }; Spacer(Modifier.weight(1f)); if (l.size > 1) IconButton({ days[i] = l.filterIndexed { x, _ -> x != k } }) { Ic(R.ic_delete, "Zeitspanne entfernen") } } }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { if (l.size == 1 && !all) TextButton({ days[i] = listOf(Span(l[0].from, 720), Span(840, l[0].to)).let { n -> if (l[0].from < 720 && l[0].end > 840) n else l + Span(l[0].to % 1440, (l[0].to + 120) % 1440) } }) { Text("Pause einfügen") }; if (i < 5) TextButton({ for (x in 0..4) days[x] = days[i] }) { Text("Für Mo–Fr") }; TextButton({ for (x in 0..7) days[x] = days[i] }) { Text("Für alle Tage") } }
                } } }
            Text("Gilt nur auf deinem Gerät und geht der Betreiberangabe vor. Schließzeiten nach Mitternacht zählen zum Vortag.", Modifier.padding(16.dp, 12.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) } } }
    pick?.let { (d, k, begin) -> val sp = days[d].getOrNull(k) ?: return@let; val v = (if (begin) sp.from else sp.to) % 1440; val st = rememberTimePickerState(v / 60, v % 60, true)
        AlertDialog({ pick = null }, { TextButton({ val m = st.hour * 60 + st.minute; days[d] = days[d].mapIndexed { x, o -> if (x == k) (if (begin) o.copy(from = m) else o.copy(to = if (m == 0) 1440 else m)) else o }; pick = null }) { Text("Übernehmen") } }, dismissButton = { TextButton({ pick = null }) { Text("Abbrechen") } }, title = { Text("${DAY_NAMES[d]}: " + if (begin) "öffnet um" else "schließt um") }, text = { Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { TimePicker(st) } }) }
}
