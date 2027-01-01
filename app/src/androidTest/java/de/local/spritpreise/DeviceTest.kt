package de.local.spritpreise

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.*
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Alarm, Zeitplan, Sicherung und Abfragelimit mit erfundenen Preisen, ohne Server */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext; private val auto = inst.uiAutomation
    private val clock get() = android.os.SystemClock.elapsedRealtime()
    /** Limit leeren und mit [n] Anfragen belegen, die [ago] ms her sind */
    private fun gate(n: Int, ago: Long = 0) { Api.gate = RateGate(List(n) { clock - ago }).apply { strict = ctx.core.data.settings.strict } }
    /** Rückkehr zu einem Reiter lädt nichts neu, solange die Preise noch gelten; ohne Netz, das Limit ist belegt */
    @Test fun reiter() = runBlocking(Dispatchers.Main) { val core = ctx.core; core.update { AppData() }; core.changeKey("00000000-1111-2222-3333-444444444444"); core.settings { it.copy(auto = true) }; gate(3); core.foreground(true)
        try { fun s(at: Long) = Station("474e5046-deaf-4f9b-9a32-9797b778f047", "Test", "Test", lat = 52.5, lng = 13.4, e10 = 1700, isOpen = true, at = at)
            val now = System.currentTimeMillis(); val p = core.addPlace("Test", 52.5, 13.4, 5); core.caches[p.id] = PlaceCache(now, p.lat, p.lng, p.radius, listOf(s(now))); core.update { it.copy(favs = listOf(s(now))) }
            fun quiet(id: String) = core.loads[id] == null
            // Scheitert eine Prüfung sofort (Standort aus), darf sie nicht als laufend hängen bleiben, auch nicht beim zweiten Mal
            val c = Core.Check(); repeat(2) { n -> c.run(core.scope) { c.err = "$n" }; assertFalse(c.busy); assertEquals("$n", c.err) }; c.run(core.scope) { delay(50) }; assertTrue(c.busy); delay(200); assertFalse(c.busy)
            repeat(3) { core.show(false); assertTrue(quiet(p.id)); core.show(true); assertTrue(quiet(Core.FAVS)) }
            // Aktualisieren getippt, vor Ablauf der Minute gewechselt: Der alte Wunsch darf nicht bei jeder Rückkehr wieder aufleben
            core.show(false); core.refresh(); assertTrue(core.loads[p.id]!!.card); core.show(false); assertTrue(core.loads[p.id]!!.card) // nur kurz verdeckt: wartet weiter
            repeat(3) { core.show(true); assertTrue(quiet(Core.FAVS)); core.show(false); assertTrue(quiet(p.id)) }
            core.show(true); core.refresh(); assertTrue(core.loads[Core.FAVS]!!.card); repeat(3) { core.show(false); assertTrue(quiet(p.id)); core.show(true); assertTrue(quiet(Core.FAVS)) }
            // Geänderter Umkreis: Hier fehlen Preise, daher weiter laden, aber ohne erneute Karte
            core.show(false); core.changePlace(p.copy(radius = 9)); assertTrue(core.loads[p.id]!!.card); core.show(true); core.show(false); core.loads[p.id]!!.let { assertTrue(it.waitUntil > 0 && !it.card) }
            // App beim Warten verlassen: Später lädt nichts, was der Nutzer nicht mehr verlangt hat
            core.settings { it.copy(auto = false) }; core.foreground(false); delay(100); core.foreground(true); core.changePlace(p); core.caches[p.id] = PlaceCache(now, p.lat, p.lng, p.radius, listOf(s(now))); core.show(false)
            core.refresh(); assertNotNull(core.loads[p.id]); core.foreground(false); delay(500); core.foreground(true); core.show(false); assertTrue(quiet(p.id))
            // Kurz hintereinander zweimal geöffnet: Das alte Fenster meldet sich erst nach dem neuen ab
            val a = Any(); val b = Any(); core.foreground(false); core.foreground(true, who = a); core.foreground(true, who = b); core.foreground(false, who = a); core.show(false); core.refresh(); assertNotNull(core.loads[p.id]); core.foreground(false, who = b); delay(500); core.foreground(true); core.show(false); assertTrue(quiet(p.id))
            // Automatik beim Warten ausgeschaltet
            core.settings { it.copy(auto = true) }; core.caches[p.id] = PlaceCache(now - HOUR, p.lat, p.lng, p.radius, listOf(s(now - HOUR))); core.foreground(false); core.foreground(true); core.show(false); assertFalse(quiet(p.id)); core.settings { it.copy(auto = false) }; delay(500); assertTrue(quiet(p.id))
        } finally { core.foreground(false); core.changeKey(""); core.update { AppData() } } }

    /** Eine Tankstelle wird nur bei genauem Standort automatisch erkannt. Mit künstlichen Positionen, ohne Netz */
    @Test fun standort() = runBlocking(Dispatchers.Main) {
        suspend fun shell(c: String) = withContext(Dispatchers.IO) { auto.executeShellCommand(c).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { s -> s.readBytes() } } }
        val fine = android.Manifest.permission.ACCESS_FINE_LOCATION; listOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, fine).forEach { shell("pm grant ${ctx.packageName} $it") }
        shell("appops set ${ctx.packageName} android:mock_location allow"); shell("settings put secure location_mode 3")
        val core = ctx.core; core.update { AppData() }; core.changeKey(DEMO_KEY); core.settings { it.copy(auto = false) }
        shell("am start -W -n ${ctx.packageName}/de.local.spritpreise.MainActivity") // nur sichtbar bekommt die App einen Standort
        val m = ctx.getSystemService(android.location.LocationManager::class.java); val all = listOf("gps", "network", "fused").filter { it in m.allProviders }
        all.forEach { p -> runCatching { m.removeTestProvider(p) }; m.addTestProvider(p, false, false, false, false, false, false, false, 1, 1); m.setTestProviderEnabled(p, true) }
        /** [acc] = null: Gerät nennt keine Genauigkeit; [age]: Alter der Position in s; [then]: Genauigkeit nach einer Sekunde */
        suspend fun at(lat: Double, acc: Float?, age: Long = 0, then: Float? = acc): Core.Here? = coroutineScope { val begin = clock; val feed = launch { while (true) { val a = if (clock - begin > 1000) then else acc; all.forEach { p -> runCatching { m.setTestProviderLocation(p, android.location.Location(p).apply { latitude = lat; longitude = 13.4; if (a != null) accuracy = a; time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos() - age * 1_000_000_000 }) } }; delay(200) } }
            delay(500); try { core.here(3000) } finally { feed.cancel() } }
        fun s(id: String, lat: Double) = Station(id, id, lat = lat, lng = 13.4, e10 = 1700, isOpen = true, at = System.currentTimeMillis())
        fun known(vararg l: Station) { core.caches["test"] = PlaceCache(System.currentTimeMillis(), 52.5, 13.4, 5, l.toList()) }
        try { val far = s("b", 52.5020) // 222 m
            known(s("a", 52.5001), far)
            assertEquals("a", at(52.5, 8f)?.at?.id)
            all.forEach { m.removeTestProvider(it) }; delay(200); all.forEach { p -> m.addTestProvider(p, false, false, false, false, false, false, false, 1, 1); m.setTestProviderEnabled(p, true) }
            assertNull("50 s alt", at(52.5, 8f, 50)?.at); assertNull("ohne Genauigkeit", at(52.5, null)?.at); assertEquals("wird genauer", "a", at(52.5, 80f, then = 8f)?.at?.id); delay(11_000)
            assertNull("80 m ungenau", at(52.5, 80f)?.at); assertNull("2 km ungenau", at(52.5, 2000f)?.at)
            assertNull("zu weit weg", at(52.4980, 8f)?.at)
            known(s("a", 52.5001), s("b", 52.5004)); assertNull("zwei nebeneinander", at(52.5, 20f)?.at)
            known(s("a", 52.5001)); core.caches.remove("test"); core.update { it.copy(favs = listOf(s("a", 52.5001))) }; assertNull("Umgebung unbekannt", at(52.5, 8f)?.at)
        } finally { all.forEach { runCatching { m.removeTestProvider(it) } }; shell("appops set ${ctx.packageName} android:mock_location default"); core.caches.remove("test"); core.update { AppData() }; core.changeKey("") }
    }
    @Test fun ablauf() = runBlocking(Dispatchers.Main) {
        auto.grantRuntimePermission(ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val core = ctx.core; core.update { AppData() }; core.changeKey("00000000-1111-2222-3333-444444444444"); core.settings { it.copy(background = 1) }
        val now = System.currentTimeMillis(); val id = "474e5046-deaf-4f9b-9a32-9797b778f047"
        fun s(p: Int, open: Boolean = true) = Station(id, "Test", "Testmarke", lat = 52.5, lng = 13.4, e10 = p, isOpen = open, at = now)
        val nm = ctx.getSystemService(NotificationManager::class.java); nm.cancelAll()
        core.setAlarm(s(1800), Alarm(Fuel.E10, 1700)); assertTrue(core.isFav(id))
        core.observed(listOf(s(1800))); core.observed(listOf(s(1750))); core.observed(listOf(s(1650, false)))
        delay(500); assertEquals(0, nm.activeNotifications.size)
        core.observed(listOf(s(1690))); delay(1000); assertEquals(1, nm.activeNotifications.size); assertFalse(core.data.alarms[id]!!.armed)
        val work = withContext(Dispatchers.IO) { WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("verlauf").get() }
        assertTrue(work.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })

        core.update { it.copy(webs = mapOf(id to "https://beispiel.de")) }
        val b = core.backup(); assertFalse("444444444444" in b); core.update { it.copy(webs = emptyMap()) }
        // Sicherungen bis 1.1 enthalten noch den Preisverlauf
        core.restore(b.replaceFirst("{", """{"history":[["$id","1","2","0","1800","0"]],""")); assertEquals("https://beispiel.de", core.data.webs[id])
        suspend fun bad(t: String) = try { core.restore(t); false } catch (_: ApiException) { true }
        assertTrue(bad(b.replace("spritpreise-1", "y"))); core.restore(b.replace("https://beispiel.de", "intent://beispiel.de")); assertTrue(core.data.webs.isEmpty() && core.isFav(id))
        assertFalse("verlauf.db" in ctx.databaseList())

        // Limit belegt: Fehlerkarte statt Abfrage, schließen lässt die Abfrage weiter warten, Key-Wechsel bricht sie ab
        gate(3)
        assertTrue(try { Api.prices(DEMO_KEY, listOf(id), Rate.QUICK); false } catch (e: ApiException) { e.wait > 0 })
        core.foreground(true); core.show(true); core.refresh(); core.loads[Core.FAVS]!!.let { assertTrue(it.card && it.waitUntil > now) }
        core.dismiss(Core.FAVS); core.loads[Core.FAVS]!!.let { assertTrue(!it.card && it.waitUntil > now) }
        core.changeKey(DEMO_KEY); delay(200); assertNull(core.loads[Core.FAVS])

        // Beim Warten anderweitig aktualisiert: keine weitere Abfrage, das Limit bleibt unverbraucht
        gate(1, MIN_GAP - 1500); val again = async { core.refreshBackground(Core.FAVS) }
        delay(200); core.update { d -> d.copy(favs = d.favs.map { it.copy(at = System.currentTimeMillis()) }) }
        assertTrue(again.await()); assertNull(core.loads[Core.FAVS]); delay(1600); assertEquals(0L, Api.gate.peek(clock, Rate.STEADY))

        // Manuell: Öffnen lädt nichts, der Knopf schon
        core.settings { it.copy(auto = false) }; core.update { d -> d.copy(favs = d.favs.map { it.copy(at = 1) }) }; gate(3)
        core.show(true); assertNull(core.loads[Core.FAVS]); core.refresh(); assertTrue(core.loads[Core.FAVS]!!.waitUntil > 0)
        core.changeKey(DEMO_KEY); gate(3)
        val ort = core.addPlace("Test", 52.5, 13.4, 5); core.show(false); assertNull(core.loads[ort.id]); core.changePlace(ort.copy(radius = 7)); assertTrue(core.loads[ort.id]!!.waitUntil > 0); core.removePlace(ort.id); assertNull(core.loads[ort.id])

        // Automatisch: nur der gezeigte Ort, ein Wechsel verwirft den vorigen, zurückwechseln lädt ihn wieder
        core.settings { it.copy(auto = true) }; val x = core.addPlace("X", 53.5, 10.0, 5); val y = core.addPlace("Y", 48.1, 11.6, 5); core.foreground(true)
        fun waits(id: String) = (core.loads[id]?.waitUntil ?: 0) > 0
        core.show(false); assertTrue(waits(y.id) && !waits(x.id) && !waits(Core.FAVS))
        core.update { it.copy(selected = x.id) }; core.show(false); assertTrue(waits(x.id) && !waits(y.id))
        core.show(true); assertTrue(!waits(x.id) && waits(Core.FAVS)); core.show(false); assertTrue(waits(x.id) && !waits(Core.FAVS))
        core.changeKey("00000000-1111-2222-3333-444444444444"); core.changeKey(DEMO_KEY); core.show(false); assertTrue(waits(x.id)) // nach Key-Wechsel wieder laden
        // Neues lädt sofort, solange das Limit Luft hat; derselbe Ort wartet, und „Trotzdem laden“ übergeht das
        assertNotNull(core.key); core.update { it.copy(selected = y.id) }; core.show(false); assertTrue(waits(y.id)); gate(1); core.update { it.copy(selected = x.id) }; core.show(false)
        assertTrue(core.loads[x.id]!!.busy); withTimeout(40_000) { while (core.loads[x.id] != null) delay(100) }; val c = core.caches[x.id]!!; assertTrue(c.stations.isNotEmpty()); assertTrue(c.stations.any { core.official[it.id] != null })
        core.refresh(); assertTrue(waits(x.id) && core.loads[x.id]!!.card); core.force(); assertTrue(core.loads[x.id]!!.busy); withTimeout(40_000) { while (core.loads[x.id] != null) delay(100) }; assertTrue(core.caches[x.id]!!.at > c.at)
        // Strenges Limit: Auch ein neuer Ort wartet, übergehen geht nicht; ausgeschaltet lädt er sofort
        core.settings { it.copy(strict = true) }; gate(1); core.update { it.copy(selected = y.id) }; core.show(false); assertTrue(waits(y.id)); core.force(); delay(300); assertTrue(waits(y.id))
        core.settings { it.copy(strict = false) }; assertTrue(core.loads[y.id]!!.busy); withTimeout(40_000) { while (core.loads[y.id] != null) delay(100) }; assertNotNull(core.caches[y.id])
        core.update { it.copy(selected = x.id) }; core.changePlace(x.copy(lat = x.lat + .1)); gate(3)

        // Manuell: ein Wunsch überlebt den Abstecher zu den Favoriten, sonst lädt nichts
        core.settings { it.copy(auto = false) }; core.changeKey("00000000-1111-2222-3333-444444444444"); core.changeKey(DEMO_KEY); core.show(false); assertFalse(waits(x.id))
        core.refresh(); assertTrue(waits(x.id)); core.show(true); assertTrue(!waits(x.id) && !waits(Core.FAVS)); core.show(false); assertTrue(waits(x.id))
        core.changeKey("00000000-1111-2222-3333-444444444444"); core.settings { it.copy(auto = true) }; core.foreground(false)

        // Ohne Netz bleibt der Fehler der Favoriten stehen, und der Hintergrund weiß, dass er es erneut versuchen muss
        fun shell(c: String) = auto.executeShellCommand(c).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { s -> s.readBytes() } }
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        core.foreground(false); core.changeKey(DEMO_KEY); shell("svc wifi disable"); shell("svc data disable")
        try { withTimeout(60_000) { while (cm.activeNetwork != null) delay(200) }; Api.gate = RateGate(emptyList()) { }; core.update { d -> d.copy(favs = d.favs.map { it.copy(at = 1) }) }
            assertFalse(core.refreshBackground(Core.FAVS)); assertNotNull(core.loads[Core.FAVS]!!.error)
        } finally { shell("svc wifi enable"); shell("svc data enable") }
        withTimeout(60_000) { while (cm.activeNetwork == null) delay(200) }; core.changeKey("00000000-1111-2222-3333-444444444444")

        // Umkreis-Alarm: die günstigste geöffnete zählt, in der Ruhezeit bleibt er scharf
        nm.cancelAll(); core.update { it.copy(alarms = emptyMap()) }; val p = core.data.places.first { it.id == x.id }; core.setPlaceAlarm(p.id, Alarm(Fuel.E10, 1700))
        fun near(n: String, price: Int, open: Boolean = true) = Station(n, n, lat = p.lat, lng = p.lng, e10 = price, isOpen = open, at = now)
        val minute = java.time.LocalTime.now(BERLIN).let { it.hour * 60 + it.minute }
        core.observed(listOf(near("a", 1750), near("b", 1600, false)), listOf(p)); delay(500); assertEquals(0, nm.activeNotifications.size)
        core.settings { it.copy(quiet = true, quietFrom = minute, quietTo = (minute + 30) % 1440) }; core.observed(listOf(near("a", 1690)), listOf(p)); delay(500); assertEquals(0, nm.activeNotifications.size); assertTrue(core.data.placeAlarms[p.id]!!.armed)
        core.settings { it.copy(quiet = false) }; core.observed(listOf(near("a", 1690), near("c", 1680)), listOf(p)); delay(1000); assertEquals(1, nm.activeNotifications.size); assertFalse(core.data.placeAlarms[p.id]!!.armed)
        // Ausgeblendete Tankstellen lösen keinen Umkreis-Alarm aus
        nm.cancelAll(); core.setPlaceAlarm(p.id, Alarm(Fuel.E10, 1700)); core.hide(near(id, 1500)); core.observed(listOf(near("a", 1750), near(id, 1500)), listOf(p)); delay(500); assertEquals(0, nm.activeNotifications.size); assertTrue(core.data.placeAlarms[p.id]!!.armed)
        nm.cancelAll(); core.removePlace(p.id); assertTrue(core.data.placeAlarms.isEmpty())

        // Kraftstoff: Umschalten gilt vorübergehend, das Fahrzeug gibt den Standard vor
        core.settings { it.copy(fuel = Fuel.E10, liters = 45, consumption = 6.5) }; core.pick(Fuel.DIESEL); assertEquals(Fuel.DIESEL, core.view.fuel); assertEquals(Fuel.E10, core.data.fuel)
        core.useVehicles(true); val car = core.data.car!!; assertEquals(listOf(Fuel.E10, 45, 6.5), listOf(car.fuel, car.liters, car.per100)); core.changeVehicle(car.id) { it.copy(fuel = Fuel.E5) }; assertEquals(Fuel.E5, core.fuel)
        val second = core.addVehicle(); core.update { it.copy(vehicle = second) }; core.changeVehicle(second) { it.copy(auto = true, fills = listOf(Fill(1, 1000, 0.0), Fill(2, 1500, 25.0, 4500))) }; assertEquals(5.0, core.view.consumption, .001)
        val full = core.backup(); core.unhide(id); core.removeVehicle(second); core.removeVehicle(car.id); assertFalse(core.data.settings.vehicles); assertEquals(6.5, core.view.consumption, .001)
        core.restore(full); assertEquals(second, core.data.car!!.id); assertEquals(5.0, core.data.per100, .001); assertTrue(core.data.hides(id))
        assertTrue(bad(full.replace("\"km\":1500", "\"km\":900"))); assertTrue(bad(full.replace(second, "x"))); assertTrue(bad(full.replace("\"start\":0", "\"start\":7")))
        // Sicherung aus 1.5 ohne die neuen Felder, danach mit Startpunkt und Start-Tab „Tankbuch“
        val old = full.replace(Regex(""","(cost|gap|carTab|origin)":(null|true|false|\d+)"""), ""); assertTrue(listOf("cost", "gap", "carTab", "origin").none { "\"$it\"" in old }); core.restore(old); assertEquals(5.0, core.data.per100, .001); assertTrue(core.data.carTab)
        core.settings { it.copy(start = 3, sort = Sort.TOTAL, origin = Origin("Zuhause", 52.5, 13.4)) }; val new = core.backup(); core.update { AppData() }; core.restore(new); assertEquals(3, core.data.home); assertEquals("Zuhause", core.origin(null)!!.label); assertEquals(Sort.TOTAL, core.view.sort)
        assertTrue(bad(new.replace("\"lat\":52.5,\"lng\":13.4,\"gps\"", "\"lat\":152.5,\"lng\":13.4,\"gps\"")))
        // Seit 1.9: Tankstelle und Bestätigung je Eintrag sowie die gewählten Shortcuts, in der Sicherung und am App-Symbol
        core.changeVehicle(core.data.car!!.id) { it.copy(fills = listOf(Fill(1, 1000, 0.0), Fill(2, 1500, 25.0, 4500, station = id, name = "Test", sure = true))) }; core.settings { it.copy(shortcuts = listOf("cheap", "fill")) }
        val s9 = core.backup(); val before = core.data.car!!.fills; core.update { AppData() }; core.restore(s9); assertEquals(before, core.data.car!!.fills); assertEquals(listOf("cheap", "fill"), core.data.settings.shortcuts)
        val sm = ctx.getSystemService(android.content.pm.ShortcutManager::class.java); fun shown() = sm.dynamicShortcuts.sortedBy { it.rank }.map { it.id }
        delay(500); assertEquals(listOf("cheap", "fill"), shown()); core.settings { it.copy(shortcuts = listOf("favs", "book", "weg")) }; delay(500); assertEquals(listOf("favs", "book"), shown())
        core.settings { it.copy(shortcuts = emptyList()) }; delay(500); assertEquals(emptyList<String>(), shown())
        core.setWidget(7, null, Fuel.DIESEL); assertEquals(Fuel.DIESEL, Core(ctx).widgetFuels[7]); core.setWidget(7, null, null); assertNull(Core(ctx).widgetFuels[7])
        core.update { AppData() }; core.changeKey("")
    }

    /** Belegfotos und Sicherungen von Hand, ohne Ordnerauswahl */
    @Test fun belege() = runBlocking(Dispatchers.Main) { val core = ctx.core; core.update { AppData() }; core.changeKey("00000000-1111-2222-3333-444444444444"); val dir = java.io.File(ctx.cacheDir, "test").apply { deleteRecursively(); mkdirs() }
        try { // Großes Hochformat mit Drehung und Standort in den Kameraangaben
            val raw = java.io.File(dir, "a.jpg"); android.graphics.Bitmap.createBitmap(3000, 1000, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED); android.graphics.Canvas(this).drawRect(0f, 0f, 1500f, 1000f, android.graphics.Paint().apply { color = android.graphics.Color.BLUE }) }.let { b -> raw.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) } }
            android.media.ExifInterface(raw.path).apply { setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "6"); setAttribute(android.media.ExifInterface.TAG_GPS_LATITUDE, "52/1,30/1,0/1"); setAttribute(android.media.ExifInterface.TAG_GPS_LATITUDE_REF, "N"); setAttribute(android.media.ExifInterface.TAG_GPS_LONGITUDE, "13/1,24/1,0/1"); setAttribute(android.media.ExifInterface.TAG_GPS_LONGITUDE_REF, "E"); saveAttributes() }
            assertTrue(android.media.ExifInterface(raw.path).getLatLong(FloatArray(2)))
            val photo = core.photos.add(android.net.Uri.fromFile(raw)); val b = core.photos.load(photo, 4000)!!; assertEquals(2000, b.height); assertTrue(b.width in 665..668)
            fun red(c: Int) = android.graphics.Color.red(c) > 200 && android.graphics.Color.blue(c) < 60
            assertTrue(!red(b.getPixel(300, 100)) && red(b.getPixel(300, 1900))) // links wird oben
            assertFalse(android.media.ExifInterface(core.photos.file(photo).path).getLatLong(FloatArray(2)))
            // PDF: erste Seite auf weißem Grund
            val pdf = java.io.File(dir, "b.pdf"); android.graphics.pdf.PdfDocument().apply { val p = startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(200, 600, 1).create()); p.canvas.drawRect(0f, 0f, 200f, 100f, android.graphics.Paint()); finishPage(p); pdf.outputStream().use { writeTo(it) }; close() }
            val page = core.photos.add(android.net.Uri.fromFile(pdf)); core.photos.load(page, 4000)!!.let { assertEquals(2000, it.height); assertEquals(android.graphics.Color.WHITE, it.getPixel(300, 1500)); assertTrue(android.graphics.Color.red(it.getPixel(300, 100)) < 30) }
            java.io.File(dir, "c.txt").let { it.writeText("kein Bild"); assertTrue(try { core.photos.add(android.net.Uri.fromFile(it)); false } catch (_: Exception) { true }) }

            core.useVehicles(true); val car = core.data.car!!.id; core.changeVehicle(car) { it.copy(fills = listOf(Fill(1, 1000, 0.0), Fill(2, 1500, 25.0, 4500, note = "Öl", photo = photo), Fill(3, 2000, 25.0, 4500, photo = page))) }; val want = core.data.car!!.fills
            // Von Hand: ohne Fotos bleibt der Verweis, mit Fotos kommen sie zurück
            val json = java.io.File(dir, "s.json"); val zip = java.io.File(dir, "s.zip"); core.backups.export(android.net.Uri.fromFile(json), false, false); core.backups.export(android.net.Uri.fromFile(zip), true, false); assertEquals(setOf("sicherung.json", "belege/$photo", "belege/$page"), java.util.zip.ZipFile(zip).use { z -> z.entries().asSequence().map { it.name }.toSet() }); listOf(json.readText(), String(zip.readBytes(), Charsets.ISO_8859_1)).forEach { assertFalse("444444444444" in it) }
            val bytes = core.photos.file(photo).readBytes(); core.photos.file(photo).delete(); core.photos.file(page).delete(); core.update { AppData() }
            core.backups.import(android.net.Uri.fromFile(json)); assertEquals(want, core.data.car!!.fills); assertFalse(core.photos.has(photo))
            core.update { AppData() }; core.backups.import(android.net.Uri.fromFile(zip)); assertEquals(want, core.data.car!!.fills); assertArrayEquals(bytes, core.photos.file(photo).readBytes()); assertTrue(core.photos.has(page)); assertFalse(java.io.File(ctx.cacheDir, "einlesen").exists())
            // Fremde Pfade im Archiv und in den Daten
            val evil = java.io.File(dir, "x.zip"); java.util.zip.ZipOutputStream(evil.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("belege/../../boese.jpg")); z.write(1); z.closeEntry(); z.putNextEntry(java.util.zip.ZipEntry("sicherung.json")); z.write(json.readBytes()); z.closeEntry() }
            try { core.backups.import(android.net.Uri.fromFile(evil)) } catch (_: java.util.zip.ZipException) { } // ab Android 14 lehnt schon das System ab
            assertEquals(want, core.data.car!!.fills); assertFalse(java.io.File(ctx.cacheDir, "boese.jpg").exists() || java.io.File(ctx.filesDir, "boese.jpg").exists())
            suspend fun bad(f: java.io.File) = try { core.backups.import(android.net.Uri.fromFile(f)); false } catch (_: ApiException) { true }
            json.writeText(json.readText().replace(photo, "../daten/app.json")); assertTrue(bad(json)); java.util.zip.ZipOutputStream(evil.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("leer")); z.closeEntry() }; assertTrue(bad(evil)); assertEquals(want, core.data.car!!.fills)
            // Aufräumen: nur Ungenutztes, und erst nach einem Tag
            val loose = core.photos.add(android.net.Uri.fromFile(raw)); core.photos.tidy(core.data.photos); assertTrue(core.photos.has(loose)); listOf(loose, photo).forEach { core.photos.file(it).setLastModified(System.currentTimeMillis() - 2 * DAY) }; core.photos.tidy(core.data.photos); assertTrue(core.photos.has(photo)); assertFalse(core.photos.has(loose))
        } finally { dir.deleteRecursively(); core.update { AppData() }; core.photos.tidy(emptySet()); core.changeKey("") } }

    /** Automatische Sicherung in einen Ordner: zusammenfassen, ausdünnen, Fotos, Fehler, wiederherstellen */
    @Test fun sicherung() = runBlocking(Dispatchers.Main) { val core = ctx.core; val auto = core.backups; val box = TestFolder.box(ctx).apply { deleteRecursively(); mkdirs() }; val belege = java.io.File(box, "Spritpreise-Belege"); fun files() = box.listFiles()!!.filter { it.isFile }.map { it.name }.sorted()
        core.update { AppData() }; core.changeKey("00000000-1111-2222-3333-444444444444"); core.useVehicles(true); val car = core.data.car!!.id; TestFolder.trouble = false
        val raw = java.io.File(ctx.cacheDir, "t.jpg"); android.graphics.Bitmap.createBitmap(50, 80, android.graphics.Bitmap.Config.ARGB_8888).let { b -> raw.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) } }; val photo = core.photos.add(android.net.Uri.fromFile(raw))
        fun work() = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("sicherung").get().filter { !it.state.isFinished }
        try { val uri = TestFolder.uri(ctx); core.changeVehicle(car) { it.copy(fills = listOf(Fill(1, 1000, 0.0), Fill(2, 1500, 25.0, 4500, photo = photo))) }
            auto.encrypt(false); assertTrue("${auto.error}", auto.use(uri)); assertTrue(core.data.settings.backup); assertEquals(1, files().size); assertTrue(java.io.File(belege, photo).readBytes().contentEquals(core.photos.file(photo).readBytes())); val first = java.io.File(box, files()[0]).readText(); assertFalse("444444444444" in first)
            // Ohne Änderung, bei neuen Preisen oder anderer Auswahl geschieht nichts
            auto.run(true); core.update { it.copy(vehicle = car) }; auto.run(); assertEquals(1, files().size)
            // Ordner geleert und derselbe neu gewählt, ohne Änderung der Daten: Stand und Foto müssen wieder da sein
            files().forEach { java.io.File(box, it).delete() }; belege.deleteRecursively(); delay(1100); assertTrue(auto.use(uri)); assertEquals(1, files().size); assertTrue(java.io.File(belege, photo).exists()); assertTrue(auto.use(uri)); assertEquals(1, files().size)
            // Viele schnelle Änderungen ergeben einen einzigen Auftrag und eine einzige Sicherung
            core.settings { it.copy(backupEvery = Every.CHANGE, backupKeep = 3) }; repeat(10) { n -> core.changeVehicle(car) { it.copy(name = "Auto $n") } }; delay(500); withContext(Dispatchers.IO) { work() }.let { l -> assertEquals(1, l.size); assertTrue("${l[0].initialDelayMillis}", l[0].initialDelayMillis in 4 * 60_000L..5 * 60_000L) }
            core.foreground(true); core.foreground(false); delay(500); withContext(Dispatchers.IO) { work() }.let { l -> assertEquals(1, l.size); assertTrue(l[0].initialDelayMillis <= 60_000) }
            assertTrue(auto.run()); assertEquals(2, files().size)
            // Ausdünnen: Der älteste bleibt, fremde Dateien und Stände anderer Installationen auch
            val other = Keep.name(System.currentTimeMillis() - 900 * DAY, "ffffffff"); java.io.File(box, other).writeText(first); java.io.File(box, "Urlaub.json").writeText("{}"); java.io.File(box, "Spritpreise-Sicherung-2026-01-01.json").writeText(first)
            val oldest = files().first { Keep.parse(it) != null && it != other }; repeat(5) { n -> core.changeVehicle(car) { it.copy(name = "Neu $n") }; delay(1100); assertTrue(auto.run()) }
            val mine = files().filter { Keep.parse(it) != null && it != other }; assertEquals(3, mine.size); assertTrue(oldest in mine); assertTrue(files().containsAll(listOf(other, "Urlaub.json", "Spritpreise-Sicherung-2026-01-01.json"))); assertTrue(files().none { it.endsWith(".teil") })
            // Ein Foto bleibt, solange irgendein Stand es braucht, und auch wenn ein Stand unlesbar ist
            core.changeVehicle(car) { v -> v.copy(fills = v.fills.map { it.copy(photo = null) }) }; core.settings { it.copy(backupKeep = 1) }; java.io.File(belege, photo).setLastModified(System.currentTimeMillis() - 2 * DAY); assertTrue(auto.run()); assertTrue(java.io.File(belege, photo).exists()); assertEquals(1, files().count { Keep.parse(it) != null && it != other })
            java.io.File(box, other).writeText("kaputt"); java.io.File(box, "Spritpreise-Sicherung-2026-01-01.json").delete(); core.changeVehicle(car) { it.copy(name = "A") }; delay(1100); assertTrue(auto.run()); assertTrue(java.io.File(belege, photo).exists())
            // Wiederherstellen holt fehlende Fotos zurück, sichert vorher den jetzigen Stand und behält die Einstellungen zur Sicherung
            core.settings { it.copy(backupKeep = 5) }; java.io.File(box, other).writeText(first); core.changeVehicle(car) { it.copy(name = "Vorher") }; core.photos.file(photo).delete(); delay(1100); auto.restore(auto.states().first { !it.own }); assertEquals(photo, core.data.car!!.fills[1].photo); assertTrue(core.photos.has(photo)); assertEquals(5, core.data.settings.backupKeep); assertEquals(Every.CHANGE, core.data.settings.backupEvery)
            assertTrue(files().any { Keep.parse(it) != null && "\"Vorher\"" in java.io.File(box, it).readText() })
            // Der gewählte Stand überlebt das Sichern davor, auch wenn eigentlich nur einer behalten wird
            core.settings { it.copy(backupKeep = 1) }; core.changeVehicle(car) { it.copy(name = "Alt") }; delay(1100); assertTrue(auto.run()); val old = auto.states().filter { it.own }.maxBy { it.at }; core.changeVehicle(car) { it.copy(name = "Neuer") }; delay(1100); auto.restore(old); assertEquals("Alt", core.data.car!!.name); assertTrue(files().any { "\"Neuer\"" in java.io.File(box, it).readText() })
            // Ein nach einem Abbruch halb geschriebener Stand wird nicht angeboten und beim nächsten Mal entfernt
            val half = System.currentTimeMillis() / 1000 * 1000 - 5000; val torn = Keep.name(half, Keep.parse(files().first { Keep.parse(it) != null && it != other })!!.second); java.io.File(box, torn).writeText("{"); ctx.getSharedPreferences("sicherung", 0).edit().putLong("offen", half).commit()
            assertTrue(auto.states().none { it.own && it.at == half }); core.changeVehicle(car) { it.copy(name = "Danach") }; delay(1100); assertTrue(auto.run()); assertFalse(torn in files())
            // Im Ordner fehlende Fotos ergänzt „Jetzt sichern“ auch ohne Änderung
            java.io.File(belege, photo).delete(); assertTrue(auto.run(true)); assertTrue(java.io.File(belege, photo).exists())
            // Nach unlesbaren Daten gelten nur Vorgaben: nichts ausdünnen, und beim Einlesen zählt die Anzahl aus dem Stand
            core.settings { it.copy(backupKeep = 77) }; delay(1100); assertTrue(auto.run()); val many = auto.states().filter { it.own }.maxBy { it.at }; core.broken(true); core.settings { it.copy(backupKeep = 1) }; val had = files().size
            repeat(2) { n -> core.changeVehicle(car) { it.copy(name = "Defekt $n") }; delay(1100); assertTrue(auto.run()) }; assertEquals(had + 2, files().size); auto.restore(many); assertEquals(77, core.data.settings.backupKeep); assertTrue(core.data.settings.backup); assertFalse(core.broken)
            // Lädt der Anbieter noch, wird gewartet, statt den Fotoordner für leer zu halten
            core.photos.file(photo).delete(); TestFolder.slow = 2; auto.restore(auto.states().first { !it.own }); assertTrue(core.photos.has(photo)); assertEquals(1, box.listFiles()!!.count { it.isDirectory })
            // Niemand braucht das Foto mehr: weg
            core.changeVehicle(car) { v -> v.copy(fills = v.fills.map { it.copy(photo = null) }) }; core.settings { it.copy(backupKeep = 1) }; java.io.File(box, other).delete(); java.io.File(belege, photo).setLastModified(System.currentTimeMillis() - 2 * DAY); delay(1100); assertTrue(auto.run()); assertFalse(java.io.File(belege, photo).exists())
            // Fehler beim Schreiben: Meldung, vorhandene Stände bleiben, danach geht es weiter
            val good = files(); TestFolder.trouble = true; core.changeVehicle(car) { it.copy(name = "B") }; delay(1100); assertFalse(auto.run()); assertTrue("${auto.error}", auto.error!!.startsWith("@")) /* übersteht einen Sprachwechsel */; assertFalse(de.local.spritpreise.data.reasonOf(auto.error!!).contains("@")); assertEquals(good, files()); TestFolder.trouble = false; assertTrue(auto.run()); assertNull(auto.error)
            // Leere Daten überschreiben nichts, Ausschalten beendet den Auftrag
            val now = files(); core.update { d -> AppData(settings = d.settings) }; assertTrue(auto.run()); assertEquals(now, files()); core.settings { it.copy(backup = false) }; delay(500); assertEquals(0, withContext(Dispatchers.IO) { work() }.size)
        } finally { TestFolder.trouble = false; TestFolder.slow = 0; core.broken(false); core.update { AppData() }; raw.delete(); box.deleteRecursively(); core.changeKey("") } }

    /** Verschlüsselte Sicherungen: umstellen, neues Passwort, Neuinstallation, verlorener Schlüssel, Abbruch und Sicherung von Hand */
    @Test fun verschluesselung() = runBlocking(Dispatchers.Main) { val core = ctx.core; val first = core.backups; val box = TestFolder.box(ctx).apply { deleteRecursively(); mkdirs() }; val belege = java.io.File(box, "Spritpreise-Belege"); val prefs = ctx.getSharedPreferences("sicherung", 0)
        fun files() = box.listFiles()!!.filter { it.isFile }.map { it.name }.sorted()
        fun head(n: String) = java.io.File(box, n).inputStream().use(Seal::head)
        fun pictures() = belege.list().orEmpty().sorted()
        core.update { AppData() }; core.changeKey("00000000-1111-2222-3333-444444444444"); assertFalse("444444444444" in java.io.File(ctx.dataDir, "shared_prefs/zugang.xml").let { delay(300); it.readText() })
        core.useVehicles(true); val car = core.data.car!!.id; val raw = java.io.File(ctx.cacheDir, "t.jpg"); android.graphics.Bitmap.createBitmap(500, 800, android.graphics.Bitmap.Config.ARGB_8888).let { b -> raw.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) } }; val photo = core.photos.add(android.net.Uri.fromFile(raw)); val picture = core.photos.file(photo).readBytes()
        val hand = java.io.File(ctx.cacheDir, "hand${Seal.END}"); val old = "erstes Passwort 1"; val pw = "zweites Passwort 2"
        try { TestFolder.trouble = false; TestFolder.slow = 0; val uri = TestFolder.uri(ctx); core.changeVehicle(car) { it.copy(name = "Geheimwagen", fills = listOf(Fill(1, 1000, 0.0), Fill(2, 1500, 25.0, 4500, photo = photo))) }
            core.settings { it.copy(backupKeep = 99) }; prefs.edit().clear().commit(); val auto = Backups(ctx, core); assertFalse(auto.sealed)
            // Ohne Entscheidung wird nichts geschrieben, schon gar nicht unverschlüsselt
            assertTrue(auto.use(uri)); assertTrue(auto.window == Ask.SET && auto.undecided); assertTrue(Backups(ctx, core).undecided) /* auch nach einem Neustart */; assertFalse(auto.run()); assertEquals(emptyList<String>(), files())
            auto.encrypt(false).join(); delay(1100); core.changeVehicle(car) { it.copy(liters = 41) }; assertTrue(auto.run()); assertEquals(2, files().count { it.endsWith(".json") }); assertEquals(listOf(photo), pictures())
            val times = auto.states().map { it.at }; val foreign = Keep.name(times[0] - DAY, "ffffffff"); java.io.File(box, foreign).writeText(core.encodeBackup(core.data.copy(vehicles = emptyList(), places = listOf(Place("33333333-3333-4333-8333-333333333333", "X", 51.0, 13.0)))))
            // Misslingt das Umstellen, bleibt alles lesbar
            val before = files(); TestFolder.trouble = true; auto.protect(old, true).join(); assertNotNull(auto.error); assertEquals(before, files()); TestFolder.trouble = false
            assertTrue("${auto.error}", auto.run()); assertNull(auto.error); assertEquals(listOf(foreign), files().filter { it.endsWith(".json") }); val mine = files().filter { Keep.lock(it) != null }; assertEquals(3, mine.size); assertTrue(auto.states().map { it.at }.containsAll(times)); assertEquals(listOf(Seal.photo(photo, head(mine[0])!!.lock.id)), pictures())
            mine.forEach { n -> val t = java.io.File(box, n).readBytes().toString(Charsets.ISO_8859_1); assertFalse("Geheimwagen" in t); assertEquals(listOf(photo), head(n)!!.photos); assertNotNull(Seal.open(head(n)!!.lock, old)) }
            assertFalse(prefs.all.values.any { old in "$it" })
            // Neues Passwort: Alle eigenen Stände öffnen damit, das Foto bleibt dasselbe
            val seen = pictures().associateWith { java.io.File(belege, it).lastModified() }; delay(1100); auto.protect(pw).join(); assertNull(auto.error); files().filter { Keep.lock(it) != null }.let { l -> assertEquals(4, l.size); l.forEach { assertNull(Seal.open(head(it)!!.lock, old)); assertNotNull(Seal.open(head(it)!!.lock, pw)) } }; assertEquals(seen, pictures().associateWith { java.io.File(belege, it).lastModified() }); assertTrue(auto.check(pw)); assertFalse(auto.check(old))
            // Passwort ändern, während Verschlüsselung oder automatische Sicherung aus ist: Vorhandene ziehen trotzdem mit, unverschlüsselte bleiben
            auto.encrypt(false).join(); val open = files().filter { it.endsWith(".json") }; val shut = files().size; assertEquals(2, open.size); auto.protect("drittes Passwort 3").join(); assertFalse(auto.behind); assertTrue(auto.plain); assertEquals(shut, files().size); assertEquals(open, files().filter { it.endsWith(".json") }); files().filter { Keep.lock(it) != null }.forEach { assertNotNull(Seal.open(head(it)!!.lock, "drittes Passwort 3")) }
            auto.encrypt(true).join(); core.settings { it.copy(backup = false) }; auto.protect(pw).join(); assertFalse(auto.behind); files().filter { Keep.lock(it) != null }.forEach { assertNotNull(Seal.open(head(it)!!.lock, pw)) }; core.settings { it.copy(backup = true) }
            // Verschlüsselung einschalten, während die automatische Sicherung aus ist: Vorhandene lesbare Stände und Fotos werden trotzdem umgestellt, notfalls beim nächsten Start
            for (late in listOf(false, true)) { auto.encrypt(false).join(); core.changeVehicle(car) { it.copy(liters = it.liters + 1) }; delay(1100); assertTrue(auto.run()); val bare = files().filter { it.endsWith(".json") }; assertTrue(bare.size > 1); assertTrue(photo in pictures()); core.settings { it.copy(backup = false) }
                TestFolder.trouble = late; auto.encrypt(true).join(); assertEquals(late, auto.behind); if (late) { assertEquals(bare, files().filter { it.endsWith(".json") }); TestFolder.trouble = false; val next = Backups(ctx, core); assertTrue(next.behind); next.check(); withTimeout(20_000) { while (next.behind) delay(50) } }
                assertEquals(listOf(foreign), files().filter { it.endsWith(".json") }); assertFalse(photo in pictures()); core.settings { it.copy(backup = true) } }; core.changeVehicle(car) { it.copy(liters = 41) }; assertTrue(auto.run())
            // Beim Umstellen beendet: Der nächste Start holt es nach, auch ohne Änderung. Gleicher Zeitpunkt mit anderem Inhalt: Beides bleibt erhalten
            val t0 = times[0] - 5 * DAY; fun loose(n: String, name: String) = java.io.File(box, n).writeText(core.encodeBackup(core.data.copy(vehicles = core.data.vehicles.map { it.copy(name = name) })))
            val kenn = Keep.parse(files().first { Keep.lock(it) != null })!!.second
            loose(Keep.name(t0, kenn), "Eins"); loose(Keep.name(t0, kenn).replace(".json", " (1).json"), "Zwei"); assertEquals(2, files().count { Keep.parse(it) == t0 to kenn }); prefs.edit().putBoolean("umstellen", true).commit()
            val later = Backups(ctx, core); assertTrue(later.run()); assertFalse(prefs.contains("umstellen")); assertEquals(listOf(foreign), files().filter { it.endsWith(".json") }); val both = later.states().filter { it.own && it.at in t0..t0 + 5000 }; assertEquals(2, both.size)
            assertEquals(setOf("Eins", "Zwei"), both.map { s -> later.restore(s); core.data.car!!.name.also { delay(1100) } }.toSet()); core.changeVehicle(car) { it.copy(name = "Geheimwagen") }; assertTrue(later.run())
            // Der Schlüsselspeicher vergisst den Schlüssel: anhalten, nie unverschlüsselt weitermachen
            prefs.edit().remove("schluessel").commit(); val lost = Backups(ctx, core); val had = files(); core.changeVehicle(car) { it.copy(liters = 42) }; assertFalse(lost.run()); assertTrue(lost.stuck); assertEquals(had, files()); assertTrue(Backups(ctx, core).stuck); assertTrue(try { lost.protect("noch ein Passwort 3"); false } catch (e: java.io.IOException) { true }); assertNull(lost.unlock("ganz falsches Wort")); lost.unlock(pw)!!.join(); assertFalse(lost.stuck); assertEquals(had.size + 1, files().size); assertTrue(files().filter { it !in had }.all { Keep.lock(it) != null })
            // Verlorener Schlüssel, seither nichts geändert: Beim Einlesen genügt das eingegebene Passwort und wird gleich wieder hinterlegt. Mit einem anderen passenden erscheint die Aufforderung
            prefs.edit().remove("schluessel").commit(); Backups(ctx, core).let { b -> assertFalse(b.stuck); b.restore(b.states().first { it.own && it.sealed }, pw); assertFalse(b.stuck); assertNull(b.error); assertTrue(b.run()) }; assertTrue(Backups(ctx, core).run()); core.changeVehicle(car) { it.copy(liters = 42) }; lost.run()
            // Passwort lässt sich nicht speichern: Es gilt auch später nicht, weder nach weiteren Änderungen noch nach einem Neustart
            for (anew in listOf(false, true)) { if (anew) prefs.edit().remove("schluessel").commit(); val held = Backups(ctx, core); val dir = java.io.File(ctx.dataDir, "shared_prefs"); val kept = prefs.all.filterKeys { it in setOf("paket", "schluessel", "schloss", "klar") }
                assertTrue(dir.setWritable(false)); try { assertTrue(try { held.protect("nie gespeichert 9", true, anew); false } catch (e: java.io.IOException) { true }); held.encrypt(false).join(); assertFalse(held.plain) } finally { dir.setWritable(true) }
                prefs.edit().putLong("probe", 1).commit(); assertEquals(kept, prefs.all.filterKeys { it in setOf("paket", "schluessel", "schloss", "klar") }); Backups(ctx, core).let { b -> assertTrue(b.check(pw)); assertFalse(b.check("nie gespeichert 9")); core.changeVehicle(car) { it.copy(liters = it.liters + 1) }; if (anew) { assertFalse(b.run()); b.unlock(pw)!!.join() } else assertTrue(b.run()) }
                files().filter { Keep.lock(it) != null }.forEach { assertNotNull(Seal.open(head(it)!!.lock, pw)) } }
            core.changeVehicle(car) { it.copy(liters = 42) }; assertTrue(Backups(ctx, core).run())
            // Dasselbe bei unverschlüsselter Automatik: Die Sicherung von Hand meldet es, und das Eingeben des Passworts bleibt erreichbar
            lost.encrypt(false).join(); prefs.edit().remove("schluessel").commit(); val gone = Backups(ctx, core); assertFalse(gone.stuck); hand.delete(); assertTrue(try { gone.export(android.net.Uri.fromFile(hand), true, true); false } catch (e: java.io.IOException) { true }); assertFalse(hand.exists() && hand.length() > 0); assertTrue(gone.stuck)
            core.changeVehicle(car) { it.copy(liters = 43) }; assertTrue(gone.run()); assertTrue(gone.stuck); gone.unlock(pw)!!.join(); assertFalse(gone.stuck); assertTrue(gone.plain); gone.encrypt(true).join(); core.changeVehicle(car) { it.copy(liters = 42) }; assertTrue(gone.run())
            // Von Hand, mit Fotos
            hand.delete(); hand.createNewFile(); gone.export(android.net.Uri.fromFile(hand), true, true); assertNotNull(hand.inputStream().use(Seal::head)); hand.readBytes().let { assertFalse("Geheimwagen" in it.toString(Charsets.ISO_8859_1)) }
            // Neuinstallation: Das vorhandene Passwort genügt, auch für die Fotos
            prefs.edit().clear().commit(); core.update { AppData() }; core.photos.file(photo).delete(); val fresh = Backups(ctx, core); assertTrue(fresh.use(uri)); assertTrue(fresh.undecided && fresh.known())
            assertTrue(try { fresh.restore(fresh.states().first { it.sealed }); false } catch (e: LockedException) { true }); assertNull(fresh.unlock(old)); fresh.unlock(pw)!!.join(); fresh.restore(fresh.states().first { it.sealed }); assertEquals("Geheimwagen", core.data.car!!.name); assertEquals(42, core.data.car!!.liters); assertTrue(core.photos.file(photo).readBytes().contentEquals(picture))
            // Datei von Hand ohne hinterlegtes Passwort einlesen
            prefs.edit().clear().commit(); core.update { AppData() }; core.photos.file(photo).delete(); val other = Backups(ctx, core); val u = android.net.Uri.fromFile(hand)
            assertTrue(try { other.import(u); false } catch (e: LockedException) { true }); assertTrue(try { other.import(u, old); false } catch (e: LockedException) { false } catch (e: ApiException) { true }); assertTrue(core.data.vehicles.isEmpty()); val whole = hand.readBytes(); hand.writeBytes(whole.copyOf(whole.size - 20)); assertTrue(try { other.import(u, pw); false } catch (e: java.io.IOException) { e.why() == tr(S.seal_damaged) }); assertTrue(core.data.vehicles.isEmpty())
            hand.writeBytes(whole); other.import(u, pw); assertEquals("Geheimwagen", core.data.car!!.name); assertTrue(core.photos.file(photo).readBytes().contentEquals(picture))
        } finally { TestFolder.trouble = false; core.update { AppData() }; prefs.edit().clear().commit(); first.encrypt(false); hand.delete(); raw.delete(); box.deleteRecursively(); core.changeKey("") } }
}
