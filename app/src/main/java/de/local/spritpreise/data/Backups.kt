package de.local.spritpreise.data

import android.content.*
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.compose.runtime.*
import androidx.work.*
import de.local.spritpreise.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.*

/** Datei oder Ordner in einem vom Nutzer gewählten Ordner */
private class Doc(val id: String, val name: String, val size: Long, /** zuletzt geändert, 0 = unbekannt */ val at: Long, val folder: Boolean)
private class Folder(private val cr: ContentResolver, private val tree: Uri, private val id: String) {
    private fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    /** [whole]: Anbieter im Netz liefern anfangs manchmal nur einen Teil. Darauf wird gewartet, notfalls schlägt es fehl, statt Fehlendes für gelöscht zu halten. */
    fun list(whole: Boolean = false): List<Doc> { val used = mutableListOf<android.database.Cursor>() // bleiben bis zum Schluss offen, manche Anbieter laden nur so lange weiter
        try { repeat(10) { val c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_MIME_TYPE), null, null, null) ?: throw IOException(tr(S.auto_gone)); used += c
            val part = c.extras?.let { it.getBoolean(DocumentsContract.EXTRA_LOADING) || it.getString(DocumentsContract.EXTRA_ERROR) != null } == true
            if (!part || !whole) return buildList { while (c.moveToNext()) add(Doc(c.getString(0), c.getString(1).orEmpty(), c.getLong(2), c.getLong(3), c.getString(4) == Document.MIME_TYPE_DIR)) }; Thread.sleep(1000) } } finally { used.forEach { it.close() } }
        throw IOException(tr(S.auto_part)) }
    fun name(): String? = cr.query(uri(id), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    fun open(d: Doc): InputStream = cr.openInputStream(uri(d.id)) ?: throw IOException()
    fun delete(d: Doc) = delete(uri(d.id)); private fun delete(u: Uri) = DocumentsContract.deleteDocument(cr, u)
    fun sub(name: String): Folder { val d = list(true).firstOrNull { it.folder && it.name == name }?.id ?: DocumentsContract.getDocumentId(DocumentsContract.createDocument(cr, uri(id), Document.MIME_TYPE_DIR, name) ?: throw IOException()); return Folder(cr, tree, d) }
    /** Erst unter anderem Namen schreiben und nachlesen: Eine abgebrochene Datei darf nie wie ein fertiger Stand aussehen */
    fun put(name: String, mime: String, from: () -> InputStream) {
        fun write(name: String, mime: String): Uri { val u = DocumentsContract.createDocument(cr, uri(id), mime, name) ?: throw IOException()
            try { (cr.openOutputStream(u, "w") ?: throw IOException()).use { o -> from().use { it.copyTo(o) } }; if (!from().buffered().use { a -> (cr.openInputStream(u) ?: throw IOException()).buffered().use { b -> same(a, b) } }) throw IOException(tr(S.auto_bad)); return u } catch (e: Throwable) { runCatching { delete(u) }; throw e } }
        val part = write(name + PART, "application/octet-stream")
        val done = try { DocumentsContract.renameDocument(cr, part, name) != null } catch (e: Exception) { false } // nicht jeder Anbieter kann umbenennen
        if (!done && list().none { it.name == name }) { runCatching { delete(part) }; write(name, mime) } }
    private fun same(a: InputStream, b: InputStream): Boolean { while (true) { val x = a.read(); if (x != b.read()) return false; if (x < 0) return true } }
    companion object { const val PART = ".teil" }
}

/** Automatische Sicherung in einen gewählten Ordner sowie Sicherungen von Hand mit Fotos. Der API-Key ist in keiner enthalten. */
class Backups(private val ctx: Context, private val core: Core) {
    /** nur auf diesem Gerät gültig, daher von Systemsicherungen ausgeschlossen */
    private val prefs = ctx.getSharedPreferences("sicherung", Context.MODE_PRIVATE); private val lock = Mutex()
    private val id get() = prefs.getString("kennung", null) ?: UUID.randomUUID().toString().take(8).also { prefs.edit().putString("kennung", it).apply() }
    private var tree by mutableStateOf(prefs.getString("ordner", null)?.let(Uri::parse))
    /** Name des Ordners, null = keiner gewählt */
    var folder by mutableStateOf(prefs.getString("name", null)); private set
    /** letzte gelungene Sicherung, 0 = keine */
    var last by mutableLongStateOf(prefs.getLong("letzte", 0)); private set
    /** Warum die letzte Sicherung misslang; leer = unbekannter Grund, null = alles in Ordnung */
    var error by mutableStateOf(prefs.getString("fehler", null)); private set
    /** Der Fehler wurde beim Öffnen der App schon gemeldet */
    var told by mutableStateOf(false)
    var busy by mutableStateOf(false); private set
    /** Eingeschaltet, aber ohne Ordner, z. B. nach dem Einlesen auf einem neuen Gerät */
    val homeless get() = core.data.settings.backup && tree == null
    /** Zeitpunkt eines begonnenen Stands. Bleibt er nach einem Abbruch stehen, kann die Datei halb geschrieben sein. */
    private val open get() = prefs.getLong("offen", 0)
    private var since get() = prefs.getLong("seit", 0); set(v) { prefs.edit().putLong("seit", v).apply() }

