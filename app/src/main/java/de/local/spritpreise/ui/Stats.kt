package de.local.spritpreise.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.*

/** Statistik aus den eigenen Einträgen, geöffnet über das Tankbuch */
@Composable fun StatsScreen(core: Core, car: Vehicle, onBack: () -> Unit) { val cs = MaterialTheme.colorScheme; val today = LocalDate.now(BERLIN); val all = core.data.vehicles
    var who by rememberSaveable { mutableStateOf(car.id) }; var range by rememberSaveable { mutableStateOf(Range.M12) }; var edit by rememberSaveable { mutableStateOf<Pair<String, Int>?>(null) }; OnOpened { edit = null }
    val cars = remember(all, who) { if (who.isEmpty()) all else all.filter { it.id == who }.ifEmpty { listOf(car) } }; val days = remember(cars) { cars.flatMap { c -> c.fills.map { it.day } } }; val first = days.minOrNull()
    var from by rememberSaveable { mutableLongStateOf(today.withDayOfYear(1).toEpochDay()) }; var to by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val period = Frame.of(range, today, first, days.maxOrNull(), Days(LocalDate.ofEpochDay(min(from, to)), LocalDate.ofEpochDay(max(from, to))))
    val st = remember(cars, period) { Stats(cars, period.span) }; val before = remember(st) { period.before?.let { st.Against(st.part(it)) } }; val year = remember(st) { period.lastYear?.let { st.Against(st.part(it)) } }
    // Vor der ersten Tankfüllung gibt es nichts zu zeichnen
    val shown = Days(maxOf(period.span.from, minOf(first ?: period.span.from, period.span.to)), period.span.to); val open: (Tanked) -> Unit = { edit = it.car.id to it.fill.km }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).verticalScroll(rememberScrollState()).padding(horizontal = side(12.dp)).padding(top = 12.dp, bottom = 24.dp), Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onBack, modifier = Modifier.offset(x = (-8).dp), shapes = IconButtonDefaults.shapes()) { Ic(R.ic_arrow_back, tr(S.back)) }; Text(tr(S.stats), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmallEmphasized) }
        if (all.size > 1) Chips(listOf("") + all.map { it.id }, cars.singleOrNull()?.id.takeIf { who.isNotEmpty() }.orEmpty(), { id -> if (id.isEmpty()) tr(S.cars_all) else all.first { it.id == id }.name }) { who = it }
        Chips(Range.entries, range, { it.label }) { range = it }
        if (range == Range.FREE) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { DayButton(S.from_day, from) { from = it }; DayButton(S.to_day, to) { to = it } }
        Text("${date(period.span.from)} – ${date(period.span.to)} · ${tr(S.fills_n, st.fills.size)}", Modifier.padding(horizontal = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        listOf(Triple(before, period.before, S.versus_before), Triple(year, period.lastYear, S.versus_year)).forEach { (a, d, t) -> if (a?.any == true && d != null) Small(tr(t, "${date(d.from)} – ${date(d.to)}"), Modifier.padding(horizontal = 8.dp)) }
        if (st.fills.isEmpty()) { Hint(tr(S.stats_none)); return@Column }
        @Composable fun Compared(title: Int, value: String, f: (Stats.Against) -> Int?, vararg note: String?, chart: @Composable () -> Unit) = Card(title, value, listOfNotNull(before?.let(f)?.let { tr(S.than_before, percent(it)) }, year?.let(f)?.let { tr(S.than_year, percent(it)) }, *note), chart)
        @Composable fun Lines(points: (Vehicle) -> List<Point>, format: (Double) -> String, digits: Int) = cars.forEach { c -> val l = remember(st, c.id) { points(c) }; if (l.size > 1 || cars.size > 1 && l.isNotEmpty()) { if (cars.size > 1) Text(c.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall); key(c.id, shown) { if (l.size > 1) LineChart(l, shown, format, digits, cars.size > 1, open) else Small(format(l[0].value)) } } }
        val parts = remember(st, shown) { buckets(shown).map { it to st.part(it.span) } }; @Composable fun Bars(value: (Sums) -> Double, unit: Double = 1.0, format: (Double) -> String) { if (parts.size > 1) key(shown, who) { BarChart(unit, parts, value, format, cars.size > 1, open, unit > 1) } }
        val s = st.sums
        if (s.cost > 0) Compared(S.costs, money(s.cost), { it.cost }, if (st.unpaid > 0) tr(S.unpaid, st.unpaid) else null) { Bars({ it.cost.toDouble() }, 100.0) { money(it) } }
        s.price?.let { p -> Compared(S.price_paid, tr(S.per_liter, num(p, 3)), { it.price }, tr(S.mean_text)) { Lines(st::prices, { tr(S.per_liter, num(it, 3)) }, 2) } }
        s.per100?.let { u -> Compared(S.use, tr(S.per_100, num(u)), { it.per100 }, tr(S.mean_text)) { Lines(st::uses, { tr(S.per_100, num(it)) }, 1) } }
        if (s.km > 0) Compared(S.distance_driven, tr(S.km_n, thousands(s.km)), { it.km }, tr(S.km_text), st.early?.let { tr(S.km_early, thousands(it.km), date(it.start.day)) }) { Bars({ it.km.toDouble() }) { tr(S.km_n, thousands(it.roundToInt())) } }
        Compared(S.liters_filled, litres(s.liters), { it.liters }) { Bars({ it.liters }) { litres(it) } }
        Stations(st, cars.size > 1, open); Best(st, cars.size > 1)
    }
    edit?.let { (id, km) -> all.firstOrNull { it.id == id }?.let { v -> v.fills.firstOrNull { it.km == km }?.let { FillDialog(core, v, it) { edit = null } } } }
}
private fun litres(d: Double) = tr(S.liters_l, "%,.2f".format(loc, d))
private fun percent(n: Int) = tr(S.percent, if (n == 0) "±0" else "${if (n > 0) "+" else "−"}${abs(n)}")

