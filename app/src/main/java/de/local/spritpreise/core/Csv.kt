package de.local.spritpreise.core

import java.time.*

/** Tankbuch eines Fahrzeugs als CSV-Datei: Semikolon und UTF-8 mit Kennung, damit Excel und LibreOffice sie ohne Nachfragen öffnen */
object Csv {
    /** Eintrag aus der Datei, der nicht übernommen werden kann */
    class Bad(val line: Int, val reason: String)
    /** [old] bleibt, [new] steht in der Datei */
    class Differs(val old: Fill, val new: Fill)
    /** [twins]: anderer Kilometerstand, aber Datum, Menge und Betrag wie ein vorhandener Eintrag */
    class Import(val vehicle: Vehicle, val new: Int, val same: Int, val differs: List<Differs>, val twins: List<Fill>, val bad: List<Bad>)

    private val COLUMNS = listOf(S.csv_date, S.csv_km, S.csv_liters, S.csv_cost, S.csv_price, S.csv_station, S.csv_gap, S.csv_id, S.csv_note)
    /** Spalten in beiden Sprachen, unabhängig von der eingestellten */
    private val NAMES = listOf(listOf("datum", "date"), listOf("kilometerstand", "odometer", "km"), listOf("liter", "litres", "liters"), listOf("betrag", "amount"), listOf("preis pro liter", "price per litre"), listOf("tankstelle", "station"), listOf("davor vergessen", "missed before"), listOf("tankstellen-id", "station id"), listOf("notiz", "note"))
    /** Umbrüche in einer Notiz würden beim Import wie neue Zeilen aussehen */
    private val LINES = Regex("""\s*[\r\n]+\s*""")
    private val YES = setOf("ja", "yes", "x", "1", "true"); /** ausdrücklich verneint: Rückfrage schon beantwortet */ private val NO = setOf("nein", "no")

