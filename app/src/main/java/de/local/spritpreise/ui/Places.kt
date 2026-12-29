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
    val d = core.data; val set = core.view; val place = d.places.firstOrNull { it.id == d.selected } ?: d.places.firstOrNull()
    var manage by rememberSaveable { mutableStateOf(false) }; var options by rememberSaveable { mutableStateOf(false) }
    val now = ticking(30_000)
    Column(Modifier.fillMaxSize()) {
        PlaceTabs(d.places, place?.id, { id -> nav.selected = null; core.update { it.copy(selected = id) } }) { manage = true }
        if (place == null) Empty(R.ic_location_on, tr(S.places_none), tr(S.places_none_text), tr(S.place_add)) { manage = true }
        else {
            val cache = core.caches[place.id]; val load = core.loads[place.id] ?: Load()
            val clockNow = remember(now) { LocalDateTime.now(BERLIN) }
            val from = core.origin(place)
            // Anfahrt vom eigenen Standort zu einem anderen Ort: Den Standort bestimmt sonst niemand neu
            val scope = rememberCoroutineScope(); val locate = nav.tab == 0 && set.sort == Sort.TOTAL && !place.gps && from?.gps == true
            androidx.lifecycle.compose.LifecycleStartEffect(place.id, locate, cache?.at) { val job = if (locate) scope.launch { try { core.relocate() } catch (_: ApiException) {} } else null; onStopOrDispose { job?.cancel() } }
            val all = remember(cache, d.hours, d.hidden, core.official.size, now, from) { cache?.stations.orEmpty().filter { !d.hides(it.id) }.map { Entry(it, distanceKm(place.lat, place.lng, it.lat, it.lng), openInfo(it, d.hours[it.id], core.official[it.id], clockNow, now).open, from?.let { o -> distanceKm(o.lat, o.lng, it.lat, it.lng) }) } }
            val list = remember(all, set) { arrange(all, set) }
            // Vergleich immer mit allen geöffneten, auch wenn ein Filter aktiv ist
            val prices = remember(all, set.fuel) { all.filter { it.open }.mapNotNull { it.s.price(set.fuel) } }
            BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                if (maxWidth >= 600.dp && set.showMap) Row { StationMapGuard(core, list, prices, nav, place, 0.dp, Modifier.weight(1f).fillMaxHeight()) {}; StationList(core, nav, place, list, all, load, now, Modifier.width(380.dp).fillMaxHeight(), rememberLazyListState(), {}) { options = true } }
                else if (!set.showMap) StationList(core, nav, place, list, all, load, now, Modifier.fillMaxSize(), rememberLazyListState(), null) { options = true }
                else {
                    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>(); val sheet = remember { Sheet(scope, spec) }; val ls = rememberLazyListState()
                    val full = constraints.maxHeight.toFloat(); val peek = with(LocalDensity.current) { 150.dp.toPx() }
                    sheet.layout(listOf(0f, full * .46f, (full - peek).coerceAtLeast(full * .5f)))
                    val covered = with(LocalDensity.current) { (full - sheet.stops[if (sheet.stop == 0) 1 else sheet.stop]).toDp() }
                    StationMapGuard(core, list, prices, nav, place, covered, Modifier.fillMaxSize()) { if (sheet.stop == 2) sheet.go(1) }
                    Surface(Modifier.layout { m, c -> val y = sheet.y.roundToInt().coerceAtLeast(0); val p = m.measure(c.copy(minHeight = 0, maxHeight = (c.maxHeight - y).coerceAtLeast(0))); layout(c.maxWidth, c.maxHeight) { p.place(0, y) } }.nestedScroll(sheet.nested),
                        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), shadowElevation = 6.dp) {
                        Column {
                            val larger = sheet.stop != 0
                            Box(Modifier.fillMaxWidth().draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.settle(it) })
                                .clickable(onClickLabel = if (larger) tr(S.list_larger) else tr(S.map_show)) { sheet.go(if (larger) sheet.stop - 1 else 1) }.padding(vertical = 10.dp).semantics { contentDescription = tr(S.list_height) }, Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline)) }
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
    StationMap(list, prices, core.fuel, nav.selected, nav.focus, place, bottom, modifier, { c.launch { delay(3000); core.mapOk() } }) { id -> nav.selected = id; if (id != null) { nav.jump++; onPick() } }
}