/** Auswahl, die umbricht statt seitlich zu scrollen */
@Composable private fun <T> Chips(l: List<T>, on: T, label: (T) -> String, pick: (T) -> Unit) = FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) { l.forEach { x -> FilterChip(x == on, { pick(x) }, { Text(label(x), maxLines = 1, overflow = TextOverflow.Ellipsis) }, Modifier.semantics { role = Role.RadioButton }) } }

@Composable private fun DayButton(text: Int, day: Long, set: (Long) -> Unit) { var pick by rememberSaveable { mutableStateOf(false) }; OutlinedButton({ pick = true }) { Text(tr(text, date(LocalDate.ofEpochDay(day)))) }
    if (pick) { val now = LocalDate.now(BERLIN); val st = rememberDatePickerState(day * DAY, yearRange = 2000..now.year, selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= now.toEpochDay() * DAY })
        DatePickerDialog({ pick = false }, { TextButton({ st.selectedDateMillis?.let { set(Math.floorDiv(it, DAY)) }; pick = false }) { Text(tr(S.apply)) } }, dismissButton = { TextButton({ pick = false }) { Text(tr(S.cancel)) } }) { DatePicker(st, Modifier.verticalScroll(rememberScrollState())) } } }

@Composable private fun Small(t: String, modifier: Modifier = Modifier) = Text(t, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
@Composable private fun Card(title: Int, value: String, notes: List<String>, chart: @Composable () -> Unit) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.padding(16.dp)) {
    Column(Modifier.semantics(mergeDescendants = true) { heading() }) { Text(tr(title), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge); Text(value, style = MaterialTheme.typography.headlineSmallEmphasized) }
    notes.forEach { Small(it) }; chart() } }

/** Was angetippt ist: genauer Wert, zugehörige Tankfüllungen und Knöpfe zum Weiterblättern, auch für Vorlesehilfen */
@Composable private fun Detail(title: String, value: String, l: List<Tanked>, at: Int, n: Int, names: Boolean, open: (Tanked) -> Unit, go: (Int?) -> Unit) = Column(Modifier.padding(top = 12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) { Text(value, style = MaterialTheme.typography.titleMediumEmphasized); Small(title) }
        IconButton({ go(at - 1) }, enabled = at > 0, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_arrow_back, tr(S.previous)) }; IconButton({ go(at + 1) }, enabled = at < n - 1, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_arrow_back, tr(S.next), Modifier.rotate(180f)) }
        IconButton({ go(null) }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_close, tr(S.close)) } }
    Spacer(Modifier.height(4.dp)); key(at) { Fills(l, names, open) } }
