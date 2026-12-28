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

/** Aufzeichnung, Alarm, Zeitplan und Sicherung mit erfundenen Preisen, ohne Server */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    @Test fun ablauf() = runBlocking(Dispatchers.Main) {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val core = ctx.core; core.changeKey("00000000-1111-2222-3333-444444444444"); core.clearHistory(); core.settings { it.copy(background = 1) }
        val now = System.currentTimeMillis(); val id = "474e5046-deaf-4f9b-9a32-9797b778f047"
        fun s(p: Int, at: Long, open: Boolean = true) = Station(id, "Test", "Testmarke", lat = 52.5, lng = 13.4, e10 = p, isOpen = open, at = at)
        val nm = ctx.getSystemService(NotificationManager::class.java); nm.cancelAll()
        core.setAlarm(s(1800, now), Alarm(Fuel.E10, 1700)); assertTrue(core.isFav(id))
        core.observed(listOf(s(1800, now - 5 * HOUR))); core.observed(listOf(s(1800, now - 4 * HOUR))); core.observed(listOf(s(1750, now - 3 * HOUR))); core.observed(listOf(s(1750, now - 2 * HOUR, false)))
        delay(500); assertEquals(0, nm.activeNotifications.size)
        core.observed(listOf(s(1690, now - HOUR))); delay(1000); assertEquals(1, nm.activeNotifications.size); assertFalse(core.data.alarms[id]!!.armed)
        val obs = core.history(id, Fuel.E10, 0); assertEquals(listOf(1800, 1750, 0, 1690), obs.map { it.price }); assertEquals(HOUR, obs[0].t1 - obs[0].t0)
        val work = withContext(Dispatchers.IO) { WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("verlauf").get() }
        assertTrue(work.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })
        val b = core.backup(); assertFalse("444444444444" in b); core.clearHistory(); core.restore(b); assertEquals(4, core.history(id, Fuel.E10, 0).size)
        assertTrue(try { core.restore(b.replace("spritpreise-1", "y")); false } catch (_: ApiException) { true })
        core.changeKey(DEMO_KEY); core.observed(listOf(s(1000, now))); assertEquals(4, core.history(id, Fuel.E10, 0).size)
    }
}
