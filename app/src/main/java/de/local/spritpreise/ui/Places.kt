package de.local.spritpreise.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import de.local.spritpreise.Nav
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import kotlinx.coroutines.*
import java.time.LocalDateTime
import kotlin.math.*

/** Liste über der Karte mit drei Rasten: voll, halb, Leiste. [y] ist die Oberkante in Pixeln. */
private class Sheet(private val scope: CoroutineScope, private val spec: AnimationSpec<Float>) {
    var stops = listOf(0f, 0f, 0f); var y by mutableFloatStateOf(-1f); var stop by mutableIntStateOf(1); private var job: Job? = null
    fun layout(l: List<Float>) { if (l != stops) { stops = l; job?.cancel(); y = l[stop] } }
    fun drag(d: Float): Float { job?.cancel(); val n = (y + d).coerceIn(stops.first(), stops.last()); val used = n - y; y = n; return used }
    fun go(i: Int, v: Float = 0f) { stop = i; job?.cancel(); job = scope.launch { animate(y, stops[i], v, spec) { a, _ -> y = a.coerceAtLeast(0f) } } }
    fun settle(v: Float) { val t = y + v * .15f; go(stops.indices.minBy { abs(stops[it] - t) }, v) }
    val moving get() = stops.none { abs(it - y) < 1 }
    /** Erst die Liste vergrößern, dann blättern; am Listenanfang nach unten ziehen verkleinert sie. */
    val nested = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource) = if (available.y < 0 && y > stops[0] && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = if (available.y > 0 && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero
        override suspend fun onPreFling(available: Velocity) = if (moving) { settle(available.y); available } else Velocity.Zero
    }
}

@Composable fun PlacesScreen(core: Core, nav: Nav) {
    val d = core.data; val set = d.settings; val place = d.places.firstOrNull { it.id == d.selected } ?: d.places.firstOrNull()
    var manage by rememberSaveable { mutableStateOf(false) }; var options by rememberSaveable { mutableStateOf(false) }
    val now = ticking(30_000)
    Column(Modifier.fillMaxSize()) {
        PlaceTabs(d.places, place?.id, { id -> nav.selected = null; core.update { it.copy(selected = id) } }) { manage = true }
        if (place == null) Empty(R.ic_location_on, "Wo möchtest du tanken?", "Suche nach Ort, Postleitzahl oder Adresse. Deinen Standort brauchst du dafür nicht freizugeben.", "Ort hinzufügen") { manage = true }
        else {
            val cache = core.caches[place.id]; val load = core.loads[place.id] ?: Load()
            val clockNow = remember(now) { LocalDateTime.now(BERLIN) }
            val all = remember(cache, d.hours, core.official.size, now) { cache?.stations.orEmpty().map { Entry(it, distanceKm(place.lat, place.lng, it.lat, it.lng), openInfo(it, d.hours[it.id], core.official[it.id], clockNow, now).open) } }
            val list = remember(all, set) { arrange(all, set) }
            // Vergleich immer mit allen geöffneten, auch wenn ein Filter aktiv ist
            val prices = remember(all, set.fuel) { all.filter { it.open }.mapNotNull { it.s.price(set.fuel) } }
            BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                if (maxWidth >= 600.dp && set.showMap) Row { StationMapGuard(core, list, prices, nav, place, 0.dp, Modifier.weight(1f).fillMaxHeight()) {}; StationList(core, nav, place, list, all, load, now, Modifier.width(380.dp).fillMaxHeight(), rememberLazyListState(), {}) { options = true } }
                else if (!set.showMap) StationList(core, nav, place, list, all, load, now, Modifier.fillMaxSize(), rememberLazyListState(), null) { options = true }
                else {
                    val scope = rememberCoroutineScope(); val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>(); val sheet = remember { Sheet(scope, spec) }; val ls = rememberLazyListState()
                    val full = constraints.maxHeight.toFloat(); val peek = with(LocalDensity.current) { 150.dp.toPx() }
                    sheet.layout(listOf(0f, full * .46f, (full - peek).coerceAtLeast(full * .5f)))
                    val covered = with(LocalDensity.current) { (full - sheet.stops[if (sheet.stop == 0) 1 else sheet.stop]).toDp() }
                    StationMapGuard(core, list, prices, nav, place, covered, Modifier.fillMaxSize()) { if (sheet.stop == 2) sheet.go(1) }
                    Surface(Modifier.layout { m, c -> val y = sheet.y.roundToInt().coerceAtLeast(0); val p = m.measure(c.copy(minHeight = 0, maxHeight = (c.maxHeight - y).coerceAtLeast(0))); layout(c.maxWidth, c.maxHeight) { p.place(0, y) } }.nestedScroll(sheet.nested),
                        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), shadowElevation = 6.dp) {
                        Column {
                            val larger = sheet.stop != 0
                            Box(Modifier.fillMaxWidth().draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.settle(it) })
                                .clickable(onClickLabel = if (larger) "Liste vergrößern" else "Karte zeigen") { sheet.go(if (larger) sheet.stop - 1 else 1) }.padding(vertical = 10.dp).semantics { contentDescription = "Listenhöhe" }, Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline)) }
                            StationList(core, nav, place, list, all, load, now, Modifier.weight(1f), ls, { if (sheet.stop != 1) sheet.go(1) }) { options = true }
                        }
                    }
                }
            }
            if (options) OptionsSheet(core, place, all) { options = false }
        }
    }
    if (manage) PlacesSheet(core) { manage = false }
}

