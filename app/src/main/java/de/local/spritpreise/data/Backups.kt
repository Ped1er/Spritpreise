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
private class Doc(val id: String, val name: String, /** -1 = unbekannt */ val size: Long, /** zuletzt geändert, 0 = unbekannt */ val at: Long, val folder: Boolean)
private class Folder(private val cr: ContentResolver, private val tree: Uri, private val id: String) {
    private fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    /** [whole]: Anbieter im Netz liefern anfangs manchmal nur einen Teil. Darauf wird gewartet, notfalls schlägt es fehl, statt Fehlendes für gelöscht zu halten. */
    fun list(whole: Boolean = false): List<Doc> { val used = mutableListOf<android.database.Cursor>() // bleiben bis zum Schluss offen, manche Anbieter laden nur so lange weiter
        try { repeat(10) { val c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_MIME_TYPE), null, null, null) ?: throw Told(tr(S.auto_gone)); used += c
            val part = c.extras?.let { it.getBoolean(DocumentsContract.EXTRA_LOADING) || it.getString(DocumentsContract.EXTRA_ERROR) != null } == true
            if (!part || !whole) return buildList { while (c.moveToNext()) add(Doc(c.getString(0), c.getString(1).orEmpty(), if (c.isNull(2)) -1 else c.getLong(2), c.getLong(3), c.getString(4) == Document.MIME_TYPE_DIR)) }; Thread.sleep(1000) } } finally { used.forEach { it.close() } }
        throw Told(tr(S.auto_part)) }
    fun name(): String? = cr.query(uri(id), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    fun open(d: Doc): InputStream = cr.openInputStream(uri(d.id)) ?: throw IOException()
    fun delete(d: Doc) = delete(uri(d.id)); private fun delete(u: Uri) = DocumentsContract.deleteDocument(cr, u)
    fun sub(name: String): Folder { val d = list(true).firstOrNull { it.folder && it.name == name }?.id ?: DocumentsContract.getDocumentId(DocumentsContract.createDocument(cr, uri(id), Document.MIME_TYPE_DIR, name) ?: throw IOException()); return Folder(cr, tree, d) }
    /** Erst unter anderem Namen schreiben und nachlesen: Eine abgebrochene Datei darf nie wie ein fertiger Stand aussehen */
    fun put(name: String, mime: String, from: () -> InputStream) {
        fun write(name: String, mime: String): Uri { val u = DocumentsContract.createDocument(cr, uri(id), mime, name) ?: throw IOException()
            try { (cr.openOutputStream(u, "w") ?: throw IOException()).use { o -> from().use { it.copyTo(o) } }; if (!from().buffered().use { a -> (cr.openInputStream(u) ?: throw IOException()).buffered().use { b -> same(a, b) } }) throw Told(tr(S.auto_bad)); return u } catch (e: Throwable) { runCatching { delete(u) }; throw e } }
        val part = write(name + PART, "application/octet-stream")
        val done = try { DocumentsContract.renameDocument(cr, part, name) != null } catch (e: Exception) { false } // nicht jeder Anbieter kann umbenennen
        if (!done && list(true).none { it.name == name }) { runCatching { delete(part) }; write(name, mime) } }
    private fun same(a: InputStream, b: InputStream): Boolean { while (true) { val x = a.read(); if (x != b.read()) return false; if (x < 0) return true } }
    companion object { const val PART = ".teil" }
}

/** Gemerkte Fehler, an denen sich die Oberfläche orientiert; als Marke, damit sie einen Sprachwechsel überstehen */
const val REST = "@rest"; const val GONE = "@weg"; const val NO_ACCESS = "@zugriff"; private const val OTHER = "@sonst"
private val MARKS = mapOf(REST to S.seal_rest, GONE to S.auto_gone, NO_ACCESS to S.err_access, "@voll" to S.photo_space, "@teil" to S.auto_part, "@pruefung" to S.auto_bad, "@speicher" to S.seal_memory, "@beschaedigt" to S.seal_damaged, "@inhalt" to S.err_backup, "@ablage" to S.seal_store, "@merken" to S.unsaved, "@schluessel" to S.seal_stuck, "@foto" to S.photo_big)
private fun mark(t: String) = MARKS.entries.firstOrNull { tr(it.value) == t }?.key ?: tr(S.err_unknown).let { if (t.startsWith(it)) OTHER + t.removePrefix(it) else t }
/** Gemerkter Fehler in der jetzigen Sprache */
fun reasonOf(e: String) = MARKS[e]?.let { tr(it) } ?: if (e.startsWith(OTHER) || e.isEmpty()) tr(S.err_unknown) + e.removePrefix(OTHER) else e

/** Zum Öffnen fehlt das Passwort */
class LockedException(val lock: Lock) : ApiException(tr(S.seal_needed))

