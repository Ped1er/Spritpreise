package de.local.spritpreise

import android.app.*
import android.content.*
import android.graphics.Typeface
import android.os.*

// Was vom Android-System abhängt; die App läuft ab Android 13 (API 33)

/** Sprachwahl: verwaltet das System, sie steht auch in den Systemeinstellungen der App */
object Language {
    private fun manager(c: Context) = c.getSystemService(LocaleManager::class.java)
    /** gewählte Sprache, leer = wie das System */
    fun chosen(c: Context): String = manager(c).applicationLocales.let { if (it.isEmpty) "" else it[0].language }
    fun choose(c: Context, tag: String) { manager(c).applicationLocales = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag) }
    /** Bis 1.11 verwaltete die App die Sprache vor Android 13 selbst: Wer seither das System aktualisiert hat, behält seine Wahl */
    fun migrate(c: Context) { val p = c.getSharedPreferences("sprache", Context.MODE_PRIVATE); val old = p.getString("wahl", "").orEmpty(); if (old.isEmpty()) return
        if (manager(c).applicationLocales.isEmpty) choose(c, old); p.edit().remove("wahl").apply() }
    /** geltende Sprachen, unabhängig davon, was im Hintergrund gerade eingestellt ist */
    fun list(c: Context): LocaleList = manager(c).let { m -> m.applicationLocales.takeIf { !it.isEmpty } ?: m.systemLocales }
}

fun mayNotify(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).let { it.areNotificationsEnabled() && it.getNotificationChannel("alarm")?.importance != NotificationManager.IMPORTANCE_NONE }

fun boldFont(): Typeface = Typeface.create(Typeface.DEFAULT, 700, false)

/** Ist das Hintergrundbild so hell, dass dunkle Schrift darauf besser lesbar ist? */
fun lightWallpaper(ctx: Context): Boolean = runCatching { WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.let { it.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0 } }.getOrNull() == true
fun onWallpaper(ctx: Context, f: () -> Unit) { runCatching { WallpaperManager.getInstance(ctx).addOnColorsChangedListener({ _, _ -> f() }, Handler(ctx.mainLooper)) } }

/** Fragt, ob die Kachel „Tankfüllung eintragen“ in die Schnelleinstellungen soll */
fun addTile(c: Context, done: (Int) -> Unit) = c.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(c, FillTile::class.java), de.local.spritpreise.core.tr(R.string.fill_add), android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_local_gas_station), c.mainExecutor) { done(it) }
