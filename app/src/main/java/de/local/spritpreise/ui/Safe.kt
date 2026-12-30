package de.local.spritpreise.ui

import android.content.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import de.local.spritpreise.core
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import kotlinx.coroutines.*

/** Passwortfeld; der Text liegt in [Backups.typed], damit ihn Drehen nicht löscht und er trotzdem nie auf dem Speicher landet */
@Composable private fun Field(auto: Backups, i: Int, label: Int, show: Boolean, new: Boolean, error: String?, last: Boolean, done: () -> Unit) = OutlinedTextField(auto.typed[i], { auto.typed[i] = it; auto.failure = null }, Modifier.fillMaxWidth().padding(top = 8.dp).semantics { contentType = if (new) ContentType.NewPassword else ContentType.Password }, enabled = !auto.working, label = { Text(tr(label)) }, singleLine = true, isError = error != null, supportingText = error?.let { { Text(it) } },
    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Password, if (last) ImeAction.Done else ImeAction.Next), keyboardActions = if (last) KeyboardActions(onDone = { done() }) else KeyboardActions.Default)
@Composable private fun Show(on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox, onValueChange = change), verticalAlignment = Alignment.CenterVertically) { Checkbox(on, null); Spacer(Modifier.width(12.dp)); Text(tr(S.seal_show)) }
@Composable private fun Frame(auto: Backups, title: String, button: Int, ready: Boolean, go: () -> Unit, content: @Composable ColumnScope.() -> Unit) = AlertDialog({ auto.ask(null) }, { TextButton(go, enabled = !auto.working && ready) { if (auto.working) LoadingIndicator(Modifier.size(24.dp)) else Text(tr(button)) } }, dismissButton = { TextButton({ auto.ask(null) }, enabled = !auto.working) { Text(tr(S.cancel)) } }, title = { Text(title) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), content = content) })

/** Alle Passwortfenster; was offen ist und gerade läuft, steht in [Backups] */
@Composable fun PasswordWindow(auto: Backups, say: (String) -> Unit) { OnOpened { auto.ask(null) }; val w = auto.window ?: return
    key(w) { when (w) {
        Ask.OPEN -> Enter(auto, tr(S.seal_enter), tr(auto.stuckText), S.apply, { TextButton({ auto.ask(Ask.RESET) }, enabled = !auto.working) { Text(tr(S.seal_forgot)) } }) { p -> if (auto.unlock(p) != null) { say(tr(S.seal_done)); null } else tr(S.seal_wrong) }
        Ask.TEST -> Enter(auto, tr(S.seal_check), tr(S.seal_check_text), S.seal_check_do) { p -> if (auto.check(p)) { say(tr(S.seal_right)); null } else tr(S.seal_wrong) }
        Ask.LOAD -> Enter(auto, tr(S.seal_enter), tr(S.seal_enter_text), S.backup_load_do) { p -> auto.load(p); null }
        // Liegen im Ordner schon verschlüsselte Stände, etwa nach einer Neuinstallation, genügt deren Passwort
        else -> if (auto.found == true) Enter(auto, tr(S.seal_known), tr(S.seal_known_text), S.apply, { TextButton({ auto.forget(); auto.found = false }, enabled = !auto.working) { Text(tr(S.seal_other)) } }) { p -> if (auto.unlock(p, w == Ask.SET) != null) { say(tr(S.seal_done)); null } else tr(S.seal_wrong) }
            else if (auto.found == null) AlertDialog({ auto.ask(null) }, { if (auto.failure != null) TextButton({ auto.failure = null; auto.found = false }) { Text(tr(S.seal_set)) } }, dismissButton = { TextButton({ auto.ask(null) }) { Text(tr(S.cancel)) } }, title = { Text(tr(S.seal_title)) }, text = { auto.failure.let { if (it == null) LoadingIndicator() else Roll { Text(it) } } })
            else Define(auto, w, say) } } }

/** Passwort eingeben */
@Composable private fun Enter(auto: Backups, title: String, text: String, button: Int, other: (@Composable () -> Unit)? = null, job: suspend (String) -> String?) { var show by rememberSaveable { mutableStateOf(false) }; fun go() = auto.work(job)
    Frame(auto, title, button, auto.typed[0].isNotBlank(), ::go) { Text(text); Field(auto, 0, S.seal_password, show, false, auto.failure, true) { go() }; Show(show) { show = it }; other?.invoke() } }

/** Passwort festlegen oder ändern. Beim Einrichten der automatischen Sicherung geht es auch ohne. */
@Composable private fun Define(auto: Backups, w: Ask, say: (String) -> Unit) { val ctx = LocalContext.current; var show by rememberSaveable { mutableStateOf(false) }; val change = w == Ask.CHANGE
    val a = Seal.clean(auto.typed[0]); val short = a.length < Seal.MIN; val same = a == Seal.clean(auto.typed[1])
    fun go() { if (!short && same) auto.work { p -> val job = auto.protect(p, w == Ask.SET, w == Ask.RESET); say(tr(S.seal_done)); ctx.core.scope.launch { job.join(); if (auto.behind && !auto.stuck) say(tr(S.seal_rest)) }; null } }
    Frame(auto, tr(if (change) S.seal_change else S.seal_title), S.apply, !short && same, ::go) { Text(tr(when (w) { Ask.CHANGE -> S.seal_change_text; Ask.RESET -> S.seal_reset_text; else -> S.seal_text })); Text(tr(S.seal_warn), Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.error)
        Field(auto, 0, S.seal_password, show, true, if (a.isNotEmpty() && short) tr(S.seal_short, Seal.MIN) else null, false) {}; Field(auto, 1, S.seal_again, show, true, auto.failure ?: if (auto.typed[1].isNotEmpty() && !same) tr(S.seal_differs) else null, true) { go() }
        Show(show) { show = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextButton({ Seal.suggest().let { auto.typed[0] = it; auto.typed[1] = it }; auto.failure = null; show = true }, enabled = !auto.working) { Text(tr(S.seal_suggest)) }
            if (show && !short && same) TextButton({ ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", a).apply { description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) } }) }) { Text(tr(S.seal_copy)) }
            if (w == Ask.SET && !auto.sealed) TextButton({ auto.ask(null); auto.encrypt(false) }, enabled = !auto.working) { Text(tr(S.seal_without)) } } } }
