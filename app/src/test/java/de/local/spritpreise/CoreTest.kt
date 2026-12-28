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
    @Test fun geschlossenBeendetPreis() {
        val t = 1_800_000_000_000L; val s = segments(listOf(Obs(t, t, 1700), Obs(t + HOUR, t + 8 * HOUR, 0), Obs(t + 9 * HOUR, t + 9 * HOUR, 1750)), 0, t + 10 * HOUR)
        assertEquals(listOf(1700, 1750), s.map { it.price }); assertEquals(t + HOUR, s[0].b)
    }
    @Test fun verlauf() {
        val t = 1_800_000_000_000L
        val s = segments(listOf(Obs(t, t, 1700), Obs(t + 2 * HOUR, t + 3 * HOUR, 1800)), 0, t + 30 * HOUR)
        assertEquals(t + 2 * HOUR, s[0].b); assertEquals(t + 9 * HOUR, s[1].b)
        assertEquals((1700 * 2 + 1800 * 7) / 9.0, stats(s)!!.avg.toDouble(), .6)
    }
    @Test fun tageszeit() {
        val z = ZoneId.of("Europe/Berlin"); val start = LocalDate.of(2026, 11, 2).atStartOfDay(z).toInstant().toEpochMilli()
        val obs = (0 until 5 * 24).map { h -> Obs(start + h * HOUR, start + h * HOUR + HOUR / 2, 1700 + h / 24 * 30 + if (h % 24 in 18..20) -60 else 0) }
        val p = hourProfile(segments(obs, 0, start + 5 * DAY), z)!!
        assertEquals(18 to 21, cheapestHours(p)); assertNull(hourProfile(segments(obs.take(40), 0, start + 40 * HOUR), z))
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
        val g = RateGate(3, 60_000); assertEquals(listOf(0L, 0L, 0L, 60_000L), List(4) { g.take(0) }); assertEquals(0L, g.take(60_000)); assertEquals(30_000L, g.take(90_000))
    }
    @Test fun eigeneNamen() {
        val s = Station("a", "Aral Musterstadt", "ARAL", lat = 48.0, lng = 12.0); val d = AppData().renamed(s, "  An der Arbeit ")
        assertEquals("An der Arbeit", d.name(s)); assertEquals("ARAL", d.name(s.copy(id = "b")).also { assertEquals("ARAL", s.title) })
        assertEquals(emptyMap<String, String>(), d.renamed(s, " ").names); assertEquals("ARAL", d.renamed(s, "ARAL").name(s))
    }
}
