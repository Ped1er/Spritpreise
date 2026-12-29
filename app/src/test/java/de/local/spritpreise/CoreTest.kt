package de.local.spritpreise

import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class CoreTest {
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
    @Test fun sortierung() {
        fun e(id: String, p: Int?, km: Double, open: Boolean = true) = Entry(Station(id, id, brand = "Aral", lat = 0.0, lng = 0.0, e10 = p), km, open)
        val l = listOf(e("nah", 1700, 1.0), e("fern", 1690, 20.0), e("zu", 1500, 1.0, false), e("ohne", null, .1))
        assertEquals(listOf("fern", "nah", "zu", "ohne"), arrange(l, Settings()).map { it.s.id })
        assertEquals("nah", arrange(l, Settings(sort = Sort.TOTAL))[0].s.id); assertEquals("ohne", arrange(l, Settings(sort = Sort.DISTANCE))[0].s.id)
        assertEquals(3, arrange(l, Settings(onlyOpen = true)).size); assertEquals(4, arrange(l, Settings(brands = setOf("ARAL"))).size)
    }
    @Test fun alarm() {
        var a = Alarm(Fuel.E5, 1700); fun step(p: Int?): Boolean { val (n, hit) = a.check(p); a = n; return hit }
        assertEquals(listOf(false, true, false, false, false, true), listOf(1750, 1700, 1690, null, 1710, 1699).map(::step))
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
        val saved = mutableListOf<Long?>(); val g = RateGate(60_000, null) { saved += it }
        assertEquals(listOf(0L, 60_000L, 1L, 0L), listOf(1_000L, 1_000L, 60_999L, 61_000L).map(g::take)); assertEquals(listOf<Long?>(1_000L, 61_000L), saved)
        g.done(75_000); assertEquals(1L, g.take(134_999)); assertEquals(0L, g.take(135_000)) // zählt ab Ende der Anfrage
        g.free(1); assertTrue(g.take(135_001) > 0); g.free(135_000); assertEquals(0L, g.take(135_001)) // Server nie erreicht
        assertEquals(50_000L, RateGate(60_000, 100_000).take(110_000)); assertEquals(0L, RateGate(60_000, 100_000).take(5_000)) // App-Neustart, Geräteneustart
    }
    private fun ort(id: String, lat: Double, lng: Double, r: Int = 5) = Place(id, id, lat, lng, r)
    private fun fav(id: String, lat: Double, lng: Double) = Station(id, id, lat = lat, lng = lng)
    @Test fun planung() {
        // 35 km auseinander: Vom ersten Ort aus nicht erreichbar, mit verschobenem Mittelpunkt schon
        val a = ort("a", 51.0, 10.0); val b = ort("b", 51.0, 10.5); val s = plan(listOf(a, b), emptyList()).single()
        assertEquals(setOf("a", "b"), s.places); assertEquals(10.25, s.lng, .02); assertTrue(s.radius!! in 22.0..23.5)
        plan(listOf(a), emptyList()).single().let { assertEquals(5.0, it.radius!!, .001); assertEquals(51.0, it.lat, .0) } // allein: genau der eigene Umkreis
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
}
