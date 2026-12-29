package de.local.spritpreise.ui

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

/** Reiter „Fahrzeug“ mit Tankbuch */
@Composable fun CarScreen(core: Core) { val car = core.data.car ?: return; val cs = MaterialTheme.colorScheme
    var setup by rememberSaveable { mutableStateOf(false) }; var add by rememberSaveable { mutableStateOf(false) }; var edit by rememberSaveable(car.id) { mutableStateOf<Int?>(null) }
    OnOpened { setup = false; add = false; edit = null }
    val months = remember(car.fills) { car.months() }; val total = remember(car.fills) { car.total }; val fills = car.fills.asReversed()
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        val side = side(12.dp); var every by rememberSaveable(car.id) { mutableStateOf(false) }; val shown = if (every || months.size <= 4) months.size else 3
        Row(Modifier.padding(horizontal = side - 12.dp).padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr(S.book), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis); Text((if (core.data.vehicles.size > 1 && LocalDensity.current.fontScale <= 1.3f) "" else "${car.name} · ") + "${car.fuel.label} · ${tr(S.per_100, num(car.per100))}", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }; Spacer(Modifier.width(8.dp))
            CarSwitch(core); IconButton({ setup = true }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_edit, tr(S.car_edit, car.name)) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(side, 4.dp, side, 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item("neu") { Button({ add = true }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 56.dp), colors = buttonColors()) { Ic(R.ic_add); Spacer(Modifier.width(8.dp)); Text(tr(S.fill_add)) } }
            if (fills.isEmpty()) item("leer") { Hint(tr(S.fill_first)) } else {
                item("gesamt") { Tiles(car, total) }
                val bars = lastMonths(months); if (bars.count { it.second > 0 } > 2) item("verlauf") { Bars(bars) }
                item("monate") { Section(tr(S.per_month)) }
                val n = shown + if (shown < months.size) 1 else 0
                items(shown, { months[it].first.toString() }) { i -> val (m, s) = months[i]; Segment(i, n, Modifier.semantics(mergeDescendants = true) {}) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(month(m), style = MaterialTheme.typography.titleMedium); Note(details(s)) }; if (s.cost > 0) Text(money(s.cost), style = MaterialTheme.typography.titleMedium) } } }
                if (shown < months.size) item("alle") { Segment(shown, n, onClick = { every = true }) { Row(verticalAlignment = Alignment.CenterVertically) { Text(tr(S.all_months), Modifier.weight(1f), cs.primary); Ic(R.ic_expand_more, tint = cs.primary) } } }
                item("liste") { Section(tr(S.fills)) }
                items(fills.size, { fills[it].km }) { i -> FillRow(car, fills[i], i, fills.size, cs.surfaceContainer, Modifier.animateItem()) { edit = fills[i].km } }
            }
        }
    }
    if (setup) VehicleSheet(core, car) { setup = false }
    if (add) FillDialog(core, car, null) { add = false }
    car.fills.firstOrNull { it.km == edit }?.let { FillDialog(core, car, it) { edit = null } }
}
/** Die letzten sechs Monate bis zum neuesten Eintrag mit ihren Kosten in Cent, älteste zuerst, auch leere */
internal fun lastMonths(l: List<Pair<YearMonth, Sums>>): List<Pair<YearMonth, Long>> { val end = l.first().first; val first = maxOf(l.last().first, end.minusMonths(5)); return (0..first.until(end, java.time.temporal.ChronoUnit.MONTHS)).map { first.plusMonths(it) }.map { m -> m to (l.firstOrNull { it.first == m }?.second?.cost ?: 0) } }