@Composable private fun Fills(l: List<Tanked>, names: Boolean, open: (Tanked) -> Unit) { var limit by rememberSaveable { mutableIntStateOf(5) }; val n = if (l.size <= limit + 1) l.size else limit; val rows = n + if (n < l.size) 1 else 0; val color = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { l.take(n).forEachIndexed { i, x -> FillRow(x.car, x.fill, i, rows, color, name = names) { open(x) } }
        if (n < l.size) Segment(n, rows, onClick = { limit += 50 }, color = color) { Text(tr(S.more_n, min(50, l.size - n)), color = MaterialTheme.colorScheme.primary) } } }

/** Runde Werte für die Hilfslinien, höchstens vier Abschnitte */
internal fun ticks(low: Double, high: Double): List<Double> { val span = (high - low).takeIf { it > 0 } ?: (abs(high) / 10).coerceAtLeast(.01); val rough = span / 3; val p = 10.0.pow(floor(log10(rough))); val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * p >= rough * .999 } * p
    val a = floor(low / step + 1e-9); val b = max(ceil(high / step - 1e-9), a + 1); return (a.toLong()..b.toLong()).map { it * step } }
/** So viele Nachkommastellen, wie die Hilfslinien brauchen, wenigstens [least] */
internal fun digits(marks: List<Double>, least: Int = 0) = (least..4).firstOrNull { d -> val p = 10.0.pow(d); marks.all { abs(it * p - (it * p).roundToLong()) < 1e-6 * p } } ?: 4
private fun Bucket.title() = when (step) { Grain.WEEK -> if (span.days == 1L) date(span.from) else "${date(span.from)} – ${date(span.to)}"; Grain.MONTH -> month(YearMonth.from(span.from)); Grain.QUARTER -> tr(S.quarter_n, (span.from.monthValue + 2) / 3, span.from.year); Grain.YEAR -> span.from.year.toString() }
private fun Bucket.short() = when (step) { Grain.WEEK -> brief(span.from); Grain.MONTH -> span.from.format(DateTimeFormatter.ofPattern("LLL", loc)).trimEnd('.').take(3); Grain.QUARTER -> "${tr(S.quarter)}${(span.from.monthValue + 2) / 3}/${span.from.year % 100}"; Grain.YEAR -> span.from.year.toString() }
private fun brief(d: LocalDate) = d.format(DateTimeFormatter.ofPattern(if (point == ',') "d.M." else "d MMM", loc))

/** Beschriftung unter dem Diagramm: [at] = Lage von 0 bis 1; was sich überschnitte, entfällt */
@Composable private fun Below(l: List<Pair<Float, String>>, start: Dp) { val m = rememberTextMeasurer(); val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant); val t = remember(l, style) { l.map { (x, s) -> x to m.measure(s, style, softWrap = false) } }
    Canvas(Modifier.fillMaxWidth().padding(start = start, top = 4.dp).height(with(LocalDensity.current) { (t.maxOfOrNull { it.second.size.height } ?: 0).toDp() })) { var end = -1e9f; var free = size.width + 1; val gap = 6.dp.toPx()
        fun left(x: Float, w: Int) = (x * size.width - w / 2f).coerceIn(0f, max(0f, size.width - w))
        t.lastOrNull()?.takeIf { t.size > 1 }?.let { (x, r) -> free = left(x, r.size.width); drawText(r, topLeft = Offset(free, 0f)) } // das Ende steht immer da
        t.dropLast(if (t.size > 1) 1 else 0).forEach { (x, r) -> val a = left(x, r.size.width); if (a >= end + gap && a + r.size.width + gap <= free) { drawText(r, topLeft = Offset(a, 0f)); end = a + r.size.width } } } }

