package de.local.spritpreise.ui

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.DialogProperties
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import java.time.*
import java.time.format.DateTimeFormatter
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

/** Reiter „Fahrzeug“: Tankbuch und Statistik */
@Composable fun CarScreen(core: Core, nav: de.local.spritpreise.Nav) { val car = core.data.car ?: return; val motion = MaterialTheme.motionScheme; val saved = rememberSaveableStateHolder()
    LaunchedEffect(nav.stats) { if (!nav.stats) saved.removeState(true) } // beim nächsten Öffnen wieder von oben
    AnimatedContent(nav.stats, transitionSpec = { val dir = if (targetState) 1 else -1
        (fadeIn(motion.defaultEffectsSpec()) + slideInHorizontally(motion.defaultSpatialSpec()) { dir * it / 8 }) togetherWith fadeOut(motion.fastEffectsSpec()) using null }, label = "statistik") { on -> saved.SaveableStateProvider(on) { if (on) StatsScreen(core, car) { nav.stats = false } else BookScreen(core, nav, car) } } }
@Composable private fun BookScreen(core: Core, nav: de.local.spritpreise.Nav, car: Vehicle) { val cs = MaterialTheme.colorScheme
    var setup by rememberSaveable { mutableStateOf(false) }; var edit by rememberSaveable(car.id) { mutableStateOf<Int?>(null) }
    OnOpened { setup = false; edit = null }
    val csv = rememberCsv(core, car) { t -> core.scope.launch { nav.snack.currentSnackbarData?.dismiss(); nav.snack.showSnackbar(t) } }
    val months = remember(car) { car.months().filter { it.second.liters > 0 || it.second.km > 0 } }; val total = remember(car) { car.total }; val fills = car.fills.asReversed()
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        val side = side(12.dp); val big = large(); var every by rememberSaveable(car.id) { mutableStateOf(false) }; val shown = if (every || months.size <= 4) months.size else 3
        Row(Modifier.padding(horizontal = side - 12.dp).padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr(S.book), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis); Text((if (core.data.vehicles.size > 1 && LocalDensity.current.fontScale <= 1.3f) "" else "${car.name} · ") + "${car.fuel.label} · ${tr(S.per_100, num(car.per100))}", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall); if (big) CarSwitch(core) }; Spacer(Modifier.width(8.dp))
            if (!big) CarSwitch(core); IconButton({ setup = true }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_edit, tr(S.car_edit, car.name)) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(side, 4.dp, side, 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item("neu") { Button({ nav.fillAt = null; nav.fill = car.id }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 56.dp), colors = buttonColors()) { Ic(R.ic_add); Spacer(Modifier.width(8.dp)); Text(tr(S.fill_add)) } }
            if (fills.isEmpty()) item("leer") { Hint(tr(S.fill_first)) } else {
                car.book.missing.firstOrNull()?.let { f -> item("fehlt") { Missing(core, car, f) } }
                item("gesamt") { Tiles(car, total) }
                if (total.liters > 0) item("statistik") { Segment(0, 1, Modifier.padding(vertical = 8.dp), { nav.stats = true }) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_bar_chart); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Text(tr(S.stats), style = MaterialTheme.typography.titleMedium); Note(tr(S.stats_text)) } } } }
                if (car.book.open) item("teil") { Row(Modifier.padding(16.dp, 12.dp)) { Ic(R.ic_info, null, Modifier.size(20.dp), cs.onSurfaceVariant); Spacer(Modifier.width(12.dp)); Note(tr(S.partial_open)) } }
                val bars = lastMonths(months); if (bars.count { it.second > 0 } > 2) item("verlauf") { Bars(bars) }
                if (months.isNotEmpty()) item("monate") { Section(tr(S.per_month)) }
                val n = shown + if (shown < months.size) 1 else 0
                items(shown, { months[it].first.toString() }) { i -> val (m, s) = months[i]; Segment(i, n, Modifier.semantics(mergeDescendants = true) {}) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(month(m), style = MaterialTheme.typography.titleMedium); Note(details(s)); if (big && s.cost > 0) Text(money(s.cost), style = MaterialTheme.typography.titleMedium) }; if (!big && s.cost > 0) Text(money(s.cost), style = MaterialTheme.typography.titleMedium) } } }
                if (shown < months.size) item("alle") { Segment(shown, n, onClick = { every = true }) { Row(verticalAlignment = Alignment.CenterVertically) { Text(tr(S.all_months), Modifier.weight(1f), cs.primary); Ic(R.ic_expand_more, tint = cs.primary) } } }
                item("liste") { Section(tr(S.fills)) }
                items(fills.size, { fills[it].km }) { i -> FillRow(car, fills[i], i, fills.size, cs.surfaceContainer, Modifier.animateItem()) { edit = fills[i].km } }
            }
            item("csv") { Section(tr(S.csv)); val n = if (fills.isEmpty()) 1 else 2
                if (n == 2) Segment(0, n, onClick = csv.first) { Text(tr(S.csv_export)); Note(tr(S.csv_export_text, car.name)) }; Spacer(Modifier.height(2.dp))
                Segment(n - 1, n, onClick = csv.second) { Text(tr(S.csv_import)); Note(tr(S.csv_import_text)) } }
        }
    }
    if (setup) VehicleSheet(core, nav, car) { setup = false }
    car.fills.firstOrNull { it.km == edit }?.let { FillDialog(core, car, it) { edit = null } }
}
/** Die letzten sechs Monate bis zum neuesten Eintrag mit ihren Kosten in Cent, älteste zuerst, auch leere */
internal fun lastMonths(l: List<Pair<YearMonth, Sums>>): List<Pair<YearMonth, Long>> { if (l.isEmpty()) return emptyList(); val end = l.first().first; val first = maxOf(l.last().first, end.minusMonths(5)); return (0..first.until(end, java.time.temporal.ChronoUnit.MONTHS)).map { first.plusMonths(it) }.map { m -> m to (l.firstOrNull { it.first == m }?.second?.cost ?: 0) } }

