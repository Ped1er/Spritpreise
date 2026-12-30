package de.local.spritpreise

import android.content.*
import android.content.pm.*
import android.graphics.*
import android.graphics.drawable.Icon
import de.local.spritpreise.core.*
import de.local.spritpreise.ui.shortcutIcon

const val SHORTCUT = "shortcut"
private var published: String? = null

/** Shortcuts am App-Symbol auf den gewählten Stand bringen; ohne Änderung geschieht nichts */
fun publishShortcuts(ctx: Context, d: AppData) {
    val l = Shortcut.chosen(d); val all = Shortcut.all(d, true); val state = l.joinToString("|") { it.key } + "||" + all.joinToString("|") { "${it.key}=${it.label}" }; if (state == published) return
    runCatching { val m = ctx.getSystemService(ShortcutManager::class.java)
        fun info(s: Shortcut, rank: Int) = ShortcutInfo.Builder(ctx, s.key).setShortLabel(s.label.ifBlank { "–" }).setLongLabel(s.label.ifBlank { "–" }).setRank(rank).setIcon(icon(ctx, shortcutIcon(s.kind)))
            .setIntent(Intent(ctx, MainActivity::class.java).setAction(SHORTCUT).putExtra("shortcut", s.key)).build()
        val top = l.take(m.maxShortcutCountPerActivity); var ok = m.setDynamicShortcuts(top.mapIndexed { i, s -> info(s, i) })
        // Angeheftete, die nicht mehr gewählt sind, behielten sonst den alten Namen
        val pinned = m.pinnedShortcuts.map { it.id }.toSet(); val rest = all.filter { it.key in pinned && top.none { t -> t.key == it.key } }; if (rest.isNotEmpty()) ok = m.updateShortcuts(rest.map { info(it, 0) }) && ok
        if (ok) published = state }
}

/** Weißes Symbol auf der Farbe des App-Symbols; der Startbildschirm schneidet die Form zu */
private fun icon(ctx: Context, id: Int): Icon { val n = (108 * ctx.resources.displayMetrics.density).toInt(); val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b)
    c.drawColor(ctx.getColor(R.color.launcher_bg)); ctx.getDrawable(id)!!.mutate().apply { setTint(Color.WHITE); val e = n * 32 / 108; setBounds(e, e, n - e, n - e); draw(c) }
    return Icon.createWithAdaptiveBitmap(b) }
