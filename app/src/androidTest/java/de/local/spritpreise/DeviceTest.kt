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
    /** Eine Tankstelle wird nur bei genauem Standort automatisch erkannt. Mit künstlichen Positionen, ohne Netz */
    @Test fun standort() = runBlocking(Dispatchers.Main) {
        suspend fun shell(c: String) = withContext(Dispatchers.IO) { auto.executeShellCommand(c).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { s -> s.readBytes() } } }
        val fine = android.Manifest.permission.ACCESS_FINE_LOCATION; auto.grantRuntimePermission(ctx.packageName, android.Manifest.permission.ACCESS_COARSE_LOCATION); auto.grantRuntimePermission(ctx.packageName, fine)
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
        if (android.os.Build.VERSION.SDK_INT >= 33) auto.grantRuntimePermission(ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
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
        // Sicherung aus 1.5 ohne die neuen Felder, danach mit Startpunkt und Start-Tab „Fahrzeug“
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
}