/** Passwortfenster: SET für die automatische Sicherung, HAND für eine von Hand, CHANGE ändern, RESET nach vergessenem Passwort, OPEN vorhandenes eingeben, TEST prüfen, LOAD zum Einlesen */
enum class Ask { SET, HAND, CHANGE, RESET, OPEN, TEST, LOAD }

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
    /** Zeitpunkte begonnener Stände. Bleibt einer nach einem Abbruch stehen, kann die Datei halb geschrieben sein. */
    private var open: Set<Long> get() = prefs.getStringSet("halbe", null).orEmpty().map { it.toLong() }.toSet() + setOf(prefs.getLong("offen", 0)).filter { it > 0 }
        set(v) { prefs.edit().remove("offen").putStringSet("halbe", v.map { it.toString() }.toSet()).commit() }
    private var since get() = prefs.getLong("seit", 0); set(v) { prefs.edit().putLong("seit", v).apply() }

    // ---- Verschlüsselung ----
    /** Das verschlossene Paket steht in jeder verschlüsselten Sicherung, der Schlüssel selbst nur hier, geschützt vom Keystore. Das Passwort wird nirgends gespeichert. */
    private var lockNow by mutableStateOf(prefs.getString("paket", null)?.let { runCatching { kotlinx.serialization.json.Json.decodeFromString(Lock.serializer(), it) }.getOrNull() })
    /** Ein Passwort ist festgelegt */
    val sealed get() = lockNow != null
    /** Automatische Sicherungen auf Wunsch unverschlüsselt */
    var plain by mutableStateOf(prefs.getBoolean("klar", false)); private set
    /** Seit 1.10 ohne Verschlüsselung in Gebrauch und noch nicht gefragt */
    var unasked by mutableStateOf(false); private set
    init { if (tree != null && !sealed && !prefs.contains("klar")) { prefs.edit().putBoolean("klar", true).putBoolean("fragen", true).apply(); plain = true }; unasked = prefs.getBoolean("fragen", false) }
    /** Der Hinweis auf die Verschlüsselung erscheint nur einmal von selbst */
    fun hint(): Boolean = (unasked && !prefs.getBoolean("gefragt", false)).also { if (it) prefs.edit().putBoolean("gefragt", true).apply() }
    /** Der Keystore gibt den Schlüssel nicht mehr her: Ohne Passwort geht es nicht weiter, und unverschlüsselt weitersichern darf die App nie von sich aus */
    var stuck by mutableStateOf(prefs.getBoolean("stecken", false)); private set
    /** Sichert die App unverschlüsselt weiter, fehlen nur die verschlüsselten Sicherungen */
    val stuckText get() = if (plain || !core.data.settings.backup) S.seal_stuck_plain else S.seal_stuck
    private fun stuck(on: Boolean) { if (stuck != on) { stuck = on; prefs.edit().putBoolean("stecken", on).apply() } }
    /** Ordner gewählt, aber noch weder Passwort noch „unverschlüsselt“ gewählt */
    val undecided get() = tree != null && !sealed && !plain
    /** Offenes Passwortfenster. Fenster, Arbeit und Ergebnis liegen hier statt in der Oberfläche, damit Drehen und Reiterwechsel nichts abbrechen, verlieren oder wiederholen. */
    var window by mutableStateOf<Ask?>(null); private set
    var working by mutableStateOf(false); private set
    var failure by mutableStateOf<String?>(null)
    /** Liegen im Ordner schon Stände mit einem anderen Passwort? null = noch unklar */
    var found by mutableStateOf<Boolean?>(null)
    private var later: (suspend (String) -> Unit)? = null
    /** Fenster öffnen oder mit null schließen; [job]: was mit dem eingegebenen Passwort geschehen soll (LOAD) */
    fun ask(w: Ask?, job: (suspend (String) -> Unit)? = null) { if (working) return; forget(); failure = null; later = job; window = w; found = if (w == Ask.SET || w == Ask.HAND) null else false
        if (found == null) core.scope.launch { try { val k = !sealed && known(); if (window == w) found = k } catch (e: CancellationException) { throw e } catch (e: Exception) { if (window == w) failure = if (e is Told) e.message else tr(S.auto_gone) } } }
    /** Nach einem Sprachwechsel: Ohne Ergebnis der Suche im Ordner gibt es außer der Meldung nichts zu zeigen, dann neu suchen */
    fun retell() { if (failure == null) return; if (found == null) ask(window) else failure = null }
    /** [job] liefert null, dann schließt das Fenster, oder eine Fehlermeldung */
    fun work(job: suspend (String) -> String?) { if (working || typed[0].isBlank()) return; working = true; failure = null; val p = typed[0]
        core.scope.launch { val e = try { job(p) } catch (e: CancellationException) { throw e } catch (e: Exception) { e.why() } finally { working = false }; if (e == null) ask(null) else failure = e } }
    suspend fun load(password: String) { later?.invoke(password) }
    /** Beim Tippen von Passwörtern, damit Drehen nichts verwirft. Nur im Speicher, nie im gesicherten Zustand der Oberfläche. */
    val typed = mutableStateListOf("", "")
    fun forget() { typed[0] = ""; typed[1] = "" }
    @Volatile private var opened: Secret? = null
    private fun secret(): Secret? { val l = lockNow ?: return null; opened?.takeIf { it.lock == l }?.let { return it }
        return (prefs.getString("schluessel", null)?.takeIf { prefs.getString("schloss", null) == l.id }?.let(Vault::open)?.let { Secret(l, it) }).also { opened = it } }
    /** Alles oder nichts: Scheitert das Speichern, etwa bei vollem Speicher, stünde das Neue sonst schon im Zwischenspeicher, und die nächste gelungene Änderung schriebe es doch noch fest */
    private fun store(edit: android.content.SharedPreferences.Editor.() -> Unit): Boolean { val old = prefs.all; if (prefs.edit().apply(edit).commit()) return true
        prefs.edit().apply { listOf("paket", "schluessel", "schloss", "klar", "umstellen", "nachziehen", "fragen").forEach { k -> when (val v = old[k]) { is String -> putString(k, v); is Boolean -> putBoolean(k, v); else -> remove(k) } } }.apply(); return false }
    /** [turn]: automatische Sicherungen ab jetzt verschlüsseln, sonst bleibt es bei der bisherigen Wahl */
    private suspend fun keep(s: Secret, turn: Boolean) { val open = plain && !turn; withContext(Dispatchers.IO) { val v = Vault.close(s.key) ?: (if (Vault.repair()) { core.resealKey(); Vault.close(s.key) } else null) ?: throw Told(tr(S.seal_store))
            if (!store { putString("paket", kotlinx.serialization.json.Json.encodeToString(Lock.serializer(), s.lock)).putString("schluessel", v).putString("schloss", s.lock.id).putBoolean("klar", open).putBoolean("umstellen", !open); if (lockNow?.let { it.id == s.lock.id && it.tag != s.lock.tag } == true) putBoolean("nachziehen", true); if (turn) remove("fragen") }) throw Told(tr(S.unsaved)) }
        opened = s; lockNow = s.lock; plain = open; if (turn) unasked = false; stuck(false); note(null); if (since == 0L) since = System.currentTimeMillis() }
    /** Neues Passwort. Der Schlüssel bleibt, solange er bekannt ist, damit Fotos und bisherige eigene Stände mit dem neuen Passwort aufgehen; [anew]: Das alte Passwort ist vergessen. Zurück kommt der Auftrag, der danach sichert und umstellt. */
    suspend fun protect(password: String, turn: Boolean = false, anew: Boolean = false): Job = core.scope.async { lock.withLock { withContext(Dispatchers.Default) { val old = secret(); if (old == null && sealed && !anew) { withContext(Dispatchers.Main) { stuck(true) }; throw Told(tr(stuckText)) }; val s = if (old != null) generateSequence { Seal.change(old, password) }.first { it.lock.tag != old.lock.tag } /* am Kürzel erkennt convert ältere Stände */ else Seal.create(password)
            // Lieber jetzt merken als beim Wiederherstellen
            if (Seal.open(s.lock, password)?.key?.contentEquals(s.key) != true) throw Told(tr(S.seal_store)); s }.let { keep(it, turn) } }; next() }.await()
    /** Passwort eines vorhandenen Schlosses: hier hinterlegt oder in den Ständen des Ordners. null = falsch, sonst der Auftrag wie bei [protect] */
    suspend fun unlock(password: String, turn: Boolean = false): Job? = core.scope.async { val s = withContext(Dispatchers.Default) { val (all, whole) = locks(); all.firstNotNullOfOrNull { Seal.open(it, password) } ?: if (whole) null else throw Told(tr(S.auto_part)) } ?: return@async null; lock.withLock { keep(s, turn) }; next() }.await()
    suspend fun check(password: String): Boolean = withContext(Dispatchers.Default) { lockNow?.let { Seal.open(it, password) } != null }
    private fun next(): Job = core.scope.launch { if (core.data.settings.backup && tree != null) run(); follow(); fetch() }
    /** Es gibt noch eigene Stände, die nur das alte Passwort öffnet, oder unverschlüsselte, um die sich gerade keine automatische Sicherung kümmert */
    val behind get() = tree != null && (prefs.getBoolean("nachziehen", false) || pending && !core.data.settings.backup)
    /** Eigene Stände umstellen, auch wenn die automatische Sicherung oder ihre Verschlüsselung gerade aus ist. Unverschlüsselte nur, wenn die Verschlüsselung an ist */
    private suspend fun follow() { if (!behind) return; lock.withLock { busy = true; try { withContext(Dispatchers.IO) { val all = pending; val key = secret(); if (key == null) withContext(Dispatchers.Main) { stuck(true) } else if (convert(root(), key, all)) prefs.edit().remove("nachziehen").apply { if (all) remove("umstellen") }.apply() } } catch (e: CancellationException) { throw e } catch (_: Exception) { /* beim nächsten Start wieder */ } finally { busy = false } } }
    /** Womit sich ein vorhandenes Passwort prüfen lässt: das hiesige Schloss, sonst die jüngsten im Ordner. false = einige gab der Ordner gerade nicht her, dann ist ein unpassendes Passwort nicht unbedingt falsch */
    private fun locks(): Pair<List<Lock>, Boolean> = lockNow?.let { listOf(it) to true } ?: run { val r = root(); val all = r.list(true).filter { Keep.lock(it.name) != null }.sortedByDescending { Keep.parse(it.name)?.first }.groupBy { Keep.lock(it.name) }.values.take(10); val got = all.map { l -> l.take(3).map { f -> runCatching { r.open(f).use(Seal::head)?.lock } }.let { g -> g.firstOrNull { it.getOrNull() != null } ?: g.first() } } /* der jüngste kann beschädigt oder zu neu sein */; if (all.isNotEmpty() && got.all { it.isFailure }) throw got.firstNotNullOfOrNull { it.exceptionOrNull() as? Told } ?: Told(tr(S.auto_gone)); got.mapNotNull { it.getOrNull() } to got.none { r -> r.exceptionOrNull().let { it != null && it !is Told && it !is java.io.EOFException } } }
    /** Im Ordner liegen verschlüsselte Stände, hier ist aber noch kein Passwort bekannt */
    suspend fun known(): Boolean = withContext(Dispatchers.IO) { tree != null && locks().first.isNotEmpty() }
    fun encrypt(on: Boolean): Job { if (!store { putBoolean("klar", !on).putBoolean("umstellen", on).remove("fragen") }) { fail(Told(tr(S.unsaved))); return core.scope.launch {} }; plain = !on; unasked = false; if (!on) { stuck(false); note(null) }; if (since == 0L) since = System.currentTimeMillis(); return next() }
    /** Eigene Stände sind noch auf die Verschlüsselung umzustellen; gilt, bis es ganz gelungen ist */
    private val pending get() = !plain && prefs.getBoolean("umstellen", false)

    // ---- Zeitplan ----
    /** Nach jeder Änderung der Daten */
    fun changed(old: AppData, new: AppData) { if (!new.settings.backup || tree == null) { if (old.settings.backup && !new.settings.backup) { cancel(); note(null) }; return }
        if (Keep.content(old) != Keep.content(new)) { if (since == 0L) since = System.currentTimeMillis(); schedule() } }
    private fun cancel() { WorkManager.getInstance(ctx).cancelUniqueWork(WORK) }
    /** [left]: App verlassen. Der Auftrag überlebt auch ein Beenden der App. */
    fun schedule(left: Boolean = false, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) { if (!core.data.settings.backup || tree == null || since == 0L || undecided) return
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, policy, OneTimeWorkRequestBuilder<Save>().setInitialDelay(Keep.wait(System.currentTimeMillis(), since, last, if (error != null || pending) Every.CHANGE else core.data.settings.backupEvery, left) /* Misslungenes nicht erst nach einem Monat nachholen */, TimeUnit.MILLISECONDS).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES).build()) }
    /** Beim Start der App: Ein Auftrag kann verloren gegangen sein, z. B. nach „Beenden erzwingen“. Ein vorhandener bleibt, denn vielleicht hat gerade er die App gestartet. */
    suspend fun check() { core.scope.launch { if (stuck && withContext(Dispatchers.IO) { secret() } != null) { stuck(false); note(null) }; follow(); fetch() }; val d = core.data; if (Keep.empty(d) && error != null) note(null); if (!d.settings.backup || tree == null || Keep.empty(d)) return
        if (withContext(Dispatchers.Default) { print(d) } == prefs.getString("stand", null) && error == null && !pending) { since = 0; return }; if (since == 0L) since = System.currentTimeMillis(); schedule(policy = ExistingWorkPolicy.KEEP) }
    class Save(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) { override suspend fun doWork(): Result { val b = (applicationContext as de.local.spritpreise.App).core.backups
        return if (b.attempt() || b.homeless || b.lost || b.undecided) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.failure() } }

    // ---- Ordner ----
    private val lost get() = tree?.let { t -> ctx.contentResolver.persistedUriPermissions.none { it.uri == t && it.isWritePermission } } == true
    private fun root() = Folder(ctx.contentResolver, tree ?: throw Told(tr(S.auto_gone)), DocumentsContract.getTreeDocumentId(tree))
    /** Ordner aus der Auswahl des Systems übernehmen und gleich sichern */
    suspend fun choose(uri: Uri): Boolean { try { ctx.contentResolver.takePersistableUriPermission(uri, BOTH) } catch (e: SecurityException) { fail(e, core.data.settings.backup); return false }; return use(uri) }
    suspend fun use(uri: Uri): Boolean {
        lock.withLock { if (uri != tree) { tree?.let { runCatching { ctx.contentResolver.releasePersistableUriPermission(it, BOTH) } }; tree = uri; last = 0; prefs.edit().putString("ordner", uri.toString()).remove("letzte").remove("stand").apply { if (!prefs.contains("klar")) putBoolean("klar", false) /* sonst sähe es nach einem Neustart wie ein Umstieg von 1.10 aus */ }.apply() }
            folder = withContext(Dispatchers.IO) { runCatching { root().name() }.getOrNull() } ?: "…"; prefs.edit().putString("name", folder).apply(); note(null) }
        core.settings { it.copy(backup = true) }; if (undecided) { ask(Ask.SET); return true }; return run(true).also { fetch() } /* true: derselbe Ordner kann inzwischen leer sein */ }

    private fun note(e: String?) { if (e == null || e != error) told = false; error = e; prefs.edit().apply { if (e == null) remove("fehler") else putString("fehler", e) }.apply() }
    var reason = ""; private set
    /** [show]: ausgeschaltet braucht niemand den dauerhaften Hinweis */
    private fun fail(e: Exception, show: Boolean = true) { reason = if (e is SecurityException || lost) tr(S.auto_gone) else e.why(); note(mark(reason).takeIf { show }) }
    /** Auch ein neues Passwort oder das Umschalten der Verschlüsselung verlangt einen neuen Stand */
    private fun print(d: AppData) = MessageDigest.getInstance("SHA-256").digest((core.encode(Keep.content(d)) + if (plain) "" else lockNow?.let { it.id + it.salt }.orEmpty()).toByteArray()).joinToString("") { "%02x".format(it) }

    // ---- Automatisch sichern ----
    /** Sichert, wenn sich etwas geändert hat; [now]: vom Nutzer verlangt, dann zählt auch, ob der letzte Stand noch da ist. false = misslungen */
    suspend fun run(now: Boolean = false): Boolean = attempt(now).also { if (!it) schedule() }
    /** Läuft zu Ende, auch wenn der Auftrag oder die Seite inzwischen beendet wird */
    private suspend fun attempt(now: Boolean = false, tidy: Boolean = true): Boolean = core.scope.async(Dispatchers.Main.immediate) { save(now || error != null, tidy) }.await()
    private suspend fun save(now: Boolean, tidy: Boolean): Boolean = lock.withLock { val d = core.data; if (Keep.empty(d) || tree == null) { if (error != null && Keep.empty(d)) note(null); return true }; if (!now && !d.settings.backup) return true
        if (undecided) return false
        busy = true; val begin = since; val thin = tidy && !core.broken
        try { withContext(Dispatchers.IO) { val key = if (plain) null else secret(); if (key == null && !plain) { withContext(Dispatchers.Main) { stuck(true) }; throw Told(tr(S.seal_stuck)) }; if (!plain || stuck && secret() != null) withContext(Dispatchers.Main) { stuck(false) }
            val mark = print(d); val known = mark == prefs.getString("stand", null); val need = !known || now && root().list(true).none { Keep.parse(it.name) == last to id }; if (need || now) photos(root(), d, key)
            if (need) { val half = open; val at = maxOf(System.currentTimeMillis(), last + 1000, (half.maxOrNull() ?: 0) + 1000) / 1000 * 1000; val root = root(); val left = if (half.isEmpty()) half else root.list(true).let { l -> half.filterNot { runCatching { clear(root, l, it) }.isSuccess }.toSet() }
                val bytes = pack(core.encodeBackup(d), d.photos, key); open = left + at; root.put(Keep.name(at, id, key?.lock), if (key == null) "application/json" else BINARY) { bytes.inputStream() }
                open = left; prefs.edit().putLong("letzte", at).putString("stand", mark).apply(); withContext(Dispatchers.Main) { last = at } }
            val whole = !tidy || key == null || convert(root(), key); if (tidy && whole && key != null) prefs.edit().remove("umstellen").remove("nachziehen").apply()
            if (need && thin) runCatching { tidy(root(), d, key) } // Aufräumen kann bis zur nächsten Sicherung warten
            if (!whole) throw Told(tr(S.seal_rest)) }
            if (since == begin && Keep.content(core.data) == Keep.content(d)) since = 0 else schedule() // währenddessen geändert
            note(null); true
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (since == 0L) since = System.currentTimeMillis(); fail(e, core.data.settings.backup); false } finally { busy = false } }

    /** Begonnene Stände, die sich nicht lesen lassen; ein vollständiger bleibt */
    private fun clear(root: Folder, all: List<Doc>, at: Long) = all.filter { Keep.parse(it.name) == at to id }.filter { f -> val b = root.open(f).use { it.bytes(20_000_000) } ?: return@filter false; runCatching { read(b) }.exceptionOrNull().let { it != null && it !is LockedException } }.forEach(root::delete)
    /** Inhalt eines Stands verschlüsseln und wieder öffnen, bevor etwas geschrieben wird; ohne [key] bleibt er lesbar */
    private fun pack(text: String, photos: Collection<String>, key: Secret?): ByteArray { if (key == null) return text.toByteArray(); val out = ByteArrayOutputStream().also { o -> Seal.write(key, photos, o).use { it.write(text.toByteArray()) } }.toByteArray()
        if (Seal.read(out.inputStream(), key.key).use { it.readBytes() }.toString(Charsets.UTF_8) != text) throw Told(tr(S.auto_bad)); return out }
    /** Liest einen Stand; [key]: Schlüssel, falls es nicht der hiesige ist */
    private fun read(root: Folder, f: Doc, key: Secret? = null): AppData = read(root.open(f).use { it.bytes(20_000_000) } ?: throw Told(tr(S.err_backup)), key)
    private fun read(b: ByteArray, key: Secret? = null): AppData { val h = Seal.head(b.inputStream()); val t = if (h == null) b.toString(Charsets.UTF_8) else { val k = listOfNotNull(key, secret()).firstOrNull { it.lock.id == h.lock.id } ?: throw LockedException(h.lock); Seal.read(b.inputStream(), k.key).use { it.text() } }
        return t?.let(core::decode) ?: throw Told(t?.let(core::refusal) ?: tr(S.err_backup)) }

    /** Jedes Foto einmal, vor dem Stand, der es braucht */
    private fun photos(root: Folder, d: AppData, key: Secret?) { val mine = d.photos.filter(core.photos::has); if (mine.isEmpty()) return; val dir = root.sub(PHOTOS); val there = dir.list(true).associate { it.name to it.size }
        mine.forEach { n -> val f = core.photos.file(n); val name = target(n, key); val size = there[name]; if (size != -1L && size != (if (key == null) f.length() else Seal.size(f.length()))) { if (size != null) dir.list(true).filter { it.name == name }.forEach(dir::delete); photo(dir, n, key) { f.inputStream() } } } }
    private fun target(n: String, key: Secret?) = if (key == null) n else Seal.photo(n, key.lock.id)
    private fun photo(dir: Folder, n: String, key: Secret?, from: () -> InputStream) { if (key == null) { dir.put(n, "image/jpeg", from); return }
        // Jedes Verschlüsseln ergibt andere Bytes, zum Vergleichen nach dem Schreiben müssen es dieselben sein
        val t = File.createTempFile("siegel", null, ctx.cacheDir); try { from().use { i -> t.outputStream().use { Seal.writePhoto(key, n, i, it) } }; dir.put(target(n, key), BINARY) { t.inputStream() } } finally { t.delete() } }

    /** Eigene unverschlüsselte Stände und solche mit früherem Passwort auf das heutige umstellen. Der alte verschwindet erst, wenn der neue aus dem Ordner lesbar ist. Fremde und beschädigte bleiben unberührt. false = einer ließ sich gerade nicht laden */
    private fun convert(root: Folder, key: Secret, /** auch unverschlüsselte */ all: Boolean = true): Boolean { val now = key.lock.id to key.lock.tag; var whole = true; val names = mutableSetOf<String>()
        fun load(f: Doc) = root.open(f).use { it.bytes(20_000_000) }
        fun value(b: ByteArray?) = b?.let { runCatching { read(it, key) }.getOrNull() }
        root.list(true).filter { Keep.parse(it.name)?.second == id && Keep.lock(it.name).let { k -> if (k == null) all else k.first == now.first && k != now } }.forEach { f -> val b = try { load(f) } catch (e: IOException) { whole = false; return@forEach }; val d = value(b) ?: return@forEach
            if (d.photos.isNotEmpty()) { val dir = root.sub(PHOTOS); val there = dir.list(true); d.photos.forEach { n -> val open = there.firstOrNull { it.name == n }; val mine = core.photos.has(n); if (!mine && open == null) return@forEach
                // Ein halb geschriebenes darf nicht als fertig gelten, sonst ginge mit dem lesbaren das letzte Exemplar verloren
                val size = if (mine) core.photos.file(n).length() else open!!.size; val old = there.filter { it.name == target(n, key) }; if (old.any { it.size == -1L || size == -1L || it.size == Seal.size(size) }) return@forEach
                old.forEach(dir::delete); if (mine) photo(dir, n, key) { core.photos.file(n).inputStream() } else photo(dir, n, key) { dir.open(open!!) } } }
            var at = Keep.parse(f.name)!!.first
            while (true) { val twins = root.list(true).filter { Keep.parse(it.name) == at to id && Keep.lock(it.name) == now }.map { it to value(load(it)) }; if (twins.any { it.second == d }) break
                if (twins.any { it.second != null }) { at += 1000; continue } // anderer Inhalt zum selben Zeitpunkt, etwa durch einen Abgleichdienst
                twins.forEach { root.delete(it.first) }; pack(core.encodeBackup(d), d.photos, key).let { x -> root.put(Keep.name(at, id, key.lock), BINARY) { x.inputStream() } }
                if (root.list(true).none { Keep.parse(it.name) == at to id && Keep.lock(it.name) == now && value(load(it)) == d }) throw Told(tr(S.auto_bad)); break }
            root.delete(f); if (Keep.lock(f.name) == null) names += d.photos }
        if (all && (names.isNotEmpty() || pending)) bare(root, names + core.data.photos.filter(core.photos::has)); return whole }
    /** Unverschlüsselte Fotos eines umgestellten Stands, sofern kein anderer sie so braucht */
    private fun bare(root: Folder, names: Set<String>) { if (names.isEmpty()) return; val used = needed(root) ?: return; val dir = root.sub(PHOTOS); dir.list(true).filter { it.name in names && it.name !in used }.forEach(dir::delete) }
    /** Dateinamen der Fotos, die irgendein Stand im Ordner braucht. null = unklar, weil sich einer nicht lesen lässt: Dann bleibt alles. Auch umbenannte zählen, fremde Dateien nicht. */
    private fun needed(root: Folder): Set<String>? = root.list(true).filter { !it.folder && (it.name.endsWith(".json", true) || it.name.endsWith(Seal.END, true)) }.flatMap { f -> val ours = f.name.startsWith("Spritpreise")
        val h = try { root.open(f).use(Seal::head) } catch (e: IOException) { return null }
        if (h != null) h.photos.map { Seal.photo(it, h.lock.id) } else root.open(f).use { it.text() }?.let(core::decode)?.photos ?: if (ours) return null else emptyList() }.toSet()

    /** Überzählige eigene Stände ausdünnen, danach Fotos entfernen, die kein vorhandener Stand mehr braucht */
    private fun tidy(root: Folder, d: AppData, key: Secret?) { val now = System.currentTimeMillis(); val mine = root.list(true).mapNotNull { f -> Keep.parse(f.name)?.takeIf { it.second == id }?.let { it.first to f } }
        root.list().filter { it.name.endsWith(Folder.PART) && Keep.parse(it.name.removeSuffix(Folder.PART))?.second == id }.forEach(root::delete)
        val drop = Keep.surplus(mine.map { it.first }.distinct(), core.data.settings.backupKeep, now).toSet(); mine.filter { it.first in drop }.forEach { root.delete(it.second) }
        if (root.list(true).none { it.folder && it.name == PHOTOS }) return; val dir = root.sub(PHOTOS); val wanted = d.photos.map { target(it, key) }.toSet()
        val loose = dir.list(true).filter { f -> f.name.removeSuffix(Folder.PART).let { Photos.valid(it) || Seal.photo(it) != null } && f.name !in wanted && f.at in 1..now - DAY }; if (loose.isEmpty()) return // Jüngere kann ein anderes Gerät gerade erst abgelegt haben
        val used = needed(root) ?: return; loose.filter { it.name !in used }.forEach(dir::delete) }

    // ---- Wiederherstellen ----
    /** Stand im Ordner; [own] = von dieser Installation */
    class State(internal val doc: String, val at: Long, val own: Boolean, /** verschlüsselt */ val sealed: Boolean)
    suspend fun states(): List<State> = withContext(Dispatchers.IO) { val half = open; val tag = lockNow?.tag; root().list(true).mapNotNull { f -> Keep.parse(f.name)?.takeIf { it.second != id || it.first !in half }?.let { it to f } }
        .groupBy { it.first }.values.map { l -> l.firstOrNull { Keep.lock(it.second.name)?.second == tag } ?: l.first() }.map { (k, f) -> State(f.id, k.first, k.second == id, Keep.lock(f.name) != null) }.sortedByDescending { it.at } }
    /** Schlüssel zu [l]: der hiesige oder mit [password] geöffnet */
    private suspend fun key(l: Lock, password: String?): Secret { withContext(Dispatchers.IO) { secret() }?.takeIf { it.lock.id == l.id }?.let { return it }; if (password == null) throw LockedException(l); return withContext(Dispatchers.Default) { Seal.open(l, password) } ?: throw ApiException(tr(S.seal_wrong)) }
    /** Erst lesen, dann den jetzigen Stand sichern, damit sich auch das rückgängig machen lässt. Aufgeräumt wird dabei nicht, sonst könnte der gewählte Stand wegfallen. [password]: nur nötig, wenn sonst eine [LockedException] kommt */
    suspend fun restore(s: State, password: String? = null) { val (h, find) = withContext(Dispatchers.IO) { val r = root(); val f = r.list(true).firstOrNull { it.id == s.doc } ?: throw Told(tr(S.auto_gone)); r.open(f).use(Seal::head) to f }
        val key = h?.let { key(it.lock, password) }; val d = withContext(Dispatchers.IO) { read(root(), find, key) }
        // Der Keystore hat den Schlüssel verloren: Das eben eingegebene Passwort genügt, um ihn wieder zu hinterlegen. Sonst zeigt die Seite, wo es einzugeben ist
        val own = lockNow; if (own != null && !plain && withContext(Dispatchers.IO) { secret() } == null) { val s = password?.let { withContext(Dispatchers.Default) { Seal.open(own, it) } }; if (s != null) lock.withLock { keep(s, false) } else stuck(true) }
        if (undecided || !plain && withContext(Dispatchers.IO) { secret() } == null) { if (!Keep.empty(core.data)) throw ApiException(tr(S.seal_first)) } else if (!attempt(true, tidy = false)) throw ApiException(tr(S.auto_failed, reason.ifEmpty { tr(S.err_unknown) })); core.restore(core.encodeBackup(d)); fetch(key) }
    /** Fehlende Fotos aus dem Ordner holen; [key]: vom eingelesenen Stand */
    private suspend fun fetch(key: Secret? = null) { val miss = core.data.photos.filterNot(core.photos::has); if (miss.isEmpty() || tree == null) return
        withContext(Dispatchers.IO) { runCatching { val root = root(); if (root.list(true).none { it.folder && it.name == PHOTOS }) return@runCatching; val dir = root.sub(PHOTOS); val there = dir.list(true); val keys = listOfNotNull(key, secret())
            miss.forEach { n -> keys.any { k -> there.firstOrNull { it.name == Seal.photo(n, k.lock.id) }?.let { f -> runCatching { dir.open(f).buffered().use { i -> Seal.readPhoto(k.key, n, i).use { core.photos.put(n, it) } } }.isSuccess } == true } || there.firstOrNull { it.name == n }?.let { f -> runCatching { dir.open(f).use { core.photos.put(n, it) } } } != null } } } }

    // ---- Von Hand ----
    var exporting by mutableStateOf(false); private set
    /** Misslungenes bleibt nicht liegen, es sähe wie eine vollständige Sicherung aus */
    suspend fun export(uri: Uri, photos: Boolean, seal: Boolean) { exporting = true; var begun = false // vorher ist eine zum Überschreiben gewählte Datei noch unversehrt
        try { write(uri, photos, seal) { begun = true } } catch (e: Throwable) { if (begun || withContext(NonCancellable + Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.read() } }.getOrNull() == -1 } /* eben erst leer angelegt */) withContext(NonCancellable + Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) } }; throw e } finally { exporting = false } }
    private suspend fun write(uri: Uri, photos: Boolean, seal: Boolean, begin: () -> Unit) { val d = core.data; withContext(Dispatchers.IO) { val key = if (seal) secret().also { k -> withContext(Dispatchers.Main) { if (k != null && stuck) note(null); stuck(k == null) } } ?: throw Told(tr(stuckText)) else null; val t = core.encodeBackup(d).toByteArray()
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { raw -> begin(); val o = if (key == null) raw else Seal.write(key, d.photos, raw.buffered())
            if (!photos) o.write(t) else ZipOutputStream(o.buffered()).let { z -> z.setLevel(Deflater.BEST_SPEED); z.putNextEntry(ZipEntry(DATA)); z.write(t); z.closeEntry()
                d.photos.filter(core.photos::has).forEach { n -> ensureActive(); z.putNextEntry(ZipEntry("$INSIDE$n")); core.photos.file(n).inputStream().use { it.copyTo(z) }; z.closeEntry() }; z.finish(); z.flush() }
            o.close() } } }
    /** Liest alle Arten: JSON, ZIP und beide verschlüsselt */
    suspend fun import(uri: Uri, password: String? = null) { val dir = File(ctx.cacheDir, "einlesen"); fun open() = (ctx.contentResolver.openInputStream(uri) ?: throw IOException()).buffered()
        try { val h = withContext(Dispatchers.IO) { open().use(Seal::head) }; val key = h?.let { key(it.lock, password) }
            val text = withContext(Dispatchers.IO) { dir.deleteRecursively(); dir.mkdirs(); open().use { raw -> (if (key == null) raw else Seal.read(raw, key.key).buffered()).let { s -> s.mark(4); val zip = s.read() == 'P'.code && s.read() == 'K'.code; s.reset(); if (!zip) return@use s.text()
                var t: String? = null; val z = ZipInputStream(s); while (true) { val e = z.nextEntry ?: break; ensureActive(); if (e.name == DATA) t = z.text() else { val n = e.name.removePrefix(INSIDE); if (e.name.startsWith(INSIDE) && Photos.valid(n)) { if (dir.usableSpace < 3 * Photos.LARGEST) throw Told(tr(S.photo_space)); File(dir, n).outputStream().use { Photos.copy(z, it, Photos.LARGEST) } } } }
                val rest = ByteArray(65_536); while (s.read(rest) >= 0) Unit // erst das Ende beweist, dass nichts fehlt
                t } } }
            core.restore(text ?: throw ApiException(tr(S.err_backup)))
            withContext(Dispatchers.IO) { val need = core.data.photos; dir.listFiles()?.filter { it.name in need && !core.photos.has(it.name) }?.forEach { f -> runCatching { f.inputStream().use { core.photos.put(f.name, it) } }; f.delete() } }; fetch(key) // Die Daten gelten schon: Fehlende Fotos meldet die Oberfläche
        } finally { withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() } } }

    private companion object { const val BOTH = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION; const val BINARY = "application/octet-stream"; const val WORK = "sicherung"; const val PHOTOS = "Spritpreise-Belege"; const val DATA = "sicherung.json"; const val INSIDE = "belege/" }
}
