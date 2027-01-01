package de.local.spritpreise

import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*
import javax.xml.parsers.DocumentBuilderFactory

/** Texte einer Sprachdatei ohne Android, Nummer aus der erzeugten Klasse R */
private fun strings(dir: String): Map<String, String> = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(java.io.File("src/main/res/$dir/strings.xml")).getElementsByTagName("string").let { l -> (0 until l.length).associate { i -> l.item(i).let { it.attributes.getNamedItem("name").nodeValue to it.textContent.removeSurrounding("\"").replace("\\'", "'").replace("\\n", "\n") } } }
private val IDS = R.string::class.java.fields.associate { it.getInt(null) to it.name }
private fun use(dir: String) { val m = strings(dir); texts = { id, a -> m.getValue(IDS.getValue(id)).let { if (a.isEmpty()) it else String.format(it, *a) } } }

class CoreTest {
    @org.junit.Before fun deutsch() = use("values-de")

    @Test fun sprachen() {
        val de = strings("values-de"); val en = strings("values"); assertEquals(de.keys, en.keys)
        val arg = Regex("%[0-9][$]s"); fun args(t: String) = arg.findAll(t).map { it.value }.toSet()
        de.forEach { (k, v) -> assertEquals(k, args(v), args(en.getValue(k))); assertTrue(k, v.isNotBlank() && en.getValue(k).isNotBlank()) }
        val s = Station("a", "", lat = 0.0, lng = 0.0, isOpen = true, at = 1_000_000); val o = off(Triple("Mo-Fr", "06:00:00", "22:00:00")); fun l(t: String) = openInfo(s.copy(at = 0), null, o, dt(t), HOUR).text
        val filter = Settings(brands = setOf(s.brandKey)); assertEquals("Freie Tankstelle", s.title); assertEquals("Geschlossen · öffnet morgen 06:00", l("2026-12-29T23:00")); assertEquals(listOf("1,8 ct", "1 ct", "10 ct", "0,5 ct"), listOf(18, 10, 100, 5).map(::cents)); assertEquals("Mo–Fr", o.week()!!.grouped()[0].first)
        use("values"); assertEquals("Independent station", s.title); assertEquals(1, arrange(listOf(Entry(s, 1.0, true)), filter).size); assertEquals("Closed · opens tomorrow 06:00", l("2026-12-29T23:00")); assertEquals("Open until 22:00", l("2026-12-29T12:00")); assertEquals("1.8 ct", cents(18)); assertEquals("Mon–Fri", o.week()!!.grouped()[0].first)
        // Angaben der Betreiber bleiben auch auf Englisch lesbar
        assertEquals("Temporarily closed", openInfo(s, null, Official(overrides = listOf("13.04.2017, 15:00:00 - 13.11.2027, 15:00:00: geschlossen")), dt("2026-12-29T12:00"), 0).text)
    }
    @Test fun letzteAenderung() {
        fun j(t: String, a: String) = """{"stations":[{"id":"a","coords":{"lat":51.0,"lng":13.7},"isOpen":true,"fuels":[{"name":"Super E10","price":1.769,"lastChange":{"amount":$a,"timestamp":"$t"}},{"name":"Diesel","price":1.9}]}]}"""
        val s = parseSearch(j("2026-12-29T20:32:57+01", "-0.01"), 5).single().first; val at = Instant.parse("2026-12-29T19:32:57Z").toEpochMilli()
        assertEquals(mapOf(Fuel.E10 to Change(-10, at)), s.changes); assertEquals("vor 25 min um 1 ct gesenkt", s.changes[Fuel.E10]!!.text(at + 25 * 60_000)); assertEquals("vor 2 Std. um 1,5 ct erhöht", Change(15, at).text(at + 2 * HOUR)); assertEquals("vor 3 Tagen um 1 ct gesenkt", Change(-10, at).text(at + 3 * DAY)); assertEquals("vor 1 min um 1 ct gesenkt", Change(-10, at).text(at - 5))
        assertEquals(at, parseSearch(j("2026-12-29T20:32:57+01:00", "0.02"), 5).single().first.changes[Fuel.E10]!!.at)
        listOf(j("kaputt", "-0.01"), j("2026-12-29T20:32:57+01", "0"), j("2026-12-29T20:32:57+01", "null")).forEach { assertTrue(parseSearch(it, 5).single().first.changes.isEmpty()) }
        // Neuer Preis ohne Angabe zur Änderung: die alte Angabe passt nicht mehr
        assertEquals(s.changes, s.priced(null, 1769, 1800).changes); assertTrue(s.priced(null, 1759, 1900).changes.isEmpty())
    }
    @Test fun ersparnis() {
        assertEquals(2.0, saving(1700, 1750, 40), .0001); assertEquals("2,00 € günstiger als der Durchschnitt hier (bei 40\u00a0l)", savingText(1700, 1750, 40)); assertEquals("0,40 € teurer als der Durchschnitt hier (bei 40\u00a0l)", savingText(1760, 1750, 40)); assertEquals("So teuer wie der Durchschnitt hier", savingText(1750, 1750, 40))
    }
    @Test fun fahrzeuge() {
        val a = Vehicle("a", "A", Fuel.DIESEL, 55, 5.5); val b = Vehicle("b", "B", Fuel.E5, 40, 8.0); val d = AppData(vehicles = listOf(a, b), vehicle = "b", settings = Settings(fuel = Fuel.E10, liters = 30, consumption = 7.0))
        assertNull(d.car); assertEquals(Fuel.E10, d.fuel); assertEquals(30, d.liters)
        val on = d.copy(settings = d.settings.copy(vehicles = true)); assertEquals(listOf(Fuel.E5, 40, 8.0), listOf(on.fuel, on.liters, on.per100)); assertEquals("a", on.copy(vehicle = "weg").car!!.id); assertEquals(Fuel.E10, on.copy(vehicles = emptyList()).fuel)
    }
    @Test fun verbrauch() {
        val v = Vehicle("a", "A", consumption = 7.0, auto = true); fun f(day: Int, km: Int, l: Double, cost: Int? = null, gap: Boolean = false) = Fill(Instant.parse("2026-11-01T11:00:00Z").toEpochMilli() + day * DAY, km, l, cost, gap)
        assertEquals(7.0, v.per100, .0); assertNull(v.problem(f(0, 100_000, 0.0))); assertNotNull(v.problem(f(0, 100_000, 0.0, 5000))) // Startpunkt braucht keine Liter, ein Betrag schon
        val s = v.put(f(0, 100_000, 0.0), null); assertNull(s.measured); assertEquals(7.0, s.per100, .0)
        listOf(f(1, 100_000, 40.0), f(-1, 100_500, 30.0), f(1, 99_000, 30.0), f(-1, 99_000, 30.0), f(1, 100_500, 0.0), f(1, 100_500, -1.0), f(1, 200_000, 4123.0)).forEach { assertNotNull("${it.km}", s.problem(it)) }
        assertNull(s.problem(f(1, 100_500, 30.0))); assertNull(s.doubt(f(1, 100_500, 30.0, 5400))); assertNotNull(s.doubt(f(1, 100_500, 30.0, 540)))
        // Teilbetankung: Nachfrage statt Ablehnung, über mehrere Füllungen stimmt der Schnitt wieder
        assertNull(s.problem(f(1, 100_010, 35.0))); assertNotNull(s.doubt(f(1, 100_010, 35.0))); assertNull(s.doubt(f(1, 100_010, 35.0, gap = true)))
        assertNull(s.put(f(1, 100_010, 35.0), null).measured); assertEquals(7.5, s.put(f(1, 100_590, 10.0), null).put(f(2, 100_600, 35.0), null).measured!!, .0001)
        // Nachtragen, ändern, vergessene Füllung
        val t = s.put(f(10, 101_000, 40.0), null).put(f(5, 100_500, 30.0), null); assertEquals(listOf(100_000, 100_500, 101_000), t.fills.map { it.km }); assertEquals(7.0, t.measured!!, .0001)
        assertNotNull(t.doubt(f(10, 100_990, 35.0))); assertNull(t.doubt(f(7, 100_800, 20.0))) // zu kurze Strecke bis zum folgenden Eintrag
        val old = t.fills[1]; assertNull(t.problem(old.copy(liters = 20.0), old)); assertEquals(6.0, t.put(old.copy(liters = 20.0), old).measured!!, .0001); assertNotNull(t.problem(old.copy(km = 101_000), old)); assertNotNull(t.problem(old.copy(km = 101_500), old))
        assertEquals(8.0, t.put(old.copy(gap = true), old).measured!!, .0001)
        t.put(old.copy(gap = true), old).let { assertEquals(1000, it.total.km); assertEquals(8.0, it.total.per100!!, .0001); assertEquals(1000, it.months().sumOf { m -> m.second.km }) } // gefahren ist die Strecke trotzdem
        assertTrue("100.000" in s.problem(f(-5, 99_000, 30.0))!!); assertEquals(1, s.put(f(3, 100_000, 5.0), null).fills.size) // Startpunkt ohne Liter; nie zwei Einträge mit demselben Stand
        assertTrue(s.doubt(f(1, 100_010, 35.0, 500))!!.let { "350,0" in it && "0,143" in it })
        assertNull(v.latest); assertNull(s.latest); assertEquals(8.0, t.latest!!, .0001); assertNull(t.put(t.fills[2].copy(gap = true), t.fills[2]).latest)
        // Nur die letzten zehn Strecken zählen
        assertEquals(6.0, v.copy(fills = List(20) { f(it, 100_000 + it * 500, if (it < 10) 60.0 else 30.0) }).measured!!, .0001)
        assertEquals(41.23, number("41,23")!!, .0); assertEquals(41.23, number(" 41.23")!!, .0); listOf("", ",", "1,2,3", "NaN", "1e999").forEach { assertNull(it, number(it)) }
    }
    private fun fill(day: Int, km: Int, l: Double, cost: Int? = null, gap: Boolean = false, sure: Boolean = false) = Fill(Instant.parse("2026-01-01T11:00:00Z").toEpochMilli() + day * DAY, km, l, cost, gap, sure = sure)
    /** Fährt mit [use] l/100 km und tankt nach jeder Strecke voll oder nur die angegebene Menge */
    private fun trip(use: Double, tank: Double, vararg legs: Pair<Int, Double?>, prior: Double = 7.0): Vehicle { var km = 10_000; var miss = 0.0; val l = mutableListOf(fill(0, km, 40.0)); legs.forEachIndexed { i, (d, part) -> km += d; miss += d * use / 100; val x = part ?: miss; miss -= x; assertTrue("Tank leer", miss + x <= tank); l += fill(i + 1, km, x, 5000) }; return Vehicle("t", "T", liters = 40, consumption = prior, auto = true, fills = l) }
    @Test fun teiltankungen() {
        // Beispiel: 10 l nach 300 km, dann voll nach weiteren 200 km
        val a = trip(7.0, 50.0, 300 to 10.0); assertTrue(a.book.open); assertNull(a.latest); assertNull(a.measured); assertEquals(7.0, a.per100, .0); assertEquals(setOf(10_300), a.book.partial); assertEquals(5000L, a.total.cost); assertEquals(300, a.total.km)
        assertNull(a.doubt(fill(2, 10_500, 25.0))); assertNull(Vehicle("t", "T", fills = a.fills.take(1)).doubt(a.fills[1]))
        val b = trip(7.0, 50.0, 300 to 10.0, 200 to null); assertFalse(b.book.open); assertEquals(1, b.book.sections.size); assertEquals(7.0, b.latest!!, .001); assertEquals(7.0, b.measured!!, .001); assertEquals(2, b.counted); assertTrue(b.book.missing.isEmpty())
        // Mehrere hintereinander, auch mit ganz anderem Verbrauch als eingetragen
        for (use in listOf(4.0, 5.5, 7.0, 9.0, 12.0)) { val v = trip(use, 80.0, 500 to null, 450 to null, 500 to null, 300 to 8.0, 200 to 10.0, 150 to null, 500 to null, 400 to 12.0, 200 to null, 480 to null)
            assertEquals("$use", use, v.measured!!, use * .02); assertTrue("$use", v.book.missing.isEmpty()); assertFalse(v.book.open); v.book.sections.drop(3).forEach { assertEquals("$use bei ${it.end.km}", use, it.per100, use * .15) }; assertEquals(use, v.latest!!, use * .15) }
        // Startpunkt nicht vollgetankt: erster Wert zu hoch, daher keiner
        val s = Vehicle("t", "T", auto = true, fills = listOf(fill(0, 1000, 10.0), fill(1, 1200, 45.0), fill(2, 1700, 35.0))); assertEquals(setOf(1200), s.book.vague); assertEquals(7.0, s.measured!!, .001)
        // Vergessene Tankfüllung: fragen, bis zur Antwort nicht mitzählen
        val ok = arrayOf<Pair<Int, Double?>>(500 to null, 500 to null, 500 to null); val g = trip(7.0, 50.0, *ok); val end = g.fills.last(); val lost = fill(9, end.km + 1000, 35.0)
        assertTrue("1.000" in g.doubt(lost)!!); assertNull(g.doubt(lost.copy(gap = true))); val w = g.put(lost, null); assertEquals(listOf(lost), w.book.missing); assertEquals(7.0, w.measured!!, .001); assertNull(w.latest)
        assertTrue(g.put(lost.copy(sure = true), null).book.missing.isEmpty()); assertTrue(g.put(lost.copy(gap = true), null).book.missing.isEmpty())
        // Zwei vergessene zugleich verderben den Vergleichswert nicht
        val two = trip(7.0, 50.0, *Array(9) { 550 to null }).let { t -> t.copy(fills = t.fills.filterIndexed { n, _ -> n != 2 && n != 6 }) }; assertEquals(2, two.book.missing.size); assertEquals(7.0, two.measured!!, .001)
        // Kleinerer Rückstand, der trotz normaler Füllungen danach nie nachgeholt wird
        var k = g.put(fill(9, end.km + 700, 28.0), null); for (i in 1..5) k = k.put(fill(9 + i, end.km + 700 + i * 500, 35.0), null); assertEquals(listOf(end.km + 700), k.book.missing.map { it.km }); assertEquals(7.0, k.latest!!, .001)
    }
    /** Zufällige Fahrten: Es wird nie zu Unrecht nach einer vergessenen Füllung gefragt und der Schnitt bleibt nah am wirklichen Verbrauch */
    @Test fun teiltankungenZufall() { val r = java.util.Random(3); var asked = 0; var worst = 0.0; var single = 0; var values = 0
        repeat(400) { val use = 4 + r.nextInt(8) + r.nextDouble(); var miss = 0.0; var km = 5000; val l = mutableListOf(fill(0, km, 40.0)); val tank = 55.0
            for (i in 1..30) { val d = 100 + r.nextInt(((tank - miss - 3) / use * 100 - 100).toInt().coerceIn(1, 600)); val need = d * use / 100 * (.9 + .2 * r.nextDouble()); if (miss + need > tank) break
                miss += need; km += d; val x = Math.round((if (r.nextInt(4) == 0) miss * (.2 + .6 * r.nextDouble()) else miss) * 100) / 100.0; miss = maxOf(0.0, miss - x); l += fill(i, km, maxOf(1.0, x)) }
            val v = Vehicle("z", "Z", liters = 40, consumption = 7.0, auto = true, fills = l); if (l.size < 15) return@repeat
            if (v.book.missing.isNotEmpty()) asked++; worst = maxOf(worst, Math.abs(v.total.per100!! / use - 1)); v.book.sections.forEach { values++; if (Math.abs(it.per100 / use - 1) > .3) single++ } }
        println("gefragt $asked, Schnitt höchstens ${worst * 100} % daneben, einzelne über 30 %: $single von $values"); assertTrue("$asked", asked <= 12); assertTrue("$worst", worst < .08); assertTrue("$single/$values", single < values * .03)
    }
    /** Immer vollgetankt: Anhänger, Stadtverkehr oder Schwankungen sind weder Teiltankung noch Lücke */
    @Test fun verbrauchSchwankt() { fun v(vararg p: Triple<Int, Int, Double>): Vehicle { var km = 1000; var n = 0; val l = mutableListOf(fill(0, km, 40.0)); p.forEach { (c, d, x) -> repeat(c) { km += d; l += fill(++n, km, x) } }; return Vehicle("t", "T", auto = true, liters = 40, fills = l) }
        val a = v(Triple(8, 600, 42.0), Triple(4, 400, 46.0), Triple(8, 600, 42.0)); for (n in 2..a.fills.size) assertTrue("$n", a.copy(fills = a.fills.take(n)).book.missing.isEmpty()); assertEquals(856.0 / 11200 * 100, a.total.per100!!, .05)
        val b = v(Triple(12, 450, 40.5), Triple(8, 700, 42.0)); for (n in 2..b.fills.size) assertTrue("$n", b.copy(fills = b.fills.take(n)).book.missing.isEmpty())
        // Eine normale Fahrt zwischen Anhängerfahrten
        val c = v(Triple(8, 700, 45.5), Triple(4, 420, 44.1), Triple(1, 700, 45.5), Triple(4, 420, 44.1), Triple(8, 700, 45.5)); for (n in 2..c.fills.size) assertTrue("$n", c.copy(fills = c.fills.take(n)).book.missing.isEmpty())
        val r = java.util.Random(5); var asked = 0; repeat(300) { var km = 1000; val x = Vehicle("t", "T", fills = List(21) { i -> if (i > 0) km += 500; fill(i, km, maxOf(20.0, 35 * (1 + .15 * r.nextGaussian()))) }); if (x.book.missing.isNotEmpty()) asked++; assertEquals(7.0, x.total.per100!!, 1.0) }; println("Schwankung: gefragt $asked von 300"); assertTrue("$asked", asked < 30) }
    @Test fun nachbarn() { val v = Vehicle("t", "T", fills = listOf(fill(0, 1000, 40.0), fill(1, 1500, 20.0, gap = true), fill(2, 2000, 35.0, sure = true), fill(3, 2500, 35.0)))
        v.without(v.fills[1]).let { assertTrue(it.fills[1].gap); assertFalse(it.fills[1].sure); assertEquals(v.fills[3], it.fills[2]) }; assertFalse(v.without(v.fills[0]).fills[0].gap)
        v.enter(fill(1, 1250, 17.0), null).let { assertFalse(it.fills[2].gap); assertTrue(it.fills[3].sure) }; assertTrue(v.enter(v.fills[1].copy(liters = 21.0), v.fills[1]).fills.let { it[1].gap && it[2].sure }) }
    @Test fun standortGenau() { assertTrue(unmistakable(listOf(20.0), 5.0)); assertTrue(unmistakable(listOf(20.0, 140.0), 50.0)); assertTrue(unmistakable(listOf(110.0, 200.0), 20.0))
        assertFalse(unmistakable(emptyList(), 5.0)); assertFalse(unmistakable(listOf(20.0), 51.0)); assertFalse(unmistakable(listOf(20.0), 2000.0)) // zu ungenau
        assertFalse(unmistakable(listOf(130.0), 5.0)); assertFalse(unmistakable(listOf(110.0), 45.0)) // zu weit weg
        assertFalse(unmistakable(listOf(20.0, 45.0), 5.0)); assertFalse(unmistakable(listOf(20.0, 90.0), 40.0)) } // zwei kommen in Frage
    @Test fun nurStartpunkt() { val v = Vehicle("t", "T", fills = listOf(fill(0, 1000, 0.0))); assertTrue(de.local.spritpreise.ui.lastMonths(v.months().filter { it.second.liters > 0 || it.second.km > 0 }).isEmpty()) }
    /** Nach dauerhaft gestiegenem Verbrauch fällt eine vergessene Füllung trotzdem auf; nach „Nein, alles da“ gilt danach nichts als Teiltankung */
    @Test fun vergessen() { fun full(vararg p: Pair<Int, Double>, skip: Int, sure: Boolean = false): Vehicle { var km = 1000; var n = 0; val l = mutableListOf(fill(0, km, 42.0)); p.forEach { (c, x) -> repeat(c) { km += (4200 / x).toInt(); if (++n != skip) l += fill(n, km, 42.0, sure = sure && n == skip + 1) } }; return Vehicle("t", "T", fills = l) }
        for (behind in 4..8) { val v = full(20 to 5.5, 13 + behind to 8.0, skip = 32); assertEquals("$behind", 1, v.book.missing.size); assertEquals(8.0, v.latest!!, .1) }
        for (behind in 0..6) { val v = full(10 + behind to 7.0, skip = 9, sure = true); assertTrue(v.book.missing.isEmpty()); assertTrue("$behind ${v.book.partial}", v.book.partial.isEmpty() && !v.book.open); assertEquals(if (behind == 0) 3.5 else 7.0, v.latest!!, .1) } }
    @Test fun csvFehler() { val e = Vehicle("a", "A"); fun read(t: String) = Csv.read("Datum;Kilometerstand;Liter;Betrag;Tankstelle\n$t", e, false, LocalDate.of(2026, 12, 30))!!
        // Ein Tippfehler im Kilometerstand kostet nur diese Zeile
        read("01.10.2026;98000;30;50\n01.11.2026;99000;30;50\n01.12.2026;1000;30;50\n10.12.2026;100500;30;50").let { assertEquals(3, it.new); assertEquals(listOf(4), it.bad.map { b -> b.line }) }
        read("01.10.2026;98000;30;50;\"Aral\n01.11.2026;99000;30;50;").let { assertEquals(1, it.new); assertEquals(listOf(2), it.bad.map { b -> b.line }) }
        // Später zufällig geschlossen: Keine Zeile darf unbemerkt verschwinden
        read("01.09.2026;98000;30;50;\"Aral\n01.10.2026;99000;31;50;Shell\r\n01.11.2026;99500;32;50;\"Esso\"\n01.12.2026;99900;33;50;Jet").let { assertEquals(listOf(99000, 99500, 99900), it.vehicle.fills.map { f -> f.km }); assertEquals("Esso", it.vehicle.fills[1].name); assertEquals(listOf(2), it.bad.map { b -> b.line }) }
        read("01.09.2026;98000;30;50;\"Aral\n01.10.2026;99000;31;50;Shell\n01.11.2026;99500;32;50;Esso\"\n01.12.2026;99900;33;50;Jet").let { assertEquals(3, it.new); assertEquals(listOf(2), it.bad.map { b -> b.line }) }
        val slow = System.nanoTime(); read("x\";\"\n".repeat(150_000)); assertTrue((System.nanoTime() - slow) / 1e9 < 5)
        read("01.09.2026;98000;30;50;\"Aral\n Nord\" ;x\n01.10.2026;1;x;50;").let { assertEquals("Aral\n Nord", it.vehicle.fills[0].name); assertEquals(listOf(4), it.bad.map { b -> b.line }) }
        Csv.read("Datum;km;Liter;Betrag;Preis pro Liter\n01.09.2026;98000;30;;1,799 €/l\n01.10.2026;99000;30;;abc\n01.11.2026;99500;30;;1,799 EUR/L\n01.12.2026;99900;30;;-", e, false, LocalDate.of(2026, 12, 30))!!.let { assertEquals(listOf(5397, 5397, null), it.vehicle.fills.map { f -> f.cost }); assertEquals(1, it.bad.size) }
        assertEquals(1, read("05/06/2026;98000;30;50").bad.size); assertEquals(LocalDate.of(2026, 5, 6), read("05/06/2026;98000;30;50\n05/28/2026;99000;30;50").vehicle.fills[0].day); assertEquals(LocalDate.of(2026, 6, 5), read("05/06/2026;98000;30;50\n28/06/2026;99000;30;50").vehicle.fills[0].day)
        assertEquals(1, read("01.10.2026;1,25E+05;30;50").bad.size); assertEquals(125_000, read("01.10.2026;125'000;30;50").vehicle.fills[0].km)
        val v = Vehicle("a", "A", fills = listOf(fill(0, 1000, 40.0), fill(5, 2000, 30.0, 5000, sure = true))); assertTrue(Csv.read(Csv.export(v), e)!!.vehicle.fills[1].sure) }
    @Test fun csv() { val day = LocalDate.of(2026, 12, 30); fun read(t: String, v: Vehicle, twins: Boolean = false) = Csv.read(t, v, twins, day)
        val f = listOf(fill(0, 1000, 0.0), fill(5, 1500, 30.55, 5123).copy(station = "474e5046-deaf-4f9b-9a32-9797b778f047", name = "Aral; \"Süd\", Weg 1"), fill(9, 2100, 40.0, null, true).copy(name = "=1+1")); val v = Vehicle("a", "A", fills = f); val empty = v.copy(fills = emptyList())
        for (lang in listOf("values-de", "values")) { use(lang); val t = Csv.export(v); use("values-de"); val r = read(Csv.decode(t.toByteArray()), empty)!!; assertEquals(3, r.new); assertTrue(r.bad.isEmpty()); assertEquals(f.map { listOf(it.day, it.km, it.liters, it.cost, it.gap, it.station, it.name) }, r.vehicle.fills.map { listOf(it.day, it.km, it.liters, it.cost, it.gap, it.station, it.name) })
            assertTrue("'=1+1" in t); read(t, v)!!.let { assertEquals(0, it.new); assertEquals(3, it.same); assertEquals(v, it.vehicle) } }
        // Abweichendes bleibt, wie es ist; gleiche Tankfüllung mit anderem Kilometerstand nur auf Wunsch
        val head = "Datum;Kilometerstand;Liter;Betrag\n"; read(head + "06.01.2026;1.500;31;51,23\n", v)!!.let { assertEquals(1, it.differs.size); assertEquals(v, it.vehicle) }
        val twin = head + "06.01.2026;1505;30,55;51,23\n"; read(twin, v)!!.let { assertEquals(1, it.twins.size); assertEquals(0, it.new) }; assertEquals(1, read(twin, v, true)!!.new)
        // Fehler nennen die Zeile; andere Trennzeichen, Tausenderpunkte und Preis statt Betrag
        read(head + "31.02.2026;1600;30;50\n07.01.2026;;30;50\n08.01.2026;1700;999;50\n\n01.01.2025;1800;30;50\n01.01.2027;9000;30;50\n12.01.2026;2.700;40;1.234,50 €\n", v)!!.let { assertEquals(listOf(2, 3, 4, 6, 7), it.bad.map { b -> b.line }); assertEquals(1, it.new); assertEquals(123450, it.vehicle.fills.last().cost) }
        read("Date,Odometer,Litres,Price per litre\r\n2026-02-01,\"3,000\",40.5,1.799\r\n", v)!!.let { assertEquals(3000, it.vehicle.fills.last().km); assertEquals(7286, it.vehicle.fills.last().cost) }
        assertNull(read("a;b\n1;2", v)); assertNull(read("", v)); assertEquals("ä", Csv.decode(byteArrayOf(0xE4.toByte()))); read(head + "\"01.02.2026;1600;30", v)!!.let { assertEquals(0, it.new) }
    }
    @Test fun shortcuts() { val p = Place("p", "Arbeit", 1.0, 1.0); val d = AppData(places = listOf(p)); assertEquals(listOf("favs", "here"), Shortcut.chosen(d).map { it.key })
        val on = d.copy(vehicles = listOf(Vehicle("a", "A"), Vehicle("b", "B")), settings = Settings(vehicles = true)); assertEquals(Shortcut.DEFAULT, Shortcut.chosen(on).map { it.key })
        assertEquals(listOf("place:p", "fill:b"), Shortcut.chosen(on.copy(settings = on.settings.copy(shortcuts = listOf("place:p", "place:weg", "fill:b", "fill:b")))).map { it.key }); assertEquals(Shortcut.all(on).size, Shortcut.all(on).map { it.key }.toSet().size) }
    @Test fun monate() {
        fun f(t: String, km: Int, l: Double, cost: Int?) = Fill(Instant.parse(t).toEpochMilli(), km, l, cost)
        val v = Vehicle("a", "A", fills = listOf(f("2026-10-31T22:59:00Z", 1000, 40.0, 7000), f("2026-10-31T23:01:00Z", 1500, 30.0, 5100), f("2026-12-01T12:00:00Z", 2500, 70.0, null)))
        val m = v.months(); assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11), YearMonth.of(2026, 10)), m.map { it.first }) // Monatswechsel nach deutscher Zeit
        assertEquals(listOf(0L, 5100L, 7000L), m.map { it.second.cost }); assertEquals(listOf(1000, 500, 0), m.map { it.second.km }); assertEquals(6.0, m[1].second.per100!!, .001); assertNull(m[2].second.per100); assertNull(m[0].second.price)
        v.total.let { assertEquals(12100L, it.cost); assertEquals(100.0 / 1500 * 100, it.per100!!, .001); assertEquals(121.0 / 70, it.price!!, .0001); assertEquals(1020.0, it.costPer100!!, .001) } // ohne Betrag zählt weder die Menge noch die Strecke
        assertEquals("November 2026", month(m[1].first)); assertEquals("1.234,50 €", money(123450)); assertEquals("01.12.2026", date(v.fills[2].day)); use("values"); assertEquals("1,234.50 €", money(123450)); assertEquals("1 Dec 2026", date(v.fills[2].day))
    }
    @Test fun startTab() { val d = AppData(vehicles = listOf(Vehicle("a", "A")), settings = Settings(start = 3)); assertEquals(0, d.home); val on = d.copy(settings = d.settings.copy(vehicles = true)); assertEquals(3, on.home); assertEquals(0, on.copy(settings = on.settings.copy(carTab = false)).home); assertEquals(1, d.copy(settings = Settings(start = 1)).home) }

    private fun off(vararg t: Triple<String, String, String>) = Official(times = t.map { RawTime(it.first, it.second, it.third) })
    private fun dt(s: String) = LocalDateTime.parse(s)

    @Test fun tage() {
        assertEquals(setOf(0, 1, 2, 3, 4), parseDays("Mo-Fr")); assertEquals(setOf(5, 6, 7), parseDays("Samstag, Sonntag, Feiertag"))
        assertEquals((0..5).toSet(), parseDays("täglich ausser Sonn- und Feiertagen")); assertEquals((0..7).toSet(), parseDays("täglich"))
        assertEquals(setOf(0, 2), parseDays("Mo, Mi")); assertEquals(setOf(6, 7), parseDays("Sonn- und Feiertag")); assertNull(parseDays("nach Vereinbarung"))
    }
    @Test fun zeitplan() {
        val w = off(Triple("täglich", "00:00:00", "02:30:00"), Triple("Samstag, Sonntag, Feiertag", "08:00:00", "23:59:00"), Triple("Mo-Fr", "07:00:00", "23:59:00")).week()!!
        w.at(dt("2026-12-29T22:00")).let { assertTrue(it.open); assertEquals(dt("2026-12-30T02:30"), it.change) }
        w.at(dt("2026-12-30T03:00")).let { assertFalse(it.open); assertEquals(dt("2026-12-30T07:00"), it.change) }
        w.at(dt("2027-01-01T07:30")).let { assertFalse(it.open); assertEquals(dt("2027-01-01T08:00"), it.change) } // Feiertag
    }
    @Test fun ueberMitternacht() {
        val w = off(Triple("täglich", "06:00:00", "00:00:00")).week()!!
        assertEquals(dt("2026-12-30T00:00"), w.at(dt("2026-12-29T23:59")).change); assertFalse(w.at(dt("2026-12-30T00:00")).open)
        val n = Week(List(8) { listOf(Span(1200, 120)) }); assertTrue(n.at(dt("2026-12-29T01:59")).open); assertFalse(n.at(dt("2026-12-29T02:00")).open)
        assertNull(ALWAYS.at(dt("2026-12-29T01:59")).change); assertNull(Week(List(8) { emptyList() }).at(dt("2026-12-29T01:59")).change)
    }
    @Test fun feiertagOhneAngabeWieSonntag() {
        val w = off(Triple("Mo-Fr", "06:00:00", "22:00:00"), Triple("Sonntag", "09:00:00", "20:00:00")).week()!!
        assertEquals(w.days[6], w.days[7]); assertTrue(w.days[5].isEmpty())
        assertTrue(off(Triple("täglich ausser Sonn- und Feiertagen", "06:00:00", "22:00:00")).week()!!.days[7].isEmpty())
        assertEquals("Mo–Fr", w.grouped()[0].first)
    }
    @Test fun feiertage() {
        listOf("2026-04-03", "2026-04-06", "2026-05-14", "2026-05-25", "2027-03-26", "2026-12-25").forEach { assertTrue(it, isHoliday(LocalDate.parse(it))) }
        assertFalse(isHoliday(LocalDate.parse("2026-04-05"))); assertFalse(isHoliday(LocalDate.parse("2026-12-24")))
    }
    @Test fun offenStatus() {
        val now = dt("2026-12-29T12:00"); val s = Station("a", "A", lat = 0.0, lng = 0.0, isOpen = false, at = 1_000_000)
        val o = off(Triple("täglich", "06:00:00", "22:00:00"))
        assertFalse(openInfo(s, null, o, now, 1_000_000).open) // frische Meldung zählt
        assertTrue(openInfo(s, null, o, now, 1_000_000 + 2 * HOUR).open) // veraltet: Zeitplan
        assertTrue(openInfo(s, ALWAYS, o, now, 1_000_000).run { open && own })
        assertEquals("Geöffnet bis 22:00", openInfo(s.copy(isOpen = true), null, o, now, 1_000_000).text)
    }
    @Test fun nachLadenschluss() {
        val o = off(Triple("täglich", "06:00:00", "22:00:00")); val s = Station("a", "A", lat = 0.0, lng = 0.0, isOpen = true, at = 1_000_000)
        assertFalse(openInfo(s, null, o, dt("2026-12-29T22:01"), 1_000_000 + 11 * 60_000).open)
        val alt = o.copy(overrides = listOf("13.04.2017, 15:00:00 - 13.11.2017, 15:00:00: geschlossen")); assertEquals("Geöffnet bis 22:00", openInfo(s, null, alt, dt("2026-12-29T12:00"), 1_000_000).text)
        assertFalse(openInfo(s, null, alt, dt("2017-06-01T12:00"), 1_000_000).open)
    }
    @Test fun startpunkt() {
        val ort = Place("o", "Hamburg", 53.5, 10.0); val hier = Place("g", "Mein Standort", 52.5, 13.4, gps = true); val d = AppData(places = listOf(ort)); assertNull(d.origin(ort, true)) // Ortsmitte ist kein Startpunkt
        val g = d.copy(places = listOf(ort, hier)); assertEquals(52.5, g.origin(ort, true)!!.lat, .0); assertNull(g.origin(ort, false)); assertTrue(g.origin(hier, false)!!.gps)
        val z = Origin("Zuhause", 50.0, 8.0); g.copy(settings = Settings(origin = z)).let { assertEquals(z, it.origin(ort, false)); assertEquals(z, it.origin(hier, true)) }
        val alt = g.copy(settings = Settings(origin = Origin("", 51.0, 9.0, true))); assertEquals(51.0, alt.origin(ort, true)!!.lat, .0); assertEquals(52.5, alt.origin(hier, true)!!.lat, .0)
        val weit = Entry(Station("w", "w", lat = 0.0, lng = 0.0, e10 = 1690), .5, true, 30.0); val nah = Entry(Station("n", "n", lat = 0.0, lng = 0.0, e10 = 1700), 5.0, true, 1.0); assertEquals("n", arrange(listOf(weit, nah), Settings(sort = Sort.TOTAL))[0].s.id)
    }
    @Test fun sortierung() {
        fun e(id: String, p: Int?, km: Double, open: Boolean = true) = Entry(Station(id, id, brand = "Aral", lat = 0.0, lng = 0.0, e10 = p), km, open, km)
        val l = listOf(e("nah", 1700, 1.0), e("fern", 1690, 20.0), e("zu", 1500, 1.0, false), e("ohne", null, .1))
        assertEquals(listOf("fern", "nah", "zu", "ohne"), arrange(l, Settings()).map { it.s.id })
        assertEquals("nah", arrange(l, Settings(sort = Sort.TOTAL))[0].s.id); assertEquals("ohne", arrange(l, Settings(sort = Sort.DISTANCE))[0].s.id)
        assertEquals(3, arrange(l, Settings(onlyOpen = true)).size); assertEquals(4, arrange(l, Settings(brands = setOf("ARAL"))).size)
    }
    @Test fun alarm() {
        var a = Alarm(Fuel.E5, 1700); fun step(p: Int?): Boolean { val (n, hit) = a.check(p); a = n; return hit }
        assertEquals(listOf(false, true, false, false, false, true), listOf(1750, 1700, 1690, null, 1710, 1699).map(::step))
    }
    @Test fun stufenBeiGleichenPreisen() {
        fun f(vararg p: Int) = p.toList().let { l -> l.map { level(it, l) } }
        assertEquals(listOf(0, 1, 1, 1), f(1699, 1749, 1749, 1749)); assertEquals(listOf(0) + List(9) { 1 }, f(1699, *IntArray(9) { 1759 })); assertEquals(listOf(0, 1), f(1700, 1900)); assertEquals(listOf(0, 0, 2), f(1700, 1700, 1800)); assertEquals(listOf(0, 0), f(1700, 1705))
    }
    @Test fun eingaben() {
        assertEquals(45.5, number("45,5")!!, .0); assertEquals(45.5, number("٤٥٫٥")!!, .0); assertNull(number("4,5,5")); assertNull(number(""))
        assertEquals(45123, odometer("45123")); assertEquals(45123, odometer("45123,4")); assertEquals(45123, odometer("45.123")); assertEquals(1045123, odometer("1.045.123")); assertEquals(123456, odometer("123.456,7")); assertEquals(123456, odometer("123.456,")); assertNull(odometer("451230000")); assertNull(odometer(",")); assertNull(odometer("99999999999"))
    }
    @Test fun tageNamen() {
        assertEquals(setOf(5, 6, 0), parseDays("Sa-Mo")); assertEquals((0..4).toSet(), parseDays("Mo.-Fr.")); assertEquals(setOf(5, 7), parseDays("Sonnabend und Feiertage")); assertEquals(setOf(0), parseDays("montags"))
        assertNull(parseDays("Mo-Fr Sommerzeit")); assertNull(parseDays("Sonderzeiten")); assertEquals(setOf(0, 1, 2, 3, 4, 5, 6), parseDays("täglich (außer Feiertag)"))
    }
    @Test fun mehrereAusnahmen() {
        val now = LocalDateTime.of(2026, 12, 10, 12, 0); val ms = now.atZone(BERLIN).toInstant().toEpochMilli(); val s = Station("a", "a", lat = 0.0, lng = 0.0, isOpen = true, at = ms); val zu = "01.12.2026, 00:00:00 - 31.12.2026, 23:59:59: geschlossen"
        listOf(listOf("Hinweis", zu), listOf(zu, "Hinweis")).forEach { assertFalse(openInfo(s, null, Official(overrides = it, at = ms), now, ms).open) }
    }
    @Test fun monatsbalken() {
        val v = Vehicle("v", "v"); fun f(y: Int, m: Int, km: Int, c: Int?) = Fill(java.time.LocalDate.of(y, m, 5).atTime(12, 0).atZone(BERLIN).toInstant().toEpochMilli(), km, 30.0, c)
        val l = de.local.spritpreise.ui.lastMonths(v.copy(fills = listOf(f(2026, 3, 1000, 100), f(2026, 11, 2000, 5000), f(2027, 1, 3000, 6000))).months())
        assertEquals(listOf(8, 9, 10, 11, 12, 1), l.map { it.first.monthValue }); assertEquals(listOf(0L, 0L, 0L, 5000L, 0L, 6000L), l.map { it.second })
        assertEquals(1, de.local.spritpreise.ui.lastMonths(v.copy(fills = listOf(f(2026, 3, 1000, null))).months()).size)
    }
    @Test fun stufen() { val p = listOf(1700, 1750, 1800); assertEquals(listOf(0, 1, 2), p.map { level(it, p) }); assertEquals(0, level(1700, listOf(1700))) }
    @Test fun antworten() {
        val s = parseStations("""{"ok":true,"stations":[{"id":"x","name":"N","brand":null,"street":"Str. ","place":"Dresden","lat":51.0,"lng":13.7,"dist":1,"diesel":2.069,"e5":null,"e10":false,"isOpen":true,"houseNumber":" ","postCode":1069}]}""", 5).single()
        assertEquals("01069", s.postCode); assertEquals(2069, s.diesel); assertNull(s.e5); assertNull(s.e10); assertEquals("N", s.title); assertEquals("Str., 01069 Dresden", s.address)
        val p = parsePrices("""{"ok":true,"prices":{"a":{"status":"open","e5":1.409,"e10":false,"diesel":1.129},"b":{"status":"closed"},"c":{"status":"no prices"}}}""")
        assertEquals(1409, p["a"]!!.e5); assertFalse(p["b"]!!.open); assertTrue(p["b"]!!.keep); assertFalse(p["c"]!!.keep)
        assertThrows(ApiException::class.java) { parseStations("""{"status":"error","ok":false,"message":"Key existiert nicht oder ist deaktiviert"}""", 0) }
        assertThrows(ApiException::class.java) { parseStations("<html>", 0) }
        assertEquals("Mengkofen", parsePlaces("""{"features":[{"properties":{"name":"Mengkofen","state":"Bayern","countrycode":"DE","postcode":"84152"},"geometry":{"coordinates":[12.4,48.7]}},{"properties":{"name":"Wien","countrycode":"AT"},"geometry":{"coordinates":[16.4,48.2]}}]}""").single().name)
    }
    @Test fun abfragelimit() {
        var saved = emptyList<Long>(); val g = RateGate { saved = it }
        // Schnell: drei sofort, dann warten, bis die erste drei Minuten her ist
        assertEquals(listOf(0L, 0L, 0L, 177_000L, 1L, 0L), listOf(1_000L, 2_000L, 3_000L, 4_000L, 180_999L, 181_000L).map { g.take(it, Rate.QUICK) }); assertEquals(listOf(2_000L, 3_000L, 181_000L), saved)
        assertEquals(0L, g.take(181_001, Rate.FORCE)); assertTrue(g.peek(181_002, Rate.QUICK) > 0) // erzwungene zählen mit
        // Hintergrund: strikt eine pro Minute, auch direkt nach schnellen
        val h = RateGate(); assertEquals(listOf(0L, 59_000L, 0L, 0L, 0L), listOf(1_000L, 2_000L, 61_000L, 121_000L, 181_000L).map { h.take(it, Rate.STEADY) })
        // Streng: eine Minute Abstand für alles, auch erzwungen
        val x = RateGate().apply { strict = true }; assertEquals(1, x.room(0)); assertEquals(0L, x.take(1_000, Rate.QUICK)); Rate.entries.forEach { r -> assertEquals(r.name, 59_000L, x.peek(2_000, r)) }; assertEquals(0, x.room(2_000)); assertEquals(0L, x.take(61_000, Rate.FORCE)); x.strict = false; assertEquals(0L, x.peek(61_001, Rate.QUICK))
        // Verzichtbares lässt eine schnelle Anfrage übrig
        val s = RateGate(); assertEquals(0L, s.take(1_000, Rate.SPARE)); assertEquals(0L, s.take(1_001, Rate.SPARE)); assertEquals(60_000L, s.take(121_000, Rate.SPARE)); assertEquals(1, s.room(121_000)); assertEquals(0L, s.take(121_000, Rate.QUICK))
        // Es zählt das Ende der Anfrage; was den Server nie erreicht hat, zählt nicht
        val d = RateGate(); d.take(1_000, Rate.STEADY); d.done(1_000, 15_000); assertEquals(1L, d.peek(74_999, Rate.STEADY)); d.take(75_000, Rate.STEADY); d.free(75_000); assertEquals(0L, d.peek(75_001, Rate.STEADY))
        assertEquals(50_000L, RateGate(listOf(100_000)).take(110_000, Rate.STEADY)); assertEquals(0L, RateGate(listOf(100_000, 100_001, 100_002)).take(5_000, Rate.QUICK)) // App-Neustart, Geräteneustart
    }
    @Test fun umkreissuche() {
        val r = parseSearch("""{"stations":[
            {"country":"de","id":"a","name":"OIL! tank &amp; go","brand":"OIL! (Automatenstation)","street":"Weg 1","postalCode":"01069","place":"Dresden","coords":{"lat":51.0,"lng":13.7},"isOpen":true,"openingTimes":[],"dist":1,"fuels":[{"category":"diesel","name":"Diesel","price":2.049}]},
            {"id":"b","coords":{"lat":51.0,"lng":13.7},"isOpen":false,"openingTimes":[{"days":["mon","tue","wed","thu","fri"],"times":[{"open":"05:00","close":"12:00"},{"open":"14:00","close":"00:00"}]},{"days":["sun","hol"],"times":[{"open":"08:00","close":"20:00"}]}],"fuels":[{"category":"gasoline","name":"Super E5","price":1.899},{"category":"gasoline","name":"Super E10","price":1.839}]},
            {"id":"c","coords":{"lat":51.0,"lng":13.7},"isOpen":false,"openingTimes":[],"fuels":[]},{"id":"d"}],"apiVersion":"4.0.7"}""", 5)
        assertEquals(listOf("a", "b", "c"), r.map { it.first.id }); val (a, b, c) = r
        assertEquals("OIL! tank & go", a.first.name); assertEquals("Weg 1, 01069 Dresden", a.first.address); assertEquals(2049, a.first.diesel); assertTrue(a.first.lacks(Fuel.E10)); assertTrue(a.second!!.wholeDay)
        assertEquals(1839, b.first.e10); val w = b.second!!.week()!!; assertEquals(listOf(Span(300, 720), Span(840, 0)), w.days[0]); assertTrue(w.days[5].isEmpty()); assertEquals(listOf(Span(480, 1200)), w.days[7])
        assertNull(c.second); assertFalse(c.first.lacks(Fuel.E5)) // geschlossen ohne Preise: unbekannt, nicht „führt es nicht“
        assertThrows(ApiException::class.java) { parseSearch("""{"code":500,"message":"x"}""", 0) }
    }
    @Test fun zeitenZusammenfuehren() {
        val neu = off(Triple("Mo, Di", "06:00", "22:00")); val alt = Official(true, overrides = listOf("x"), at = 7)
        mergeHours(alt, neu).let { assertEquals(neu.times, it.times); assertFalse(it.wholeDay); assertEquals(listOf("x"), it.overrides); assertEquals(7L, it.at) }
        val leer = Official(at = 7); assertSame(leer, mergeHours(leer, Official(wholeDay = true))); assertEquals(neu, mergeHours(null, neu))
        val ab = Official(wholeDay = true, derived = true); assertSame(alt, mergeHours(alt, ab)); mergeHours(neu.copy(at = 7), ab).let { assertTrue(it.derived && it.wholeDay); assertEquals(7L, it.at) }
    }
    @Test fun schliesstBald() {
        val s = Station("a", "A", lat = 0.0, lng = 0.0, isOpen = true, at = 1_000_000); val o = off(Triple("täglich", "06:00:00", "22:00:00"))
        fun l(t: String, limit: Int = 30) = openInfo(s, null, o, dt(t), 1_000_000).label(dt(t), limit)
        assertEquals("Schließt in 30 min (22:00)", l("2026-12-29T21:30")); assertEquals("Schließt in 1 min (22:00)", l("2026-12-29T21:59:30")); assertEquals("Geöffnet bis 22:00", l("2026-12-29T21:29")); assertEquals("Geöffnet bis 22:00", l("2026-12-29T21:50", 0))
        assertEquals("Durchgehend geöffnet", openInfo(s, ALWAYS, null, dt("2026-12-29T23:50"), 0).label(dt("2026-12-29T23:50"), 60)); assertFalse("Schließt" in l("2026-12-29T22:10"))
    }
    @Test fun kraftstoffFehlt() {
        fun e(id: String, e10: Int?, diesel: Int?) = Entry(Station(id, id, lat = 0.0, lng = 0.0, e10 = e10, diesel = diesel), 1.0, true)
        val l = listOf(e("beides", 1700, 1600), e("diesel", null, 1600), e("unbekannt", null, null))
        assertEquals(listOf("beides", "unbekannt"), arrange(l, Settings()).map { it.s.id }); assertEquals(3, arrange(l, Settings(showLacking = true)).size); assertEquals(listOf("beides", "diesel", "unbekannt"), arrange(l, Settings(fuel = Fuel.DIESEL)).map { it.s.id })
        assertEquals(1835, average(listOf(1830, 1840))); assertNull(average(emptyList()))
    }
    @Test fun ruhezeit() {
        val n = Settings(quiet = true); assertEquals(listOf(true, true, false, false), listOf(1320, 0, 420, 1319).map(n::quietAt)); assertFalse(Settings().quietAt(0))
        val t = n.copy(quietFrom = 600, quietTo = 660); assertEquals(listOf(false, true, false), listOf(599, 600, 660).map(t::quietAt))
    }
    @Test fun ausnahmeOhneZeitraum() {
        val s = Station("a", "A", lat = 0.0, lng = 0.0, isOpen = true, at = 9 * DAY); val o = off(Triple("täglich", "06:00:00", "22:00:00")).copy(overrides = listOf("unklar"), at = 8 * DAY)
        assertEquals("Geöffnet", openInfo(s, null, o, dt("2026-12-29T12:00"), 9 * DAY).text); assertEquals("Geöffnet bis 22:00", openInfo(s, null, o.copy(at = DAY), dt("2026-12-29T12:00"), 9 * DAY).text)
    }
    @Test fun kartenname() { assertEquals("OIL! Automatenstation", mapLabel("OIL! (Automatenstation)")); assertEquals("A B", mapLabel("A ((B")) }
    private fun ort(id: String, lat: Double, lng: Double, r: Int = 5) = Place(id, id, lat, lng, r)
    private fun fav(id: String, lat: Double, lng: Double) = Station(id, id, lat = lat, lng = lng)
    @Test fun planung() {
        // 35 km auseinander: Vom ersten Ort aus nicht erreichbar, mit verschobenem Mittelpunkt schon
        val a = ort("a", 51.0, 10.0); val b = ort("b", 51.0, 10.5); val s = plan(listOf(a, b), emptyList()).single()
        assertEquals(setOf("a", "b"), s.places); assertEquals(10.25, s.lng, .02); assertTrue(s.radius!! in 22.0..23.5)
        plan(listOf(a), emptyList()).single().let { assertEquals(5.1, it.radius!!, .001); assertEquals(51.0, it.lat, .0) } // allein: der eigene Umkreis mit Reserve für die gerundete Mitte
        val far = ort("c", 53.0, 10.0); assertEquals(listOf(setOf("c"), setOf("a", "b")), plan(listOf(far, a, b), emptyList()).map { it.places }) // gewählter Ort zuerst
        assertEquals(listOf(setOf("a"), setOf("b")), plan(listOf(ort("a", 51.0, 10.0, 25), b), emptyList()).map { it.places })
        // Bis zehn Favoriten: eine Preisabfrage, außer ein Ort kommt gleich mit; darüber ein Kreis, wenn er mehr schafft
        val f = List(10) { fav("f$it", 48.0 + it, 9.0) }; plan(emptyList(), f).single().let { assertNull(it.radius); assertEquals(10, it.favs.size) }
        val n = List(30) { fav("n$it", 51.0 + it * .002, 10.1) }; plan(listOf(far, a), n, favsFirst = true).let { assertEquals(30, it[0].favs.size); assertEquals(setOf("a"), it[0].places); assertEquals(2, it.size) }
        assertEquals(listOf(10, 10, 1), plan(emptyList(), List(21) { fav("w$it", 47.5 + it * .33, 9.0) }).map { it.favs.size })
        // Mitfahrer: Nahes kommt mit, Entferntes löst keine eigene Anfrage aus
        plan(listOf(a), emptyList(), spare = listOf(b, far), spareFavs = n + f).single().let { assertEquals(setOf("a", "b"), it.places); assertTrue(it.favs.containsAll(n.map { x -> x.id })) }
        assertEquals(emptyList<Step>(), plan(emptyList(), emptyList(), spare = listOf(a), spareFavs = n))
        plan(listOf(a), listOf(n[0]), single = setOf("n0")).let { assertEquals(2, it.size); assertNull(it[1].radius) }
    }
    @Test fun planungVollstaendig() { val r = java.util.Random(7)
        repeat(300) {
            val p = List(1 + r.nextInt(6)) { ort("p$it", 50 + r.nextDouble(), 9 + r.nextDouble() * 1.5, 1 + r.nextInt(25)) }; val f = List(r.nextInt(25)) { i -> if (i < p.size) fav("f$i", p[i].lat + r.nextDouble() / 10_000, p[i].lng) else fav("f$i", 50 + r.nextDouble(), 9 + r.nextDouble() * 1.5) } // auch direkt neben Orten
            val s = plan(p, f, r.nextBoolean()); assertEquals(p.map { it.id }.toSet(), s.flatMap { it.places }.toSet()); assertEquals(f.map { it.id }.toSet(), s.flatMap { it.favs }.toSet())
            s.forEach { x -> if (x.radius == null) assertTrue(x.favs.size in 1..10) else { assertTrue(x.radius!! <= 25.0)
                p.filter { it.id in x.places }.forEach { assertTrue(x.covers(it)) }; f.filter { it.id in x.favs }.forEach { assertTrue(distanceKm(x.lat, x.lng, it.lat, it.lng) <= x.radius!! - .05) } } }
        } }
    @Test fun webseiten() {
        fun b(t: String) = brandSite(Station("a", "Star Tank", t, lat = 0.0, lng = 0.0))
        assertEquals("https://www.aral.de", b("ARAL")); assertEquals("https://www.orlen-deutschland.de", b("ORLEN Express")); assertEquals("https://www.oil-tankstellen.de", b("OIL! (Automatenstation)")); assertEquals("https://www.enilive.de", b("AGIP ENI")); assertEquals("https://www.v-markt.de", b("V-Markt"))
        assertEquals("https://www.star.de", b("star")); listOf("", "Freie Tankstelle", "Team Müller", "bft-Tankstelle").forEach { assertNull(it, b(it)) }
        assertEquals("https://www.beispiel.de", webAddress(" www.beispiel.de ")); assertEquals("http://müller.de/a?b=1", webAddress("HTTP://müller.de/a?b=1")); assertEquals("https://a.de:8080/x", webAddress("a.de:8080/x"))
        listOf("", "aral", "javascript:alert(1)", "ftp://a.de", "file:///etc/x.de", "a b.de", "https://", "https://nutzer@a.de").forEach { assertNull(it, webAddress(it)) }
        val lang = webAddress("a.de/" + "x".repeat(1990)); assertTrue(lang == null || webAddress(lang) == lang); val u = webAddress("müller.de")!!; assertEquals(u, webAddress(u)); assertEquals("aral.de", webLabel("https://www.aral.de/"))
        val s = Station("a", "A", "ARAL", lat = 0.0, lng = 0.0); assertEquals("https://x.de", AppData(webs = mapOf("a" to "https://x.de")).web(s)); assertEquals("https://www.aral.de", AppData().web(s))
    }
    @Test fun detailpreise() {
        val p = parseDetailPrices("""{"ok":true,"station":{"id":"x","isOpen":true,"e5":1.409,"e10":false,"diesel":1.129}}""")!!
        assertTrue(p.open); assertEquals(1409, p.e5); assertNull(p.e10); assertTrue(parseDetailPrices("""{"ok":true,"station":{"isOpen":false}}""")!!.keep)
    }
    @Test fun eigeneNamen() {
        val s = Station("a", "Aral Musterstadt", "ARAL", lat = 48.0, lng = 12.0); val d = AppData().renamed(s, "  An der Arbeit ")
        assertEquals("An der Arbeit", d.name(s)); assertEquals("ARAL", d.name(s.copy(id = "b")).also { assertEquals("ARAL", s.title) })
        assertEquals(emptyMap<String, String>(), d.renamed(s, " ").names); assertEquals("ARAL", d.renamed(s, "ARAL").name(s))
    }

    // ---- Automatische Sicherung ----
    private fun ms(t: String) = LocalDateTime.parse(t).atZone(BERLIN).toInstant().toEpochMilli()
    /** Sichert zu den Zeitpunkten [at] und dünnt jedes Mal aus, wie es die App tut */
    private fun kept(at: List<Long>, keep: Int): List<Long> { var l = emptyList<Long>(); at.forEach { t -> l = l + t; l = l - Keep.surplus(l, keep, t).toSet(); assertTrue(l.size <= keep) }; return l }
    @Test fun sicherungAusduennen() { val start = ms("2026-01-01T08:00:00")
        // Zehn Änderungen täglich über ein Jahr: Die alten Stände verschwinden trotzdem nicht
        val busy = (0 until 365).flatMap { d -> (0 until 10).map { start + d * DAY + it * HOUR } }
        for (keep in listOf(3, 4, 5, 8, 30, 100)) { val l = kept(busy, keep); val now = busy.last(); assertEquals(keep, l.size); assertEquals("ältester bei $keep", start, l.first()); assertEquals(now, l.last()) }
        val eight = kept(busy, 8); val age = eight.map { (busy.last() - it) / DAY.toDouble() }; assertEquals(busy.takeLast(3), eight.takeLast(3)); assertTrue("$age", age.any { it in 60.0..300.0 } && age.any { it in 3.0..60.0 })
        val thirty = kept(busy, 30).map { (busy.last() - it) / DAY.toDouble() }; listOf(1.0 to 7.0, 7.0 to 30.0, 30.0 to 100.0, 100.0 to 360.0).forEach { (a, b) -> assertTrue("$a–$b: $thirty", thirty.any { it in a..b }) }
        // Wenige Stände, ein einziger und über Jahre: Der älteste weicht erst, wenn ein anderer ein Jahr alt ist
        assertEquals(listOf(busy.last()), kept(busy, 1)); assertEquals(listOf(start, busy.last()), kept(busy, 2)); assertEquals(emptyList<Long>(), Keep.surplus(busy.take(8), 8, busy[8]))
        val weeks = (0 until 520).map { start + it * 7 * DAY }; val ten = kept(weeks, 8); val old = (weeks.last() - ten.first()) / DAY; assertTrue("$old", old in 365..1500); assertTrue(ten.zipWithNext().all { (a, b) -> b - a < 400 * DAY })
        // Anzahl verkleinert, Uhr verstellt, gleiche Zeitpunkte: kein Absturz, die Anzahl stimmt
        assertEquals(3, (busy.take(50).let { it - Keep.surplus(it, 3, it.last()).toSet() }).size); assertEquals(20, Keep.surplus(busy.take(30), 10, start - DAY).size); assertEquals(29, Keep.surplus(busy.take(30), 0, busy[30]).size)
    }
    @Test fun sicherungZeitplan() { val now = ms("2026-12-30T12:00:00"); val m = 60_000L
        assertEquals(5 * m, Keep.wait(now, now, 0, Every.CHANGE)); assertEquals(m, Keep.wait(now, now, 0, Every.CHANGE, true))
        assertEquals(2 * m, Keep.wait(now, now - 28 * m, now - HOUR, Every.CHANGE)); assertEquals(0L, Keep.wait(now, now - HOUR, now - 2 * HOUR, Every.CHANGE)) // immer neue Änderungen schieben nicht endlos auf
        assertEquals(DAY - HOUR, Keep.wait(now, now, now - HOUR, Every.DAY)); assertEquals(5 * m, Keep.wait(now, now, now - 8 * DAY, Every.WEEK)); assertEquals(20 * DAY, Keep.wait(now, now, now - 10 * DAY, Every.MONTH)); assertEquals(5 * m, Keep.wait(now, now, now + DAY, Every.WEEK)) // Uhr zurückgestellt
        val n = Keep.name(now, "0a1b2c3d"); assertEquals("Spritpreise-Auto-2026-12-30_12-00-00-0a1b2c3d.json", n); assertEquals(now to "0a1b2c3d", Keep.parse(n)); assertEquals(now to "0a1b2c3d", Keep.parse(n.replace(".json", " (1).json")))
        listOf("Spritpreise-Sicherung-2026-12-30.json", "$n.teil", "x$n", n.replace("12-30_", "13-30_"), "Urlaub.json").forEach { assertNull(it, Keep.parse(it)) }
    }
    @Test fun sicherungAenderung() { val s = Station("a", "A", lat = 1.0, lng = 1.0, e10 = 1700, at = 5); val p = Place("p", "Hier", 1.0, 1.0, gps = true); val d = AppData(places = listOf(p), favs = listOf(s), alarms = mapOf("a" to Alarm(Fuel.E10, 1600)), vehicles = listOf(Vehicle("v", "V")), settings = Settings(origin = Origin("", 1.0, 1.0, true)))
        fun same(x: AppData) = Keep.content(x) == Keep.content(d)
        assertTrue(same(d.copy(favs = listOf(s.copy(e10 = 1650, at = 9, isOpen = true)), selected = "p", vehicle = "v", places = listOf(p.copy(lat = 2.0)), alarms = mapOf("a" to Alarm(Fuel.E10, 1600, false)), settings = d.settings.copy(origin = Origin("", 2.0, 2.0, true)))))
        assertFalse(same(d.copy(vehicles = listOf(Vehicle("v", "V", fills = listOf(fill(0, 1, 0.0))))))); assertFalse(same(d.copy(favs = emptyList()))); assertFalse(same(d.copy(alarms = mapOf("a" to Alarm(Fuel.E10, 1500))))); assertFalse(same(d.copy(places = listOf(p.copy(radius = 9))))); assertTrue(Keep.empty(AppData())); assertFalse(Keep.empty(d)) }

    // ---- Statistik ----
    private fun day(t: String) = LocalDate.parse(t); private fun at(t: String, km: Int, l: Double, cost: Int? = null, name: String? = null, id: String? = null) = Fill(ms("${t}T12:00:00"), km, l, cost, station = id, name = name)
    @Test fun zeitraeume() { val t = day("2026-12-30"); fun of(r: Range, free: Days? = null, now: LocalDate = t) = Frame.of(r, now, day("2024-03-05"), day("2026-12-20"), free)
        fun d(a: String, b: String) = Days(day(a), day(b))
        assertEquals(Frame(d("2026-10-01", "2026-12-30"), d("2026-07-01", "2026-09-30"), d("2025-10-01", "2025-12-30")), of(Range.M3)); assertEquals(Frame(d("2026-01-01", "2026-12-30"), null, d("2025-01-01", "2025-12-30")), of(Range.M12)); assertEquals(of(Range.M12), of(Range.YEAR))
        assertEquals(Frame(d("2024-03-05", "2026-12-30")), of(Range.ALL)); assertEquals(d("2026-12-30", "2026-12-30"), Frame.of(Range.ALL, t, null, null, null).span)
        assertEquals(Frame(d("2026-02-01", "2026-02-28"), d("2026-01-01", "2026-01-31"), d("2025-02-01", "2025-02-28")), of(Range.FREE, d("2026-02-01", "2026-02-28"))); assertEquals(d("2024-02-01", "2024-02-29"), of(Range.FREE, d("2025-02-01", "2025-02-28")).lastYear)
        assertEquals(Frame(d("2026-05-10", "2026-05-19"), d("2026-04-30", "2026-05-09"), d("2025-05-10", "2025-05-19")), of(Range.FREE, d("2026-05-10", "2026-05-19"))); assertEquals(Frame(d("2025-01-01", "2025-12-31"), null, d("2024-01-01", "2024-12-31")), of(Range.FREE, d("2025-01-01", "2025-12-31"))); assertNull(of(Range.FREE, d("2024-01-01", "2025-12-31")).lastYear); assertNull(of(Range.FREE, d("2026-01-01", "2026-12-30")).before)
        // Abschnitte lückenlos, am Rand gekürzt und nie zu viele für ein Handy
        listOf(d("2026-12-30", "2026-12-30"), d("2026-11-15", "2026-12-30"), of(Range.M3).span, of(Range.M12).span, d("2023-02-10", "2026-12-30"), d("2008-05-01", "2026-12-30")).forEach { s -> val b = buckets(s); assertEquals(s.from, b.first().span.from); assertEquals(s.to, b.last().span.to); assertTrue(b.zipWithNext().all { (x, y) -> x.span.to.plusDays(1) == y.span.from }); assertTrue("${b.size}", b.size in 1..20) }
        assertEquals(12, buckets(of(Range.M12).span).size); assertEquals(Grain.WEEK, buckets(d("2026-11-15", "2026-12-30"))[0].step); assertEquals(Grain.QUARTER, buckets(d("2024-03-05", "2026-12-30"))[0].step); assertEquals(d("2024-03-05", "2024-03-31"), buckets(d("2024-03-05", "2026-12-30"))[0].span) }
    @Test fun statistik() { val fills = listOf(at("2025-09-01", 1000, 0.0)) + (0 until 16).map { m -> at(day("2025-09-15").plusMonths(m.toLong()).toString(), 1500 + 500 * m, 30.0 + if (m >= 12) 3 else 0, 5100 + 30 * m, if (m % 2 == 0) "Aral" else null, if (m == 0) "id" else null) }; val v = Vehicle("a", "A", fills = fills); val t = day("2026-12-30")
        val p = Frame.of(Range.M3, t, null, null, null); val s = Stats(listOf(v), p.span); assertEquals(3, s.fills.size); assertEquals(1500, s.sums.km); assertEquals(v.fills.takeLast(3).reversed(), s.fills.map { it.fill })
        s.Against(s.part(p.before!!)).let { assertEquals(0, it.km); assertEquals(6, it.liters); assertEquals(2, it.cost); assertNotNull(it.price); assertEquals(6, it.per100) }; assertNotNull(s.Against(s.part(p.lastYear!!)).cost)
        // Das Tankbuch begann erst mitten im früheren Zeitraum: Summen nicht vergleichen, Durchschnitte schon
        val half = Stats(listOf(v), Days(day("2026-06-01"), t)); half.Against(half.part(Days(day("2025-06-01"), day("2025-12-30")))).let { assertNull(it.cost); assertNull(it.km); assertNotNull(it.price); assertNotNull(it.per100) }; half.Against(half.part(Days(day("2024-01-01"), day("2024-12-30")))).let { assertNull(it.price); assertNull(it.per100) }
        // Ohne Betrag wäre der Vergleich der Kosten falsch
        val free = v.copy(fills = fills.dropLast(1) + fills.last().copy(cost = null)); Stats(listOf(free), p.span).let { assertEquals(1, it.unpaid); assertNull(it.Against(it.part(p.before!!)).cost) }
        // Ein später angelegtes Fahrzeug darf nicht wie gestiegene Kosten aussehen, ein unbenutztes stört nicht
        val late = Vehicle("b", "B", fills = listOf(at("2026-10-01", 100, 0.0), at("2026-10-10", 600, 40.0, 7000), at("2026-11-10", 1100, 40.0, 7000), at("2026-12-10", 1600, 40.0, 7000)))
        Stats(listOf(v, late), p.span).let { b -> assertFalse(b.Against(b.part(p.before!!)).any) }; Stats(listOf(v, Vehicle("c", "C")), p.span).let { b -> b.Against(b.part(p.before!!)).let { assertEquals(2, it.cost); assertNotNull(it.price) } }
        // Fehlende Tankfüllungen machen Summen unvollständig, auch wenn die Lücke erst nach dem Zeitraum endet
        fun gap(i: Int) = Stats(listOf(v.copy(fills = fills.mapIndexed { k, f -> if (k == i) f.copy(gap = true) else f })), p.span)
        listOf(16, 14, 11).forEach { i -> gap(i).let { g -> g.Against(g.part(p.before!!)).let { assertNull(it.cost); assertNull(it.liters); assertNotNull(it.price) } } }; gap(5).let { g -> assertEquals(2, g.Against(g.part(p.before!!)).cost) }
        // Lange Strecke von weit vor dem Zeitraum
        assertNull(s.early); assertEquals(500, Stats(listOf(v.copy(fills = fills.filterIndexed { i, _ -> i !in 10..13 })), p.span).early!!.km.coerceAtMost(500))
        val all = Stats(listOf(v), Days(day("2025-01-01"), t)); assertEquals(16, all.fills.size); assertEquals(16, all.prices(v).size); assertTrue(all.prices(v).zipWithNext().all { (a, b) -> a.day <= b.day }); assertEquals(all.sums.cost, buckets(all.span).sumOf { all.part(it.span).sums.cost }); assertEquals(all.sums.km, buckets(all.span).sumOf { all.part(it.span).sums.km }); assertEquals(v.total.per100!!, all.sums.per100!!, .0001)
        all.stations().let { l -> assertEquals(listOf("Aral", null), l.map { it.name }); assertEquals(listOf(8, 8), l.map { it.fills.size }) } // mit und ohne ID eingetragen: dieselbe
        all.records().let { r -> assertEquals(fills.filter { it.price != null }.minBy { it.price!! }, r.cheapest!!.fill); assertEquals(6.0, r.lowest!!.value, .0001); assertEquals(500, r.longest!!.first.km) }; assertFalse(Stats(listOf(v), Days(day("2026-12-01"), t)).records().any); assertEquals(0, Stats(emptyList(), p.span).fills.size)
        // Alle Fahrzeuge zusammen; fehlt davor eine Füllung, ist die Strecke kein Rekord
        val w = Vehicle("b", "B", fills = listOf(at("2026-10-01", 10, 0.0), at("2026-11-01", 9000, 40.0, 7000).copy(gap = true), at("2026-11-05", 9600, 40.0, 7000), at("2026-11-09", 10200, 40.0, 7000))); val both = Stats(listOf(v, w), p.span); assertEquals(6, both.fills.size); assertEquals(s.sums.cost + 21000, both.sums.cost); assertEquals(600, both.records().longest!!.first.km); assertEquals(2, both.uses(w).size); assertEquals(setOf("a", "b"), both.fills.map { it.car.id }.toSet()) }
    @Test fun achse() { listOf(0.0 to 1.0, 0.0 to 87.3, 1.599 to 1.799, 5.2 to 5.2, 0.0 to 12345.0, 1.739 to 1.7391, 0.0 to 0.0).forEach { (a, b) -> val l = de.local.spritpreise.ui.ticks(a, b); assertTrue("$a–$b: $l", l.size in 2..6 && l.first() <= a + 1e-9 && l.last() >= b - 1e-9 && l.zipWithNext().all { (x, y) -> y > x }) }; fun shown(a: Double, b: Double, n: Int = 0) = de.local.spritpreise.ui.ticks(a, b).let { l -> l.map { num(it, de.local.spritpreise.ui.digits(l, n)) } }
        assertEquals(listOf("6,00", "6,25", "6,50", "6,75"), shown(6.04, 6.71, 1)); assertEquals(listOf("0", "100", "200", "300"), shown(0.0, 205.0)); assertEquals(listOf("1,60", "1,70", "1,80", "1,90"), shown(1.61, 1.83, 2)) }
    @Test fun notizen() { val f = listOf(fill(0, 1000, 0.0), fill(5, 1500, 30.0, 5000).copy(note = "Öl; \"5W30\"\n12.03.2026; nachgefüllt", photo = "474e5046-deaf-4f9b-9a32-9797b778f047.jpg"), fill(9, 2000, 30.0, 5000).copy(note = "=1+1")); val v = Vehicle("a", "A", fills = f)
        val t = Csv.export(v); assertFalse("jpg" in t); assertTrue(t.lines()[0].trim().endsWith(";Notiz")); val r = Csv.read(t, v.copy(fills = emptyList()), false, LocalDate.of(2026, 12, 30))!!; assertEquals(3, r.new); assertEquals(listOf(null, "Öl; \"5W30\" 12.03.2026; nachgefüllt", "=1+1"), r.vehicle.fills.map { it.note })
        Csv.read(t, v, false, LocalDate.of(2026, 12, 30))!!.let { assertEquals(3, it.same); assertEquals(v, it.vehicle) }; Csv.read(t.replace("nachgefüllt", "neu"), v, false, LocalDate.of(2026, 12, 30))!!.let { assertEquals(1, it.differs.size); assertEquals(v, it.vehicle) } // Notiz im Eintrag bleibt
        assertEquals(setOf("474e5046-deaf-4f9b-9a32-9797b778f047.jpg"), AppData(vehicles = listOf(v)).photos); assertTrue(Photos.valid(f[1].photo!!)); listOf("../daten/app.json", "x.jpg", "474e5046-deaf-4f9b-9a32-9797b778f047.jpg/..", "", "474E5046-DEAF-4F9B-9A32-9797B778F047.jpg").forEach { assertFalse(it, Photos.valid(it)) } }

    @Test fun verschluesselt() { val pw = "Drei Bären im Wald"; val s = Seal.create(pw); val data = kotlin.random.Random(1).nextBytes(200_000); val photos = listOf("0a0a0a0a-1111-4222-8333-444444444444.jpg")
        fun seal(x: Secret, b: ByteArray) = java.io.ByteArrayOutputStream().also { o -> Seal.write(x, photos, o).use { it.write(b) } }.toByteArray()
        fun read(b: ByteArray, k: ByteArray) = Seal.read(b.inputStream(), k).use { it.readBytes() }
        fun fails(f: () -> Unit) = try { f(); false } catch (_: java.io.IOException) { true }
        val file = seal(s, data); assertTrue(read(file, s.key).contentEquals(data)); assertTrue(read(seal(s, ByteArray(0)), s.key).isEmpty())
        // Jede Datei ist mit dem Passwort allein lesbar, auch mit anders zusammengesetzten Umlauten und Leerzeichen am Rand
        val h = Seal.head(file.inputStream())!!; assertEquals(photos, h.photos); assertEquals(s.lock, h.lock); assertTrue(Seal.open(h.lock, " Drei Ba\u0308ren im Wald ")!!.key.contentEquals(s.key)); assertNull(Seal.open(h.lock, "Drei Baeren im Wald"))
        // Neues Passwort, gleicher Schlüssel: Altes lässt sich weiter lesen, das alte Passwort öffnet das neue Schloss nicht
        val n = Seal.change(s, "ganz anderes Wort"); assertTrue(n.key.contentEquals(s.key)); assertEquals(s.lock.id, n.lock.id); assertNotEquals(s.lock.tag, n.lock.tag); assertNull(Seal.open(n.lock, pw)); assertTrue(read(file, Seal.open(n.lock, "ganz anderes Wort")!!.key).contentEquals(data))
        // Beschädigtes, Gekürztes, Verändertes und Fremdes fällt auf
        listOf(file.copyOf(file.size - 1), file.copyOf(file.size - 65_536), file.copyOf(500), file.clone().also { it[file.size / 2] = (it[file.size / 2] + 1).toByte() }).forEach { b -> assertTrue(fails { read(b, s.key) }) }
        val head = String(file, 13, 60, Charsets.ISO_8859_1).indexOf("\"t\":3"); assertTrue(head > 0); assertTrue(fails { read(file.clone().also { it[13 + head + 4] = '4'.code.toByte() }, s.key) }); assertTrue(fails { read(file, Seal.create("x").key) })
        assertNull(Seal.head("{\"format\":1}".toByteArray().inputStream())); assertNull(Seal.head(ByteArray(3).inputStream())); assertTrue(fails { Seal.head(file.copyOf(40).inputStream()) }); assertTrue(fails { Seal.head((file.copyOf(9) + byteArrayOf(127, 0, 0, 0) + ByteArray(50)).inputStream()) })
        listOf(s.lock.copy(m = 2_000_000), s.lock.copy(t = 99), s.lock.copy(p = 0), s.lock.copy(id = "../x"), s.lock.copy(salt = "?"), s.lock.copy(key = "")).forEach { l -> assertFalse(l.sane); assertTrue(fails { Seal.open(l, pw) }) }
        // Fotos: Größe vorher bekannt, an ihren Namen gebunden
        listOf(1, 65_000, 65_536, 200_000).forEach { k -> val o = java.io.ByteArrayOutputStream(); Seal.writePhoto(s, photos[0], data.copyOf(k).inputStream(), o); assertEquals(o.size().toLong(), Seal.size(k.toLong())); assertTrue(Seal.readPhoto(s.key, photos[0], o.toByteArray().inputStream()).use { it.readBytes() }.contentEquals(data.copyOf(k))); assertTrue(fails { Seal.readPhoto(s.key, "anders.jpg", o.toByteArray().inputStream()).use { it.readBytes() } }) }
        assertEquals(photos[0] to s.lock.id, Seal.photo(Seal.photo(photos[0], s.lock.id))); assertNull(Seal.photo(photos[0])); assertTrue(Regex("([a-z2-9]{4}-){4}[a-z2-9]{4}").matches(Seal.suggest())); assertNotEquals(Seal.suggest(), Seal.suggest())
        // Namen der Stände
        val at = 1_798_639_248_000; val name = Keep.name(at, "f7334640", s.lock); assertEquals(at to "f7334640", Keep.parse(name)); assertEquals(s.lock.id to s.lock.tag, Keep.lock(name)); assertNull(Keep.lock(Keep.name(at, "f7334640"))); assertNotNull(Keep.parse(name.replace(".spritbak", " (1).spritbak")))
        val fall = java.time.Instant.parse("2026-10-25T00:30:00Z").toEpochMilli(); assertNotEquals(Keep.name(fall, "f7334640"), Keep.name(fall + HOUR, "f7334640")); listOf(fall, fall + HOUR, fall + 2 * HOUR).forEach { assertEquals(it, Keep.parse(Keep.name(it, "f7334640"))!!.first) }
        // Öffnet sich auch in Zukunft: feste Datei aus dieser Fassung
        val lock = Lock(32768, 3, 1, "gBx9XTn0nVEmfYDDkuzijA==", "snu8nU8oQk+RX7iKFzeT4QKIgDkpfHsCBjK0leDjH0MjgfuV1pAcdw51GubGAPqn6IyX9VNLs4aKYYsO", "8e2e10db"); assertNotNull(Seal.open(lock, "Passwort 1.11")) }

    @Test fun pauseUndUnbekannt() {
        fun s(a: Int, b: Int) = Span(a * 60, b * 60).split()
        assertEquals(listOf(Span(480, 720), Span(840, 1080)), s(8, 18)); assertEquals(listOf(Span(840, 1050), Span(1110, 1320)), s(14, 22)); assertNull(s(8, 10)); assertNull(s(8, 8)); assertNull(s(22, 6)); assertEquals(listOf(Span(1080, 1350), Span(1410, 240)), s(18, 4))
        // Nie länger offen als vorher, immer mit echter Pause am selben Tag
        for (a in 0 until 1440 step 30) for (b in 30..1440 step 30) Span(a, b).let { o -> o.split()?.let { (x, y) -> assertEquals(a, x.from); assertEquals(b, y.to); assertTrue("$o", x.from < x.to && x.to < y.from && y.end == o.end) } }
        assertEquals(listOf(Span(0, 1440)), listOf(Span(480, 480)).whole())
        val n = Station("a", "", lat = 0.0, lng = 0.0); val t = dt("2026-12-29T12:00"); openInfo(n, null, null, t, HOUR).let { assertFalse(it.known || it.open) }; assertTrue(openInfo(n, ALWAYS, null, t, HOUR).run { known && open }); assertTrue(openInfo(n.copy(at = HOUR), null, null, t, HOUR).run { known && !open })
        val newer = "SPRITBAK".toByteArray() + 2 + ByteArray(20); assertEquals(tr(S.err_newer), runCatching { Seal.head(newer.inputStream()) }.exceptionOrNull()?.message)
    }
}