@Composable private fun PlaceTabs(places: List<Place>, selected: String?, onSelect: (String) -> Unit, onManage: () -> Unit) {
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val ls = rememberLazyListState(); LaunchedEffect(selected, places.size) { val i = places.indexOfFirst { it.id == selected }; if (i >= 0) ls.animateScrollToItem(i, -60) }
        LazyRow(Modifier.weight(1f).selectableGroup(), ls, PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(places.size, { places[it].id }) { i -> val p = places[i]
                ToggleButton(p.id == selected, { onSelect(p.id) }, Modifier.animateItem().semantics { role = Role.Tab }, colors = toggleColors()) { if (p.gps) { Ic(R.ic_my_location, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }; Text(p.name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        }
        FilledTonalIconButton(onManage, modifier = Modifier.padding(horizontal = 8.dp), shapes = IconButtonDefaults.shapes()) { Ic(if (places.isEmpty()) R.ic_add else R.ic_edit, tr(S.places_edit)) }
    }
}

@Composable private fun StationList(core: Core, nav: Nav, place: Place, list: List<Entry>, all: List<Entry>, load: Load, now: Long, modifier: Modifier, ls: LazyListState, /** null = ohne Karte */ showOnMap: (() -> Unit)?, onOptions: () -> Unit) {
    val set = core.view; val cache = core.caches[place.id]
    val best = list.firstOrNull { it.open && it.s.price(set.fuel) != null }?.let { list.filter { e -> e.open }.mapNotNull { e -> e.s.price(set.fuel) }.minOrNull() }
    val prices = all.filter { it.open }.mapNotNull { it.s.price(set.fuel) }
    LaunchedEffect(nav.jump) { if (nav.jump > 0) { val i = list.indexOfFirst { it.s.id == nav.selected }; if (i >= 0) ls.animateScrollToItem(i + 1) } }
    LaunchedEffect(place.id, set.sort, set.fuel) { ls.scrollToItem(0) }
    var alarm by rememberSaveable(place.id) { mutableStateOf(false) }
    if (alarm) AlarmDialog(core, core.data.placeAlarms[place.id], set.fuel, tr(S.alarm_for, place.name), tr(S.cheapest_low), { f -> all.filter { it.open }.mapNotNull { it.s.price(f) }.minOrNull() }, tr(S.alarm_area, place.radius) + if (place.gps) tr(S.alarm_gps) else "", { alarm = false }) { core.setPlaceAlarm(place.id, it) }
    Column(modifier.padding(horizontal = 12.dp)) {
        FuelChoice(core, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(when { cache == null -> place.name; core.demo -> tr(S.demo); else -> (if (list.size == 1) tr(S.stations_1) else tr(S.stations_n, list.size)) + if (list.size < all.size) tr(S.of_n, all.size) else "" }, style = MaterialTheme.typography.titleSmall, color = if (core.demo && cache != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Status(load, cache?.at, now, average(prices))
            }
            IconButton({ alarm = true }, enabled = !core.demo, shapes = IconButtonDefaults.shapes()) { val a = core.data.placeAlarms[place.id]; Ic(if (a == null) R.ic_notifications else R.ic_notifications_active, if (a == null) tr(S.alarm_for, place.name) else tr(S.alarm_for_at, place.name, a.fuel.label, euro(a.limit)), tint = if (a == null) LocalContentColor.current else MaterialTheme.colorScheme.primary) }
            TextButton(onOptions) { Ic(R.ic_swap_vert, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(when (set.sort) { Sort.PRICE -> tr(S.price); Sort.DISTANCE -> tr(S.distance); Sort.TOTAL -> tr(S.with_trip) } + if (set.onlyOpen || set.brands.isNotEmpty()) tr(S.and_filter) else "") }
            RefreshButton(load.busy) { core.refresh() }
        }
        if (set.sort == Sort.TOTAL) core.origin(place)?.let { Text(tr(S.trip_from, it.label), Modifier.padding(start = 8.dp, bottom = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        LazyColumn(Modifier.weight(1f), ls, PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            item("kopf") { Column { if (place.id in core.data.placeAlarms) MuteCard(Modifier.padding(bottom = 8.dp)); LoadCard(load, nav, { core.dismiss(place.id) }, (core::force).takeIf { !set.strict }) { core.refresh() }
                if (cache == null && !set.auto && load == Load()) Hint(tr(S.hint_manual))
                if (cache != null && list.isEmpty()) Hint(if (all.isEmpty() && cache.stations.isNotEmpty()) tr(S.none_hidden) else if (all.isEmpty()) tr(S.none_near, place.radius, tr(S.options)) else if (set.onlyOpen || set.brands.isNotEmpty()) tr(S.none_filter) else tr(S.none_fuel, set.fuel.label)) }
                if (cache == null && load.busy) Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { ContainedLoadingIndicator() } }
            items(list.size, { list[it].s.id }) { i -> val e = list[i]; StationRow(core, e, i, list.size, e.s.id == nav.selected, best, if (e.open) level(e.s.price(set.fuel), prices) else null, average(prices).takeIf { prices.size > 1 }, now, Modifier.animateItem(), if (showOnMap != null) tr(S.on_map) else tr(S.more_prices), { nav.detail = e.s.id }) {
                if (showOnMap != null) { nav.selected = e.s.id; nav.focus++; nav.jump++; showOnMap() } else nav.selected = e.s.id.takeIf { it != nav.selected } } }
            if (list.isNotEmpty()) item("quelle") { Source() }
        }
    }
}

@Composable fun Status(load: Load, at: Long?, now: Long, /** Durchschnitt im Umkreis */ mean: Int? = null) {
    val left = if (load.waitUntil > 0) seconds(load.waitUntil) else 0
    val old = at != null && now - at > 60 * 60_000
    Text(when { load.busy -> tr(S.loading); load.waitUntil > 0 -> tr(S.limit_wait, left); at == null || at == 0L -> tr(S.no_prices); else -> tr(S.as_of, stamp(at)) + (if (old) tr(S.outdated) else "") + if (mean != null) " · Ø ${euro(mean)} €" else "" },
        style = MaterialTheme.typography.bodySmall, color = if (old) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable fun RefreshButton(busy: Boolean, onClick: () -> Unit) = if (busy) Box(Modifier.size(48.dp), Alignment.Center) { LoadingIndicator(Modifier.size(36.dp)) } else IconButton(onClick, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_refresh, tr(S.prices_refresh)) }
/** Fehler oder überschrittenes Abfragelimit, lässt sich schließen */
@Composable fun LoadCard(load: Load, nav: Nav, onClose: () -> Unit, /** null: strenges Limit, kein Übergehen */ force: (() -> Unit)?, retry: () -> Unit) {
    if (load.error != null) NoticeCard(load.error, R.ic_cloud_off, onClose) { if (load.badKey) TextButton({ nav.tab = 2; nav.detail = null; nav.keyEdit = true }) { Text(tr(S.key_change)) } else TextButton(retry) { Text(tr(S.retry)) } }
    else if (load.card && load.waitUntil > 0) { var ask by remember { mutableStateOf(false) }
        NoticeCard(tr(S.limit_card, seconds(load.waitUntil)), R.ic_schedule, onClose, tr(S.limit_spoken)) { if (force != null) TextButton({ ask = true }) { Text(tr(S.load_anyway)) } }
        if (ask && force != null) AlertDialog({ ask = false }, { TextButton({ ask = false; force() }) { Text(tr(S.load_anyway)) } }, dismissButton = { TextButton({ ask = false }) { Text(tr(S.wait)) } }, icon = { Ic(R.ic_warning) }, title = { Text(tr(S.limit_skip)) },
            text = { Text(tr(S.limit_text)) }) }
}
@Composable private fun NoticeCard(t: String, icon: Int, onClose: () -> Unit, /** ohne Countdown, sonst läse TalkBack jede Sekunde vor */ spoken: String = t, action: @Composable () -> Unit = {}) = Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.errorContainer) {
    Row(Modifier.padding(16.dp, 8.dp, 4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(icon); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(t, Modifier.padding(top = 8.dp).clearAndSetSemantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium); Box(Modifier.offset(x = (-12).dp)) { action() } }; IconButton(onClose, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_close, tr(S.notice_close)) } } }
@Composable fun seconds(until: Long) = ((until - ticking(1000) + 999) / 1000).coerceAtLeast(0)
@Composable fun Hint(t: String) = Text(t, Modifier.fillMaxWidth().padding(16.dp, 24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
@Composable fun Source() = Text(tr(S.source), Modifier.padding(16.dp, 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)

@Composable fun StationRow(core: Core, e: Entry, i: Int, n: Int, selected: Boolean, best: Int?, level: Int?, /** Durchschnitt im Umkreis */ mean: Int?, now: Long, modifier: Modifier, clickLabel: String, onInfo: () -> Unit, onClick: () -> Unit) {
    val s = e.s; val set = core.view; val cs = MaterialTheme.colorScheme; val p = s.price(set.fuel); val info = remember(s, core.data.hours, core.official[s.id], now) { openInfo(s, core.data.hours[s.id], core.official[s.id], LocalDateTime.now(BERLIN), now) }
    Segment(i, n, modifier.semantics { this.selected = selected; onClick(clickLabel) { onClick(); true } }, onClick, if (selected) cs.secondaryContainer else cs.surfaceContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(core.data.name(s), Modifier.weight(1f, false), style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis); if (core.isFav(s.id)) { Spacer(Modifier.width(4.dp)); Ic(R.ic_star_fill, tr(S.fav), Modifier.size(16.dp), cs.primary) } }
                Text("${km(e.trip?.takeIf { set.sort == Sort.TOTAL } ?: e.km)} · ${s.streetLine.ifBlank { s.place }}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val clock = LocalDateTime.now(BERLIN); Text(info.label(clock, set.closingSoon) + if (info.own) tr(S.own_time) else "", style = MaterialTheme.typography.bodySmall, color = if (info.open && info.closing(clock, set.closingSoon) == null) cs.onSurfaceVariant else cs.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                val lv = LocalLevels.current
                Surface(shape = RoundedCornerShape(16.dp), color = level?.let { lv.bg[it] } ?: cs.surfaceContainerHighest, contentColor = level?.let { lv.fg[it] } ?: cs.onSurfaceVariant) { PriceText(p, MaterialTheme.typography.titleLargeEmphasized.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(10.dp, 4.dp)) }
                if (p != null) Text(when { set.sort == Sort.TOTAL -> tr(S.trip_price, euro(effectivePrice(p, e.trip ?: 0.0, set.liters, set.consumption).roundToInt())); best != null && e.open && p == best -> tr(S.cheapest); best != null && e.open && p > best -> "+${cents(p - best)}"; else -> "" }, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            IconButton(onInfo, modifier = Modifier.padding(start = 4.dp).offset(x = 8.dp), shapes = IconButtonDefaults.shapes()) { Ic(R.ic_info, tr(S.details_of, core.data.name(s)), tint = cs.primary) }
        }
        AnimatedVisibility(selected) { val ctx = androidx.compose.ui.platform.LocalContext.current
            Column { PriceNotes(s, set, if (e.open) mean else null, now, cs.onSecondaryContainer, Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Fuel.entries.filter { it != set.fuel }.forEach { f -> Column(Modifier.weight(1f)) { Text(f.label, style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer); PriceText(s.price(f), MaterialTheme.typography.titleMedium) } }
                Button({ navigate(ctx, s, core.data.name(s)) }, colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Ic(R.ic_navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr(S.route)) }
            } } }
    }
}

/** Kraftstoff umschalten (vorübergehend); bei mehreren Fahrzeugen steht das gewählte davor */
@Composable fun FuelChoice(core: Core, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) { CarSwitch(core)
    Choice(Fuel.entries, core.fuel, { it.label }, Modifier.weight(1f), tr(S.fuel)) { core.pick(it) }
}
/** Fahrzeug wechseln, erst ab zweien sichtbar */
@Composable fun CarSwitch(core: Core) { val car = core.data.car; val l = core.data.vehicles
    if (car != null && l.size > 1) { var open by remember { mutableStateOf(false) }; val desc = tr(S.car_switch, car.name)
        Box(Modifier.padding(end = 8.dp)) { FilledTonalButton({ open = true }, modifier = Modifier.semantics { contentDescription = desc }, shapes = ButtonDefaults.shapes(), contentPadding = PaddingValues(horizontal = 12.dp)) { Ic(R.ic_directions_car, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(car.name, Modifier.widthIn(max = 72.dp).clearAndSetSemantics { }, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            DropdownMenu(open, { open = false }) { l.forEach { v -> DropdownMenuItem({ Text("${v.name} · ${v.fuel.short}") }, { open = false; core.selectVehicle(v.id) }, Modifier.semantics { selected = v.id == car.id }, trailingIcon = { if (v.id == car.id) Ic(R.ic_check) }) } } } }
}
/** Ersparnis gegenüber dem Durchschnitt und letzte Preisänderung, soweit bekannt */
@Composable fun PriceNotes(s: Station, set: Settings, mean: Int?, now: Long, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) { val p = s.price(set.fuel) ?: return; val change = s.changes[set.fuel]
    if (mean != null || change != null) Column(modifier) { if (mean != null) Text(savingText(p, mean, set.liters), color = color, style = MaterialTheme.typography.bodyMedium); if (change != null) Text("${set.fuel.label}: ${change.text(now)}", color = color, style = MaterialTheme.typography.bodySmall) } }

@Composable fun Empty(icon: Int, title: String, text: String, button: String? = null, onClick: () -> Unit = {}) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Surface(Modifier.size(112.dp), MaterialShapes.Cookie9Sided.toShape(), MaterialTheme.colorScheme.primaryContainer) { Box(contentAlignment = Alignment.Center) { Ic(icon, null, Modifier.size(48.dp)) } }
    Text(title, Modifier.padding(top = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineSmallEmphasized, textAlign = androidx.compose.ui.text.style.TextAlign.Center); Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (button != null) Button(onClick, modifier = Modifier.padding(top = 24.dp), colors = buttonColors(), shapes = ButtonDefaults.shapes()) { Text(button) }
}

@Composable private fun OptionsSheet(core: Core, place: Place, all: List<Entry>, onClose: () -> Unit) = ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(true)) {
    val set = core.view; var r by remember(place.id) { mutableFloatStateOf(place.radius.toFloat()) }
    // Erst beim Schließen übernehmen, damit nicht jeder Zwischenwert eine Abfrage auslöst
    val current by rememberUpdatedState(place); DisposableEffect(Unit) { onDispose { if (r.roundToInt() != current.radius) core.changePlace(current.copy(radius = r.roundToInt())) } }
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
    fun gps() { busy = true; info = tr(S.locating); scope.launch { try { val (a, b) = core.locate(); core.settings { it.copy(sort = Sort.TOTAL, origin = Origin("", a, b, true)) }; onClose() } catch (e: ApiException) { info = e.message } finally { busy = false } } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (it.values.any { v -> v }) gps() else info = tr(S.origin_denied) }
    var typed by remember { mutableStateOf(false) } // eine Meldung zum Standort bleibt beim Öffnen stehen
    LaunchedEffect(q) { hits = emptyList(); if (typed) info = null; val t = q.trim(); if (t.length < 3) return@LaunchedEffect; typed = true; delay(500); busy = true
        try { hits = Api.search(t); if (hits.isEmpty()) info = tr(S.search_none) } catch (e: ApiException) { info = e.message } finally { busy = false } }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(tr(S.origin_choose), Modifier.padding(start = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized)
        SearchField(q, busy) { q = it }
        info?.let { Text(it, Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp).semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.onSurfaceVariant) }
        LazyColumn(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (q.trim().length >= 3) items(hits.size) { i -> val h = hits[i]; Segment(i, hits.size, onClick = { use(h.name, h.lat, h.lng) }, color = high) { Text(h.name, style = MaterialTheme.typography.titleMedium); if (h.detail.isNotEmpty()) Text(h.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) } }
            else {
                item { Segment(0, 1, Modifier.padding(bottom = 12.dp), { if (busy) Unit else if (core.mayLocate()) gps() else ask.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) }, MaterialTheme.colorScheme.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_my_location); Spacer(Modifier.width(16.dp)); Column { Text(tr(S.gps_use), style = MaterialTheme.typography.titleMedium); Text(tr(S.gps_use_text), style = MaterialTheme.typography.bodySmall) } } } }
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
    var q by rememberSaveable { mutableStateOf("") }; var hits by remember { mutableStateOf<List<Found>>(emptyList()) }; var info by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var rename by remember { mutableStateOf<Place?>(null) }; var remove by remember { mutableStateOf<Place?>(null) }
    fun close(id: String) { focus.clearFocus(); scope.launch { state.hide(); onClose() }; core.want(id) }
    fun gps() { val p = core.data.places.firstOrNull { it.gps }; if (p != null) { core.update { it.copy(selected = p.id) }; close(p.id); return }
        busy = true; info = tr(S.locating); scope.launch { try { val (a, b) = core.locate(); close(core.addPlace(tr(S.my_location), a, b, 5, true).id) } catch (e: ApiException) { info = e.message } finally { busy = false } } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (it.values.any { v -> v }) gps() else info = tr(S.gps_without) }
    LaunchedEffect(q) { hits = emptyList(); info = null; val t = q.trim(); busy = false; if (t.length < 3) return@LaunchedEffect; delay(500); busy = true
        try { hits = Api.search(t); if (hits.isEmpty()) info = tr(S.search_none) } catch (e: ApiException) { info = e.message }; busy = false }
    ModalBottomSheet(onClose, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(tr(S.places), Modifier.padding(start = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized)
            SearchField(q, busy) { q = it }
            info?.let { Text(it, Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp).semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.onSurfaceVariant) }
            LazyColumn(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (q.trim().length >= 3) items(hits.size) { i -> val h = hits[i]; Segment(i, hits.size, onClick = { close(core.addPlace(h.name, h.lat, h.lng, 5).id) }, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Text(h.name, style = MaterialTheme.typography.titleMedium); if (h.detail.isNotEmpty()) Text(h.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) } }
                else {
                    if (core.data.places.none { it.gps } || !core.mayLocate()) item { Segment(0, 1, Modifier.padding(bottom = 12.dp), { if (busy) Unit else if (core.mayLocate()) gps() else ask.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) }, MaterialTheme.colorScheme.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(R.ic_my_location); Spacer(Modifier.width(16.dp)); Column { Text(tr(S.gps_use), style = MaterialTheme.typography.titleMedium); Text(tr(S.gps_use_text), style = MaterialTheme.typography.bodySmall) } } } }
                    val l = core.data.places
                    items(l.size, { l[it].id }) { i -> val p = l[i]; var menu by remember { mutableStateOf(false) }
                        Segment(i, l.size, Modifier.animateItem(), { core.update { it.copy(selected = p.id) }; close(p.id) }, MaterialTheme.colorScheme.surfaceContainerHigh) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (p.gps) R.ic_my_location else R.ic_location_on); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Text(p.name); Text(tr(S.radius_of, p.radius), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            Box { IconButton({ menu = true }) { Ic(R.ic_more_vert, tr(S.options_of, p.name)) }
                                fun move(by: Int) { menu = false; core.update { d -> d.copy(places = d.places.toMutableList().apply { val a = indexOfFirst { it.id == p.id }; if (a + by in indices) add(a + by, removeAt(a)) }) } }
                                DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text(tr(S.rename)) }, { menu = false; rename = p }, leadingIcon = { Ic(R.ic_edit) }); if (i > 0) DropdownMenuItem({ Text(tr(S.forward)) }, { move(-1) }, leadingIcon = { Ic(R.ic_arrow_upward) }); if (i < l.lastIndex) DropdownMenuItem({ Text(tr(S.backward)) }, { move(1) }, leadingIcon = { Ic(R.ic_arrow_downward) }); DropdownMenuItem({ Text(tr(S.remove)) }, { menu = false; remove = p }, leadingIcon = { Ic(R.ic_delete) }) } } } } }
                    item { Text(tr(S.search_privacy), Modifier.padding(16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    remove?.let { p -> AlertDialog({ remove = null }, { TextButton({ core.removePlace(p.id); remove = null }) { Text(tr(S.remove)) } }, dismissButton = { TextButton({ remove = null }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.remove_q, p.name)) }, text = { Text(tr(S.remove_text) + if (p.id in core.data.placeAlarms) tr(S.remove_alarm) else "") }) }
    rename?.let { p -> var n by remember(p) { mutableStateOf(p.name) }; AlertDialog({ rename = null }, { TextButton({ core.update { d -> d.copy(places = d.places.map { if (it.id == p.id) it.copy(name = n.trim()) else it }) }; rename = null }, enabled = n.isNotBlank()) { Text(tr(S.save)) } }, dismissButton = { TextButton({ rename = null }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.place_rename)) }, text = { OutlinedTextField(n, { n = it.take(40) }, singleLine = true, label = { Text(tr(S.name)) }) }) }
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
                items(l.size, { l[it].id }) { i -> val o = l[i]; Segment(i, l.size, Modifier.semantics { selected = o.id == p }, { p = o.id }, if (o.id == p) cs.secondaryContainer else cs.surfaceContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(if (o.gps) R.ic_my_location else R.ic_location_on); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Text(o.name, style = MaterialTheme.typography.titleMedium); Text(tr(S.radius_of, o.radius), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }; if (o.id == p) Ic(R.ic_check) } } } }
            if (core.data.settings.background == 0) item { Text(tr(S.widget_background), Modifier.padding(16.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        }
        Button({ onDone(if (places) p else null, f) }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(16.dp, 8.dp).heightIn(min = 56.dp), !places || p != null, colors = buttonColors()) { Text(tr(S.done)) }
    } }