/** Kennzahlen als Kacheln: oben der Verbrauch über die ganze Breite, darunter je zwei nebeneinander */
@Composable private fun Tiles(car: Vehicle, total: Sums) { val cs = MaterialTheme.colorScheme; val t = MaterialTheme.typography
    @Composable fun Tile(label: String, value: String, modifier: Modifier) = Surface(modifier.semantics(mergeDescendants = true) {}, RoundedCornerShape(24.dp), cs.surfaceContainer) { Column(Modifier.padding(16.dp, 12.dp)) { Text(label, color = cs.onSurfaceVariant, style = t.labelLarge); Text(value, style = t.titleLargeEmphasized) } }
    // Vorn steht der Durchschnitt: Einzelne Werte schwanken schon damit, wie voll der Tank jeweils wird
    val many = car.book.sections.sumOf { it.legs.size } > 10; val use = listOfNotNull(car.measured?.let { (if (many) S.use_ten else S.use_all) to it }, car.latest?.let { S.use_last to it }, total.per100?.takeIf { many }?.let { S.use_all to it })
    val rest = listOfNotNull(total.costPer100?.let { tr(S.cost_100) to money(it) }, total.price?.let { tr(S.price_avg) to tr(S.per_liter, num(it, 3)) }, if (total.cost > 0) tr(S.paid) to money(total.cost) else null, if (total.km > 0) tr(S.distance_driven) to tr(S.km_n, thousands(total.km)) else null)
    BoxWithConstraints { val columns = if (maxWidth < 300.dp || LocalDensity.current.fontScale >= 1.5f) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            use.firstOrNull()?.let { (label, v) -> Surface(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, RoundedCornerShape(24.dp), cs.secondaryContainer) { Column(Modifier.padding(16.dp, 12.dp)) {
                Text(tr(S.use), style = t.labelLarge); Text(tr(S.per_100, num(v)), style = t.headlineMediumEmphasized); Text(tr(label), style = t.bodyMedium)
                if (use.size > 1) FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(24.dp), Arrangement.spacedBy(4.dp)) { use.drop(1).forEach { (l, x) -> Column { Text(tr(S.per_100, num(x)), style = t.titleMedium); Text(tr(l), style = t.bodySmall) } } } } } }
            rest.chunked(columns).forEach { r -> Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) { r.forEach { (a, b) -> Tile(a, b, Modifier.weight(1f).fillMaxHeight()) } } } } }
}

