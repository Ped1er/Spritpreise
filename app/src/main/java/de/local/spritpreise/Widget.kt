package de.local.spritpreise

import android.appwidget.AppWidgetManager
import android.content.*
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.*
import androidx.glance.*
import androidx.glance.action.*
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.*
import androidx.glance.appwidget.lazy.*
import androidx.glance.layout.*
import androidx.glance.semantics.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import androidx.compose.ui.graphics.Color
import de.local.spritpreise.core.*
import de.local.spritpreise.data.Core
import de.local.spritpreise.ui.*
import kotlinx.coroutines.launch

/** Entfernte Widgets vergessen auch ihre Auswahl */
abstract class Receiver : GlanceAppWidgetReceiver() { override fun onDeleted(context: Context, appWidgetIds: IntArray) { super.onDeleted(context, appWidgetIds); appWidgetIds.forEach { context.core.setWidget(it, null, null) } } }
class WidgetReceiver : Receiver() { override val glanceAppWidget = PriceWidget() }
class PlaceWidgetReceiver : Receiver() { override val glanceAppWidget = PlaceWidget() }
suspend fun refreshWidget(ctx: Context) { PriceWidget().updateAll(ctx); PlaceWidget().updateAll(ctx) }
suspend fun hasWidget(ctx: Context) = GlanceAppWidgetManager(ctx).let { it.getGlanceIds(PriceWidget::class.java).isNotEmpty() || it.getGlanceIds(PlaceWidget::class.java).isNotEmpty() }
private val ONLY = ActionParameters.Key<String>("nur")
class RefreshAction : ActionCallback { override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) = Refresh.once(context, parameters[ONLY] ?: Core.FAVS) }

@Composable private fun widgetColors() = if (systemColors) GlanceTheme.colors else BRAND
private val BRAND = androidx.glance.material3.ColorProviders(BRAND_LIGHT, BRAND_DARK)

/** Zeile im Widget: Tankstelle, geöffnet?, Zusatz unter dem Namen */
private class Line(val s: Station, val open: Boolean, val sub: String)

/** Favoriten */
class PriceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) { val core = context.core; val nr = GlanceAppWidgetManager(context).getAppWidgetId(id); provideContent { GlanceTheme(widgetColors()) {
        val fuel = core.widgetFuels[nr] ?: core.data.fuel; val lines = lines(core, core.data.favs).sortedWith(compareBy({ it.s.price(fuel) == null }, { !it.open }, { it.s.price(fuel) }))
        Frame(core, fuel, fuel.label, core.data.favs.filter { it.at > 0 }.minOfOrNull { it.at }, Core.FAVS, lines, tr(S.widget_no_favs)) } } }
}

/** Günstigste geöffnete Tankstellen eines Orts, mit Markenfilter und ausgeblendeten Tankstellen der App */
class PlaceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) { val core = context.core; val nr = GlanceAppWidgetManager(context).getAppWidgetId(id); provideContent { GlanceTheme(widgetColors()) {
        val set = core.data.settings.copy(fuel = core.widgetFuels[nr] ?: core.data.fuel); val p = core.data.places.firstOrNull { it.id == core.widgets[nr] }; val c = p?.let { core.caches[it.id] }
        val lines = if (p == null || c == null) emptyList() else lines(core, c.stations.filter { !core.data.hides(it.id) }).let { l -> val by = l.associateBy { it.s.id }
            arrange(l.map { Entry(it.s, distanceKm(p.lat, p.lng, it.s.lat, it.s.lng), it.open) }, set.copy(onlyOpen = true, sort = Sort.PRICE)).filter { it.s.price(set.fuel) != null }.take(20).map { e -> by[e.s.id]!!.let { Line(it.s, it.open, "${km(e.km)} · ${it.sub}") } } }
        Frame(core, set.fuel, if (p == null) tr(S.widget_no_place) else "${p.name} · ${set.fuel.short}", c?.at, p?.id, lines, if (p == null) tr(S.widget_pick_place) else if (c == null) tr(S.widget_no_prices) else tr(S.widget_none_open), nr.takeIf { p == null }) } } }
}

private fun lines(core: Core, l: List<Station>): List<Line> { val t = System.currentTimeMillis(); val now = java.time.LocalDateTime.now(BERLIN); val limit = core.data.settings.closingSoon
    return l.map { s -> val i = openInfo(s, core.data.hours[s.id], core.official[s.id], now, t)
        // Das Widget zeichnet sich nicht minütlich neu, daher Uhrzeit statt Restzeit
        Line(s, i.open, if (!i.open) tr(S.closed) else if (i.closing(now, limit) != null) tr(S.closes_at, clock(i.closes!!.hour * 60 + i.closes.minute)) else s.streetLine) } }

