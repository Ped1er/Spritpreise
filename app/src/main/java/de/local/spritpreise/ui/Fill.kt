package de.local.spritpreise.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import java.time.*

/** So steht eine Tankstelle im Tankbuch: Name und Straße, weil es viele gleichnamige gibt */
private fun Core.entryName(s: Station) = listOf(data.name(s), s.streetLine).filter { it.isNotBlank() }.joinToString(", ").take(80)

/** Eingabefeld mit fester Überschrift, damit ein grauer Vorschlag auch ohne Antippen zu sehen ist */
@Composable private fun Entry(t: String, label: String, unit: String, gray: String?, bad: Boolean, last: Boolean, modifier: Modifier = Modifier, note: String? = null, enabled: Boolean = true, max: Int = 7, whole: Boolean = false, set: (String) -> Unit) { val focus = LocalFocusManager.current
    Column(modifier) { Text(label, Modifier.padding(start = 4.dp, bottom = 4.dp).clearAndSetSemantics { }, if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(t, { x -> set(x.filter { it.isDigit() || it in ",.٫" }.take(max)) }, Modifier.fillMaxWidth().semantics { contentDescription = listOfNotNull(listOf(label, t.ifEmpty { gray.orEmpty() }).filter { it.isNotEmpty() }.joinToString(": "), note).joinToString(", ") }, enabled, placeholder = { Text(gray.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) }, suffix = { Text(unit) }, supportingText = note?.let { { Text(it) } }, isError = bad, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (whole) KeyboardType.Number else KeyboardType.Decimal, imeAction = if (last) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() })) } }