/** Kosten je Monat als Balken; genaue Beträge stehen in der Liste darunter */
@Composable private fun Bars(l: List<Pair<YearMonth, Long>>) { val cs = MaterialTheme.colorScheme; val t = MaterialTheme.typography; val most = l.maxOf { it.second }; val name = DateTimeFormatter.ofPattern("LLL", loc)
    Column { Section(tr(S.cost_months)); Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), cs.surfaceContainer) { Row(Modifier.padding(12.dp, 16.dp, 12.dp, 12.dp), Arrangement.spacedBy(4.dp), Alignment.Bottom) { l.forEachIndexed { i, (m, c) -> val spoken = "${month(m)}: ${if (c > 0) money(c) else tr(S.no_amount)}"
        Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
            @Composable fun Small(s: String, strong: Boolean) = Text(s, color = if (strong) cs.onSurface else cs.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, style = t.labelMedium, autoSize = TextAutoSize.StepBased(8.sp, 12.sp, .5.sp))
            Small(if (c > 0) "${thousands(Math.round(c / 100.0).toInt())} €" else "–", i == l.lastIndex)
            Box(Modifier.padding(vertical = 4.dp).height(96.dp), Alignment.BottomCenter) { if (c > 0) Box(Modifier.width(28.dp).height((96f * c / most).dp.coerceAtLeast(4.dp)).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)).background(if (i == l.lastIndex) cs.primary else cs.primary.copy(alpha = .4f))) }
            Small(m.format(name).trimEnd('.').take(3), i == l.lastIndex) } } } } }
}
@Composable private fun Note(t: String) = Text(t, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
private fun details(s: Sums) = listOfNotNull(if (s.liters > 0) tr(S.liters_l, num(s.liters, 2)) else null, if (s.km > 0) tr(S.km_n, thousands(s.km)) else null, s.per100?.let { tr(S.per_100, num(it)) }).joinToString(" · ")

@Composable fun FillRow(car: Vehicle, f: Fill, i: Int, n: Int, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier, /** Fahrzeug nennen */ name: Boolean = false, onClick: () -> Unit) { val s = car.book.section(f)
    val use = when { f == car.fills.first() -> tr(S.start_point); f.gap -> tr(S.missed); s != null && s.legs.size > 1 -> tr(S.over_n, num(s.per100), s.legs.size); s != null -> tr(S.per_100, num(s.per100)); f.km in car.book.vague -> tr(S.vague); f.km in car.book.partial -> tr(S.partial); car.lacks(f) -> tr(S.missing_mark); else -> null }
    Segment(i, n, modifier, onClick, color) { val big = large(); @Composable fun Paid() { if (f.photo != null) Ic(R.ic_receipt_long, tr(S.photo), Modifier.padding(start = if (big) 0.dp else 8.dp, end = 8.dp).size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant); f.cost?.let { Text(money(it), style = MaterialTheme.typography.titleMedium) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { if (name) Text(car.name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium); Text("${date(f.day)} · ${tr(S.km_n, thousands(f.km))}"); Note(listOfNotNull(if (f.liters > 0) tr(S.liters_l, num(f.liters, 2)) else null, f.price?.let { tr(S.per_liter, num(it, 3)) }, use).joinToString(" · ")); f.name?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            f.note?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (big && (f.photo != null || f.cost != null)) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) { Paid() } }
        if (!big) Paid() } } }

/** Rückfrage, wenn eine Strecke auch mit Teiltankungen nicht aufgeht */
@Composable private fun Missing(core: Core, car: Vehicle, f: Fill) { val cs = MaterialTheme.colorScheme; val km = f.km - (car.fills.lastOrNull { it.km < f.km }?.km ?: f.km)
    fun answer(g: (Fill) -> Fill) = core.changeVehicle(car.id) { v -> v.copy(fills = v.fills.map { if (it.km == f.km) g(it) else it }) }
    Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp), RoundedCornerShape(24.dp), cs.tertiaryContainer) { Column(Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp)) { Text(tr(S.fill_missing_q, date(f.day)), style = MaterialTheme.typography.titleMedium); Text(tr(S.fill_missing_why, thousands(km)), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        FlowRow(Modifier.align(Alignment.End)) { val c = ButtonDefaults.textButtonColors(contentColor = cs.onTertiaryContainer); TextButton({ answer { it.copy(sure = true) } }, colors = c) { Text(tr(S.fill_missing_no)) }; TextButton({ answer { it.copy(gap = true) } }, colors = c) { Text(tr(S.fill_missing_yes)) } } } } }

