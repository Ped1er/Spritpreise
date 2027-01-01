package de.local.spritpreise.ui

import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.unit.*
import de.local.spritpreise.core.*
import kotlinx.coroutines.delay
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions

/** Farbpaare für günstig / mittel / teuer, unabhängig vom Hintergrundbild, weil sie eine feste Bedeutung haben */
class Levels(val bg: List<Color>, val fg: List<Color>)
private val LIGHT = Levels(listOf(0xFFB9EFC5, 0xFFFFE39A, 0xFFFFD3CC).map(::Color), listOf(0xFF06391B, 0xFF3B2A00, 0xFF5E1109).map(::Color))
private val DARK = Levels(listOf(0xFF1E5B34, 0xFF5E4700, 0xFF7A2A20).map(::Color), listOf(0xFFC6F6CF, 0xFFFFE6A6, 0xFFFFDAD4).map(::Color))
val LocalLevels = staticCompositionLocalOf { LIGHT }
val LocalDark = staticCompositionLocalOf { false }

@Composable fun AppTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    val ctx = LocalContext.current
    CompositionLocalProvider(LocalLevels provides if (dark) DARK else LIGHT, LocalDark provides dark) {
        MaterialExpressiveTheme(colorScheme = if (dark) dynamicDarkColorScheme(ctx) else gentle(dynamicLightColorScheme(ctx)), motionScheme = MotionScheme.expressive(), content = content)
    }
}

/** Einfarbige Systemfarben machen die Hauptfarbe im hellen Design schwarz: stattdessen Grautöne */
private fun gentle(s: ColorScheme) = if (s.primary.luminance() > .02f) s else s.copy(primary = s.secondary, onPrimary = s.onSecondary, primaryContainer = lerp(s.secondaryContainer, s.secondary, .25f), onPrimaryContainer = s.onSecondaryContainer)
/** Gefüllte Schaltflächen im hellen Design: heller Ton mit dunkler Schrift statt dunkler Fläche */
@Composable fun buttonColors() = if (LocalDark.current) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
@Composable fun toggleColors() = if (LocalDark.current) ToggleButtonDefaults.colors() else ToggleButtonDefaults.colors(checkedContainerColor = MaterialTheme.colorScheme.primaryContainer, checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer)

fun euro(p: Int) = "%d%s%03d".format(Locale.ROOT, p / 1000, point, p % 1000)
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
fun local(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(BERLIN)
fun stamp(ms: Long): String { val t = local(ms); return if (t.toLocalDate() == LocalDate.now(BERLIN)) t.format(TIME) else t.format(DateTimeFormatter.ofPattern(if (point == ',') "dd.MM. HH:mm" else "d MMM HH:mm", loc)) }
fun km(d: Double) = if (d < 1) "${(d * 1000 / 50).toInt() * 50} m" else "${num(d)} km"

/** Preis wie an der Preistafel mit hochgestellter 9; vorgelesen wird der volle Betrag. */
@Composable fun PriceText(p: Int?, style: TextStyle, color: Color = Color.Unspecified, modifier: Modifier = Modifier, /** nur vorgelesen */ note: String = "") {
    val t = if (p == null) AnnotatedString("–") else buildAnnotatedString { append("%d%s%02d".format(Locale.ROOT, p / 1000, point, p % 1000 / 10)); withStyle(SpanStyle(fontSize = style.fontSize * .6f, baselineShift = BaselineShift(.55f))) { append("${p % 10}") } }
    Text(t, modifier.semantics { contentDescription = if (p == null) tr(S.no_price) else tr(S.euros, euro(p)) + note }, color, style = style, maxLines = 1, softWrap = false)
}

/** Preisschild in der Farbe der Preisstufe, ohne Vergleich neutral */
@Composable fun PricePill(p: Int?, level: Int?) { val lv = LocalLevels.current; val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), color = level?.let { lv.bg[it] } ?: cs.surfaceContainerHighest, contentColor = level?.let { lv.fg[it] } ?: cs.onSurface) { PriceText(p, MaterialTheme.typography.titleLargeEmphasized.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(10.dp, 4.dp), note = level?.let { ", " + tr(listOf(S.level_low, S.level_mid, S.level_high)[it]) }.orEmpty()) } }

/** Sehr große Schrift: Nebeneinander passt dann nicht mehr alles */
@Composable fun large() = LocalDensity.current.fontScale >= 1.5f
/** Listenzeile mit Angaben, Preis und Schaltfläche; bei sehr großer Schrift steht der Preis unter den Angaben */
@Composable fun PriceRow(price: @Composable ColumnScope.() -> Unit, button: @Composable () -> Unit, text: @Composable ColumnScope.() -> Unit) { val large = large()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { text(); if (large) Column(Modifier.padding(top = 6.dp), content = price) }
        if (!large) { Spacer(Modifier.width(12.dp)); Column(horizontalAlignment = Alignment.End, content = price) }
        Box(Modifier.padding(start = 4.dp).offset(x = 8.dp)) { button() }
    } }