/** Eintrag anlegen oder, mit [old], ändern. Grau im Feld steht, was beim Speichern gilt; nur der Kilometerstand ist reine Orientierung. [at]: Tankstelle, von der aus der Eintrag geöffnet wurde */
@Composable fun FillDialog(core: Core, v: Vehicle, old: Fill?, at: String? = null, onSaved: () -> Unit = {}, onClose: () -> Unit) { val today = LocalDate.now(BERLIN); val cs = MaterialTheme.colorScheme
    var km by rememberSaveable { mutableStateOf(old?.km?.toString().orEmpty()) }; var liters by rememberSaveable { mutableStateOf(old?.liters?.takeIf { it > 0 }?.let { plain(it) }.orEmpty()) }; var cost by rememberSaveable { mutableStateOf(old?.cost?.let { plain(it / 100.0) }.orEmpty()) }; var price by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableLongStateOf((old?.day ?: today).toEpochDay()) }; var gap by rememberSaveable { mutableStateOf(old?.gap == true) }; var pick by rememberSaveable { mutableStateOf(false) }; var delete by rememberSaveable { mutableStateOf(false) }; var choose by rememberSaveable { mutableStateOf(false) }
    var err by rememberSaveable { mutableStateOf<String?>(null) }; var sure by rememberSaveable { mutableStateOf(false) } // Auffälliges wurde schon gemeldet
    var shownAt by remember { mutableLongStateOf(0) } // gegen einen Doppeltipp, der die Rückfrage ungelesen bestätigt
    var noKm by rememberSaveable { mutableStateOf(false) }; var noTwo by rememberSaveable { mutableStateOf(false) }
    // Tankstelle: [found] = am Standort erkannt, [own] = vom Nutzer gewählt oder entfernt, dann mischt sich der Standort nicht mehr ein
    var station by rememberSaveable { mutableStateOf(if (old != null) old.station else at) }; var name by rememberSaveable { mutableStateOf(if (old != null) old.name else at?.let(core::station)?.let(core::entryName)) }; var found by rememberSaveable { mutableStateOf(false) }; var own by rememberSaveable { mutableStateOf(false) }; var looked by rememberSaveable { mutableStateOf(false) }; var sought by rememberSaveable { mutableLongStateOf(0) }
    var taken by rememberSaveable { mutableStateOf("") } // per Tippen übernommener Preis, gilt nur für diese Tankstelle und heute
    fun changed() { err = null; sure = false; noKm = false; noTwo = false }
    val tongue = tr(S.lang); var said by rememberSaveable { mutableStateOf(tongue) }; if (said != tongue) { said = tongue; changed() } // Meldungen stünden sonst in der vorigen Sprache da
    fun untake() { if (taken.isNotEmpty() && price == taken) price = ""; taken = "" }
    ticking(30_000); val now = old == null && day == today.toEpochDay(); val spot = core.spot.takeIf { looked }
    if (old == null && at == null) {
        // Auch bei jeder Rückkehr zum offenen Fenster: Nach ein paar Minuten kann man an einer anderen Tankstelle stehen. Wer schon etwas eingetippt hat, behält die Tankstelle, deren jetziger Preis gilt dann aber nur nach dem Antippen
        LifecycleResumeEffect(Unit) { val t = System.currentTimeMillis()
            val typed = liters.isNotBlank() || cost.isNotBlank() || price.isNotBlank(); val lost = core.spot == null && !core.searching // Prozess beendet oder Ortung im Hintergrund erfolglos
            if (!own && looked && (t - sought > 300_000 || lost && !typed)) { if (typed) { found = false; own = true } else { if (found) { station = null; name = null; found = false }; looked = false } }
            if (!own && !found && (!looked || lost) && core.mayLocateExactly()) { looked = true; sought = t; core.seek() }
            onPauseOrDispose { } }
        LaunchedEffect(spot, now) { val s = core.spot.takeIf { looked }?.at /* frisch gelesen: Beim Neuaufbau kann es eben verfallen sein */; if (s != null && now && !own && !found) { station = s.id; name = core.entryName(s); found = true } } }
    val focused = rememberSaveable { mutableStateOf(false) }; val scroll = rememberScrollState()
    fun close() { core.stopSeeking(); onClose() }
    var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }; var photo by rememberSaveable { mutableStateOf(old?.photo) }; val receipt = rememberReceipt(core, photo, { err = it }) { photo = it; err = null }
    val here = station?.let(core::station)
    // Von einer anderen als der hier geöffneten Tankstelle ist unklar, ob der jetzige Preis der bezahlte ist: Dann zählt er erst nach dem Antippen
    if (now && here != null && !found && here.id != at) LaunchedEffect(here.id) { core.freshen(here) } // die Detailseite lädt selbst
    val given = here?.takeIf { now && (found || it.id == at) && core.current(it) }?.price(v.fuel)
    val l = number(liters)?.let { Math.round(it * 100) / 100.0 }?.takeIf { it > 0 }; val c = number(cost)?.takeIf { it > 0 && it <= 10_000 }; val both = liters.isNotBlank() && cost.isNotBlank()
    val p = if (price.isNotBlank()) number(price)?.takeIf { it in .3..9.999 } else given?.let { it / 1000.0 }
    val calcPrice = if (l != null && c != null) c / l else null; val calcLiters = if (liters.isBlank() && c != null && p != null) Math.round(c / p * 100) / 100.0 else null; val calcCost = if (cost.isBlank() && l != null && p != null) Math.round(l * p * 100) / 100.0 else null
    val first = v.fills.none { it != old && it.km < (odometer(km) ?: Int.MAX_VALUE) }
    val opening = v.fills.all { it == old } || old != null && old == v.fills.first() // Texte und Schalter sollen beim Tippen nicht springen
    fun save() { if (sure && System.currentTimeMillis() - shownAt < 700) return; val k = odometer(km); noKm = k == null
        val blank = liters.isBlank() && cost.isBlank() && price.isBlank(); val start = first && blank // Startpunkt: Der Kilometerstand genügt
        val plain = old != null && old.cost == null && cost.isBlank() && price.isBlank() // Einträge ohne Betrag aus früheren Versionen bleiben erlaubt
        val amount = if (start) 0.0 else l ?: calcLiters; val paid = if (start || plain) null else c ?: calcCost
        if (cost.isNotBlank() && c == null) { err = tr(S.fill_price_bad); return }; if (liters.isNotBlank() && l == null) { err = tr(S.car_problem_liters); return }
        if (!both && price.isNotBlank() && p == null) { err = tr(S.fill_unit_bad); return }
        noTwo = amount == null || !start && !plain && paid == null
        if (noKm || noTwo) { err = listOfNotNull(if (noKm) tr(S.fill_need_km) + "." else null, if (!noTwo) null else tr(if (old != null && old.cost == null) S.fill_need_liters else S.fill_need_two)).joinToString(" "); return }
        val d = LocalDate.ofEpochDay(day); val time = if (old != null && old.day == d) old.at else noon(d)
        val f = Fill(time, k!!, amount!!, paid?.let { Math.round(it * 100).toInt() }?.takeIf { it > 0 }, gap && !first, station, name, false, note.trim().ifEmpty { null }, photo)
        err = v.problem(f, old); if (err != null) return
        val same = old != null && old.sure && old.km == f.km && old.liters == f.liters
        if (!sure && !same) { err = v.doubt(f, old); if (err != null) { sure = true; shownAt = System.currentTimeMillis(); return } }
        core.changeVehicle(v.id) { it.enter(f.copy(sure = !f.gap && (same || sure && it.put(f, old).lacks(f))), old) }; onSaved(); close() }
    if (delete) { AlertDialog({ delete = false }, { TextButton({ core.changeVehicle(v.id) { it.without(old!!) }; close() }) { Text(tr(S.delete)) } }, dismissButton = { TextButton({ delete = false }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.fill_delete_q)) }, text = { Roll { Text(tr(S.fill_delete_text)) } }); return }
    if (choose) { StationPicker(core, spot?.stations.orEmpty(), { choose = false }) { id, n -> if (id != station) untake(); found = found && id == station; station = id; name = n; own = true; choose = false; changed() }; return }
    val asked = remember { FocusRequester() }
    // Wenig Höhe (quer): Überschrift und „Löschen“ rollen mit, sonst bleibt bei großer Schrift kein Platz für die Felder
    val low = low()
    val head: @Composable () -> Unit = { Column { Text(tr(if (old == null) S.fill_add else S.fill_edit)); if (core.data.vehicles.size > 1) Text(v.name, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
    AlertDialog(::close, { Button({ save() }, enabled = !receipt.busy, colors = buttonColors()) { Text(tr(if (sure) S.enter_anyway else S.save)) } }, dismissButton = { if (old != null && !low) TextButton({ delete = true }) { Text(tr(S.delete)) }; TextButton(::close) { Text(tr(S.cancel)) } }, title = head.takeIf { !low }, modifier = if (low) Modifier.padding(horizontal = 24.dp) else Modifier, properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = !low), text = { val focus = LocalFocusManager.current
        LaunchedEffect(err) { if (err != null) { focus.clearFocus(); scroll.animateScrollTo(0) } } // Meldung nicht hinter der Tastatur verstecken
        LaunchedEffect(Unit) { if (old == null && !focused.value) { focused.value = true; asked.requestFocus() } }
        Column(Modifier.verticalScroll(scroll), Arrangement.spacedBy(12.dp)) {
        if (low) CompositionLocalProvider(LocalContentColor provides cs.onSurface, LocalTextStyle provides MaterialTheme.typography.headlineSmall, content = head)
        err?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, cs.error) } ?: Text(tr(if (opening) S.fill_first else S.fill_hint), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        val before = v.fills.lastOrNull()?.takeIf { old == null }
        Entry(km, tr(S.odometer), "km", before?.let { b -> v.usualKm?.let { "≈ ${thousands(b.km + it)}" } }, noKm || km.isNotEmpty() && odometer(km) == null, false, Modifier.focusRequester(asked), before?.let { tr(S.fill_last_km, thousands(it.km)) }, max = 11, whole = true) { km = it; changed() }
        val litersField: @Composable (Modifier) -> Unit = { m -> Entry(liters, tr(S.liters_filled), "l", calcLiters?.let { plain(it) }, noTwo && liters.isBlank() || liters.isNotBlank() && l == null, false, m, calcLiters?.let { tr(S.fill_calc) }) { liters = it; changed() } }
        val costField: @Composable (Modifier) -> Unit = { m -> Entry(cost, tr(S.paid), "€", calcCost?.let { plain(it) }, noTwo && cost.isBlank() || cost.isNotBlank() && c == null, liters.isNotBlank(), m, calcCost?.let { tr(S.fill_calc) }) { cost = it; changed() } }
        if (large()) { litersField(Modifier.fillMaxWidth()); costField(Modifier.fillMaxWidth()) } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { litersField(Modifier.weight(1f)); costField(Modifier.weight(1f)) }
        // Sind Liter und Betrag eingetippt, zählt immer der daraus berechnete Preis
        Entry(if (both) "" else price, tr(S.price_liter), "€/l", if (both) calcPrice?.let { "%.3f".format(java.util.Locale.ROOT, it).replace('.', point) } else given?.let(::euro), noTwo && price.isBlank() && given == null || !both && price.isNotBlank() && p == null, true, Modifier.fillMaxWidth(),
            if (both) (if (calcPrice != null) tr(S.fill_calc) else null) else if (price.isBlank() && given != null) tr(S.fill_price_from, core.data.name(here!!), stamp(here.at)) else null, !both) { price = it; changed() }
        val offer = if (now && !both && price.isBlank() && given == null) (if (name != null) here?.takeIf(core::current) else core.cheapest(v.fuel))?.takeIf { it.price(v.fuel) != null } else null
        if (offer != null) AssistChip({ price = euro(offer.price(v.fuel)!!); taken = price; if (name == null) { station = offer.id; name = core.entryName(offer); own = true }; changed() }, { Text(tr(S.fill_take, core.entryName(offer), euro(offer.price(v.fuel)!!)), Modifier.padding(vertical = 6.dp)) }, leadingIcon = { Ic(R.ic_local_gas_station, null, Modifier.size(18.dp)) })
        OutlinedButton({ pick = true }) { Text(tr(S.fill_date, date(LocalDate.ofEpochDay(day)))) }
        val n = name; if (n == null) OutlinedButton({ choose = true }) { Text(tr(S.fill_station)) } else Surface({ choose = true }, Modifier.fillMaxWidth().semantics { contentDescription = tr(S.fill_station_change, n) }, shape = segment(0, 1), color = cs.surfaceContainerHighest) { Row(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) { Text(n, maxLines = 2, overflow = TextOverflow.Ellipsis); if (found) Text(tr(S.fill_station_here), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            IconButton({ untake(); station = null; name = null; found = false; own = true; changed() }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_close, tr(S.fill_station_remove)) } } }
        OutlinedTextField(note, { note = it.replace('\n', ' ').take(MAX_NOTE) }, Modifier.fillMaxWidth(), label = { Text(tr(S.fill_note)) }, maxLines = 4, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
        receipt.add()
        if (!opening) Row(Modifier.toggleable(gap, role = Role.Switch) { gap = it; changed() }, verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.fill_gap)); Text(tr(S.fill_gap_text), style = MaterialTheme.typography.bodySmall) }; Switch(gap, null, Modifier.padding(start = 12.dp)) }
        if (old != null && low) TextButton({ delete = true }) { Ic(R.ic_delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.delete)) }
    } })
    if (pick) { val limit = today.toEpochDay() * DAY; val years = 2000..today.year; val st = rememberDatePickerState(day * DAY, yearRange = years, selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= limit; override fun isSelectableYear(year: Int) = year in years })
        DatePickerDialog({ pick = false }, { TextButton({ st.selectedDateMillis?.let { day = Math.floorDiv(it, DAY); if (day != today.toEpochDay()) { untake(); if (found) { station = null; name = null; found = false } }; changed() }; pick = false }) { Text(tr(S.apply)) } }, dismissButton = { TextButton({ pick = false }) { Text(tr(S.cancel)) } }) { DatePicker(st, Modifier.verticalScroll(rememberScrollState())) } }
}
/** Zahl für ein Eingabefeld, ohne Tausenderpunkte */
private fun plain(d: Double) = "%.2f".format(java.util.Locale.ROOT, d).replace('.', point)

