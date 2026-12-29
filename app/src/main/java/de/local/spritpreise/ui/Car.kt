package de.local.spritpreise.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import java.time.*

/** Reiter „Fahrzeug“ mit Tankbuch */
@Composable fun CarScreen(core: Core) { val car = core.data.car ?: return; val cs = MaterialTheme.colorScheme
    var setup by rememberSaveable { mutableStateOf(false) }; var add by rememberSaveable { mutableStateOf(false) }; var edit by rememberSaveable(car.id) { mutableStateOf<Int?>(null) }
    val months = remember(car.fills) { car.months() }; val total = remember(car.fills) { car.total }; val fills = car.fills.asReversed()
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr(S.book), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${car.name} · ${car.fuel.label} · ${tr(S.per_100, num(car.per100))}", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }; Spacer(Modifier.width(8.dp))
            CarSwitch(core); IconButton({ setup = true }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_edit, tr(S.car_edit, car.name)) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item("neu") { Button({ add = true }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 56.dp), colors = buttonColors()) { Ic(R.ic_add); Spacer(Modifier.width(8.dp)); Text(tr(S.fill_add)) } }
            if (fills.isEmpty()) item("leer") { Hint(tr(S.fill_first)) } else {
                item("gesamt") { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { val use = listOfNotNull(car.latest?.let { tr(S.use_last) to it }, car.measured?.takeIf { car.legs.size > 10 }?.let { tr(S.use_ten) to it }, total.per100?.let { tr(S.use_all) to it }).map { (a, b) -> a to tr(S.per_100, num(b)) }
                    Rows(tr(S.use), use); Rows(tr(S.total), listOfNotNull(total.costPer100?.let { tr(S.cost_100) to money(it) }, total.price?.let { tr(S.price_avg) to tr(S.per_liter, num(it, 3)) }, if (total.cost > 0) tr(S.paid) to money(total.cost) else null, if (total.km > 0) tr(S.distance_driven) to tr(S.km_n, thousands(total.km)) else null)); Section(tr(S.per_month)) } }
                items(months.size, { months[it].first.toString() }) { i -> val (m, s) = months[i]; Segment(i, months.size, Modifier.semantics(mergeDescendants = true) {}) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(month(m), style = MaterialTheme.typography.titleMedium); Note(details(s)) }; if (s.cost > 0) Text(money(s.cost), style = MaterialTheme.typography.titleMedium) } } }
                item("liste") { Section(tr(S.fills)) }
                items(fills.size, { fills[it].km }) { i -> FillRow(car, fills[i], i, fills.size, cs.surfaceContainer, Modifier.animateItem()) { edit = fills[i].km } }
            }
        }
    }
    if (setup) VehicleSheet(core, car) { setup = false }
    if (add) FillDialog(core, car, null) { add = false }
    car.fills.firstOrNull { it.km == edit }?.let { FillDialog(core, car, it) { edit = null } }
}
@Composable private fun Rows(title: String, l: List<Pair<String, String>>) { if (l.isNotEmpty()) Section(title); l.forEachIndexed { i, (a, b) -> Segment(i, l.size, Modifier.semantics(mergeDescendants = true) {}) { Row { Text(a, Modifier.weight(1f)); Text(b, style = MaterialTheme.typography.titleMedium) } } } }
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
    val first = v.fills.none { it != old && it.km < (km.toIntOrNull() ?: Int.MAX_VALUE) }
    val opening = v.fills.all { it == old } || old != null && old == v.fills.first() // Texte und Schalter sollen beim Tippen nicht springen
    fun save() { val k = km.toIntOrNull() ?: return; val d = LocalDate.ofEpochDay(day); val l = if (liters.isBlank()) 0.0 else number(liters) ?: -1.0; val c = if (cost.isBlank()) null else number(cost)?.takeIf { it in 0.0..10_000.0 }
        if (cost.isNotBlank() && c == null) { err = tr(S.fill_price_bad); return }
        val at = if (old != null && old.day == d) old.at else if (d == LocalDate.now(BERLIN)) System.currentTimeMillis() else d.atTime(12, 0).atZone(BERLIN).toInstant().toEpochMilli()
        val f = Fill(at, k, l, c?.let { Math.round(it * 100).toInt() }?.takeIf { it > 0 }, gap && !first)
        err = v.problem(f, old); if (err != null) return; if (!sure) { err = v.doubt(f, old); if (err != null) { sure = true; return } }
        core.changeVehicle(v.id) { it.put(f, old) }; onClose() }
    if (delete) { AlertDialog({ delete = false }, { TextButton({ core.changeVehicle(v.id) { it.copy(fills = it.fills - old!!) }; onClose() }) { Text(tr(S.delete)) } }, dismissButton = { TextButton({ delete = false }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.fill_delete_q)) }, text = { Text(tr(S.fill_delete_text)) }); return }
    AlertDialog(onClose, { Button({ save() }, enabled = km.isNotEmpty() && (first || liters.isNotEmpty()), colors = buttonColors()) { Text(tr(if (sure) S.enter_anyway else S.save)) } }, dismissButton = { if (old != null) TextButton({ delete = true }) { Text(tr(S.delete)) }; TextButton(onClose) { Text(tr(S.cancel)) } }, title = { Text(tr(if (old == null) S.fill_add else S.fill_edit)) }, properties = DialogProperties(dismissOnClickOutside = false), text = { val focus = androidx.compose.ui.platform.LocalFocusManager.current; val scroll = rememberScrollState()
        LaunchedEffect(err) { if (err != null) { focus.clearFocus(); scroll.animateScrollTo(0) } } // Meldung nicht hinter der Tastatur verstecken
        Column(Modifier.verticalScroll(scroll), Arrangement.spacedBy(8.dp)) {
        err?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error) } ?: Note(tr(if (opening) S.fill_first else S.fill_hint))
        OutlinedTextField(km, { t -> km = t.filter(Char::isDigit).take(7); changed() }, Modifier.fillMaxWidth(), label = { Text(tr(S.odometer)) }, placeholder = v.fills.lastOrNull()?.takeIf { old == null }?.let { { Text("> ${it.km}") } }, suffix = { Text("km") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { @Composable fun Amount(t: String, label: String, unit: String, last: Boolean, modifier: Modifier, set: (String) -> Unit) = OutlinedTextField(t, { x -> set(x.filter { it.isDigit() || it == ',' || it == '.' }.take(7)); changed() }, modifier, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, suffix = { Text(unit) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = if (last) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
            Amount(liters, tr(S.liters_filled), "l", false, Modifier.weight(1f)) { liters = it }; Amount(cost, tr(S.paid), "€", true, Modifier.weight(1f)) { cost = it } }
        OutlinedButton({ pick = true }) { Text(tr(S.fill_date, date(LocalDate.ofEpochDay(day)))) }
        if (!opening) Row(Modifier.toggleable(gap, role = Role.Switch) { gap = it; changed() }, verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.fill_gap)); Text(tr(S.fill_gap_text), style = MaterialTheme.typography.bodySmall) }; Switch(gap, null, Modifier.padding(start = 12.dp)) }
    } })
    if (pick) { val limit = today.toEpochDay() * DAY; val years = 2000..today.year; val st = rememberDatePickerState(day * DAY, yearRange = years, selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= limit; override fun isSelectableYear(year: Int) = year in years })
        DatePickerDialog({ pick = false }, { TextButton({ st.selectedDateMillis?.let { day = Math.floorDiv(it, DAY); changed() }; pick = false }) { Text(tr(S.apply)) } }, dismissButton = { TextButton({ pick = false }) { Text(tr(S.cancel)) } }) { DatePicker(st) } }
}
/** Zahl für ein Eingabefeld, ohne Tausenderpunkte */
private fun plain(d: Double) = "%.2f".format(java.util.Locale.ROOT, d).replace('.', point)
