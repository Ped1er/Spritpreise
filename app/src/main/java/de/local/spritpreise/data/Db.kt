package de.local.spritpreise.data

import android.content.Context
import android.database.sqlite.*
import de.local.spritpreise.core.*

/** Preisverlauf: eine Zeile je Zeitraum mit unveränderten Preisen (t0 = zuerst, t1 = zuletzt gesehen); 0 = kein Preis */
class Db(ctx: Context) : SQLiteOpenHelper(ctx, "verlauf.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) = db.execSQL("CREATE TABLE obs(station TEXT NOT NULL, t0 INTEGER NOT NULL, t1 INTEGER NOT NULL, e5 INTEGER NOT NULL, e10 INTEGER NOT NULL, diesel INTEGER NOT NULL, PRIMARY KEY(station, t0)) WITHOUT ROWID")
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}

    @Synchronized fun record(list: List<Station>) {
        val db = writableDatabase; db.beginTransaction()
        try {
            for (s in list) {
                // Geschlossen wird als 0 vermerkt, sonst gälte der letzte Preis über Nacht weiter
                val v = if (s.isOpen) intArrayOf(s.e5 ?: 0, s.e10 ?: 0, s.diesel ?: 0) else IntArray(3)
                val last = db.rawQuery("SELECT t0,t1,e5,e10,diesel FROM obs WHERE station=? ORDER BY t0 DESC LIMIT 1", arrayOf(s.id)).use { c -> if (c.moveToFirst()) LongArray(5) { c.getLong(it) } else null }
                if (last != null && s.at <= last[1] || last == null && v.all { it == 0 }) continue
                if (last != null && s.at - last[1] <= HOLD && (0..2).all { last[2 + it].toInt() == v[it] })
                    db.execSQL("UPDATE obs SET t1=? WHERE station=? AND t0=?", arrayOf<Any>(s.at, s.id, last[0]))
                else db.execSQL("INSERT OR REPLACE INTO obs VALUES(?,?,?,?,?,?)", arrayOf<Any>(s.id, s.at, s.at, v[0], v[1], v[2]))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    @Synchronized fun load(id: String, fuel: Fuel, from: Long): List<Obs> {
        val col = when (fuel) { Fuel.E5 -> "e5"; Fuel.E10 -> "e10"; Fuel.DIESEL -> "diesel" }
        return readableDatabase.rawQuery("SELECT t0,t1,$col FROM obs WHERE station=? AND t1>=? ORDER BY t0", arrayOf(id, (from - HOLD).toString())).use { c ->
            buildList { while (c.moveToNext()) add(Obs(c.getLong(0), c.getLong(1), c.getInt(2))) } }
    }

    /** Favoriten zwei Jahre, alles andere 90 Tage */
    @Synchronized fun prune(favs: Collection<String>, now: Long) {
        writableDatabase.delete("obs", "t1<?", arrayOf((now - 730 * DAY).toString()))
        val marks = favs.joinToString(",") { "?" }
        writableDatabase.delete("obs", "t1<? AND station NOT IN ($marks)", arrayOf((now - 90 * DAY).toString(), *favs.toTypedArray()))
    }
    @Synchronized fun clear() { writableDatabase.delete("obs", null, null) }

    @Synchronized fun export(favs: Collection<String>): List<List<String>> = if (favs.isEmpty()) emptyList() else readableDatabase.rawQuery("SELECT * FROM obs WHERE station IN (${favs.joinToString(",") { "?" }}) ORDER BY station,t0", favs.toTypedArray()).use { c ->
        buildList { while (c.moveToNext()) add(List(6) { c.getString(it) }) } }
    @Synchronized fun import(rows: List<List<String>>) {
        val db = writableDatabase; db.beginTransaction()
        try { rows.forEach { r -> require(r.size == 6 && r[1].toLong() in 1..r[2].toLong() && r[2].toLong() <= System.currentTimeMillis() && r.drop(3).all { it.toInt() in 0..9999 }); db.execSQL("INSERT OR IGNORE INTO obs VALUES(?,?,?,?,?,?)", arrayOf<Any>(r[0], r[1].toLong(), r[2].toLong(), r[3].toInt(), r[4].toInt(), r[5].toInt())) }; db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
}
