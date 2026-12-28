package de.local.spritpreise

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import androidx.work.*
import de.local.spritpreise.core.*
import de.local.spritpreise.data.Core
import de.local.spritpreise.ui.euro
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class App : Application() {
    val core by lazy { Core(this) }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("alarm", "Preisalarme", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Meldung, wenn ein Favorit deinen Wunschpreis erreicht" })
    }
}
val Context.core get() = (applicationContext as App).core

/** Fragt die Favoriten ab: regelmäßig nur nach ausdrücklichem Einschalten, sonst einmalig über das Widget. */
class Refresh(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val ok = applicationContext.core.refreshFavs(force = true)
        runCatching { refreshWidget(applicationContext) }
        return if (ok || runAttemptCount >= 2) Result.success() else Result.retry()
    }
    companion object {
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        fun schedule(ctx: Context, c: Core, policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.UPDATE) {
            val w = WorkManager.getInstance(ctx); val h = c.data.settings.background
            if (h <= 0 || c.data.favs.isEmpty() || c.key.isBlank() || c.demo) { w.cancelUniqueWork("verlauf"); return }
            // Zufälliger Versatz: Tankerkönig bittet darum, nicht zu runden Zeiten abzufragen
            w.enqueueUniquePeriodicWork("verlauf", policy, PeriodicWorkRequestBuilder<Refresh>(h.toLong(), TimeUnit.HOURS)
                .setInitialDelay(Random.nextLong(60, 900), TimeUnit.SECONDS).setConstraints(net).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES).build())
        }
        fun once(ctx: Context) { WorkManager.getInstance(ctx).enqueueUniqueWork("jetzt", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Refresh>().setConstraints(net).build()) }
    }
}

fun mayNotify(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
fun notifyAlarm(ctx: Context, s: Station, a: Alarm, name: String) {
    if (!mayNotify(ctx)) return
    val open = PendingIntent.getActivity(ctx, s.id.hashCode(), Intent(ctx, MainActivity::class.java).setAction("station").putExtra("station", s.id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    ctx.getSystemService(NotificationManager::class.java).notify(s.id.hashCode(), Notification.Builder(ctx, "alarm").setSmallIcon(R.drawable.ic_local_gas_station)
        .setContentTitle("${a.fuel.label} für ${euro(s.price(a.fuel)!!)} €").setContentText("$name, ${s.streetLine} – dein Wunschpreis: ${euro(a.limit)} €").setContentIntent(open).setAutoCancel(true).build())
}