/** Kennzahlen als Kacheln: oben der Verbrauch über die ganze Breite, darunter je zwei nebeneinander */
@Composable private fun Tiles(car: Vehicle, total: Sums) { val cs = MaterialTheme.colorScheme; val t = MaterialTheme.typography
    @Composable fun Tile(label: String, value: String, modifier: Modifier) = Surface(modifier.semantics(mergeDescendants = true) {}, RoundedCornerShape(24.dp), cs.surfaceContainer) { Column(Modifier.padding(16.dp, 12.dp)) { Text(label, color = cs.onSurfaceVariant, style = t.labelLarge); Text(value, style = t.titleLargeEmphasized) } }
    val use = listOfNotNull(car.latest?.let { S.use_last to it }, car.measured?.takeIf { car.legs.size > 10 }?.let { S.use_ten to it }, total.per100?.let { S.use_all to it })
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
    Column { Section(tr(S.cost_months)); Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), cs.surfaceContainer) { Row(Modifier.padding(12.dp, 16.dp, 12.dp, 12.dp), Arrangement.spacedBy(4.dp), Alignment.Bottom) { l.forEachIndexed { i, (m, c) -> val spoken = "${month(m)}: ${money(c)}"
        Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
            @Composable fun Small(s: String, strong: Boolean) = Text(s, color = if (strong) cs.onSurface else cs.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, style = t.labelMedium, autoSize = TextAutoSize.StepBased(8.sp, 12.sp, .5.sp))
            Small(if (c > 0) "${thousands(Math.round(c / 100.0).toInt())} €" else "–", i == l.lastIndex)
            Box(Modifier.padding(vertical = 4.dp).height(96.dp), Alignment.BottomCenter) { if (c > 0) Box(Modifier.width(28.dp).height((96f * c / most).dp.coerceAtLeast(4.dp)).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)).background(if (i == l.lastIndex) cs.primary else cs.primary.copy(alpha = .4f))) }
            Small(m.format(name).trimEnd('.'), i == l.lastIndex) } } } } }
}
@Composable private fun Note(t: String) = Text(t, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
private fun details(s: Sums) = listOfNotNull(if (s.liters > 0) tr(S.liters_l, num(s.liters, 2)) else null, if (s.km > 0) tr(S.km_n, thousands(s.km)) else null, s.per100?.let { tr(S.per_100, num(it)) }).joinToString(" · ")

@Composable fun FillRow(car: Vehicle, f: Fill, i: Int, n: Int, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier, onClick: () -> Unit) { val leg = car.legs.firstOrNull { it.end == f }
    Segment(i, n, modifier, onClick, color) { Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("${date(f.day)} · ${tr(S.km_n, thousands(f.km))}"); Note(listOfNotNull(if (f.liters > 0) tr(S.liters_l, num(f.liters, 2)) else null, f.price?.let { tr(S.per_liter, num(it, 3)) }, if (leg != null) tr(S.per_100, num(leg.per100)) else tr(if (f.gap && f != car.fills.first()) S.missed else S.start_point)).joinToString(" · ")) }
        f.cost?.let { Text(money(it), style = MaterialTheme.typography.titleMedium) } } } }

