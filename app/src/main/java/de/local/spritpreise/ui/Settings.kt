package de.local.spritpreise.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import de.local.spritpreise.Nav
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import kotlinx.coroutines.*
import java.time.LocalDate
import java.util.Locale

private val UUID_RE = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private const val SIGNUP = "https://onboarding.tankerkoenig.de"

/** Eingabe samt Prüfung am Server (über die ältere Preisabfrage, denn die Umkreissuche der Version 4 nimmt auch falsche Keys an); bei fehlender Verbindung wird der Key trotzdem übernommen. */
@Composable private fun KeyField(core: Core, onDone: () -> Unit) {
    var t by rememberSaveable { mutableStateOf("") }; var err by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var until by remember { mutableLongStateOf(0) }; val scope = rememberCoroutineScope()
    fun save() { val k = UUID_RE.find(t)?.value; if (k == null) { err = "Ein Key sieht so aus: 8-4-4-4-12 Zeichen aus 0–9 und a–f."; return }
        busy = true; scope.launch { try { try { core.patient({ t, _ -> until = t }) { until = 0; Api.prices(k, listOf("474e5046-deaf-4f9b-9a32-9797b778f047"), Rate.QUICK) } } catch (e: ApiException) { if (e.badKey) { err = e.message; return@launch } }
            core.changeKey(k); onDone() } finally { busy = false; until = 0 } } }
    OutlinedTextField(t, { t = it; err = null }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("Tankerkönig-API-Key") }, placeholder = { Text("xxxxxxxx-xxxx-…") }, singleLine = true, isError = err != null, supportingText = err?.let { { Text(it) } }, leadingIcon = { Ic(R.ic_key) }, shape = segment(0, 1),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Password, ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }))
    Button({ save() }, ButtonDefaults.shapes(), Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp), !busy && t.isNotBlank(), colors = buttonColors()) { if (until > 0) Text("Abfragelimit: Prüfung in ${seconds(until)} s") else if (busy) LoadingIndicator(Modifier.size(28.dp)) else Text("Key prüfen und speichern") }
}

