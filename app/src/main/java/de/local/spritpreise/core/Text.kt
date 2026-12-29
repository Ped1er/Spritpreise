package de.local.spritpreise.core

import java.util.Locale

typealias S = de.local.spritpreise.R.string
/** Liefert einen Text in der gewählten Sprache; [de.local.spritpreise.App] setzt ihn, Unit-Tests lesen die Sprachdatei direkt */
@Volatile var texts: (Int, Array<out Any>) -> String = { _, _ -> "" }
fun tr(id: Int, vararg args: Any) = texts(id, args)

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
