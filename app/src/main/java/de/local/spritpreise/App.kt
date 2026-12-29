package de.local.spritpreise

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import androidx.work.*
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import de.local.spritpreise.ui.euro
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class App : Application() {
    val core by lazy { Core(this) }
    override fun onCreate() {
        super.onCreate()
        // Durchsichtige Widgets richten ihre Schriftfarbe nach dem Hintergrundbild
        runCatching { WallpaperManager.getInstance(this).addOnColorsChangedListener({ _, _ -> if (core.data.settings.widgets == Backdrop.CLEAR) core.scope.launch { runCatching { refreshWidget(this@App) } } }, android.os.Handler(mainLooper)) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("alarm", "Preisalarme", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Meldung, wenn eine Tankstelle deinen Wunschpreis erreicht" })
    }
}
val Context.core get() = (applicationContext as App).core

/** Fragt Favoriten und Orte mit Alarm oder Widget ab: regelmäßig nur nach ausdrücklichem Einschalten, sonst einmalig über ein Widget. */
class Refresh(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val core = applicationContext.core; val only = inputData.getString("nur"); val now = java.time.LocalTime.now(BERLIN)
        // In der Ruhezeit meldet kein Alarm etwas: Ohne Widget wäre die Abfrage umsonst
        if (only == null && core.data.settings.quietAt(now.hour * 60 + now.minute) && !hasWidget(applicationContext)) return Result.success()
        val ok = if (only != null) core.refreshBackground(only) else core.refreshBackground(age = 20 * 60_000L)
        runCatching { refreshWidget(applicationContext) }
        return if (ok || runAttemptCount >= 2) Result.success() else Result.retry()
    }
    companion object {
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        fun schedule(ctx: Context, c: Core, policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.UPDATE) {
            val w = WorkManager.getInstance(ctx); val h = c.data.settings.background
            if (h <= 0 || !c.watching || c.key.isBlank() || c.demo) { w.cancelUniqueWork("verlauf"); return }
            // Zufälliger Versatz: Tankerkönig bittet darum, nicht zu runden Zeiten abzufragen
            w.enqueueUniquePeriodicWork("verlauf", policy, PeriodicWorkRequestBuilder<Refresh>(h.toLong(), TimeUnit.HOURS)
                .setInitialDelay(Random.nextLong(60, 900), TimeUnit.SECONDS).setConstraints(net).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES).build())
        }
        /** [only]: Orts-ID oder [Core.FAVS] */
        fun once(ctx: Context, only: String) { WorkManager.getInstance(ctx).enqueueUniqueWork("jetzt_$only", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Refresh>().setInputData(workDataOf("nur" to only)).setConstraints(net).build()) }
    }
}

fun mayNotify(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
/** [place]: Umkreis-Alarm für diesen Ort */
fun notifyAlarm(ctx: Context, s: Station, a: Alarm, name: String, place: Place? = null) {
    if (!mayNotify(ctx)) return
    val id = (place?.id ?: s.id).hashCode(); val open = PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java).setAction("station").putExtra("station", s.id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    ctx.getSystemService(NotificationManager::class.java).notify(id, Notification.Builder(ctx, "alarm").setSmallIcon(R.drawable.ic_local_gas_station)
        .setContentTitle("${a.fuel.label} für ${euro(s.price(a.fuel)!!)} €" + if (place != null) " · ${place.name}" else "").setContentText("$name, ${s.streetLine} – dein Wunschpreis: ${euro(a.limit)} €").setContentIntent(open).setAutoCancel(true).build())
}