/** Hilfslinien mit Werten am linken Rand; [content] zeichnet in die Fläche rechts davon */
@Composable private fun Plot(marks: List<Double>, label: (Double) -> String, bottom: List<Pair<Float, String>>, content: @Composable BoxScope.() -> Unit) { val m = rememberTextMeasurer(); val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant); val line = MaterialTheme.colorScheme.outlineVariant
    val t = remember(marks, style) { marks.map { m.measure(label(it), style, softWrap = false) } }; val wide = with(LocalDensity.current) { t.maxOf { it.size.width }.toDp() + 8.dp }; val half = with(LocalDensity.current) { (t[0].size.height / 2).toDp() }
    Column(Modifier.padding(top = 16.dp)) { Box(Modifier.fillMaxWidth().padding(vertical = half).height(140.dp).drawBehind { marks.indices.forEach { i -> val y = size.height * (1 - i / (marks.size - 1f)); drawLine(line, Offset(wide.toPx(), y), Offset(size.width, y), 1.dp.toPx()); drawText(t[i], topLeft = Offset(wide.toPx() - 8.dp.toPx() - t[i].size.width, y - t[i].size.height / 2f)) } }.padding(start = wide), content = content)
        Below(bottom, wide) } }

@Composable private fun BarChart(/** Beträge sind in Cent gespeichert, die Achse zeigt Euro */ unit: Double, parts: List<Pair<Bucket, Stats>>, value: (Sums) -> Double, format: (Double) -> String, names: Boolean, open: (Tanked) -> Unit, costs: Boolean) { val cs = MaterialTheme.colorScheme; var on by rememberSaveable { mutableStateOf<Int?>(null) }; val v = remember(parts) { parts.map { value(it.second.sums) } }
    val marks = ticks(0.0, v.max() / unit); val top = marks.last() * unit
    val exact = digits(marks); Plot(marks, { "%,.${exact}f".format(loc, it) }, parts.mapIndexed { i, (b, _) -> (i + .5f) / parts.size to b.short() }) { Row(Modifier.fillMaxSize()) { v.forEachIndexed { i, x -> val spoken = "${parts[i].first.title()}: ${format(x)}"
        // Antippen lässt sich die ganze Spalte, nicht nur der Balken
        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { on = if (on == i) null else i }.semantics { contentDescription = spoken; selected = on == i }.padding(horizontal = 1.dp), Alignment.BottomCenter) {
            if (x > 0) Box(Modifier.widthIn(max = 24.dp).fillMaxWidth(.8f).fillMaxHeight((x / top).toFloat().coerceAtLeast(.015f)).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(if (on == null || on == i) cs.primary else lerp(cs.surfaceContainer, cs.primary, .35f))) } } } }
    val i = on?.takeIf { it in parts.indices }; if (i == null) Small(tr(S.tap_chart), Modifier.padding(top = 8.dp)) else Detail(parts[i].first.title() + if (costs && parts[i].second.unpaid > 0) " · ${tr(S.unpaid_n, parts[i].second.unpaid)}" else "", format(v[i]), parts[i].second.fills, i, parts.size, names, open) { on = it } }