    // ---- Zeitplan ----
    /** Nach jeder Änderung der Daten */
    fun changed(old: AppData, new: AppData) { if (!new.settings.backup || tree == null) { if (old.settings.backup && !new.settings.backup) { cancel(); note(null) }; return }
        if (Keep.content(old) != Keep.content(new)) { if (since == 0L) since = System.currentTimeMillis(); schedule() } }
    private fun cancel() { WorkManager.getInstance(ctx).cancelUniqueWork(WORK) }
    /** [left]: App verlassen. Der Auftrag überlebt auch ein Beenden der App. */
    fun schedule(left: Boolean = false, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) { if (!core.data.settings.backup || tree == null || since == 0L) return
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, policy, OneTimeWorkRequestBuilder<Save>().setInitialDelay(Keep.wait(System.currentTimeMillis(), since, last, core.data.settings.backupEvery, left), TimeUnit.MILLISECONDS).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES).build()) }
    /** Beim Start der App: Ein Auftrag kann verloren gegangen sein, z. B. nach „Beenden erzwingen“. Ein vorhandener bleibt, denn vielleicht hat gerade er die App gestartet. */
    suspend fun check() { core.scope.launch { fetch() }; val d = core.data; if (!d.settings.backup || tree == null || Keep.empty(d)) return
        if (withContext(Dispatchers.Default) { print(d) } == prefs.getString("stand", null) && error == null) { since = 0; return }; if (since == 0L) since = System.currentTimeMillis(); schedule(policy = ExistingWorkPolicy.KEEP) }
    class Save(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) { override suspend fun doWork(): Result { val b = (applicationContext as de.local.spritpreise.App).core.backups
        return if (b.attempt() || b.homeless || b.lost) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.failure() } }

    // ---- Ordner ----
    private val lost get() = tree?.let { t -> ctx.contentResolver.persistedUriPermissions.none { it.uri == t && it.isWritePermission } } == true
    private fun root() = Folder(ctx.contentResolver, tree ?: throw IOException(tr(S.auto_gone)), DocumentsContract.getTreeDocumentId(tree))
    /** Ordner aus der Auswahl des Systems übernehmen und gleich sichern */
    suspend fun choose(uri: Uri): Boolean { try { ctx.contentResolver.takePersistableUriPermission(uri, BOTH) } catch (e: SecurityException) { fail(e); return false }; return use(uri) }
    suspend fun use(uri: Uri): Boolean {
        lock.withLock { if (uri != tree) { tree?.let { runCatching { ctx.contentResolver.releasePersistableUriPermission(it, BOTH) } }; tree = uri; last = 0; prefs.edit().putString("ordner", uri.toString()).remove("letzte").remove("stand").apply() }
            folder = withContext(Dispatchers.IO) { runCatching { root().name() }.getOrNull() } ?: "…"; prefs.edit().putString("name", folder).apply(); note(null) }
        core.settings { it.copy(backup = true) }; return run().also { fetch() } }

    private fun note(e: String?) { error = e; told = false; prefs.edit().apply { if (e == null) remove("fehler") else putString("fehler", e) }.apply() }
    private var reason = ""
    /** [show]: ausgeschaltet braucht niemand den dauerhaften Hinweis */
    private fun fail(e: Exception, show: Boolean = true) { reason = if (e is SecurityException || lost) tr(S.auto_gone) else e.message.orEmpty(); note(reason.takeIf { show }) }
    private fun print(d: AppData) = MessageDigest.getInstance("SHA-256").digest(core.encode(Keep.content(d)).toByteArray()).joinToString("") { "%02x".format(it) }

    // ---- Automatisch sichern ----
    /** Sichert, wenn sich etwas geändert hat; [now]: vom Nutzer verlangt, dann zählt auch, ob der letzte Stand noch da ist. false = misslungen */
    suspend fun run(now: Boolean = false): Boolean = attempt(now).also { if (!it) schedule() }
    /** Läuft zu Ende, auch wenn der Auftrag oder die Seite inzwischen beendet wird */
    private suspend fun attempt(now: Boolean = false, tidy: Boolean = true): Boolean = core.scope.async(Dispatchers.Main.immediate) { save(now || error != null, tidy) }.await()
    private suspend fun save(now: Boolean, tidy: Boolean): Boolean = lock.withLock { val d = core.data; if (Keep.empty(d) || tree == null) return true; if (!now && !d.settings.backup) return true
        busy = true; val begin = since; val thin = tidy && !core.broken
        try { withContext(Dispatchers.IO) { val mark = print(d); val known = mark == prefs.getString("stand", null)
            val need = !known || now && root().list().none { Keep.parse(it.name) == last to id }; if (need || now) photos(root(), d)
            if (need) { val at = maxOf(System.currentTimeMillis(), last + 1000, open + 1000) / 1000 * 1000; val root = root(); val half = open
                if (half > 0) runCatching { root.list(true).filter { Keep.parse(it.name) == half to id && root.open(it).use { s -> s.text() }?.let(core::decode) == null }.forEach(root::delete) } // ein vollständiger bleibt
                val bytes = core.encodeBackup(d).toByteArray(); prefs.edit().putLong("offen", at).commit(); root.put(Keep.name(at, id), "application/json") { bytes.inputStream() }
                prefs.edit().putLong("letzte", at).putString("stand", mark).remove("offen").apply(); withContext(Dispatchers.Main) { last = at }
                if (thin) runCatching { tidy(root, d) } } } // Aufräumen kann bis zur nächsten Sicherung warten
            if (since == begin && Keep.content(core.data) == Keep.content(d)) since = 0 else schedule() // währenddessen geändert
            note(null); true
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (since == 0L) since = System.currentTimeMillis(); fail(e, core.data.settings.backup); false } finally { busy = false } }

    /** Jedes Foto einmal, vor dem Stand, der es braucht */
    private fun photos(root: Folder, d: AppData) { val mine = d.photos.filter(core.photos::has); if (mine.isEmpty()) return; val dir = root.sub(PHOTOS); val there = dir.list(true).associate { it.name to it.size }
        mine.forEach { n -> val f = core.photos.file(n); if (there[n] != f.length()) { dir.list().filter { it.name == n }.forEach(dir::delete); dir.put(n, "image/jpeg") { f.inputStream() } } } }

    /** Überzählige eigene Stände ausdünnen, danach Fotos entfernen, die kein vorhandener Stand mehr braucht */
    private fun tidy(root: Folder, d: AppData) { val now = System.currentTimeMillis(); val mine = root.list(true).mapNotNull { f -> Keep.parse(f.name)?.takeIf { it.second == id }?.let { it.first to f } }
        root.list().filter { it.name.endsWith(Folder.PART) && Keep.parse(it.name.removeSuffix(Folder.PART))?.second == id }.forEach(root::delete)
        val drop = Keep.surplus(mine.map { it.first }, core.data.settings.backupKeep, now).toSet(); mine.filter { it.first in drop }.forEach { root.delete(it.second) }
        val all = root.list(true); if (all.none { it.folder && it.name == PHOTOS }) return; val dir = root.sub(PHOTOS)
        val loose = dir.list(true).filter { f -> Photos.valid(f.name.removeSuffix(Folder.PART)) && f.name !in d.photos && f.at in 1..now - DAY }; if (loose.isEmpty()) return // Jüngere kann ein anderes Gerät gerade erst abgelegt haben
        // Lässt sich ein Stand nicht lesen, ist unklar, was er braucht: Dann bleibt alles. Auch umbenannte zählen, fremde Dateien nicht.
        val used = all.filter { !it.folder && it.name.endsWith(".json", true) }.flatMap { f -> root.open(f).use { it.text() }?.let(core::decode)?.photos ?: if (f.name.startsWith("Spritpreise")) return else emptyList() }.toSet()
        loose.filter { it.name !in used }.forEach(dir::delete) }

    // ---- Wiederherstellen ----
    /** Stand im Ordner; [own] = von dieser Installation */
    class State(internal val doc: String, val at: Long, val own: Boolean)
    suspend fun states(): List<State> = withContext(Dispatchers.IO) { root().list(true).mapNotNull { f -> Keep.parse(f.name)?.takeIf { it != open to id }?.let { State(f.id, it.first, it.second == id) } }.sortedByDescending { it.at } }
    /** Erst lesen, dann den jetzigen Stand sichern, damit sich auch das rückgängig machen lässt. Aufgeräumt wird dabei nicht, sonst könnte der gewählte Stand wegfallen. */
    suspend fun restore(s: State) { val t = withContext(Dispatchers.IO) { val r = root(); r.open(r.list(true).firstOrNull { it.id == s.doc } ?: throw IOException(tr(S.auto_gone))).use { it.text() } }
        if (t == null || withContext(Dispatchers.Default) { core.decode(t) } == null) throw ApiException(tr(S.err_backup)); if (!attempt(true, tidy = false)) throw ApiException(tr(S.auto_failed, reason.ifEmpty { tr(S.err_unknown) })); core.restore(t); fetch() }
    /** Fehlende Fotos aus dem Ordner holen */
    private suspend fun fetch() { val miss = core.data.photos.filterNot(core.photos::has); if (miss.isEmpty() || tree == null) return
        withContext(Dispatchers.IO) { runCatching { val root = root(); if (root.list(true).none { it.folder && it.name == PHOTOS }) return@runCatching; val dir = root.sub(PHOTOS); dir.list(true).filter { it.name in miss }.forEach { f -> runCatching { dir.open(f).use { core.photos.put(f.name, it) } } } } } }

    // ---- Von Hand ----
    var exporting by mutableStateOf(false); private set
    /** Misslungenes bleibt nicht liegen, es sähe wie eine vollständige Sicherung aus */
    suspend fun export(uri: Uri, photos: Boolean) { exporting = true; var begun = false // vorher ist eine zum Überschreiben gewählte Datei noch unversehrt
        try { write(uri, photos) { begun = true } } catch (e: Throwable) { if (begun) withContext(NonCancellable + Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) } }; throw e } finally { exporting = false } }
    private suspend fun write(uri: Uri, photos: Boolean, begin: () -> Unit) { val d = core.data; withContext(Dispatchers.IO) { val t = core.encodeBackup(d).toByteArray(); ctx.contentResolver.openOutputStream(uri, "wt")!!.use { o -> begin()
           
        if (!photos) o.write(t) else ZipOutputStream(o.buffered()).use { z -> z.setLevel(Deflater.BEST_SPEED); z.putNextEntry(ZipEntry(DATA)); z.write(t); z.closeEntry()
            d.photos.filter(core.photos::has).forEach { n -> ensureActive(); z.putNextEntry(ZipEntry("$INSIDE$n")); core.photos.file(n).inputStream().use { it.copyTo(z) }; z.closeEntry() } } } } }
    /** Liest beide Formate */
    suspend fun import(uri: Uri) { val dir = File(ctx.cacheDir, "einlesen")
        try { val text = withContext(Dispatchers.IO) { dir.deleteRecursively(); dir.mkdirs(); ctx.contentResolver.openInputStream(uri)!!.buffered().use { s -> s.mark(4); val zip = s.read() == 'P'.code && s.read() == 'K'.code; s.reset(); if (!zip) return@use s.text()
                var t: String? = null; ZipInputStream(s).let { z -> while (true) { val e = z.nextEntry ?: break; ensureActive(); if (e.name == DATA) t = z.text() else { val n = e.name.removePrefix(INSIDE); if (e.name.startsWith(INSIDE) && Photos.valid(n)) { if (dir.usableSpace < 3 * Photos.LARGEST) throw IOException(tr(S.photo_space)); File(dir, n).outputStream().use { Photos.copy(z, it, Photos.LARGEST) } } } } }; t } }
            core.restore(text ?: throw ApiException(tr(S.err_backup)))
            withContext(Dispatchers.IO) { val need = core.data.photos; dir.listFiles()?.filter { it.name in need && !core.photos.has(it.name) }?.forEach { f -> f.inputStream().use { core.photos.put(f.name, it) } } }; fetch()
        } finally { withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() } } }

    private companion object { const val BOTH = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION; const val WORK = "sicherung"; const val PHOTOS = "Spritpreise-Belege"; const val DATA = "sicherung.json"; const val INSIDE = "belege/" }
}