/** Inhalt eines Dialogs, der rollt, wenn der Platz nicht reicht (quer, große Schrift): `AlertDialog` schneidet sonst still ab */
@Composable fun Roll(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()), content = content)

/** Wenig Höhe, etwa quer gehaltene Smartphones */
@Composable fun low() = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480

/** Uhrzeit in Minuten seit Mitternacht wählen. Das Zifferblatt gibt es nur, wo es ganz hineinpasst: hochkant unter, quer neben den Ziffern.
 *  Sonst wird die Zeit eingetippt, denn Wischen würde auf einem abgeschnittenen Zifferblatt die Zeit verstellen statt zu rollen. */
@OptIn(ExperimentalMaterial3Api::class) @Composable fun ClockDialog(title: String, at: Int, onClose: () -> Unit, onPick: (Int) -> Unit) { val st = rememberTimePickerState(at / 60, at % 60, true)
    val c = androidx.compose.ui.platform.LocalConfiguration.current; val scale = LocalDensity.current.fontScale
    val tall = c.screenHeightDp >= 620 * scale.coerceIn(1f, 1.25f) && scale < 1.5f /* sonst überlappen die Ziffern */; val wide = !tall && c.screenWidthDp >= 600 && c.screenHeightDp >= 400 && scale < 1.3f; val typed = !tall && !wide
    // Getipptes übersteht das Drehen, auch halb fertig; neben dem Zifferblatt folgt es diesem
    fun two(n: Int) = TextFieldValue("%02d".format(java.util.Locale.ROOT, n))
    fun ok(v: TextFieldValue, max: Int) = v.text.toIntOrNull()?.takeIf { it in 0..max }
    val h = rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(two(st.hour)) }; val m = rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(two(st.minute)) }
    if (!typed) { val a = st.hour; val b = st.minute; LaunchedEffect(a, b) { h.value = two(a); m.value = two(b) } }
    val a = ok(h.value, 23); val b = ok(m.value, 59)
    AlertDialog(onClose, { TextButton({ onPick(st.hour * 60 + st.minute); onClose() }, enabled = !typed || a != null && b != null) { Text(tr(S.apply)) } },
        // Quer zählt jede Zeile: Die Überschrift steht dort neben den Knöpfen
        dismissButton = { Row(verticalAlignment = Alignment.CenterVertically) { if (wide) Text(title, Modifier.padding(end = 16.dp), MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium); TextButton(onClose) { Text(tr(S.cancel)) } } },
        title = if (tall) ({ Text(title) }) else null, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = !wide),
        text = { Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            if (typed) { Text(title, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium); TimeFields(h, m, a == null, b == null) { ok(h.value, 23)?.let { st.hour = it }; ok(m.value, 59)?.let { st.minute = it } } } else TimePicker(st, layoutType = if (wide) TimePickerLayoutType.Horizontal else TimePickerLayoutType.Vertical) } }) }

/** Stunde und Minute eintippen. [TimeInput] von Material 3 ersetzt die alte Zahl nicht verlässlich und macht aus ungültigen Eingaben still andere Zeiten. */
@Composable private fun TimeFields(h: MutableState<TextFieldValue>, m: MutableState<TextFieldValue>, badHour: Boolean, badMinute: Boolean, onChange: () -> Unit) {
    @Composable fun Part(v: MutableState<TextFieldValue>, label: Int, range: String, bad: Boolean, last: Boolean, modifier: Modifier) { val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }; val focus by src.collectIsFocusedAsState()
        LaunchedEffect(focus) { if (focus) { delay(80); v.value = v.value.copy(selection = androidx.compose.ui.text.TextRange(0, v.value.text.length)) } } // Tippen ersetzt die alte Zahl
        OutlinedTextField(v.value, { n -> if (n.text.length <= 2 && n.text.all(Char::isDigit)) { v.value = n; onChange() } }, modifier, label = { Text(tr(label), maxLines = 1) }, singleLine = true, isError = bad, supportingText = { Text(range) }, interactionSource = src,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = if (last) ImeAction.Done else ImeAction.Next)) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Part(h, S.hour, "0–23", badHour, false, Modifier.weight(1f)); Part(m, S.minute, "0–59", badMinute, true, Modifier.weight(1f)) } }

/** Zählt hoch, wenn eine Meldung oder ein Widget etwas öffnet */
val LocalOpened = compositionLocalOf { 0 }
/** Dann schließen sich Blätter und Dialoge, die sonst darüber lägen */
@Composable fun OnOpened(close: () -> Unit) { val n = LocalOpened.current; var seen by rememberSaveable { mutableIntStateOf(n) }; LaunchedEffect(n) { if (n != seen) { seen = n; close() } } }

