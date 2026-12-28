package de.local.spritpreise

import android.content.Context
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
import de.local.spritpreise.core.*
import de.local.spritpreise.data.Core
import de.local.spritpreise.ui.*

class WidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = PriceWidget() }
suspend fun refreshWidget(ctx: Context) = PriceWidget().updateAll(ctx)
class RefreshAction : ActionCallback { override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) = Refresh.once(context) }

class PriceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) { val core = context.core; provideContent { GlanceTheme { Body(core) } } }

    @Composable private fun Body(core: Core) {
        val c = GlanceTheme.colors; val fuel = core.data.settings.fuel; val t = System.currentTimeMillis(); val open = core.data.favs.associate { it.id to openInfo(it, core.data.hours[it.id], core.official[it.id], java.time.LocalDateTime.now(BERLIN), t).open }
        val favs = core.data.favs.sortedWith(compareBy({ it.price(fuel) == null }, { open[it.id] != true }, { it.price(fuel) }))
        Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(c.widgetBackground).cornerRadius(28.dp).padding(16.dp, 12.dp, 16.dp, 8.dp).clickable(actionStartActivity<MainActivity>())) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(fuel.label + if (core.demo) " · Demo" else "", style = TextStyle(c.primary, 14.sp, FontWeight.Bold))
                    favs.filter { it.at > 0 }.minOfOrNull { it.at }?.let { Text("Stand ${stamp(it)}", style = TextStyle(c.onSurfaceVariant, 12.sp)) }
                }
                Box(GlanceModifier.size(48.dp).cornerRadius(24.dp).clickable(actionRunCallback<RefreshAction>()).semantics { contentDescription = "Aktualisieren" }, Alignment.Center) {
                    Image(ImageProvider(R.drawable.ic_refresh), null, GlanceModifier.size(24.dp), colorFilter = ColorFilter.tint(c.primary)) }
            }
            if (favs.isEmpty()) Text("Markiere Tankstellen mit dem Stern, dann erscheinen sie hier.", GlanceModifier.padding(top = 8.dp), TextStyle(c.onSurfaceVariant, 14.sp))
            else LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) { items(favs, { it.id.hashCode().toLong() }) { s ->
                Row(GlanceModifier.fillMaxWidth().padding(vertical = 6.dp).clickable(actionStartActivity(android.content.Intent(LocalContext.current, MainActivity::class.java).setAction("station").setData(android.net.Uri.parse("station:${s.id}")).putExtra("station", s.id))), verticalAlignment = Alignment.CenterVertically) {
                    Column(GlanceModifier.defaultWeight()) { Text(core.data.name(s), style = TextStyle(c.onSurface, 15.sp, FontWeight.Medium), maxLines = 1); Text(if (open[s.id] == true) s.streetLine else "Geschlossen", style = TextStyle(c.onSurfaceVariant, 12.sp), maxLines = 1) }
                    Text(s.price(fuel)?.let { euro(it) } ?: "–", GlanceModifier.padding(start = 8.dp), TextStyle(if (open[s.id] == true) c.onSurface else c.onSurfaceVariant, 20.sp, FontWeight.Bold))
                } } }
        }
    }
}