@Composable private fun LineChart(l: List<Point>, span: Days, format: (Double) -> String, digits: Int, names: Boolean, open: (Tanked) -> Unit) { val cs = MaterialTheme.colorScheme; var on by rememberSaveable { mutableStateOf<Int?>(null) }
    val marks = ticks(l.minOf { it.value }, l.maxOf { it.value }); val low = marks.first(); val high = marks.last(); val days = max(1, span.days - 1).toFloat(); fun x(d: LocalDate) = ChronoUnit.DAYS.between(span.from, d) / days
    val i = on?.takeIf { it in l.indices }; val spoken = tr(S.chart_line, l.size, format(l.minOf { it.value }), format(l.maxOf { it.value }))
    val dates = (0..4).map { k -> span.from.plusDays((k * days / 4).roundToLong()) }.distinct().map { x(it) to if (span.days > 200) it.format(DateTimeFormatter.ofPattern("LLL yy", loc)) else brief(it) }
    val exact = digits(marks, digits); Plot(marks, { num(it, exact) }, dates) {
        val near = { px: Float, w: Int, pad: Float -> l.indices.minBy { abs(pad + x(l[it].day) * (w - 2 * pad) - px) } }
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = spoken; onClick { on = if (on == null) l.lastIndex else null; true } }
            .pointerInput(l, span) { detectTapGestures { p -> on = near(p.x, size.width, 6.dp.toPx()).let { if (it == on) null else it } } }.pointerInput(l, span) { detectHorizontalDragGestures { c, _ -> c.consume(); on = near(c.position.x, size.width, 6.dp.toPx()) } }) {
            val pad = 6.dp.toPx(); fun at(p: Point) = Offset(pad + x(p.day) * (size.width - 2 * pad), size.height * (1 - ((p.value - low) / (high - low)).toFloat()))
            i?.let { val c = at(l[it]); drawLine(cs.outline, Offset(c.x, 0f), Offset(c.x, size.height), 1.dp.toPx()) }
            drawPath(Path().apply { l.forEachIndexed { k, p -> at(p).let { if (k == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }, cs.primary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            fun dot(p: Point, r: Dp) { drawCircle(cs.surfaceContainer, r.toPx() + 2.dp.toPx(), at(p)); drawCircle(cs.primary, r.toPx(), at(p)) }
            if (l.size <= 26) l.forEach { dot(it, 4.dp) }; i?.let { dot(l[it], 6.dp) } } }
    if (i == null) Small(tr(S.tap_chart), Modifier.padding(top = 8.dp)) else Detail(date(l[i].day) + if (l[i].from.size > 1) " · ${tr(S.fills_together, l[i].from.size)}" else "", format(l[i].value), l[i].from, i, l.size, names, open) { on = it } }

/** Auswertung je Tankstelle; antippen zeigt die Tankfüllungen */
@Composable private fun Stations(st: Stats, names: Boolean, open: (Tanked) -> Unit) { val l = remember(st) { st.stations() }; if (l.all { it.name == null }) return; var every by rememberSaveable { mutableStateOf(false) }; var on by rememberSaveable(st) { mutableStateOf<Int?>(null) }; val shown = if (every || l.size <= 6) l.size else 5; val n = shown + if (shown < l.size) 1 else 0
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Section(tr(S.per_station))
        l.take(shown).forEachIndexed { i, v -> Segment(i, n, onClick = { on = if (on == i) null else i }) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(v.name ?: tr(S.station_unknown), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Small(listOfNotNull(tr(S.fills_n, v.fills.size), litres(v.sums.liters), v.sums.price?.let { tr(S.mean_price, tr(S.per_liter, num(it, 3))) }, v.fills.count { it.fill.cost == null }.takeIf { it > 0 && v.sums.cost > 0 }?.let { tr(S.unpaid_n, it) }).joinToString(" · ")); if (large() && v.sums.cost > 0) Text(money(v.sums.cost), style = MaterialTheme.typography.titleMedium) }; if (!large() && v.sums.cost > 0) Text(money(v.sums.cost), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium) }
            if (on == i) { Spacer(Modifier.height(8.dp)); Fills(v.fills, names, open) } } }
        if (shown < l.size) Segment(shown, n, onClick = { every = true }) { Text(tr(S.show_n, l.size), color = MaterialTheme.colorScheme.primary) } } }

/** Rekorde, bewusst unauffällig am Ende */
@Composable private fun Best(st: Stats, names: Boolean) { val r = remember(st) { st.records() }; if (!r.any) return
    fun about(c: Vehicle, d: LocalDate, place: String? = null) = listOfNotNull(date(d), place, c.name.takeIf { names }).joinToString(" · ")
    Column(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp)) { Section(tr(S.records), Modifier.offset(x = (-8).dp))
        @Composable fun Line(t: Int, value: String, sub: String) = Column(Modifier.semantics(mergeDescendants = true) {}) { Text("${tr(t)}: $value", style = MaterialTheme.typography.bodyMedium); Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        r.cheapest?.let { Line(S.rec_cheap, tr(S.per_liter, num(it.fill.price!!, 3)), about(it.car, it.fill.day, it.fill.name)) }; r.dearest?.let { Line(S.rec_dear, tr(S.per_liter, num(it.fill.price!!, 3)), about(it.car, it.fill.day, it.fill.name)) }
        r.lowest?.let { Line(S.rec_use, tr(S.per_100, num(it.value)), about(it.from[0].car, it.day)) }; r.longest?.let { (g, c) -> Line(S.rec_far, tr(S.km_n, thousands(g.km)), about(c, g.end.day)) } } }