/** Reihenfolge der Vorschläge: in der Nähe, schon eingetragen, Favoriten. Ein eigener Name geht auch, z. B. im Ausland. */
@Composable private fun StationPicker(core: Core, near: List<Station>, onClose: () -> Unit, onPick: (String?, String) -> Unit) { val cs = MaterialTheme.colorScheme; var q by rememberSaveable { mutableStateOf("") }; val t = q.trim()
    val close = near.map { it.id to core.entryName(it) }; val used = core.data.vehicles.flatMap { it.fills }.filter { it.name != null }.sortedByDescending { it.at }.map { it.station to it.name!! }; val favs = core.data.favs.map { it.id to core.entryName(it) }
    val seen = HashSet<String>(); val groups = listOf(S.station_near to close, S.station_used to used, S.widget_favs to favs).map { (h, l) -> h to l.filter { (id, n) -> n.contains(t, true) && seen.add(id ?: n) } }.filter { it.second.isNotEmpty() }
    AlertDialog(onClose, { if (t.isNotEmpty()) TextButton({ onPick(null, t) }) { Text(tr(S.station_use, t), maxLines = 1, overflow = TextOverflow.Ellipsis) } }, dismissButton = { TextButton(onClose) { Text(tr(S.cancel)) } }, title = { Text(tr(S.fill_station_pick)) }, text = { Column {
        OutlinedTextField(q, { q = it.take(60) }, Modifier.fillMaxWidth(), label = { Text(tr(S.station_find)) }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done))
        if (groups.isEmpty()) { if (t.isEmpty()) Hint(tr(S.station_empty)) } else LazyColumn(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { groups.forEach { (h, l) -> item { Section(tr(h)) }
            items(l.size) { i -> val (id, n) = l[i]; Segment(i, l.size, onClick = { onPick(id, n) }, color = cs.surfaceContainerHighest) { Text(n) } } } } } })
}