/** [only]: was der Aktualisieren-Knopf lädt, null = ohne Knopf */
@Composable private fun Frame(core: Core, fuel: Fuel, title: String, at: Long?, only: String?, lines: List<Line>, empty: String, /** Widget ohne gültigen Ort: Tippen öffnet dessen Einrichtung */ setup: Int? = null) {
    val back = core.data.settings.widgets; val ctx = LocalContext.current; val c = GlanceTheme.colors
    // Ohne Hintergrund entscheidet das Hintergrundbild über helle oder dunkle Schrift, wie beim Startbildschirm selbst
    val ink = when (back) { Backdrop.FULL -> null; Backdrop.TINT -> ColorProvider(Color.White); Backdrop.CLEAR -> ColorProvider(if (lightWallpaper(ctx)) Color.Black else Color.White) }
    val strong = ink ?: c.onSurface; val weak = ink ?: c.onSurfaceVariant; val accent = ink ?: c.primary
    val start = if (setup != null) Intent(ctx, WidgetSetup::class.java).setData(android.net.Uri.parse("widget:$setup")).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, setup) else Intent(ctx, MainActivity::class.java).apply { if (only != null && only != Core.FAVS) { action = "place"; data = android.net.Uri.parse("place:$only"); putExtra("place", only) } }
    // Runde Ecken kennen Widgets erst ab Android 12, davor zeichnet sie eine eingefärbte Form
    fun fill(p: ColorProvider) = if (systemColors) GlanceModifier.background(p) else GlanceModifier.background(ImageProvider(R.drawable.widget_back), colorFilter = ColorFilter.tint(p))
    Column(GlanceModifier.fillMaxSize().appWidgetBackground().then(when (back) { Backdrop.FULL -> fill(c.widgetBackground); Backdrop.TINT -> if (systemColors) GlanceModifier.background(ColorProvider(Color.Black.copy(alpha = .55f))) else GlanceModifier.background(ImageProvider(R.drawable.widget_back), alpha = .55f, colorFilter = ColorFilter.tint(ColorProvider(Color.Black))); Backdrop.CLEAR -> GlanceModifier }).cornerRadius(28.dp).padding(16.dp, 12.dp, 16.dp, 8.dp).clickable(actionStartActivity(start))) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Text(title + if (core.demo) " · Demo" else "", style = TextStyle(accent, 14.sp, FontWeight.Bold), maxLines = 1)
                if (at != null) Text(tr(S.as_of, stamp(at)), style = TextStyle(weak, 12.sp))
            }
            if (only != null) Box(GlanceModifier.size(48.dp).cornerRadius(24.dp).clickable(actionRunCallback<RefreshAction>(actionParametersOf(ONLY to only))).semantics { contentDescription = tr(S.refresh) }, Alignment.Center) {
                Image(ImageProvider(R.drawable.ic_refresh), null, GlanceModifier.size(24.dp), colorFilter = ColorFilter.tint(accent)) }
        }
        if (lines.isEmpty()) Text(empty, GlanceModifier.padding(top = 8.dp), TextStyle(weak, 14.sp))
        else LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) { items(lines, { it.s.id.hashCode().toLong() }) { l -> val s = l.s
            Row(GlanceModifier.fillMaxWidth().padding(vertical = 6.dp).clickable(actionStartActivity(Intent(ctx, MainActivity::class.java).setAction("station").setData(android.net.Uri.parse("station:${s.id}")).putExtra("station", s.id))), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) { Text(core.data.name(s), style = TextStyle(strong, 15.sp, FontWeight.Medium), maxLines = 1); Text(l.sub, style = TextStyle(weak, 12.sp), maxLines = 1) }
                Text(s.price(fuel)?.let { euro(it) } ?: "–", GlanceModifier.padding(start = 8.dp), TextStyle(if (l.open) strong else weak, 20.sp, FontWeight.Bold))
            } } }
    }
}

/** Auswahl von Kraftstoff und Ort beim Hinzufügen eines Widgets und später über dessen Einstellungen */
class WidgetSetup : ComponentActivity() {
    override fun attachBaseContext(c: Context) { super.attachBaseContext(c); Language.apply(this) }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); (application as App).relabel(); val dark = when (core.data.settings.theme) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; else -> resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES }; SystemBarStyle.auto(0, 0) { dark }.let { enableEdgeToEdge(it, it) }
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID); val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, result); if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val place = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className == PlaceWidgetReceiver::class.java.name
        setContent { AppTheme(core.data.settings.theme) { WidgetOptions(core, place, core.widgets[id], core.widgetFuels[id], { startActivity(Intent(this, MainActivity::class.java)); finish() }) { p, fuel ->
            core.setWidget(id, p, fuel); setResult(RESULT_OK, result); core.scope.launch { runCatching { refreshWidget(applicationContext) } }
            if (p != null && core.caches[p] == null && core.key.isNotBlank()) Refresh.once(this, p); finish() } } }
    }
}