/** Eintrag anlegen oder, mit [old], ändern */
@Composable fun FillDialog(core: Core, v: Vehicle, old: Fill?, onClose: () -> Unit) { val today = LocalDate.now(BERLIN)
    var km by rememberSaveable { mutableStateOf(old?.km?.toString().orEmpty()) }; var liters by rememberSaveable { mutableStateOf(old?.liters?.takeIf { it > 0 }?.let { plain(it) }.orEmpty()) }; var cost by rememberSaveable { mutableStateOf(old?.cost?.let { plain(it / 100.0) }.orEmpty()) }
    var day by rememberSaveable { mutableLongStateOf((old?.day ?: today).toEpochDay()) }; var gap by rememberSaveable { mutableStateOf(old?.gap == true) }; var pick by rememberSaveable { mutableStateOf(false) }; var delete by rememberSaveable { mutableStateOf(false) }
    var err by rememberSaveable { mutableStateOf<String?>(null) }; var sure by rememberSaveable { mutableStateOf(false) } // Auffälliges wurde schon gemeldet
    fun changed() { err = null; sure = false }
    val first = v.fills.none { it != old && it.km < (odometer(km) ?: Int.MAX_VALUE) }
    val opening = v.fills.all { it == old } || old != null && old == v.fills.first() // Texte und Schalter sollen beim Tippen nicht springen
    fun save() { val k = odometer(km) ?: return; val d = LocalDate.ofEpochDay(day); val l = if (liters.isBlank()) 0.0 else number(liters) ?: -1.0; val c = if (cost.isBlank()) null else number(cost)?.takeIf { it in 0.0..10_000.0 }
        if (cost.isNotBlank() && c == null) { err = tr(S.fill_price_bad); return }
        val at = if (old != null && old.day == d) old.at else if (d == LocalDate.now(BERLIN)) System.currentTimeMillis() else d.atTime(12, 0).atZone(BERLIN).toInstant().toEpochMilli()
        val f = Fill(at, k, l, c?.let { Math.round(it * 100).toInt() }?.takeIf { it > 0 }, gap && !first)
        err = v.problem(f, old); if (err != null) return; if (!sure) { err = v.doubt(f, old); if (err != null) { sure = true; return } }
        core.changeVehicle(v.id) { it.put(f, old) }; onClose() }
    if (delete) { AlertDialog({ delete = false }, { TextButton({ core.changeVehicle(v.id) { it.copy(fills = it.fills - old!!) }; onClose() }) { Text(tr(S.delete)) } }, dismissButton = { TextButton({ delete = false }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.fill_delete_q)) }, text = { Text(tr(S.fill_delete_text)) }); return }
    AlertDialog(onClose, { Button({ save() }, enabled = odometer(km) != null && (first || liters.isNotEmpty()), colors = buttonColors()) { Text(tr(if (sure) S.enter_anyway else S.save)) } }, dismissButton = { if (old != null) TextButton({ delete = true }) { Text(tr(S.delete)) }; TextButton(onClose) { Text(tr(S.cancel)) } }, title = { Text(tr(if (old == null) S.fill_add else S.fill_edit)) }, properties = DialogProperties(dismissOnClickOutside = false), text = { val focus = androidx.compose.ui.platform.LocalFocusManager.current; val scroll = rememberScrollState()
        LaunchedEffect(err) { if (err != null) { focus.clearFocus(); scroll.animateScrollTo(0) } } // Meldung nicht hinter der Tastatur verstecken
        Column(Modifier.verticalScroll(scroll), Arrangement.spacedBy(8.dp)) {
        err?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error) } ?: Note(tr(if (opening) S.fill_first else S.fill_hint))
        OutlinedTextField(km, { t -> km = t.filter { it.isDigit() || it in ",.٫" }.take(11); changed() }, Modifier.fillMaxWidth(), isError = km.isNotEmpty() && odometer(km) == null, label = { Text(tr(S.odometer)) }, placeholder = v.fills.lastOrNull()?.takeIf { old == null }?.let { { Text("> ${it.km}") } }, suffix = { Text("km") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { @Composable fun Amount(t: String, label: String, unit: String, last: Boolean, modifier: Modifier, set: (String) -> Unit) = OutlinedTextField(t, { x -> set(x.filter { it.isDigit() || it in ",.٫" }.take(7)); changed() }, modifier, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, suffix = { Text(unit) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = if (last) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
            Amount(liters, tr(S.liters_filled), "l", false, Modifier.weight(1f)) { liters = it }; Amount(cost, tr(S.paid), "€", true, Modifier.weight(1f)) { cost = it } }
        OutlinedButton({ pick = true }) { Text(tr(S.fill_date, date(LocalDate.ofEpochDay(day)))) }
        if (!opening) Row(Modifier.toggleable(gap, role = Role.Switch) { gap = it; changed() }, verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.fill_gap)); Text(tr(S.fill_gap_text), style = MaterialTheme.typography.bodySmall) }; Switch(gap, null, Modifier.padding(start = 12.dp)) }
    } })
    if (pick) { val limit = today.toEpochDay() * DAY; val years = 2000..today.year; val st = rememberDatePickerState(day * DAY, yearRange = years, selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= limit; override fun isSelectableYear(year: Int) = year in years })
        DatePickerDialog({ pick = false }, { TextButton({ st.selectedDateMillis?.let { day = Math.floorDiv(it, DAY); changed() }; pick = false }) { Text(tr(S.apply)) } }, dismissButton = { TextButton({ pick = false }) { Text(tr(S.cancel)) } }) { DatePicker(st) } }
}
/** Zahl für ein Eingabefeld, ohne Tausenderpunkte */
private fun plain(d: Double) = "%.2f".format(java.util.Locale.ROOT, d).replace('.', point)
