package de.local.spritpreise.ui

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import de.local.spritpreise.Nav
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.time.LocalDateTime
import kotlin.math.*

/** Liste über der Karte mit drei Rasten: voll, halb, Leiste. [y] ist die Oberkante in Pixeln. */
private class Sheet(private val scope: CoroutineScope, private val spec: AnimationSpec<Float>) {
    var stops = listOf(0f, 0f, 0f); var y by mutableFloatStateOf(-1f); var stop by mutableIntStateOf(1); private var job: Job? = null
    fun layout(l: List<Float>) { if (l != stops) { stops = l; job?.cancel(); y = l[stop] } }
    fun drag(d: Float): Float { job?.cancel(); val n = (y + d).coerceIn(stops.first(), stops.last()); val used = n - y; y = n; return used }
    fun go(i: Int, v: Float = 0f) { stop = i; job?.cancel(); job = scope.launch { animate(y, stops[i], v, spec) { a, _ -> y = a.coerceAtLeast(0f) } } }
    fun settle(v: Float) { val t = y + v * .15f; go(stops.indices.minBy { abs(stops[it] - t) }, v) }
    /** wartet, bis das Blatt angekommen ist */ suspend fun rest() { job?.join() }
    val moving get() = stops.none { abs(it - y) < 1 }
    /** Erst die Liste vergrößern, dann blättern; am Listenanfang nach unten ziehen verkleinert sie. */
    val nested = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource) = if (available.y < 0 && y > stops[0] && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = if (available.y > 0 && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero
        override suspend fun onPreFling(available: Velocity): Velocity { val at = stops.indexOfFirst { abs(it - y) < 1 }
            // Bis genau auf eine Raste gezogen: nur merken, der Schwung gehört der Liste
            return if (at < 0) { settle(available.y); available } else { stop = at; Velocity.Zero } }
    }
}

