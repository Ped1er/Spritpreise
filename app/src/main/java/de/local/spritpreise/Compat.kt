package de.local.spritpreise

import android.app.*
import android.content.*
import android.content.res.*
import android.graphics.Typeface
import android.os.*
import androidx.annotation.ChecksSdkIntAtLeast

// Unterschiede zwischen den Android-Versionen, die App läuft ab Android 8.0 (API 26)

/** Ab Android 12 liefert das System Farben passend zum Hintergrundbild, davor gilt die eigene Palette */
@get:ChecksSdkIntAtLeast(api = 31) val systemColors get() = Build.VERSION.SDK_INT >= 31

/** Sprachwahl: Ab Android 13 verwaltet sie das System, davor die App selbst */
object Language {
    private fun prefs(c: Context) = c.getSharedPreferences("sprache", Context.MODE_PRIVATE)
    /** gewählte Sprache, leer = wie das System */
    fun chosen(c: Context): String = if (Build.VERSION.SDK_INT >= 33) c.getSystemService(LocaleManager::class.java).applicationLocales.let { if (it.isEmpty) "" else it[0].language } else prefs(c).getString("wahl", "").orEmpty()
    fun choose(a: Activity, tag: String) { val l = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        if (Build.VERSION.SDK_INT >= 33) a.getSystemService(LocaleManager::class.java).applicationLocales = l else { prefs(a).edit().putString("wahl", tag).apply(); (a.application as App).relabel(); a.recreate() } }
    /** Nach einem Systemupdate auf Android 13 die bisherige Wahl an das System übergeben */
    fun migrate(c: Context) { val old = prefs(c).getString("wahl", "").orEmpty(); if (Build.VERSION.SDK_INT < 33 || old.isEmpty()) return
        c.getSystemService(LocaleManager::class.java).let { if (it.applicationLocales.isEmpty) it.applicationLocales = LocaleList.forLanguageTags(old) }; prefs(c).edit().remove("wahl").apply() }
    /** geltende Sprachen, unabhängig davon, was im Hintergrund gerade eingestellt ist */
    fun list(c: Context): LocaleList = if (Build.VERSION.SDK_INT >= 33) c.getSystemService(LocaleManager::class.java).let { m -> m.applicationLocales.takeIf { !it.isEmpty } ?: m.systemLocales }
        else chosen(c).let { if (it.isEmpty()) Resources.getSystem().configuration.locales else LocaleList.forLanguageTags(it) }
    /** Fenster vor Android 13 auf die gewählte Sprache stellen, z. B. für den Kalender; gehört in attachBaseContext */
    fun apply(a: Activity) { if (Build.VERSION.SDK_INT < 33 && chosen(a).isNotEmpty()) a.applyOverrideConfiguration(Configuration().apply { fontScale = 0f; setLocales(list(a)) }) }
}

fun mayNotify(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).let { it.areNotificationsEnabled() && it.getNotificationChannel("alarm")?.importance != NotificationManager.IMPORTANCE_NONE }

fun boldFont(): Typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 700, false) else Typeface.DEFAULT_BOLD

/** Ist das Hintergrundbild so hell, dass dunkle Schrift darauf besser lesbar ist? */
fun lightWallpaper(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 27 && runCatching { WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.let {
    if (Build.VERSION.SDK_INT >= 31) it.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0 else it.primaryColor.luminance() > .6f } }.getOrNull() == true
fun onWallpaper(ctx: Context, f: () -> Unit) { if (Build.VERSION.SDK_INT >= 27) runCatching { WallpaperManager.getInstance(ctx).addOnColorsChangedListener({ _, _ -> f() }, Handler(ctx.mainLooper)) } }

/** Fragt, ob die Kachel „Tankfüllung eintragen“ in die Schnelleinstellungen soll */
@androidx.annotation.RequiresApi(33) fun addTile(c: Context, done: (Int) -> Unit) = c.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(c, FillTile::class.java), de.local.spritpreise.core.tr(R.string.fill_add), android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_local_gas_station), c.mainExecutor) { done(it) }