/** Breite des Fensters */
@Composable fun windowWidth(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
/** Ab hier steht die Navigation links statt unten */
val WIDE = 600.dp; val RAIL = 80.dp
/** Seitenrand, der den Inhalt auf breiten Bildschirmen mittig und lesbar schmal hält */
@Composable fun side(least: Dp, rail: Boolean = true, most: Dp = 640.dp): Dp { val w = windowWidth(); return maxOf(least, (w - (if (rail && w >= WIDE) RAIL else 0.dp) - most) / 2) }

@Composable fun Ic(id: Int, desc: String? = null, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) = Icon(painterResource(id), desc, modifier, tint)

/** Verbundene Schaltflächengruppe (M3 Expressive) als Auswahl; [short] ersetzt [label], wenn der Platz selbst bei kleiner Schrift nicht reicht; ohne Kurzform stehen die Schaltflächen dann untereinander */
@Composable fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, desc: String = "", short: (T) -> String = label, onSelect: (T) -> Unit) {
    val density = LocalDensity.current; val min = if (density.fontScale > 1.3f) 8.sp else 11.sp; val style = MaterialTheme.typography.labelLarge; val measure = rememberTextMeasurer(); var width by remember { mutableIntStateOf(0) }
    val tight = width > 0 && with(density) { val each = width / options.size - 16.dp.roundToPx(); options.any { measure.measure(label(it), style.copy(fontSize = 11.sp), softWrap = false).size.width > each } }
    val stack = tight && options.all { short(it) == label(it) }; val group = modifier.onSizeChanged { width = it.width }.semantics { if (desc.isNotEmpty()) contentDescription = desc }.selectableGroup()
    val buttons: @Composable (Modifier) -> Unit = { each ->
        options.forEachIndexed { i, o ->
            ToggleButton(o == selected, { onSelect(o) }, each.semantics { role = Role.RadioButton }, colors = toggleColors(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                shapes = if (stack) ButtonGroupDefaults.connectedMiddleButtonShapes() else when (i) { 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes(); options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes(); else -> ButtonGroupDefaults.connectedMiddleButtonShapes() }) {
                Text(if (tight) short(o) else label(o), Modifier.semantics { if (tight) contentDescription = label(o) }, maxLines = 1, softWrap = false, style = style, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(min, 14.sp, .5.sp)) }
        }
    }
    if (stack) Column(group, Arrangement.spacedBy(4.dp)) { buttons(Modifier.fillMaxWidth()) } else Row(group, Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) { buttons(Modifier.weight(1f)) }
}

/** Form für Listen aus eng gesetzten Segmenten: außen stark, innen schwach gerundet */
fun segment(i: Int, n: Int): RoundedCornerShape { val a = if (i == 0) 24.dp else 6.dp; val b = if (i == n - 1) 24.dp else 6.dp; return RoundedCornerShape(a, a, b, b) }

@Composable fun Segment(i: Int, n: Int, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, color: Color = MaterialTheme.colorScheme.surfaceContainer, /** Schalterzustand für Vorlesehilfen */ on: Boolean? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().then(if (on == null) Modifier else Modifier.semantics { role = Role.Switch; toggleableState = androidx.compose.ui.state.ToggleableState(on) }); val body: @Composable () -> Unit = { Column(Modifier.padding(16.dp, 12.dp), content = content) }
    if (onClick == null) Surface(m, segment(i, n), color, content = body) else Surface(onClick, m, shape = segment(i, n), color = color, content = body)
}

@Composable fun Section(t: String, modifier: Modifier = Modifier) = Text(t, modifier.padding(start = 8.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }, MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmallEmphasized)

@Composable fun Pill(text: String, bg: Color, fg: Color, icon: Int? = null, modifier: Modifier = Modifier) = Surface(modifier, CircleShape, bg, fg) {
    Row(Modifier.padding(10.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) { if (icon != null) { Ic(icon, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }; Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium) } }

@Composable fun Stepper(label: String, value: String, minus: () -> Unit, plus: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(label); Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
    FilledTonalIconButton(minus, shapes = IconButtonDefaults.shapes()) { Text("−", Modifier.semantics { contentDescription = tr(S.decrease, label) }, style = MaterialTheme.typography.titleLarge) }
    Spacer(Modifier.width(4.dp))
    FilledTonalIconButton(plus, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_add, tr(S.increase, label)) }
}

/** aktuelle Zeit, in festem Takt aktualisiert */
@Composable fun ticking(ms: Long): Long { val life = androidx.lifecycle.compose.LocalLifecycleOwner.current // nach einer Pause sofort richtig
    val t by produceState(System.currentTimeMillis(), ms, life) { life.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (true) { value = System.currentTimeMillis(); delay(ms) } } }; return t }
/** Der Teil der Oberfläche verschwindet wirklich, nicht nur zum Drehen */
@Composable fun OnGone(f: () -> Unit) { val a = androidx.activity.compose.LocalActivity.current; val g by rememberUpdatedState(f); DisposableEffect(Unit) { onDispose { if (a?.isChangingConfigurations != true) g() } } }
typealias R = de.local.spritpreise.R.drawable