@Composable fun PlacesScreen(core: Core, nav: Nav) {
    val d = core.data; val set = core.view; val place = d.places.firstOrNull { it.id == d.selected } ?: d.places.firstOrNull()
    var manage by rememberSaveable { mutableStateOf(false) }; var options by rememberSaveable { mutableStateOf(false) }; var ask by rememberSaveable { mutableStateOf(false) }; var alarm by rememberSaveable(place?.id) { mutableStateOf(false) }; OnOpened { manage = false; options = false; ask = false; alarm = false }
    LaunchedEffect(nav.find) { if (nav.find) { nav.find = false; manage = true } }
    // Hier oben, weil die Liste je nach Ausrichtung an anderer Stelle steht und Drehen sonst alles verwirft
    val ls = rememberLazyListState(); val jumped = rememberSaveable { mutableIntStateOf(nav.jump) }; val ordered = rememberSaveable { mutableStateOf("") }; val skip = rememberSaveable(place?.id) { mutableStateOf(false) }
    val now = ticking(30_000)
    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth; val beside = place != null && set.showMap && (wide >= 600.dp || wide >= 480.dp && wide > maxHeight)
        /** wenig Höhe, z. B. quer: Kopf der Liste rollt mit */ val low = maxHeight < 480.dp
        val tabs: @Composable () -> Unit = { PlaceTabs(d.places, place?.id, { id -> nav.selected = null; nav.cheap = false; core.update { it.copy(selected = id) } }, if (beside || low && !set.showMap) 0.dp else 12.dp) { manage = true } }; val inList = beside || low && !set.showMap
        Column(Modifier.fillMaxSize()) {
        if (place == null || !inList) tabs()
        if (place == null) Empty(R.ic_location_on, tr(S.places_none), tr(S.places_none_text), tr(S.place_add)) { manage = true }
        else {
            val cache = core.caches[place.id]; val load = core.loads[place.id] ?: Load(); /** hebt das Blatt an, wenn es ganz unten liegt */ val lift = remember { arrayOf<suspend () -> Unit>({}) }; val notes = reveal(core, load) { lift[0](); ls.animateScrollToItem(0) }
            val clockNow = remember(now) { LocalDateTime.now(BERLIN) }
            val from = core.origin(place)
            // Anfahrt vom eigenen Standort zu einem anderen Ort: Den Standort bestimmt sonst niemand neu
            val scope = rememberCoroutineScope(); val locate = nav.tab == 0 && set.sort == Sort.TOTAL && !place.gps && from?.gps == true
            androidx.lifecycle.compose.LifecycleStartEffect(place.id, locate, cache?.at) { val job = if (locate) scope.launch { try { core.relocate() } catch (_: ApiException) {} } else null; onStopOrDispose { job?.cancel() } }
            val all = remember(cache, d.hours, d.hidden, core.official.toMap(), now, from) { cache?.stations.orEmpty().filter { !d.hides(it.id) }.map { Entry(it, distanceKm(place.lat, place.lng, it.lat, it.lng), openInfo(it, d.hours[it.id], core.official[it.id], clockNow, now).open, from?.let { o -> distanceKm(o.lat, o.lng, it.lat, it.lng) }) } }
            val list = remember(all, set) { arrange(all, set) }
            // Eine Auswahl, die in der Liste nicht mehr vorkommt (anderer Ort, Filter, Kraftstoff), aufheben
            LaunchedEffect(list, nav.selected) { if (nav.selected != null && list.none { it.s.id == nav.selected }) nav.selected = null }
            // Vergleich immer mit allen geöffneten, auch wenn ein Filter aktiv ist
            val prices = remember(all, set.fuel) { all.filter { it.open }.mapNotNull { it.s.price(set.fuel) } }
            // Wer inzwischen selbst etwas wählt, soll nicht umgeleitet werden
            LaunchedEffect(nav.selected, nav.tab) { if (nav.selected != null || nav.tab != 0) nav.cheap = false }
            // Shortcut „Günstigste Tankstelle“: auf aktuelle Preise warten, dann auswählen
            if (nav.cheap && nav.tab == 0) LaunchedEffect(place.id, cache?.at, load.waitUntil > 0, load.error) { delay(400)
                val current = cache != null && System.currentTimeMillis() - cache.at < FRESH
                if (!current) notes.up()
                if (!current && load == Load()) { core.refresh(); return@LaunchedEffect }; if (!current && (load.busy || load.waitUntil > 0)) return@LaunchedEffect
                nav.cheap = false; if (!current) return@LaunchedEffect // Fehler: Die Karte über der Liste nennt den Grund
                val hit = list.filter { it.open && it.s.price(set.fuel) != null }.minByOrNull { it.s.price(set.fuel)!! }
                if (hit != null) { nav.selected = hit.s.id; nav.jump++; nav.focus++ } else core.scope.launch { nav.snack.showSnackbar(tr(if (prices.isEmpty()) S.sc_cheap_none else S.none_filter)) } }
            val list0: @Composable (Modifier, (() -> Unit)?) -> Unit = { m, onMap -> StationList(core, nav, place, list, all, load, now, m, ls, notes, skip, jumped, ordered, low, tabs.takeIf { inList }, onMap, { alarm = true }, { ask = true }) { options = true } }
            BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                if (beside) Row { val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
                    StationMapGuard(core, list, prices, nav, place, top, 0.dp, Modifier.weight(1f).fillMaxHeight()) {}; list0(Modifier.width((wide / 2).coerceIn(300.dp, 420.dp)).fillMaxHeight()) {} }
                else if (!set.showMap) list0(Modifier.fillMaxSize().padding(horizontal = side(12.dp) - 12.dp), null)
                else {
                    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>(); var stop by rememberSaveable { mutableIntStateOf(1) }; val sheet = remember { Sheet(scope, spec).apply { this.stop = stop } }; SideEffect { stop = sheet.stop; lift[0] = { if (sheet.stop == 2) { sheet.go(1); sheet.rest() } } }
                    val full = constraints.maxHeight.toFloat(); val peek = with(LocalDensity.current) { 170.dp.toPx() }; val head = with(LocalDensity.current) { 330.dp.toPx() }; val least = with(LocalDensity.current) { 140.dp.toPx() }
                    // In der Mitte soll neben der Karte wenigstens die erste Tankstelle ganz zu sehen sein
                    sheet.layout(listOf(0f, minOf(full * .46f, maxOf(full - head, least)), (full - peek).coerceAtLeast(full * .5f)))
                    // Vorlesehilfen blättern ohne loszulassen: Danach auf die nächste Raste gehen
                    val touch = androidx.compose.ui.platform.LocalContext.current.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                    LaunchedEffect(sheet) { snapshotFlow { sheet.y }.collectLatest { delay(400); if (touch.isTouchExplorationEnabled) { if (sheet.moving) sheet.settle(0f) else sheet.stop = sheet.stops.indexOfFirst { s -> abs(s - sheet.y) < 1 }.coerceAtLeast(0) } } }
                    val covered = with(LocalDensity.current) { (full - sheet.stops[if (sheet.stop == 0) 1 else sheet.stop]).toDp() }
                    StationMapGuard(core, list, prices, nav, place, 0.dp, covered, Modifier.fillMaxSize()) { if (sheet.stop == 2) sheet.go(1) }
                    Surface(Modifier.layout { m, c -> val y = sheet.y.roundToInt().coerceAtLeast(0); val p = m.measure(c.copy(minHeight = 0, maxHeight = (c.maxHeight - y).coerceAtLeast(0))); layout(c.maxWidth, c.maxHeight) { p.place(0, y) } }.nestedScroll(sheet.nested),
                        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), shadowElevation = 6.dp) {
                        Column {
                            val larger = sheet.stop != 0
                            Box(Modifier.fillMaxWidth().draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.settle(it) })
                                .clickable(onClickLabel = if (larger) tr(S.list_larger) else tr(S.map_show)) { sheet.go(if (larger) sheet.stop - 1 else 1) }.padding(vertical = 10.dp).semantics { contentDescription = tr(S.list_height) }, Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline)) }
                            StationList(core, nav, place, list, all, load, now, Modifier.weight(1f), ls, notes, skip, jumped, ordered, low, null, { if (sheet.stop != 1) sheet.go(1) }, { alarm = true }, { ask = true }) { options = true }
                        }
                    }
                }
            }
            // Je Ort ein eigenes Blatt, sonst ginge beim Öffnen eines anderen Orts der Umkreis auf diesen über
            if (options) key(place.id) { OptionsSheet(core, place, all) { options = false } }
            if (alarm) AlarmDialog(core, core.data.placeAlarms[place.id], set.fuel, tr(S.alarm_for, place.name), tr(S.cheapest_low), { f -> all.filter { it.open }.mapNotNull { it.s.price(f) }.minOrNull() }, tr(S.alarm_area, place.radius) + if (place.gps) tr(S.alarm_gps) else "", { alarm = false }) { core.setPlaceAlarm(place.id, it) }
            if (ask) OriginSheet(core) { ask = false }
        }
    } }
    if (manage) PlacesSheet(core) { manage = false }
}

@Composable private fun StationMapGuard(core: Core, list: List<Entry>, prices: List<Int>, nav: Nav, place: Place, top: Dp, bottom: Dp, modifier: Modifier, onPick: () -> Unit) {
    val ok = remember { core.mapStarting() }; if (!ok) return
    DisposableEffect(Unit) { onDispose { core.mapOk() } }
    // Auch ohne Netz (Stil lädt nie) gilt die Karte als heil, wenn sie einige Sekunden läuft oder regulär verlassen wird
    LaunchedEffect(Unit) { delay(8000); core.mapOk() }
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) { onStopOrDispose { core.mapOk() } }
    val c = rememberCoroutineScope()
    StationMap(nav.view, list, prices, core.fuel, nav.selected, nav.focus, place, top, bottom, modifier, { c.launch { delay(3000); core.mapOk() } }) { id -> nav.selected = id; if (id != null) { nav.jump++; onPick() } }
}