    fun export(v: Vehicle): String { fun n(d: Double, digits: Int) = "%.${digits}f".format(java.util.Locale.ROOT, d).replace('.', point)
        return "\uFEFF" + (listOf(COLUMNS.map { tr(it) }) + v.fills.map { f -> listOf(f.day.toString(), f.km.toString(), n(f.liters, 2), f.cost?.let { n(it / 100.0, 2) }.orEmpty(), f.price?.let { n(it, 3) }.orEmpty(), f.name.orEmpty(), if (f.gap) tr(S.csv_yes) else if (f.sure) tr(S.csv_no) else "", f.station.orEmpty(), f.note.orEmpty().replace(LINES, " ")) })
            .joinToString("\r\n", postfix = "\r\n") { l -> l.joinToString(";") { cell(it) } } }
    /** Beginnt ein Name wie eine Formel, würde ihn die Tabelle ausführen: Ein Hochkomma davor verhindert das */
    private fun cell(t: String): String { val s = if (t.isNotEmpty() && t[0] in "=+-@\t\r'") "'$t" else t; return if (s.any { it in ";\"\r\n" }) "\"${s.replace("\"", "\"\"")}\"" else s }

    fun decode(b: ByteArray): String = try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString() } catch (_: java.nio.charset.CharacterCodingException) { String(b, charset("windows-1252")) }.removePrefix("\uFEFF")

    /** Beginn eines weiteren Eintrags: Steht er mitten in einem Feld, fehlt davor ein Anführungszeichen */
    private val NEXT = Regex(""" *"?\d{1,4}[-./]\d{1,2}[-./]\d{1,4}[^;\t,\r\n]{0,12}[;\t,]""")
    /** Zeilen mit ihrer Nummer in der Datei, null = Anführungszeichen ohne passendes Ende, danach geht es mit der nächsten Zeile weiter; Anführungszeichen dürfen Trennzeichen und Umbrüche enthalten */
    private fun rows(t: String, sep: Char): List<Pair<Int, List<String>?>> { val out = mutableListOf<Pair<Int, List<String>?>>(); var row = mutableListOf<String>(); val c = StringBuilder(); var quoted = false; var closed = false; var line = 1; var begin = 1; var from = 0; var i = 0
        fun end() { closed = false; row += c.toString(); c.clear(); if (row.any { it.isNotBlank() }) out += begin to row; row = mutableListOf() }
        fun broken() { out += begin to null; row = mutableListOf(); c.clear(); quoted = false; closed = false; i = from; while (i < t.length && t[i] != '\n' && t[i] != '\r') i++; if (t.startsWith("\r\n", i)) i++; i++; from = i; line = ++begin }
        while (true) { if (i >= t.length) { if (!quoted) break; broken(); continue }; val x = t[i]
            if (quoted) { if (x == '"') { if (t.getOrNull(i + 1) == '"') { c.append('"'); i++ } else { quoted = false; closed = true } } else { if (x == '\n' || x == '\r' && t.getOrNull(i + 1) != '\n') { if (line - begin >= 20 || NEXT.matchesAt(t, i + 1)) { broken(); continue }; line++ }; c.append(x) } }
            else when { x == '"' && c.isBlank() -> { if (closed) { broken(); continue }; c.clear(); quoted = true }; x == sep -> { closed = false; row += c.toString(); c.clear() }
                x == '\n' || x == '\r' -> { if (x == '\r' && t.getOrNull(i + 1) == '\n') i++; end(); line++; begin = line; from = i + 1 }; closed && !x.isWhitespace() -> { broken(); continue }; else -> c.append(x) }
            i++ }
        end(); return out }

    /** Zahl mit Komma oder Punkt; kommen beide vor, trennt das hintere die Nachkommastellen */
    private fun amount(t: String): Double? { val s = t.filter { !it.isWhitespace() && it != '\u00A0' && it != '\u202F' }.lowercase().removeSuffix("/l").removeSuffix("€").removeSuffix("eur").removeSuffix("l"); val a = s.lastIndexOf(','); val b = s.lastIndexOf('.')
        return number(if (a >= 0 && b >= 0) s.replace(if (a > b) "." else ",", "") else s) }
    private val DOTS = Regex("""(\d{1,2})([./])(\d{1,2})[./](\d{4}|\d{2})""")
    private fun day(t: String) = t.trim().substringBefore(' ').substringBefore('T')
    /** [monthFirst]: Reihenfolge bei Schrägstrichen, null = in der Datei nicht erkennbar, dann wird nicht geraten */
    private fun date(t: String, monthFirst: Boolean?): LocalDate? = runCatching { val s = day(t); DOTS.matchEntire(s)?.destructured?.let { (a, sign, b, y) -> val us = sign == "/" && (monthFirst ?: return null)
        LocalDate.of(y.toInt().let { if (it < 100) 2000 + it else it }, (if (us) a else b).toInt(), (if (us) b else a).toInt()) } ?: LocalDate.parse(s) }.getOrNull()
    /** Nur ganze Zahlen, auch mit Tausenderzeichen und Nachkommastellen; keine Schreibweise wie 1,25E+05 */
    private val KM = Regex("""\d+([.,]\d{1,2})?|\d{1,3}([.,]\d{3})+([.,]\d{1,2})?""")
    private fun km(t: String) = t.filter { !it.isWhitespace() && it !in "'’" }.removeSuffix("km").takeIf(KM::matches)?.let(::odometer)
    /** Die meisten Einträge, bei denen Datum und Kilometerstand zusammen steigen: So fällt der eine Tippfehler heraus und nicht alles andere */
    private fun rising(l: List<Pair<Int, Fill>>): Set<Int> { val ends = mutableListOf<Int>(); val prev = IntArray(l.size) { -1 }
        for (i in l.indices) { var a = 0; var b = ends.size; while (a < b) { val m = (a + b) / 2; if (l[ends[m]].second.day <= l[i].second.day) a = m + 1 else b = m }; if (a > 0) prev[i] = ends[a - 1]; if (a == ends.size) ends += i else ends[a] = i }
        val out = HashSet<Int>(); var k = ends.lastOrNull() ?: -1; while (k >= 0) { out += k; k = prev[k] }; return out }

    /** Was ein Import in [v] ändern würde; null, wenn die Spalten Datum, Kilometerstand und Liter fehlen. Vorhandene Einträge bleiben immer unverändert. */
    fun read(file: String, v: Vehicle, twins: Boolean = false, today: LocalDate = LocalDate.now(BERLIN)): Import? {
        val text = file.removePrefix("\uFEFF"); val sep = text.lineSequence().firstOrNull { it.isNotBlank() }?.let { h -> ";\t,".maxBy { c -> h.count { it == c } } } ?: return null
        val rows = rows(text, sep); val head = rows.firstOrNull()?.second?.map { it.trim().lowercase() } ?: return null; val at = NAMES.map { n -> head.indexOfFirst { it in n } }
        if (at.take(3).any { it < 0 }) return null
        val bad = mutableListOf<Bad>(); val good = mutableListOf<Pair<Int, Fill>>()
        val slashes = rows.drop(1).mapNotNull { (_, r) -> DOTS.matchEntire(day(r?.getOrNull(at[0]).orEmpty()))?.groupValues?.takeIf { it[2] == "/" } }; val monthFirst = if (slashes.any { it[3].toInt() > 12 }) true else if (slashes.any { it[1].toInt() > 12 }) false else null
        for ((line, r) in rows.drop(1)) { if (r == null) { bad += Bad(line, tr(S.csv_bad_quote)); continue }
            fun cell(i: Int) = r.getOrNull(at[i]).orEmpty().trim().let { if (it.length > 1 && it[0] == '\'' && it[1] in "=+-@\t\r'") it.drop(1) else it }
            val d = date(cell(0), monthFirst); val km = km(cell(1)); val l = if (cell(2).isEmpty()) 0.0 else amount(cell(2)); val price = amount(cell(4))
            val c = if (cell(3).isEmpty()) (if (price != null && l != null && l > 0) price * l else null) else amount(cell(3)) ?: -1.0
            val why = when { d == null || d > today || d.year < 2000 -> S.csv_bad_date; km == null -> S.csv_bad_km; l == null || l < 0 || l > MAX_FILL -> S.car_problem_liters; c != null && c !in .0..10_000.0 -> S.fill_price_bad; c == null && price == null && cell(4).any { it.isLetterOrDigit() } -> S.fill_unit_bad; else -> 0 }
            if (why != 0) { bad += Bad(line, tr(why)); continue }
            good += line to Fill(noon(d!!, today), km!!, Math.round(l!! * 100) / 100.0, c?.let { Math.round(it * 100).toInt() }?.takeIf { it > 0 }, cell(6).lowercase() in YES, cell(7).take(60).ifEmpty { null }, cell(5).take(80).ifEmpty { null }, cell(6).lowercase() in NO, cell(8).replace(LINES, " ").take(MAX_NOTE).ifEmpty { null }) }
        var out = v; var new = 0; var same = 0; val differs = mutableListOf<Differs>(); val alike = mutableListOf<Fill>()
        val sorted = good.sortedWith(compareBy({ it.second.km }, { it.second.day })); val fits = rising(sorted)
        for ((n, x) in sorted.withIndex()) { val (line, f0) = x; if (n !in fits && v.fills.none { it.km == f0.km }) { bad += Bad(line, tr(S.fill_order)); continue }
            val old = out.fills.firstOrNull { it.km == f0.km }
            if (old != null) { if (old.day == f0.day && kotlin.math.abs(old.liters - f0.liters) < .006 && old.cost == f0.cost && (f0.note == null || f0.note == old.note?.replace(LINES, " ")?.trim())) same++ else differs += Differs(old, f0); continue }
            if (!twins && f0.liters > 0 && f0.cost != null && out.fills.any { it.day == f0.day && kotlin.math.abs(it.liters - f0.liters) < .006 && it.cost == f0.cost }) { alike += f0; continue }
            val f = if (out.fills.none { it.km < f0.km }) f0.copy(gap = false) else f0
            val p = out.problem(f); if (p != null) { bad += Bad(line, p); continue }
            out = out.put(f, null); new++ }
        return Import(out, new, same, differs, alike, bad.sortedBy { it.line })
    }
}
/** Zeitpunkt für einen Eintrag ohne Uhrzeit, nie in der Zukunft */
fun noon(d: LocalDate, today: LocalDate = LocalDate.now(BERLIN)): Long = if (d == today) System.currentTimeMillis() else d.atTime(12, 0).atZone(BERLIN).toInstant().toEpochMilli()