@Composable private fun StationMapGuard(core: Core, list: List<Entry>, prices: List<Int>, nav: Nav, place: Place, bottom: Dp, modifier: Modifier, onPick: () -> Unit) {
    val ok = remember { core.mapStarting() }; if (!ok) return
    DisposableEffect(Unit) { onDispose { core.mapOk() } }
    // Auch ohne Netz (Stil lädt nie) gilt die Karte als heil, wenn sie einige Sekunden läuft oder regulär verlassen wird
    LaunchedEffect(Unit) { delay(8000); core.mapOk() }
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) { onStopOrDispose { core.mapOk() } }
    val c = rememberCoroutineScope()
    StationMap(list, prices, core.data.settings.fuel, nav.selected, nav.focus, place, bottom, modifier, { c.launch { delay(3000); core.mapOk() } }) { id -> nav.selected = id; if (id != null) { nav.jump++; onPick() } }
}

@Composable private fun PlaceTabs(places: List<Place>, selected: String?, onSelect: (String) -> Unit, onManage: () -> Unit) {
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val ls = rememberLazyListState(); LaunchedEffect(selected, places.size) { val i = places.indexOfFirst { it.id == selected }; if (i >= 0) ls.animateScrollToItem(i, -60) }
        LazyRow(Modifier.weight(1f).selectableGroup(), ls, PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(places.size, { places[it].id }) { i -> val p = places[i]
                ToggleButton(p.id == selected, { onSelect(p.id) }, Modifier.animateItem().semantics { role = Role.Tab }, colors = toggleColors()) { if (p.gps) { Ic(R.ic_my_location, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }; Text(p.name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        }
        FilledTonalIconButton(onManage, modifier = Modifier.padding(horizontal = 8.dp), shapes = IconButtonDefaults.shapes()) { Ic(if (places.isEmpty()) R.ic_add else R.ic_edit, "Orte hinzufügen und bearbeiten") }
    }
}

@Composable private fun StationList(core: Core, nav: Nav, place: Place, list: List<Entry>, all: List<Entry>, load: Load, now: Long, modifier: Modifier, ls: LazyListState, /** null = ohne Karte */ showOnMap: (() -> Unit)?, onOptions: () -> Unit) {
    val set = core.data.settings; val cache = core.caches[place.id]
    val best = list.firstOrNull { it.open && it.s.price(set.fuel) != null }?.let { list.filter { e -> e.open }.mapNotNull { e -> e.s.price(set.fuel) }.minOrNull() }
    val prices = all.filter { it.open }.mapNotNull { it.s.price(set.fuel) }
    LaunchedEffect(nav.jump) { if (nav.jump > 0) { val i = list.indexOfFirst { it.s.id == nav.selected }; if (i >= 0) ls.animateScrollToItem(i + 1) } }
    LaunchedEffect(place.id, set.sort, set.fuel) { ls.scrollToItem(0) }
    var alarm by rememberSaveable(place.id) { mutableStateOf(false) }
    if (alarm) AlarmDialog(core, core.data.placeAlarms[place.id], set.fuel, "Preisalarm für ${place.name}", "günstigste", { f -> all.filter { it.open }.mapNotNull { it.s.price(f) }.minOrNull() }, "Meldet sich, sobald eine geöffnete Tankstelle im Umkreis von ${place.radius} km den Preis erreicht." + if (place.gps) " Im Hintergrund zählt die zuletzt in der App bestimmte Position." else "", { alarm = false }) { core.setPlaceAlarm(place.id, it) }
    Column(modifier.padding(horizontal = 12.dp)) {
        Choice(Fuel.entries, set.fuel, { it.label }, Modifier.fillMaxWidth(), "Kraftstoff") { f -> core.settings { it.copy(fuel = f) } }
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(when { cache == null -> place.name; core.demo -> "Demo – keine echten Preise"; else -> "${list.size} Tankstellen" + if (list.size < all.size) " (von ${all.size})" else "" }, style = MaterialTheme.typography.titleSmall, color = if (core.demo && cache != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Status(load, cache?.at, now, average(prices))
            }
            IconButton({ alarm = true }, enabled = !core.demo, shapes = IconButtonDefaults.shapes()) { val a = core.data.placeAlarms[place.id]; Ic(if (a == null) R.ic_notifications else R.ic_notifications_active, if (a == null) "Preisalarm für ${place.name}" else "Preisalarm für ${place.name}: ${a.fuel.label} ab ${euro(a.limit)} Euro", tint = if (a == null) LocalContentColor.current else MaterialTheme.colorScheme.primary) }
            TextButton(onOptions) { Ic(R.ic_swap_vert, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(when (set.sort) { Sort.PRICE -> "Preis"; Sort.DISTANCE -> "Entfernung"; Sort.TOTAL -> "mit Anfahrt" } + if (set.onlyOpen || set.brands.isNotEmpty()) " · Filter" else "") }
            RefreshButton(load.busy) { core.refresh() }
        }
        LazyColumn(Modifier.weight(1f), ls, PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            item("kopf") { Column { if (place.id in core.data.placeAlarms) MuteCard(Modifier.padding(bottom = 8.dp)); LoadCard(load, nav, { core.dismiss(place.id) }, (core::force).takeIf { !set.strict }) { core.refresh() }
                if (cache == null && !set.auto && load == Load()) Hint("Tippe auf Aktualisieren, um die Preise zu laden. Automatisch geschieht das nur, wenn es in den Einstellungen eingeschaltet ist.")
                if (cache != null && list.isEmpty()) Hint(if (all.isEmpty()) "Im Umkreis von ${place.radius} km gibt es keine Tankstelle. Vergrößere den Umkreis unter „${"Sortierung und Filter"}“." else if (set.onlyOpen || set.brands.isNotEmpty()) "Kein Treffer mit diesen Filtern." else "Keine Tankstelle im Umkreis führt ${set.fuel.label}. In den Einstellungen kannst du sie trotzdem einblenden.") }
                if (cache == null && load.busy) Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { ContainedLoadingIndicator() } }
            items(list.size, { list[it].s.id }) { i -> val e = list[i]; StationRow(core, e, i, list.size, e.s.id == nav.selected, best, if (e.open) level(e.s.price(set.fuel), prices) else null, now, Modifier.animateItem(), if (showOnMap != null) "Auf der Karte zeigen" else "Weitere Preise zeigen", { nav.detail = e.s.id }) {
                if (showOnMap != null) { nav.selected = e.s.id; nav.focus++; nav.jump++; showOnMap() } else nav.selected = e.s.id.takeIf { it != nav.selected } } }
            if (list.isNotEmpty()) item("quelle") { Source() }
        }
    }
}

@Composable fun Status(load: Load, at: Long?, now: Long, /** Durchschnitt im Umkreis */ mean: Int? = null) {
    val left = if (load.waitUntil > 0) seconds(load.waitUntil) else 0
    val old = at != null && now - at > 60 * 60_000
    Text(when { load.busy -> "Preise werden geladen …"; load.waitUntil > 0 -> "Abfragelimit: neue Preise in $left s"; at == null || at == 0L -> "Noch keine Preise"; else -> "Stand ${stamp(at)}" + (if (old) " – veraltet" else "") + if (mean != null) " · Ø ${euro(mean)} €" else "" },
        style = MaterialTheme.typography.bodySmall, color = if (old) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable fun RefreshButton(busy: Boolean, onClick: () -> Unit) = if (busy) Box(Modifier.size(48.dp), Alignment.Center) { LoadingIndicator(Modifier.size(36.dp)) } else IconButton(onClick, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_refresh, "Preise aktualisieren") }
/** Fehler oder überschrittenes Abfragelimit, lässt sich schließen */
@Composable fun LoadCard(load: Load, nav: Nav, onClose: () -> Unit, /** null: strenges Limit, kein Übergehen */ force: (() -> Unit)?, retry: () -> Unit) {
    if (load.error != null) NoticeCard(load.error, R.ic_cloud_off, onClose) { if (load.badKey) TextButton({ nav.tab = 2; nav.detail = null; nav.keyEdit = true }) { Text("Key ändern") } else TextButton(retry) { Text("Erneut") } }
    else if (load.card && load.waitUntil > 0) { var ask by remember { mutableStateOf(false) }
        NoticeCard("Kurz warten, um das Abfragelimit einzuhalten. Neue Daten werden in ${seconds(load.waitUntil)} s automatisch geladen.", R.ic_schedule, onClose, "Abfragelimit erreicht. Neue Daten werden in Kürze automatisch geladen.") { if (force != null) TextButton({ ask = true }) { Text("Trotzdem laden") } }
        if (ask && force != null) AlertDialog({ ask = false }, { TextButton({ ask = false; force() }) { Text("Trotzdem laden") } }, dismissButton = { TextButton({ ask = false }) { Text("Warten") } }, icon = { Ic(R.ic_warning) }, title = { Text("Abfragelimit übergehen?") },
            text = { Text("Tankerkönig erlaubt eine Anfrage pro Minute. Die App lädt neue Orte trotzdem sofort, höchstens dreimal in drei Minuten, und denselben Ort frühestens nach einer Minute erneut.\n\nMit „Trotzdem laden“ geht sofort eine zusätzliche Anfrage raus. Passiert das zu oft, kann Tankerkönig deinen API-Key vorübergehend oder dauerhaft sperren. Nutze es nur, wenn du wirklich nicht warten kannst.") }) }
}
@Composable private fun NoticeCard(t: String, icon: Int, onClose: () -> Unit, /** ohne Countdown, sonst läse TalkBack jede Sekunde vor */ spoken: String = t, action: @Composable () -> Unit = {}) = Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.errorContainer) {
    Row(Modifier.padding(16.dp, 8.dp, 4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(icon); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(t, Modifier.padding(top = 8.dp).clearAndSetSemantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium); Box(Modifier.offset(x = (-12).dp)) { action() } }; IconButton(onClose, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_close, "Hinweis schließen") } } }
@Composable fun seconds(until: Long) = ((until - ticking(1000) + 999) / 1000).coerceAtLeast(0)
@Composable fun Hint(t: String) = Text(t, Modifier.fillMaxWidth().padding(16.dp, 24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
@Composable fun Source() = Text("Preise: Tankerkönig / MTS-K (CC BY 4.0)", Modifier.padding(16.dp, 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)

@Composable fun StationRow(core: Core, e: Entry, i: Int, n: Int, selected: Boolean, best: Int?, level: Int?, now: Long, modifier: Modifier, clickLabel: String, onInfo: () -> Unit, onClick: () -> Unit) {
    val s = e.s; val set = core.data.settings; val cs = MaterialTheme.colorScheme; val p = s.price(set.fuel); val info = remember(s, core.data.hours, core.official[s.id], now) { openInfo(s, core.data.hours[s.id], core.official[s.id], LocalDateTime.now(BERLIN), now) }
    Segment(i, n, modifier.semantics { this.selected = selected; onClick(clickLabel) { onClick(); true } }, onClick, if (selected) cs.secondaryContainer else cs.surfaceContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(core.data.name(s), Modifier.weight(1f, false), style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis); if (core.isFav(s.id)) { Spacer(Modifier.width(4.dp)); Ic(R.ic_star_fill, "Favorit", Modifier.size(16.dp), cs.primary) } }
                Text("${km(e.km)} · ${s.streetLine.ifBlank { s.place }}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val clock = LocalDateTime.now(BERLIN); Text(info.label(clock, set.closingSoon) + if (info.own) " (eigene Zeit)" else "", style = MaterialTheme.typography.bodySmall, color = if (info.open && info.closing(clock, set.closingSoon) == null) cs.onSurfaceVariant else cs.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                val lv = LocalLevels.current
                Surface(shape = RoundedCornerShape(16.dp), color = level?.let { lv.bg[it] } ?: cs.surfaceContainerHighest, contentColor = level?.let { lv.fg[it] } ?: cs.onSurfaceVariant) { PriceText(p, MaterialTheme.typography.titleLargeEmphasized.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(10.dp, 4.dp)) }
                if (p != null) Text(when { set.sort == Sort.TOTAL -> "mit Anfahrt ${euro(effectivePrice(p, e.km, set.liters, set.consumption).roundToInt())}"; best != null && e.open && p == best -> "günstigster"; best != null && e.open && p > best -> "+${cents(p - best)}"; else -> "" }, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            IconButton(onInfo, modifier = Modifier.padding(start = 4.dp).offset(x = 8.dp), shapes = IconButtonDefaults.shapes()) { Ic(R.ic_info, "Details zu ${core.data.name(s)}", tint = cs.primary) }
        }
        AnimatedVisibility(selected) { val ctx = androidx.compose.ui.platform.LocalContext.current
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Fuel.entries.filter { it != set.fuel }.forEach { f -> Column(Modifier.weight(1f)) { Text(f.label, style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer); PriceText(s.price(f), MaterialTheme.typography.titleMedium) } }
                Button({ navigate(ctx, s, core.data.name(s)) }, colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Ic(R.ic_navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Route") }
            } }
    }
}

@Composable fun Empty(icon: Int, title: String, text: String, button: String? = null, onClick: () -> Unit = {}) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Surface(Modifier.size(112.dp), MaterialShapes.Cookie9Sided.toShape(), MaterialTheme.colorScheme.primaryContainer) { Box(contentAlignment = Alignment.Center) { Ic(icon, null, Modifier.size(48.dp)) } }
    Text(title, Modifier.padding(top = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineSmallEmphasized, textAlign = androidx.compose.ui.text.style.TextAlign.Center); Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (button != null) Button(onClick, modifier = Modifier.padding(top = 24.dp), colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Text(button) }
}

@Composable private fun OptionsSheet(core: Core, place: Place, all: List<Entry>, onClose: () -> Unit) = ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(true)) {
    val set = core.data.settings; var r by remember(place.id) { mutableFloatStateOf(place.radius.toFloat()) }
    // Erst beim Schließen übernehmen, damit nicht jeder Zwischenwert eine Abfrage auslöst
    val current by rememberUpdatedState(place); DisposableEffect(Unit) { onDispose { if (r.roundToInt() != current.radius) core.changePlace(current.copy(radius = r.roundToInt())) } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Text("Sortierung und Filter", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.headlineSmallEmphasized)
        Section("Sortieren nach"); Sort.entries.forEachIndexed { i, s -> Segment(i, 3, Modifier.padding(bottom = 2.dp).semantics { selected = set.sort == s }, { core.settings { it.copy(sort = s) } }, if (set.sort == s) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(s.label); if (s == Sort.TOTAL) Text("Rechnet den Sprit für Hin- und Rückweg ein (${set.liters} l tanken, ${"%.1f".format(java.util.Locale.GERMANY, set.consumption)} l/100 km; in den Einstellungen änderbar)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; if (set.sort == s) Ic(R.ic_check) } } }
        Section("Umkreis: ${r.roundToInt()} km"); Slider(r, { r = it }, Modifier.semantics { contentDescription = "Umkreis" }, valueRange = 1f..25f, steps = 23)
        Section("Filter"); Segment(0, 1, onClick = { core.settings { it.copy(onlyOpen = !it.onlyOpen) } }, on = set.onlyOpen, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Row(verticalAlignment = Alignment.CenterVertically) { Text("Nur geöffnete", Modifier.weight(1f)); Switch(set.onlyOpen, null) } }
        val brands = (all.groupingBy { it.s.title.uppercase() }.eachCount().toList().sortedByDescending { it.second }.map { it.first } + set.brands).distinct()
        if (brands.isNotEmpty()) { Section("Marken" + if (set.brands.isEmpty()) " (alle)" else ""); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { brands.forEach { b -> FilterChip(b in set.brands, { core.settings { it.copy(brands = if (b in it.brands) it.brands - b else it.brands + b) } }, { Text(all.firstOrNull { it.s.title.uppercase() == b }?.s?.title ?: b) }) }; if (set.brands.isNotEmpty()) TextButton({ core.settings { it.copy(brands = emptySet()) } }) { Text("Alle zeigen") } } }
    }
}

@Composable private fun PlacesSheet(core: Core, onClose: () -> Unit) {
    val state = rememberModalBottomSheetState(true); val scope = rememberCoroutineScope(); val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var q by rememberSaveable { mutableStateOf("") }; var hits by remember { mutableStateOf<List<Found>>(emptyList()) }; var info by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var rename by remember { mutableStateOf<Place?>(null) }; var remove by remember { mutableStateOf<Place?>(null) }
    fun close(id: String) { focus.clearFocus(); scope.launch { state.hide(); onClose() }; core.want(id) }
    fun gps() { val p = core.data.places.firstOrNull { it.gps }; if (p != null) { core.update { it.copy(selected = p.id) }; close(p.id); return }
        busy = true; info = "Standort wird bestimmt …"; scope.launch { try { val (a, b) = core.locate(); close(core.addPlace("Mein Standort", a, b, 5, true).id) } catch (e: ApiException) { info = e.message } finally { busy = false } } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (it.values.any { v -> v }) gps() else info = "Ohne Berechtigung geht es auch: Suche einfach nach deinem Ort." }
    LaunchedEffect(q) { hits = emptyList(); info = null; val t = q.trim(); busy = false; if (t.length < 3) return@LaunchedEffect; delay(500); busy = true
        try { hits = Api.search(t); if (hits.isEmpty()) info = "Nichts gefunden. Probiere die Postleitzahl oder einen Nachbarort." } catch (e: ApiException) { info = e.message }; busy = false }
    ModalBottomSheet(onClose, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text("Orte", Modifier.padding(start = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized)
            TextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Ort, PLZ oder Adresse suchen") }, leadingIcon = { Ic(R.ic_search) }, trailingIcon = { if (busy) LoadingIndicator(Modifier.size(32.dp)) else if (q.isNotEmpty()) IconButton({ q = "" }) { Ic(R.ic_close, "Suche leeren") } }, singleLine = true, shape = CircleShape,
                colors = TextFieldDefaults.colors(focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }))
            info?.let { Text(it, Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp).semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.onSurfaceVariant) }
            LazyColumn(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (q.trim().length >= 3) items(hits.size) { i -> val h = hits[i]; Segment(i, hits.size, onClick = { close(core.addPlace(h.name, h.lat, h.lng, 5).id) }, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Text(h.name, style = MaterialTheme.typography.titleMedium); if (h.detail.isNotEmpty()) Text(h.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) } }
                else {
                    if (core.data.places.none { it.gps } || !core.mayLocate()) item { Segment(0, 1, Modifier.padding(bottom = 12.dp), { if (busy) Unit else if (core.mayLocate()) gps() else ask.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) }, MaterialTheme.colorScheme.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_my_location); Spacer(Modifier.width(16.dp)); Column { Text("Meinen Standort verwenden", style = MaterialTheme.typography.titleMedium); Text("Freiwillig, der ungefähre Standort genügt", style = MaterialTheme.typography.bodySmall) } } } }
                    val l = core.data.places
                    items(l.size, { l[it].id }) { i -> val p = l[i]; var menu by remember { mutableStateOf(false) }
                        Segment(i, l.size, Modifier.animateItem(), { core.update { it.copy(selected = p.id) }; close(p.id) }, MaterialTheme.colorScheme.surfaceContainerHigh) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (p.gps) R.ic_my_location else R.ic_location_on); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Text(p.name); Text("Umkreis ${p.radius} km", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            Box { IconButton({ menu = true }) { Ic(R.ic_more_vert, "Optionen für ${p.name}") }
                                fun move(by: Int) { menu = false; core.update { d -> d.copy(places = d.places.toMutableList().apply { val a = indexOfFirst { it.id == p.id }; if (a + by in indices) add(a + by, removeAt(a)) }) } }
                                DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text("Umbenennen") }, { menu = false; rename = p }, leadingIcon = { Ic(R.ic_edit) }); if (i > 0) DropdownMenuItem({ Text("Nach vorn") }, { move(-1) }, leadingIcon = { Ic(R.ic_arrow_upward) }); if (i < l.lastIndex) DropdownMenuItem({ Text("Nach hinten") }, { move(1) }, leadingIcon = { Ic(R.ic_arrow_downward) }); DropdownMenuItem({ Text("Entfernen") }, { menu = false; remove = p }, leadingIcon = { Ic(R.ic_delete) }) } } } } }
                    item { Text("Suchbegriffe gehen an photon.komoot.io (OpenStreetMap), Koordinaten an Tankerkönig. Kartenausschnitte kommen von openfreemap.org.", Modifier.padding(16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    remove?.let { p -> AlertDialog({ remove = null }, { TextButton({ core.removePlace(p.id); remove = null }) { Text("Entfernen") } }, dismissButton = { TextButton({ remove = null }) { Text("Abbrechen") } }, title = { Text("„${p.name}“ entfernen?") }, text = { Text("Favoriten und eigene Zeiten bleiben erhalten." + if (p.id in core.data.placeAlarms) " Der Preisalarm für diesen Ort wird gelöscht." else "") }) }
    rename?.let { p -> var n by remember(p) { mutableStateOf(p.name) }; AlertDialog({ rename = null }, { TextButton({ core.update { d -> d.copy(places = d.places.map { if (it.id == p.id) it.copy(name = n.trim()) else it }) }; rename = null }, enabled = n.isNotBlank()) { Text("Speichern") } }, dismissButton = { TextButton({ rename = null }) { Text("Abbrechen") } }, title = { Text("Ort umbenennen") }, text = { OutlinedTextField(n, { n = it.take(40) }, singleLine = true, label = { Text("Name") }) }) }
}

/** Ortsauswahl für das Widget */
@Composable fun WidgetPlaces(core: Core, current: String?, onApp: () -> Unit, onPick: (Place) -> Unit) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { val l = core.data.places
    if (l.isEmpty()) Empty(R.ic_location_on, "Noch keine Orte", "Füge zuerst in der App einen Ort hinzu, danach kannst du ihn für das Widget wählen.", "App öffnen", onApp)
    else LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { Text("Welcher Ort?", Modifier.padding(start = 8.dp, bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized); Text("Das Widget zeigt dort die günstigsten geöffneten Tankstellen für den Kraftstoff, der in der App gewählt ist. Auch der Markenfilter der App gilt.", Modifier.padding(start = 8.dp, bottom = 16.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
        items(l.size, { l[it].id }) { i -> val p = l[i]; Segment(i, l.size, Modifier.semantics { selected = p.id == current }, { onPick(p) }, if (p.id == current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (p.gps) R.ic_my_location else R.ic_location_on); Spacer(Modifier.width(16.dp)); Column { Text(p.name, style = MaterialTheme.typography.titleMedium); Text("Umkreis ${p.radius} km", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } } }
        if (core.data.settings.background == 0) item { Text("Von selbst aktualisiert sich das Widget nur, wenn in den Einstellungen der App die Hintergrundabfrage eingeschaltet ist. Sonst genügt ein Tipp auf Aktualisieren.", Modifier.padding(16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    } }
