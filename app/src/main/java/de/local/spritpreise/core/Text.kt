package de.local.spritpreise.core

import java.util.Locale

typealias S = de.local.spritpreise.R.string
/** Liefert einen Text in der gewählten Sprache; [de.local.spritpreise.App] setzt ihn, Unit-Tests lesen die Sprachdatei direkt */
@Volatile var texts: (Int, Array<out Any>) -> String = { _, _ -> "" }
fun tr(id: Int, vararg args: Any) = texts(id, args)

/** Fehler mit einem Text, der für Nutzer gedacht ist */
class Told(text: String) : java.io.IOException(text)
/** Verständlicher Grund. Meldungen des Systems und der Bibliotheken sind englisch und technisch, deshalb nie direkt anzeigen */
fun Throwable.why(): String { val all = generateSequence(this) { it.cause }.take(8).toList()
    return if (this is Told || this is de.local.spritpreise.data.ApiException) message.orEmpty()
        else if (all.any { "ENOSPC" in it.message.orEmpty() || "EDQUOT" in it.message.orEmpty() }) tr(S.photo_space)
        else if (all.any { it is java.util.zip.ZipException || it is java.io.EOFException }) tr(S.seal_damaged)
        else if (all.any { it is java.io.FileNotFoundException || it is SecurityException }) tr(S.err_access) else "${tr(S.err_unknown)} (${javaClass.simpleName})" }

/** Schreibweise für Zahlen und Daten: nur Deutsch und Englisch, wie die Texte */
val loc: Locale get() = if (tr(S.lang) == "de") Locale.GERMANY else Locale.UK
/** Dezimalzeichen */
val point: Char get() = if (tr(S.lang) == "de") ',' else '.'
fun num(d: Double, digits: Int = 1) = "%.${digits}f".format(loc, d)
/** Eingabe mit Komma oder Punkt, auch mit arabischen und anderen Ziffern */
fun number(t: String): Double? = t.trim().map { c -> if (c in ",٫") '.' else if (c.isDigit()) '0' + Character.digit(c, 10) else c }.joinToString("").toDoubleOrNull()?.takeIf { it.isFinite() }
private val GROUPED = Regex("""(\d{1,3}(?:[.,]\d{3})+)(?:[.,]\d*)?""")
/** Kilometerstand: Tausenderpunkte zählen nicht, Nachkommastellen fallen weg; null, wenn unbrauchbar oder zu groß */
fun odometer(t: String): Int? = (GROUPED.matchEntire(t)?.groupValues?.get(1)?.filter(Char::isDigit) ?: t.takeWhile(Char::isDigit)).toIntOrNull()?.takeIf { it <= 9_999_999 }