@Composable private fun PlaceTabs(places: List<Place>, selected: String?, onSelect: (String) -> Unit, /** Seitenrand */ edge: Dp, onManage: () -> Unit) {
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val ls = rememberLazyListState(); LaunchedEffect(selected, places.size) { val i = places.indexOfFirst { it.id == selected }; if (i >= 0) ls.animateScrollToItem(i, -60) }
        LazyRow(Modifier.weight(1f).selectableGroup(), ls, PaddingValues(start = edge, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(places.size, { places[it].id }) { i -> val p = places[i]
                ToggleButton(p.id == selected, { onSelect(p.id) }, Modifier.animateItem().semantics { role = Role.Tab }, colors = toggleColors()) { if (p.gps) { Ic(R.ic_my_location, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }; Text(p.name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        }
        FilledTonalIconButton(onManage, modifier = Modifier.padding(start = 8.dp, end = if (edge > 0.dp) 8.dp else 0.dp), shapes = IconButtonDefaults.shapes()) { Ic(if (places.isEmpty()) R.ic_add else R.ic_edit, tr(S.places_edit)) }
    }
}

@Composable private fun StationList(core: Core, nav: Nav, place: Place, list: List<Entry>, all: List<Entry>, load: Load, now: Long, modifier: Modifier, ls: LazyListState, /** siehe [reveal] */ notes: Notes, /** siehe [LoadCard] */ skip: MutableState<Boolean>, jumped: MutableIntState, ordered: MutableState<String>, /** Der Kopf rollt mit */ low: Boolean, /** Reiter der Orte, wenn sie zur Liste gehören */ tabs: (@Composable () -> Unit)?, /** null = ohne Karte */ showOnMap: (() -> Unit)?, onAlarm: () -> Unit, onOrigin: () -> Unit, onOptions: () -> Unit) {
    val set = core.view; val cache = core.caches[place.id]
    val best = list.firstOrNull { it.open && it.s.price(set.fuel) != null }?.let { list.filter { e -> e.open }.mapNotNull { e -> e.s.price(set.fuel) }.minOrNull() }
    val prices = all.filter { it.open }.mapNotNull { it.s.price(set.fuel) }
    // Beim Drehen bleibt die Position erhalten, geblättert wird nur nach einer echten Änderung
    val order = "${place.id}|${set.sort}|${set.fuel}"
    LaunchedEffect(nav.jump) { if (nav.jump != jumped.intValue) { jumped.intValue = nav.jump; val i = list.indexOfFirst { it.s.id == nav.selected }; if (i >= 0) ls.animateScrollToItem(i + 1) } }
    LaunchedEffect(order) { if (order != ordered.value) { val first = ordered.value.isEmpty(); ordered.value = order; if (!first) ls.scrollToItem(0) } }
    val head: @Composable () -> Unit = {
        FuelChoice(core, Modifier.fillMaxWidth())
        Row { val a = core.data.placeAlarms[place.id]
            val by = tr(when (set.sort) { Sort.PRICE -> S.price; Sort.DISTANCE -> S.near; Sort.TOTAL -> S.trip }); val alarm = if (a == null) tr(S.alarm_short) else "≤ ${euro(a.limit)}"
            val brands = set.brands.size; val filter = tr(S.filter); val filters = if (brands == 0) filter else "$filter · $brands"
            val measurer = rememberTextMeasurer(); val style = MaterialTheme.typography.labelLarge; val density = LocalDensity.current
            BoxWithConstraints(Modifier.weight(1f)) {
                // Seitlich scrollen soll nie nötig sein: Reicht der Platz nicht, entfallen nacheinander Alarmtext, Haken, Anzahl der Marken und Pfeil. Hilft auch das nicht, bricht die Zeile mit vollen Beschriftungen um
                val tight = remember(maxWidth, by, tr(S.opened), alarm, filters, set.onlyOpen, style, density) {
                    fun w(s: String) = with(density) { measurer.measure(s, style, maxLines = 1).size.width.toDp() } + 1.dp
                    // Innenabstände: 32 dp je Knopf mit Text, 18 dp je Symbol daneben, 50 dp für die Glocke, dazu drei Lücken
                    val icon = 18.dp; val least = w(by) + w(tr(S.opened)) + w(filter) + 32.dp * 3 + 50.dp + 6.dp * 3
                    val arrow = least + icon; val count = arrow + w(filters) - w(filter); val check = count + if (set.onlyOpen) icon else 0.dp
                    when { check + w(alarm) <= maxWidth -> 0; check <= maxWidth -> 1; count <= maxWidth -> 2; arrow <= maxWidth -> 3; least <= maxWidth -> 4; else -> 0 } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box { var open by remember { mutableStateOf(false) }
                        AssistChip({ open = true }, { Text(by, maxLines = 1) }, Modifier.semantics { contentDescription = "${tr(S.sort_by)}: ${set.sort.label}"; role = Role.DropdownList }, trailingIcon = if (tight < 4) { { Ic(R.ic_expand_more, null, Modifier.size(18.dp)) } } else null)
                        DropdownMenu(open, { open = false }) { Sort.entries.forEach { s -> DropdownMenuItem({ Text(s.label) }, { open = false; if (s == Sort.TOTAL && core.origin(place) == null) onOrigin() else core.settings { it.copy(sort = s) } }, Modifier.semantics { selected = s == set.sort }, trailingIcon = { if (s == set.sort) Ic(R.ic_check) }) } } }
                    Chip(set.onlyOpen, tr(S.opened), if (set.onlyOpen && tight < 2) R.ic_check else null) { core.settings { it.copy(onlyOpen = !it.onlyOpen) } }
                    OpenChip(brands > 0, if (tight < 3) filters else filter, desc = "$filter: ${tr(S.radius_of, place.radius)}" + if (brands == 0) "" else ", ${tr(S.brands)}: $brands", onClick = onOptions)
                    OpenChip(a != null, alarm.takeIf { tight == 0 }, if (a != null) R.ic_notifications_active else R.ic_notifications, !core.demo, if (a == null) tr(S.alarm_for, place.name) else tr(S.alarm_for_at, place.name, a.fuel.label, euro(a.limit)), onAlarm)
                }
            }
            RefreshButton(load.busy) { core.refresh(); notes.up() }
        }
        FlowRow(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) { val cs = MaterialTheme.colorScheme
            if (core.demo && cache != null) Pill(tr(S.demo_prices), cs.errorContainer, cs.onErrorContainer)
            Status(load, cache?.at, now, average(prices), if (cache == null) null else (if (list.size == 1) tr(S.stations_1) else tr(S.stations_n, list.size)) + if (list.size < all.size) tr(S.of_n, all.size) else "") }
        if (set.sort == Sort.TOTAL) core.origin(place)?.let { Row(Modifier.clip(CircleShape).clickable(onClickLabel = tr(S.origin_choose), onClick = onOrigin).padding(horizontal = 8.dp).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) { Text(tr(S.trip_from, it.label), Modifier.weight(1f, false), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Ic(R.ic_edit, null, Modifier.padding(start = 6.dp).size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
    Column(modifier.then(if (low && tabs != null) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)) else Modifier).padding(horizontal = 12.dp)) {
        if (!low) { tabs?.invoke(); head() }
        LazyColumn(Modifier.weight(1f), ls, PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            item("kopf") { Column { if (low) { tabs?.invoke(); head() }; if (place.id in core.data.placeAlarms) MuteCard(Modifier.padding(bottom = 8.dp)); LoadCard(core, load, nav, notes, { core.dismiss(place.id) }, (core::force).takeIf { !set.strict }, skip) { core.refresh() }
                if (cache == null && !set.auto && load == Load()) Hint(tr(S.hint_manual))
                if (cache != null && list.isEmpty()) Hint(if (all.isEmpty() && cache.stations.isNotEmpty()) tr(S.none_hidden) else if (all.isEmpty()) tr(S.none_near, place.radius) + (if (place.radius < 25) tr(S.none_near_more, tr(S.filter)) else "") else if (set.onlyOpen || set.brands.isNotEmpty()) tr(S.none_filter) else tr(S.none_fuel, set.fuel.label)) }
                if (cache == null && load.busy) Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { ContainedLoadingIndicator() } }
            items(list.size, { list[it].s.id }) { i -> val e = list[i]; StationRow(core, e, i, list.size, e.s.id == nav.selected, best, if (e.open) level(e.s.price(set.fuel), prices) else null, average(prices).takeIf { prices.size > 1 }, now, Modifier.animateItem(), if (showOnMap != null) tr(S.on_map) else tr(S.more_prices), { nav.detail = e.s.id }) {
                if (showOnMap != null) { nav.selected = e.s.id; nav.focus++; nav.jump++; showOnMap() } else nav.selected = e.s.id.takeIf { it != nav.selected } } }
            if (list.isNotEmpty()) item("quelle") { Source() }
        }
    }
}

/** Schaltet um */
@Composable private fun Chip(on: Boolean, text: String, icon: Int? = null, onClick: () -> Unit) = FilterChip(on, onClick, { Text(text, maxLines = 1) }, leadingIcon = icon?.let { { Ic(it, null, Modifier.size(18.dp)) } })
/** Öffnet etwas; [on] hebt ihn nur hervor, ohne [text] bleibt das Symbol */
@Composable private fun OpenChip(on: Boolean, text: String?, icon: Int? = null, enabled: Boolean = true, desc: String? = null, onClick: () -> Unit) { val cs = MaterialTheme.colorScheme
    AssistChip(onClick, { if (text != null) Text(text, maxLines = 1) else if (icon != null) Ic(icon, null, Modifier.size(18.dp)) }, Modifier.semantics { if (desc != null) contentDescription = desc }, enabled, leadingIcon = icon?.takeIf { text != null }?.let { { Ic(it, null, Modifier.size(18.dp)) } }, border = if (on) null else AssistChipDefaults.assistChipBorder(enabled),
        colors = if (on) AssistChipDefaults.assistChipColors(cs.secondaryContainer, cs.onSecondaryContainer, cs.onSecondaryContainer) else AssistChipDefaults.assistChipColors(labelColor = cs.onSurfaceVariant, leadingIconContentColor = cs.onSurfaceVariant)) }

@Composable fun Status(load: Load, at: Long?, now: Long, /** Durchschnitt im Umkreis */ mean: Int? = null, /** steht davor */ lead: String? = null) {
    val left = if (load.waitUntil > 0) seconds(load.waitUntil) else 0
    val old = at != null && at > 0 && now - at > 60 * 60_000
    Text((if (lead != null) "$lead · " else "") + when { load.busy -> tr(S.loading); load.waitUntil > 0 -> tr(S.limit_wait, left); at == null || at == 0L -> tr(S.no_prices); else -> tr(S.as_of, stamp(at)) + (if (old) tr(S.outdated) else "") + if (mean != null) tr(S.mean, euro(mean)) else "" },
        style = MaterialTheme.typography.bodySmall, color = if (old) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable fun RefreshButton(busy: Boolean, onClick: () -> Unit) = if (busy) Box(Modifier.size(48.dp), Alignment.Center) { LoadingIndicator(Modifier.size(36.dp)) } else IconButton(onClick, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_refresh, tr(S.prices_refresh)) }
/** Holt die Karten aus [LoadCard] ins Bild, siehe [reveal] */
class Notes(asked: MutableState<Boolean>) { internal val key = BringIntoViewRequester(); internal val load = BringIntoViewRequester(); internal var asked by asked
    /** Der Nutzer hat selbst aktualisiert, nach dem Auslösen aufrufen */ fun up() { asked = true } }
/** Hinweise rollen mit dem Inhalt. Hat der Nutzer selbst aktualisiert oder wurde der Key gerade abgelehnt, rollt [top] an den Anfang und danach, falls nötig, bis zur Karte. Automatisches Laden und Drehen verschieben nichts. */
@Composable fun reveal(core: Core, load: Load, top: suspend () -> Unit): Notes { val note = load.error != null || load.card && load.waitUntil > 0; val scope = rememberCoroutineScope(); val asked = rememberSaveable { mutableStateOf(false) }; val n = remember { Notes(asked) }
    var bad by rememberSaveable { mutableStateOf(core.keyBad) }; fun show(key: Boolean) { scope.launch { top(); repeat(2) { withFrameNanos {} }; (if (key) n.key else n.load).bringIntoView() } }
    LaunchedEffect(load.busy) { if (!load.busy && !note) n.asked = false }
    LaunchedEffect(n.asked, note) { if (n.asked && note) { n.asked = false; show(load.badKey) } }
    LaunchedEffect(core.keyBad) { val fresh = core.keyBad && !bad; bad = core.keyBad; if (fresh) show(true) }
    return n }
/** Fehler oder überschrittenes Abfragelimit, lässt sich schließen. Ein abgelehnter Key steht überall gleich da und bleibt, bis er geändert ist: Die Umkreissuche lädt auch damit, alles andere nicht */
@Composable fun LoadCard(core: Core, load: Load, nav: Nav, notes: Notes, onClose: () -> Unit, /** null: strenges Limit, kein Übergehen */ force: (() -> Unit)?, /** Rückfrage offen; von außen, wo die Karte je nach Ausrichtung an anderer Stelle steht */ asking: MutableState<Boolean> = rememberSaveable { mutableStateOf(false) }, retry: () -> Unit) {
    val waits = load.error == null && load.card && load.waitUntil > 0; LaunchedEffect(waits) { if (!waits) asking.value = false }
    if (core.keyBad || load.badKey) NoticeCard(tr(S.key_bad), R.ic_key, onClose.takeIf { !core.keyBad }, seen = notes.key) { TextButton({ nav.tab = 2; nav.detail = null; nav.keyEdit = true }) { Text(tr(S.key_change)) } }
    if (load.error != null) { if (!load.badKey) NoticeCard(load.error, R.ic_cloud_off, onClose, seen = notes.load) { TextButton(retry) { Text(tr(S.retry)) } } }
    else if (waits) { var ask by asking; OnOpened { ask = false }; OnGone { ask = false }
        NoticeCard(tr(S.limit_card, seconds(load.waitUntil)), R.ic_schedule, onClose, tr(S.limit_spoken), notes.load) { if (force != null) TextButton({ ask = true }) { Text(tr(S.load_anyway)) } }
        if (ask && force != null) AlertDialog({ ask = false }, { TextButton({ ask = false; force() }) { Text(tr(S.load_anyway)) } }, dismissButton = { TextButton({ ask = false }) { Text(tr(S.wait)) } }, icon = { Ic(R.ic_warning) }, title = { Text(tr(S.limit_skip)) },
            text = { Roll { Text(tr(S.limit_text)) } }) }
}
@Composable private fun NoticeCard(t: String, icon: Int, onClose: (() -> Unit)?, /** ohne Countdown, sonst läse TalkBack jede Sekunde vor */ spoken: String = t, seen: BringIntoViewRequester, action: @Composable () -> Unit = {}) = Surface(Modifier.bringIntoViewRequester(seen).fillMaxWidth().padding(bottom = 8.dp), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.errorContainer) {
    Row(Modifier.padding(16.dp, 8.dp, 4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(icon); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(t, Modifier.padding(top = 8.dp).clearAndSetSemantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium); Box(Modifier.offset(x = (-12).dp)) { action() } }; if (onClose != null) IconButton(onClose, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_close, tr(S.notice_close)) } else Spacer(Modifier.width(12.dp)) } }
@Composable fun seconds(until: Long) = ((until - ticking(1000) + 999) / 1000).coerceAtLeast(0)
@Composable fun Hint(t: String) = Text(t, Modifier.fillMaxWidth().padding(16.dp, 24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
@Composable fun Source() = Text(tr(S.source), Modifier.padding(16.dp, 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)

@Composable fun StationRow(core: Core, e: Entry, i: Int, n: Int, selected: Boolean, best: Int?, level: Int?, /** Durchschnitt im Umkreis */ mean: Int?, now: Long, modifier: Modifier, clickLabel: String, onInfo: () -> Unit, onClick: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current; val s = e.s; val set = core.view; val cs = MaterialTheme.colorScheme; val p = s.price(set.fuel); val info = remember(s, core.data.hours, core.official[s.id], now) { openInfo(s, core.data.hours[s.id], core.official[s.id], LocalDateTime.now(BERLIN), now) }
    val details = tr(S.details_of, core.data.name(s))
    // Klappt die Zeile am unteren Rand auf, läge der Knopf für die Details sonst außerhalb
    val more = remember { BringIntoViewRequester() }; val before = remember { booleanArrayOf(selected) }; LaunchedEffect(selected) { if (selected && !before[0]) { delay(450); more.bringIntoView() }; before[0] = selected }
    Segment(i, n, modifier.semantics { this.selected = selected; onClick(clickLabel) { onClick(); true }; customActions = listOf(CustomAccessibilityAction(details) { onInfo(); true }) }, onClick, if (selected) cs.secondaryContainer else cs.surfaceContainer) {
        PriceRow({
            PricePill(p, level)
            if (p != null) Text(when { set.sort == Sort.TOTAL -> tr(S.trip_price, euro(effectivePrice(p, e.trip ?: 0.0, set.liters, set.consumption).roundToInt())); best != null && e.open && p == best -> tr(S.cheapest); best != null && e.open && p > best -> "+${cents(p - best)}"; else -> "" }, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }, { IconButton({ navigate(ctx, s, core.data.name(s)) }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_navigation, tr(S.route_to, core.data.name(s)), tint = cs.primary) } }) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(core.data.name(s), Modifier.weight(1f, false), style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis); if (core.isFav(s.id)) { Spacer(Modifier.width(4.dp)); Ic(R.ic_star_fill, tr(S.fav), Modifier.size(16.dp), cs.primary) } }
            Row { Text(km(e.trip?.takeIf { set.sort == Sort.TOTAL } ?: e.km), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false); Text(" · ${s.streetLine.ifBlank { s.place }}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val clock = LocalDateTime.now(BERLIN); val calm = info.open && info.closing(clock, set.closingSoon) == null; Text(info.label(clock, set.closingSoon) + if (info.own) tr(S.own_time) else "", style = MaterialTheme.typography.bodySmall, color = if (calm) cs.onSurfaceVariant else cs.error, maxLines = if (calm && !large()) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
        AnimatedVisibility(selected) {
            Column { PriceNotes(s, set, if (e.open) mean else null, now, cs.onSecondaryContainer, Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Fuel.entries.filter { it != set.fuel }.forEach { f -> Column(Modifier.weight(1f)) { Text(f.label, style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer); PriceText(s.price(f), MaterialTheme.typography.titleMedium) } }
                if (!large()) DetailsButton(details, Modifier.bringIntoViewRequester(more), onInfo)
            }
            if (large()) DetailsButton(details, Modifier.bringIntoViewRequester(more), onInfo) } }
    }
}

@Composable private fun DetailsButton(desc: String, modifier: Modifier, onClick: () -> Unit) { Button(onClick, modifier = modifier.semantics { contentDescription = desc }, colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Ic(R.ic_info, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr(S.details)) } }

/** Kraftstoff umschalten (vorübergehend); bei mehreren Fahrzeugen steht das gewählte davor */
@Composable fun FuelChoice(core: Core, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) { CarSwitch(core)
    Choice(Fuel.entries, core.fuel, { it.label }, Modifier.weight(1f), tr(S.fuel), { it.short }) { core.pick(it) }
}
/** Fahrzeug wechseln, erst ab zweien sichtbar */
@Composable fun CarSwitch(core: Core) { val car = core.data.car; val l = core.data.vehicles
    if (car != null && l.size > 1) { var open by remember { mutableStateOf(false) }; val desc = tr(S.car_switch, car.name)
        Box(Modifier.padding(end = 8.dp)) { FilledTonalButton({ open = true }, modifier = Modifier.semantics { contentDescription = desc }, shapes = ButtonDefaults.shapes(), contentPadding = PaddingValues(horizontal = 12.dp)) { Ic(R.ic_directions_car, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(car.name, Modifier.widthIn(max = 72.dp).clearAndSetSemantics { }, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            DropdownMenu(open, { open = false }) { l.forEach { v -> DropdownMenuItem({ Text("${v.name} · ${v.fuel.short}") }, { open = false; core.selectVehicle(v.id) }, Modifier.semantics { selected = v.id == car.id }, trailingIcon = { if (v.id == car.id) Ic(R.ic_check) }) } } } }
}
/** Ersparnis gegenüber dem Durchschnitt und letzte Preisänderung, soweit bekannt */
@Composable fun PriceNotes(s: Station, set: Settings, mean: Int?, now: Long, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier, /** Ersparnis hervorheben */ strong: Boolean = false) { val p = s.price(set.fuel) ?: return; val change = s.changes[set.fuel]
    if (mean != null || change != null) Column(modifier) { if (mean != null) Text(savingText(p, mean, set.liters), color = if (strong) MaterialTheme.colorScheme.onSurface else color, style = if (strong) MaterialTheme.typography.titleMediumEmphasized else MaterialTheme.typography.bodyMedium); if (change != null) Text("${set.fuel.label}: ${change.text(now)}", color = color, style = MaterialTheme.typography.bodySmall) } }

@Composable fun Empty(icon: Int, title: String, text: String, button: String? = null, onClick: () -> Unit = {}) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Surface(Modifier.size(112.dp), MaterialShapes.Cookie9Sided.toShape(), MaterialTheme.colorScheme.primaryContainer) { Box(contentAlignment = Alignment.Center) { Ic(icon, null, Modifier.size(48.dp)) } }
    Text(title, Modifier.padding(top = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineSmallEmphasized, textAlign = androidx.compose.ui.text.style.TextAlign.Center); Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (button != null) Button(onClick, modifier = Modifier.padding(top = 24.dp), colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Text(button) }
}

@Composable private fun OptionsSheet(core: Core, place: Place, all: List<Entry>, onClose: () -> Unit) = ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(true)) {
    val set = core.view; var r by rememberSaveable { mutableFloatStateOf(place.radius.toFloat()) }
    // Erst beim Schließen übernehmen, damit nicht jeder Zwischenwert eine Abfrage auslöst
    OnGone { if (r.roundToInt() != place.radius) core.data.places.firstOrNull { it.id == place.id }?.let { core.changePlace(it.copy(radius = r.roundToInt())) } }
    val from = core.origin(place); var ask by rememberSaveable { mutableStateOf(false) }; if (ask) OriginSheet(core) { ask = false }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Text(tr(S.options), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.headlineSmallEmphasized)
        Section(tr(S.sort_by)); Sort.entries.forEachIndexed { i, s -> Segment(i, 3, Modifier.padding(bottom = 2.dp).semantics { selected = set.sort == s }, { if (s == Sort.TOTAL && from == null) ask = true else core.settings { it.copy(sort = s) } }, if (set.sort == s) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(s.label); if (s == Sort.TOTAL) Text(if (from == null) tr(S.origin_needed) else tr(S.sort_total_text, set.liters, num(set.consumption)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; if (set.sort == s) Ic(R.ic_check) } } }
        if (from != null && set.sort == Sort.TOTAL) { Section(tr(S.origin)); Segment(0, 1, onClick = { ask = true }, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (from.gps) R.ic_my_location else R.ic_location_on); Text(from.label, Modifier.weight(1f).padding(horizontal = 16.dp), maxLines = 1, overflow = TextOverflow.Ellipsis); Ic(R.ic_edit, tr(S.origin_choose)) } } }
        Section(tr(S.radius_n, r.roundToInt())); Slider(r, { r = it }, Modifier.semantics { contentDescription = tr(S.radius) }, valueRange = 1f..25f, steps = 23)
        Section(tr(S.filter)); Segment(0, 1, onClick = { core.settings { it.copy(onlyOpen = !it.onlyOpen) } }, on = set.onlyOpen, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Row(verticalAlignment = Alignment.CenterVertically) { Text(tr(S.only_open), Modifier.weight(1f)); Switch(set.onlyOpen, null) } }
        val brands = (all.groupingBy { it.s.brandKey }.eachCount().toList().sortedByDescending { it.second }.map { it.first } + set.brands).distinct()
        if (brands.isNotEmpty()) { Section(tr(S.brands) + if (set.brands.isEmpty()) tr(S.all_paren) else ""); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { brands.forEach { b -> FilterChip(b in set.brands, { core.settings { it.copy(brands = if (b in it.brands) it.brands - b else it.brands + b) } }, { Text(all.firstOrNull { it.s.brandKey == b }?.s?.title ?: b) }) }; if (set.brands.isNotEmpty()) TextButton({ core.settings { it.copy(brands = emptySet()) } }) { Text(tr(S.show_all)) } } }
    }
}

/** Startpunkt der Anfahrt: eigener Standort, gesuchte Adresse oder ein gespeicherter Ort */
@Composable private fun OriginSheet(core: Core, onClose: () -> Unit) { val scope = rememberCoroutineScope(); val high = MaterialTheme.colorScheme.surfaceContainerHigh
    var q by rememberSaveable { mutableStateOf("") }; var hits by remember { mutableStateOf<List<Found>>(emptyList()) }; var info by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    fun use(name: String, lat: Double, lng: Double) { core.settings { it.copy(sort = Sort.TOTAL, origin = Origin(name, lat, lng)) }; onClose() }
    fun gps() = core.fix()
    OnGone { core.fix.stop(); core.fixed = null }; LaunchedEffect(core.fixed) { core.fixed?.let { (a, b) -> core.fixed = null; core.settings { it.copy(sort = Sort.TOTAL, origin = Origin("", a, b, true)) }; onClose() } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (it.values.any { v -> v }) gps() else info = tr(S.origin_denied) }
    var typed by remember { mutableStateOf(false) } // eine Meldung zum Standort bleibt beim Öffnen stehen
    LaunchedEffect(q) { hits = emptyList(); if (typed) info = null; val t = q.trim(); if (t.length < 3) return@LaunchedEffect; typed = true; delay(500); busy = true
        try { hits = Api.search(t); if (hits.isEmpty()) info = tr(S.search_none) } catch (e: ApiException) { info = e.message } finally { busy = false } }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(tr(S.origin_choose), Modifier.padding(start = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized)
        SearchField(q, busy || core.fix.busy) { q = it; core.fix.err = null }
        (if (core.fix.busy) tr(S.locating) else core.fix.err ?: info)?.let { Text(it, Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp).semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.onSurfaceVariant) }
        LazyColumn(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (q.trim().length >= 3) items(hits.size) { i -> val h = hits[i]; Segment(i, hits.size, onClick = { use(h.name, h.lat, h.lng) }, color = high) { Text(h.name, style = MaterialTheme.typography.titleMedium); if (h.detail.isNotEmpty()) Text(h.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) } }
            else {
                item { Segment(0, 1, Modifier.padding(bottom = 12.dp), { if (busy || core.fix.busy) Unit else if (core.mayLocate()) gps() else ask.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) }, MaterialTheme.colorScheme.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_my_location); Spacer(Modifier.width(16.dp)); Column { Text(tr(S.gps_use), style = MaterialTheme.typography.titleMedium); Text(tr(S.gps_use_text), style = MaterialTheme.typography.bodySmall) } } } }
                val l = core.data.places.filter { !it.gps }
                items(l.size, { l[it].id }) { i -> val p = l[i]; Segment(i, l.size, onClick = { use(p.name, p.lat, p.lng) }, color = high) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_location_on); Spacer(Modifier.width(16.dp)); Text(p.name) } } }
                item { Text(tr(S.origin_privacy), Modifier.padding(16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            }
        } } }
}

@Composable private fun SearchField(q: String, busy: Boolean, set: (String) -> Unit) { val focus = androidx.compose.ui.platform.LocalFocusManager.current
    TextField(q, set, Modifier.fillMaxWidth(), placeholder = { Text(tr(S.search_hint)) }, leadingIcon = { Ic(R.ic_search) }, trailingIcon = { if (busy) LoadingIndicator(Modifier.size(32.dp)) else if (q.isNotEmpty()) IconButton({ set("") }) { Ic(R.ic_close, tr(S.search_clear)) } }, singleLine = true, shape = CircleShape,
        colors = TextFieldDefaults.colors(focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })) }

@Composable private fun PlacesSheet(core: Core, onClose: () -> Unit) {
    val state = rememberModalBottomSheetState(true); val scope = rememberCoroutineScope(); val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var q by rememberSaveable { mutableStateOf("") }; var hits by remember { mutableStateOf<List<Found>>(emptyList()) }; var info by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var rename by rememberSaveable { mutableStateOf<String?>(null) }; var remove by rememberSaveable { mutableStateOf<String?>(null) }
    fun close(id: String) { focus.clearFocus(); scope.launch { state.hide(); onClose() }; core.want(id) }
    fun gps() { val p = core.data.places.firstOrNull { it.gps }; if (p != null) { core.update { it.copy(selected = p.id) }; close(p.id); return }
        core.fix() }
    OnGone { core.fix.stop(); core.fixed = null }; LaunchedEffect(core.fixed) { core.fixed?.let { (a, b) -> core.fixed = null; close(core.addPlace(tr(S.my_location), a, b, 5, true).id) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (it.values.any { v -> v }) gps() else info = tr(S.gps_without) }
    LaunchedEffect(q) { hits = emptyList(); info = null; val t = q.trim(); busy = false; if (t.length < 3) return@LaunchedEffect; delay(500); busy = true
        try { hits = Api.search(t); if (hits.isEmpty()) info = tr(S.search_none) } catch (e: ApiException) { info = e.message }; busy = false }
    ModalBottomSheet(onClose, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(tr(S.places), Modifier.padding(start = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized)
            SearchField(q, busy || core.fix.busy) { q = it; core.fix.err = null }
            (if (core.fix.busy) tr(S.locating) else core.fix.err ?: info)?.let { Text(it, Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp).semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.onSurfaceVariant) }
            LazyColumn(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (q.trim().length >= 3) items(hits.size) { i -> val h = hits[i]; Segment(i, hits.size, onClick = { close(core.addPlace(h.name, h.lat, h.lng, 5).id) }, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Text(h.name, style = MaterialTheme.typography.titleMedium); if (h.detail.isNotEmpty()) Text(h.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) } }
                else {
                    if (core.data.places.none { it.gps } || !core.mayLocate()) item { Segment(0, 1, Modifier.padding(bottom = 12.dp), { if (busy || core.fix.busy) Unit else if (core.mayLocate()) gps() else ask.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) }, MaterialTheme.colorScheme.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_my_location); Spacer(Modifier.width(16.dp)); Column { Text(tr(S.gps_use), style = MaterialTheme.typography.titleMedium); Text(tr(S.gps_use_text), style = MaterialTheme.typography.bodySmall) } } } }
                    val l = core.data.places
                    items(l.size, { l[it].id }) { i -> val p = l[i]; var menu by remember { mutableStateOf(false) }
                        Segment(i, l.size, Modifier.animateItem(), { core.update { it.copy(selected = p.id) }; close(p.id) }, MaterialTheme.colorScheme.surfaceContainerHigh) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (p.gps) R.ic_my_location else R.ic_location_on); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Text(p.name); Text(tr(S.radius_of, p.radius), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            Box { IconButton({ menu = true }) { Ic(R.ic_more_vert, tr(S.options_of, p.name)) }
                                fun move(by: Int) { menu = false; core.update { d -> d.copy(places = d.places.toMutableList().apply { val a = indexOfFirst { it.id == p.id }; if (a + by in indices) add(a + by, removeAt(a)) }) } }
                                DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text(tr(S.rename)) }, { menu = false; rename = p.id }, leadingIcon = { Ic(R.ic_edit) }); if (i > 0) DropdownMenuItem({ Text(tr(S.forward)) }, { move(-1) }, leadingIcon = { Ic(R.ic_arrow_upward) }); if (i < l.lastIndex) DropdownMenuItem({ Text(tr(S.backward)) }, { move(1) }, leadingIcon = { Ic(R.ic_arrow_downward) }); DropdownMenuItem({ Text(tr(S.remove)) }, { menu = false; remove = p.id }, leadingIcon = { Ic(R.ic_delete) }) } } } } }
                    item { Text(tr(S.search_privacy), Modifier.padding(16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    core.data.places.firstOrNull { it.id == remove }?.let { p -> AlertDialog({ remove = null }, { TextButton({ core.removePlace(p.id); remove = null }) { Text(tr(S.remove)) } }, dismissButton = { TextButton({ remove = null }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.remove_q, p.name)) }, text = { Roll { Text(tr(S.remove_text) + if (p.id in core.data.placeAlarms) tr(S.remove_alarm) else "") } }) }
    core.data.places.firstOrNull { it.id == rename }?.let { p -> var n by rememberSaveable(p.id) { mutableStateOf(p.name) }; AlertDialog({ rename = null }, { TextButton({ core.update { d -> d.copy(places = d.places.map { if (it.id == p.id) it.copy(name = n.trim()) else it }) }; rename = null }, enabled = n.isNotBlank()) { Text(tr(S.save)) } }, dismissButton = { TextButton({ rename = null }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.place_rename)) }, text = { Roll { OutlinedTextField(n, { n = it.take(40) }, singleLine = true, label = { Text(tr(S.name)) }) } }) }
}

/** Einrichtung eines Widgets: Kraftstoff und, bei [places], der Ort */
@Composable fun WidgetOptions(core: Core, places: Boolean, place: String?, fuel: Fuel?, onApp: () -> Unit, onDone: (String?, Fuel?) -> Unit) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { val l = core.data.places; val cs = MaterialTheme.colorScheme
    var p by rememberSaveable { mutableStateOf(place?.takeIf { id -> l.any { it.id == id } } ?: l.singleOrNull()?.id) }; var f by rememberSaveable { mutableStateOf(fuel) }
    if (places && l.isEmpty()) Empty(R.ic_location_on, tr(S.no_places), tr(S.no_places_text), tr(S.app_open), onApp)
    else Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item { Text(tr(S.widget_setup), Modifier.padding(start = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized); Section(tr(S.widget_which_fuel)) }
            item { Segment(0, 1) { Choice(listOf(null) + Fuel.entries, f, { it?.short ?: tr(S.standard) }, Modifier.fillMaxWidth(), tr(S.fuel)) { f = it }; Text(tr(S.widget_fuel_text, core.data.fuel.label), Modifier.padding(top = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) } }
            if (places) { item { Section(tr(S.widget_which_place)); Text(tr(S.widget_which_text), Modifier.padding(start = 8.dp, bottom = 12.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                items(l.size, { l[it].id }) { i -> val o = l[i]; val on = o.id == p // vorher lesen: Im semantics-Block stürzt Compose bei weggerollten Zeilen ab
                    Segment(i, l.size, Modifier.semantics { selected = on }, { p = o.id }, if (on) cs.secondaryContainer else cs.surfaceContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (o.gps) R.ic_my_location else R.ic_location_on); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Text(o.name, style = MaterialTheme.typography.titleMedium); Text(tr(S.radius_of, o.radius), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }; if (on) Ic(R.ic_check) } } } }
            if (core.data.settings.background == 0) item { Text(tr(S.widget_background), Modifier.padding(16.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        }
        Button({ onDone(if (places) p else null, f) }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(16.dp, 8.dp).heightIn(min = 56.dp), !places || p != null, colors = buttonColors()) { Text(tr(S.done)) }
    } }
