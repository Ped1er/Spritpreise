package de.local.spritpreise

import android.app.*
import android.content.*
import androidx.compose.runtime.*
import androidx.work.*
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import de.local.spritpreise.ui.euro
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class App : Application() {
    val core by lazy { Core(this) }
    /** Texte in der gewählten Sprache; als Compose-Zustand, damit bei einem Wechsel auch Widgets neu gezeichnet werden */
    private var strings by mutableStateOf<android.content.res.Resources?>(null); private var tags = ""
    /** Im Hintergrund gilt für die App zeitweise die Systemsprache, daher zählt die Auswahl selbst. */
    private fun language() { val l = Language.list(this); if (l.toLanguageTags() == tags) return
        tags = l.toLanguageTags(); strings = createConfigurationContext(android.content.res.Configuration().apply { setLocales(l) }).resources; channel() }
    override fun onCreate() {
        super.onCreate(); texts = { id, a -> strings!!.let { if (a.isEmpty()) it.getString(id) else it.getString(id, *a) } }; Language.migrate(this); language(); publishShortcuts(this, core.data) // auch nach einem Sprachwechsel bei beendeter App
        // Durchsichtige Widgets richten ihre Schriftfarbe nach dem Hintergrundbild
        onWallpaper(this) { if (core.data.settings.widgets == Backdrop.CLEAR) core.scope.launch { runCatching { refreshWidget(this@App) } } }
    }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); relabel()
        // Ab Android 12 schaltet das System die Farben der Widgets selbst um
        val n = c.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK; if (n != night) { night = n; if (!systemColors) core.scope.launch { runCatching { refreshWidget(this@App) } } } }
    private var night = android.content.res.Resources.getSystem().configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
    /** nach einem möglichen Sprachwechsel, auch beim Start eines Fensters */
    fun relabel() { language(); publishShortcuts(this, core.data); val p = getSharedPreferences("sprache", MODE_PRIVATE); if (p.getString("widgets", "") == tags) return // auch wenn sie bei beendeter App gewechselt hat
        p.edit().putString("widgets", tags).apply(); core.scope.launch { runCatching { refreshWidget(this@App) } } }
    /** erneutes Anlegen ändert nur Name und Beschreibung */
    private fun channel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("alarm", tr(S.alarms), NotificationManager.IMPORTANCE_DEFAULT).apply { description = tr(S.alarms_desc) })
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
            if (c.keyLost) return // vielleicht nur vorübergehend nicht lesbar
            if (h <= 0 || !c.watching || c.key.isBlank() || c.demo) { w.cancelUniqueWork("verlauf"); return }
            // Zufälliger Versatz: Tankerkönig bittet darum, nicht zu runden Zeiten abzufragen
            w.enqueueUniquePeriodicWork("verlauf", policy, PeriodicWorkRequestBuilder<Refresh>(h.toLong(), TimeUnit.HOURS)
                .setInitialDelay(Random.nextLong(60, 900), TimeUnit.SECONDS).setConstraints(net).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES).build())
        }
        /** [only]: Orts-ID oder [Core.FAVS] */
        fun once(ctx: Context, only: String) { WorkManager.getInstance(ctx).enqueueUniqueWork("jetzt_$only", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Refresh>().setInputData(workDataOf("nur" to only)).setConstraints(net).build()) }
    }
}

/** [place]: Umkreis-Alarm für diesen Ort */
fun notifyAlarm(ctx: Context, s: Station, a: Alarm, name: String, place: Place? = null) {
    if (!mayNotify(ctx)) return
    val id = (place?.id ?: s.id).hashCode(); val open = PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java).setAction("station").putExtra("station", s.id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    ctx.getSystemService(NotificationManager::class.java).notify(id, Notification.Builder(ctx, "alarm").setSmallIcon(R.drawable.ic_local_gas_station)
        .setContentTitle(tr(S.note_title, a.fuel.label, euro(s.price(a.fuel)!!)) + if (place != null) " · ${place.name}" else "").setContentText(tr(S.note_text, name, s.streetLine, euro(a.limit))).setContentIntent(open).setAutoCancel(true).build())
}