/** Export und Import des Tankbuchs, liefert die beiden Aktionen */
@Composable private fun rememberCsv(core: Core, car: Vehicle, say: (String) -> Unit): Pair<() -> Unit, () -> Unit> { val ctx = LocalContext.current; val scope = rememberCoroutineScope(); var pending by rememberSaveable(car.id) { mutableStateOf<String?>(null) }; OnOpened { pending = null }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> if (u != null) core.scope.launch { say(try { val t = Csv.export(car); withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(u, "wt")!!.use { it.write(t.toByteArray()) } }; tr(S.csv_saved) } catch (e: CancellationException) { throw e } catch (e: Exception) { tr(S.backup_failed, e.why()) }) } }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) pending = u.toString() }
    pending?.let { u -> ImportDialog(core, car, u, say) { pending = null } }
    val file = "${tr(S.book)}-${car.name.replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-')}-${LocalDate.now(BERLIN)}.csv"
    return Pair({ save.go(ctx, file) }, { load.go(ctx, arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream")) }) }

/** Zeigt vor dem Import, was sich ändern würde */
@Composable private fun ImportDialog(core: Core, car: Vehicle, uri: String, say: (String) -> Unit, onClose: () -> Unit) { val ctx = LocalContext.current; var text by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }; var twins by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uri) { try { text = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(Uri.parse(uri))!!.use { s -> s.bytes(1_000_000) } }?.let(Csv::decode); if (text == null) err = tr(S.csv_big) } catch (e: CancellationException) { throw e } catch (e: Exception) { err = tr(S.file_failed, e.why()) } }
    val all by produceState<Any?>(null, text, car, twins) { value = text?.let { t -> withContext(Dispatchers.Default) { Csv.read(t, car, twins) ?: false } } }; val r = all as? Csv.Import; val fail = err ?: if (all == false) tr(S.csv_unknown) else null
    AlertDialog(onClose, { if (r != null && r.new > 0) Button({ core.changeVehicle(car.id) { r.vehicle }; say(tr(S.csv_done, r.new)); onClose() }, colors = buttonColors()) { Text(tr(S.csv_do, r.new)) } }, dismissButton = { TextButton(onClose) { Text(tr(if (r == null || r.new > 0) S.cancel else S.done)) } }, title = { Text(tr(S.csv_to, car.name)) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        if (fail != null) Text(fail, color = MaterialTheme.colorScheme.error) else if (r == null) LoadingIndicator(Modifier.align(Alignment.CenterHorizontally)) else {
            @Composable fun Lines(l: List<String>) { Column(Modifier.padding(start = 12.dp)) { l.take(20).forEach { Note(it) }; if (l.size > 20) Note(tr(S.csv_more, l.size - 20)) } }
            fun short(f: Fill) = listOfNotNull(date(f.day), tr(S.liters_l, num(f.liters, 2)), f.cost?.let { money(it) }, f.note).joinToString(", ")
            Text(tr(S.csv_new, r.new), style = MaterialTheme.typography.titleMedium); if (r.new == 0) Note(tr(S.csv_nothing)); if (r.same > 0) Text(tr(S.csv_same, r.same))
            if (r.differs.isNotEmpty()) { Text(tr(S.csv_differs, r.differs.size)); Lines(r.differs.map { tr(S.csv_differs_line, thousands(it.old.km), short(it.old), short(it.new)) }) }
            if (r.twins.isNotEmpty() || twins) { if (r.twins.isNotEmpty()) { Text(tr(S.csv_twins, r.twins.size)); Lines(r.twins.map { "${tr(S.km_n, thousands(it.km))}: ${short(it)}" }) }
                Row(Modifier.toggleable(twins, role = Role.Switch) { twins = it }, verticalAlignment = Alignment.CenterVertically) { Text(tr(S.csv_twins_text), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Switch(twins, null, Modifier.padding(start = 12.dp)) } }
            if (r.bad.isNotEmpty()) { Text(tr(S.csv_bad, r.bad.size)); Lines(r.bad.map { tr(S.csv_bad_line, it.line, it.reason) }) } } } }) }
