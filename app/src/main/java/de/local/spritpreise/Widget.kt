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

class WidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = PriceWidget() }
class PlaceWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = PlaceWidget()
    override fun onDeleted(context: Context, appWidgetIds: IntArray) { super.onDeleted(context, appWidgetIds); appWidgetIds.forEach { context.core.setWidget(it, null) } } }
suspend fun refreshWidget(ctx: Context) { PriceWidget().updateAll(ctx); PlaceWidget().updateAll(ctx) }
suspend fun hasWidget(ctx: Context) = GlanceAppWidgetManager(ctx).let { it.getGlanceIds(PriceWidget::class.java).isNotEmpty() || it.getGlanceIds(PlaceWidget::class.java).isNotEmpty() }
private val ONLY = ActionParameters.Key<String>("nur")
class RefreshAction : ActionCallback { override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) = Refresh.once(context, parameters[ONLY] ?: Core.FAVS) }

/** Zeile im Widget: Tankstelle, geöffnet?, Zusatz unter dem Namen */
private class Line(val s: Station, val open: Boolean, val sub: String)

/** Favoriten */
class PriceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) { val core = context.core; provideContent { GlanceTheme {
        val fuel = core.data.settings.fuel; val lines = lines(core, core.data.favs).sortedWith(compareBy({ it.s.price(fuel) == null }, { !it.open }, { it.s.price(fuel) }))
        Frame(core, fuel.label, core.data.favs.filter { it.at > 0 }.minOfOrNull { it.at }, Core.FAVS, lines, "Markiere Tankstellen mit dem Stern, dann erscheinen sie hier.") } } }
}

/** Günstigste geöffnete Tankstellen eines Orts, mit den Filtern der App */
class PlaceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) { val core = context.core; val nr = GlanceAppWidgetManager(context).getAppWidgetId(id); provideContent { GlanceTheme {
        val set = core.data.settings; val p = core.data.places.firstOrNull { it.id == core.widgets[nr] }; val c = p?.let { core.caches[it.id] }
        val lines = if (p == null || c == null) emptyList() else lines(core, c.stations).let { l -> val by = l.associateBy { it.s.id }
            arrange(l.map { Entry(it.s, distanceKm(p.lat, p.lng, it.s.lat, it.s.lng), it.open) }, set.copy(onlyOpen = true, sort = Sort.PRICE)).filter { it.s.price(set.fuel) != null }.take(20).map { e -> by[e.s.id]!!.let { Line(it.s, it.open, "${km(e.km)} · ${it.sub}") } } }
        Frame(core, if (p == null) "Kein Ort" else "${p.name} · ${set.fuel.short}", c?.at, p?.id, lines, if (p == null) "Halte das Widget gedrückt und wähle in seinen Einstellungen einen Ort." else if (c == null) "Noch keine Preise. Tippe auf Aktualisieren." else "Keine geöffnete Tankstelle mit Preis gefunden.") } } }
}

private fun lines(core: Core, l: List<Station>): List<Line> { val t = System.currentTimeMillis(); val now = java.time.LocalDateTime.now(BERLIN); val limit = core.data.settings.closingSoon
    return l.map { s -> val i = openInfo(s, core.data.hours[s.id], core.official[s.id], now, t)
        // Das Widget zeichnet sich nicht minütlich neu, daher Uhrzeit statt Restzeit
        Line(s, i.open, if (!i.open) "Geschlossen" else if (i.closing(now, limit) != null) "Schließt um ${clock(i.closes!!.hour * 60 + i.closes.minute)}" else s.streetLine) } }

/** [only]: was der Aktualisieren-Knopf lädt, null = ohne Knopf */
@Composable private fun Frame(core: Core, title: String, at: Long?, only: String?, lines: List<Line>, empty: String) {
    val back = core.data.settings.widgets; val fuel = core.data.settings.fuel; val ctx = LocalContext.current; val c = GlanceTheme.colors
    // Ohne Hintergrund entscheidet das Hintergrundbild über helle oder dunkle Schrift, wie beim Startbildschirm selbst
    val ink = when (back) { Backdrop.FULL -> null; Backdrop.TINT -> ColorProvider(Color.White); Backdrop.CLEAR -> ColorProvider(if (darkText(ctx)) Color.Black else Color.White) }
    val strong = ink ?: c.onSurface; val weak = ink ?: c.onSurfaceVariant; val accent = ink ?: c.primary
    val start = Intent(ctx, MainActivity::class.java).apply { if (only != null && only != Core.FAVS) { action = "place"; data = android.net.Uri.parse("place:$only"); putExtra("place", only) } }
    Column(GlanceModifier.fillMaxSize().appWidgetBackground().then(when (back) { Backdrop.FULL -> GlanceModifier.background(c.widgetBackground); Backdrop.TINT -> GlanceModifier.background(ColorProvider(Color.Black.copy(alpha = .55f))); Backdrop.CLEAR -> GlanceModifier }).cornerRadius(28.dp).padding(16.dp, 12.dp, 16.dp, 8.dp).clickable(actionStartActivity(start))) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Text(title + if (core.demo) " · Demo" else "", style = TextStyle(accent, 14.sp, FontWeight.Bold), maxLines = 1)
                if (at != null) Text("Stand ${stamp(at)}", style = TextStyle(weak, 12.sp))
            }
            if (only != null) Box(GlanceModifier.size(48.dp).cornerRadius(24.dp).clickable(actionRunCallback<RefreshAction>(actionParametersOf(ONLY to only))).semantics { contentDescription = "Aktualisieren" }, Alignment.Center) {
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

private fun darkText(ctx: Context) = runCatching { android.app.WallpaperManager.getInstance(ctx).getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)?.let { it.colorHints and android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0 } }.getOrNull() == true

/** Ortsauswahl beim Hinzufügen des Orts-Widgets und später über dessen Einstellungen */
class WidgetSetup : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); enableEdgeToEdge()
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID); val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, result); if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        setContent { AppTheme(core.data.settings.theme) { WidgetPlaces(core, core.widgets[id], { startActivity(Intent(this, MainActivity::class.java)); finish() }) { p ->
            core.setWidget(id, p.id); setResult(RESULT_OK, result); core.scope.launch { runCatching { refreshWidget(applicationContext) } }
            if (core.caches[p.id] == null && core.key.isNotBlank()) Refresh.once(this, p.id); finish() } } }
    }
}