@Composable fun Welcome(core: Core) { val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp)); Surface(Modifier.size(128.dp), MaterialShapes.Cookie9Sided.toShape(), cs.primaryContainer) { Box(contentAlignment = Alignment.Center) { Ic(R.ic_local_gas_station, null, Modifier.size(56.dp)) } }
        Text("Spritpreise", Modifier.padding(top = 24.dp).semantics { heading() }, style = MaterialTheme.typography.displaySmallEmphasized)
        Text("Aktuelle Preise aller Tankstellen in Deutschland – ohne Konto, Werbung und Tracking.", Modifier.padding(vertical = 12.dp), cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text("Die Preise liefert der freie Dienst Tankerkönig. Er vergibt kostenlose Schlüssel pro Person. Hast du in einer anderen Spritpreis-App schon einen eigenen Key eingetragen, kannst du ihn hier weiterverwenden.", Modifier.padding(bottom = 16.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        KeyField(core) {}
        OutlinedButton({ open(ctx, SIGNUP) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp), shapes = ButtonDefaults.shapes()) { Ic(R.ic_open_in_new, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Kostenlosen Key beantragen") }
        TextButton({ core.changeKey(DEMO_KEY) }, Modifier.padding(top = 8.dp)) { Text("Erst mit Demo-Preisen ausprobieren") }
    }
}

@Composable fun SettingsScreen(core: Core, nav: Nav) {
    val set = core.data.settings; val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val cs = MaterialTheme.colorScheme
    var pick by rememberSaveable { mutableIntStateOf(0) } // Ruhezeit: 1 = Beginn, 2 = Ende
    var pending by remember { mutableStateOf<String?>(null) }
    fun say(t: String) { scope.launch { nav.snack.currentSnackbarData?.dismiss(); nav.snack.showSnackbar(t) } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> if (u != null) scope.launch { say(try { val t = core.backup(); withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(u, "wt")!!.use { it.write(t.toByteArray()) } }; "Sicherung gespeichert" } catch (e: Exception) { "Speichern fehlgeschlagen: ${e.message}" }) } }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) scope.launch { try { pending = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() } } } catch (e: Exception) { say("Datei nicht lesbar: ${e.message}") } } }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).verticalScroll(rememberScrollState()).padding(16.dp, 12.dp, 16.dp, 24.dp), Arrangement.spacedBy(2.dp)) {
        Text("Einstellungen", Modifier.padding(start = 4.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized)
        Section("Preisdaten")
        Segment(0, 4, onClick = { nav.keyEdit = true }) { Text("API-Key"); Text(if (core.demo) "Demo – zeigt keine echten Preise. Hier eigenen Key eintragen." else "Eigener Key endet auf …${core.key.takeLast(4)}", color = if (core.demo) cs.error else cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        Segment(1, 4, onClick = { core.settings { it.copy(auto = !it.auto) } }, on = set.auto) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Automatisch aktualisieren"); Text(if (set.auto) "Beim Öffnen der App und beim Ortswechsel, wenn die Preise älter als 5 Minuten sind." else "Aus: Preise lädst du selbst über Aktualisieren. Beim Öffnen der Details werden nur fehlende Öffnungszeiten geladen.", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }; Switch(set.auto, null, Modifier.padding(start = 12.dp)) } }
        Segment(2, 4, onClick = { core.settings { it.copy(strict = !it.strict) } }, on = set.strict) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Strenges Abfragelimit"); Text(if (set.strict) "Ausnahmslos höchstens eine Anfrage pro Minute. Auch neue Orte müssen warten, „Trotzdem laden“ gibt es nicht." else "Aus: Neue Orte laden sofort, höchstens dreimal in drei Minuten. Eingeschaltet geht ausnahmslos nur eine Anfrage pro Minute raus.", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }; Switch(set.strict, null, Modifier.padding(start = 12.dp)) } }
        Segment(3, 4) { Text("Preise im Hintergrund abfragen"); Text("Für Preisalarme und Widgets: Favoriten sowie Orte mit Alarm oder Widget, höchstens eine Anfrage pro Minute. Läuft nur mit eigenem Key. Im Ruhezustand verschiebt Android Abfragen, nachts auch um Stunden.", Modifier.padding(bottom = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Choice(listOf(0, 1, 2, 4), set.background, { if (it == 0) "Aus" else "$it Std." }, Modifier.fillMaxWidth(), "Hintergrundabfrage") { h -> core.settings { it.copy(background = h) } } }
        Section("Preisalarme")
        Segment(0, 1, onClick = { core.settings { it.copy(quiet = !it.quiet) } }, on = set.quiet) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Ruhezeit"); Text("In dieser Zeit meldet sich kein Alarm. Ist der Preis danach noch günstig, kommt die Meldung bei der nächsten Abfrage.", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }; Switch(set.quiet, null, Modifier.padding(start = 12.dp)) }
            if (set.quiet) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { OutlinedButton({ pick = 1 }, Modifier.semantics { contentDescription = "Ruhezeit beginnt um ${clock(set.quietFrom)}" }) { Text(clock(set.quietFrom)) }; Text("bis", Modifier.padding(horizontal = 12.dp)); OutlinedButton({ pick = 2 }, Modifier.semantics { contentDescription = "Ruhezeit endet um ${clock(set.quietTo)}" }) { Text(clock(set.quietTo)) } } }
        Section("Tankstellen")
        Segment(0, 2, onClick = { core.settings { it.copy(showLacking = !it.showLacking) } }, on = set.showLacking) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Ohne gewählten Kraftstoff anzeigen"); Text("Tankstellen, die z. B. nur Diesel führen, auch bei Super zeigen", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }; Switch(set.showLacking, null, Modifier.padding(start = 12.dp)) } }
        Segment(1, 2) { Text("Hinweis „Schließt bald“"); Text("Wie lange vor Ladenschluss, sofern die Zeiten bekannt sind", Modifier.padding(bottom = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Choice(listOf(0, 15, 30, 60), set.closingSoon, { if (it == 0) "Aus" else "$it min" }, Modifier.fillMaxWidth(), "Hinweis vor Ladenschluss") { m -> core.settings { it.copy(closingSoon = m) } } }
        Section("Mein Fahrzeug")
        Segment(0, 2) { Stepper("Übliche Tankmenge", "${set.liters} Liter", { core.settings { it.copy(liters = (it.liters - 5).coerceAtLeast(5)) } }) { core.settings { it.copy(liters = (it.liters + 5).coerceAtMost(200)) } } }
        Segment(1, 2) { Stepper("Verbrauch", "%.1f l/100 km".format(Locale.GERMANY, set.consumption), { core.settings { it.copy(consumption = (Math.round(it.consumption * 2) / 2.0 - .5).coerceAtLeast(2.0)) } }) { core.settings { it.copy(consumption = (Math.round(it.consumption * 2) / 2.0 + .5).coerceAtMost(30.0)) } } }
        Section("Darstellung")
        Segment(0, 3) { Text("Design", Modifier.padding(bottom = 8.dp)); Choice(ThemeMode.entries, set.theme, { it.label }, Modifier.fillMaxWidth(), "Design") { m -> core.settings { it.copy(theme = m) } } }
        Segment(1, 3, onClick = { core.settings { it.copy(showMap = !it.showMap) } }, on = set.showMap) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Karte anzeigen"); Text("Ohne Karte wird nur die Liste geladen", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }; Switch(set.showMap, null) } }
        Segment(2, 3) { Text("Hintergrund der Widgets"); Text(when (set.widgets) { Backdrop.FULL -> "Farbige Fläche wie in der App"; Backdrop.TINT -> "Dunkel und halb durchsichtig, auf jedem Hintergrundbild gut lesbar"; Backdrop.CLEAR -> "Ohne Fläche, die Schrift richtet sich nach dem Hintergrundbild. Auf unruhigen Bildern ist „Getönt“ besser lesbar." }, Modifier.padding(bottom = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Choice(Backdrop.entries, set.widgets, { it.label }, Modifier.fillMaxWidth(), "Hintergrund der Widgets") { b -> core.settings { it.copy(widgets = b) } } }
        Section("Daten")
        Segment(0, 2, onClick = { save.launch("Spritpreise-Sicherung-${LocalDate.now()}.json") }) { Text("Sicherung speichern"); Text("Orte, Favoriten, eigene Zeiten, Webseiten und Notizen – ohne API-Key", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        Segment(1, 2, onClick = { load.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Sicherung einlesen") }
        Section("Über")
        Segment(0, 1) { Text("Spritpreise 1.4", style = MaterialTheme.typography.titleMedium)
            Text("Kein Konto, keine Werbung, keine Statistik. Eigene Daten bleiben auf dem Gerät. Verbindungen gibt es nur zu Tankerkönig (Preise), Photon (Ortssuche) und OpenFreeMap (Karte).", Modifier.padding(vertical = 8.dp), cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            listOf("Preise: Tankerkönig / MTS-K, CC BY 4.0" to "https://creativecommons.tankerkoenig.de", "Karte: OpenFreeMap, © OpenMapTiles" to "https://openfreemap.org", "Kartendaten und Orte: © OpenStreetMap-Mitwirkende" to "https://www.openstreetmap.org/copyright").forEach { (t, u) -> TextButton({ open(ctx, u) }, contentPadding = PaddingValues(0.dp)) { Text(t) } } }
    }
    if (nav.keyEdit) ModalBottomSheet({ nav.keyEdit = false }, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) { Text("API-Key ändern", Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.headlineSmallEmphasized); KeyField(core) { nav.keyEdit = false; say("Key gespeichert") }; TextButton({ open(ctx, SIGNUP) }, Modifier.fillMaxWidth()) { Text("Kostenlosen Key beantragen") } } }
    if (pick > 0) { val v = if (pick == 1) set.quietFrom else set.quietTo; val st = rememberTimePickerState(v / 60, v % 60, true)
        AlertDialog({ pick = 0 }, { TextButton({ val m = st.hour * 60 + st.minute; core.settings { if (pick == 1) it.copy(quietFrom = m) else it.copy(quietTo = m) }; pick = 0 }) { Text("Übernehmen") } }, dismissButton = { TextButton({ pick = 0 }) { Text("Abbrechen") } }, title = { Text(if (pick == 1) "Ruhezeit beginnt um" else "Ruhezeit endet um") }, text = { Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { TimePicker(st) } }) }
    pending?.let { t -> AlertDialog({ pending = null }, { TextButton({ pending = null; scope.launch { say(try { core.restore(t); "Sicherung eingelesen" } catch (e: ApiException) { e.message!! }) } }) { Text("Ersetzen") } }, dismissButton = { TextButton({ pending = null }) { Text("Abbrechen") } }, title = { Text("Sicherung einlesen?") }, text = { Text("Orte, Favoriten, eigene Öffnungszeiten, Webseiten, Notizen, Alarme und Einstellungen werden ersetzt.") }) }
}
