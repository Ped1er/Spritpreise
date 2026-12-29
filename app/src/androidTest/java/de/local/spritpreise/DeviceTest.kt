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
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    @Test fun ablauf() = runBlocking(Dispatchers.Main) {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val core = ctx.core; core.changeKey("00000000-1111-2222-3333-444444444444"); core.settings { it.copy(background = 1) }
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
        Api.gate.done(android.os.SystemClock.elapsedRealtime())
        assertTrue(try { Api.prices(DEMO_KEY, listOf(id)); false } catch (e: ApiException) { e.wait > 0 })
        core.foreground(true); core.show(true); core.refresh(); core.loads[Core.FAVS]!!.let { assertTrue(it.card && it.waitUntil > now) }
        core.dismiss(Core.FAVS); core.loads[Core.FAVS]!!.let { assertTrue(!it.card && it.waitUntil > now) }
        core.changeKey(DEMO_KEY); delay(200); assertNull(core.loads[Core.FAVS])

        // Beim Warten anderweitig aktualisiert: keine weitere Abfrage, das Limit bleibt unverbraucht
        Api.gate.done(android.os.SystemClock.elapsedRealtime() - MIN_GAP + 1500); val again = async { core.refreshFavs() }
        delay(200); core.update { d -> d.copy(favs = d.favs.map { it.copy(at = System.currentTimeMillis()) }) }
        assertTrue(again.await()); assertNull(core.loads[Core.FAVS]); assertEquals(0L, Api.gate.peek(android.os.SystemClock.elapsedRealtime()))

        // Manuell: Öffnen lädt nichts, der Knopf schon
        core.settings { it.copy(auto = false) }; core.update { d -> d.copy(favs = d.favs.map { it.copy(at = 1) }) }; Api.gate.done(android.os.SystemClock.elapsedRealtime())
        core.show(true); assertNull(core.loads[Core.FAVS]); core.refresh(); assertTrue(core.loads[Core.FAVS]!!.waitUntil > 0)
        core.changeKey(DEMO_KEY); Api.gate.done(android.os.SystemClock.elapsedRealtime())
        val ort = core.addPlace("Test", 52.5, 13.4, 5); core.show(false); assertNull(core.loads[ort.id]); core.changePlace(ort.copy(radius = 7)); assertTrue(core.loads[ort.id]!!.waitUntil > 0); core.removePlace(ort.id); assertNull(core.loads[ort.id])

        // Automatisch: nur der gezeigte Ort, ein Wechsel verwirft den vorigen, zurückwechseln lädt ihn wieder
        core.settings { it.copy(auto = true) }; val x = core.addPlace("X", 53.5, 10.0, 5); val y = core.addPlace("Y", 48.1, 11.6, 5); core.foreground(true)
        fun waits(id: String) = (core.loads[id]?.waitUntil ?: 0) > 0
        core.show(false); assertTrue(waits(y.id) && !waits(x.id) && !waits(Core.FAVS))
        core.update { it.copy(selected = x.id) }; core.show(false); assertTrue(waits(x.id) && !waits(y.id))
        core.show(true); assertTrue(!waits(x.id) && waits(Core.FAVS)); core.show(false); assertTrue(waits(x.id) && !waits(Core.FAVS))
        core.changeKey("00000000-1111-2222-3333-444444444444"); core.changeKey(DEMO_KEY); core.show(false); assertTrue(waits(x.id)) // nach Key-Wechsel wieder laden
        // Manuell: ein Wunsch überlebt den Abstecher zu den Favoriten, sonst lädt nichts
        core.settings { it.copy(auto = false) }; core.changeKey("00000000-1111-2222-3333-444444444444"); core.changeKey(DEMO_KEY); core.show(false); assertFalse(waits(x.id))
        core.refresh(); assertTrue(waits(x.id)); core.show(true); assertTrue(!waits(x.id) && !waits(Core.FAVS)); core.show(false); assertTrue(waits(x.id))
        core.changeKey(""); core.settings { it.copy(auto = true) }; core.foreground(false)
    }
}
