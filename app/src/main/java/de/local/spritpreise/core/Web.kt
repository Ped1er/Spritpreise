package de.local.spritpreise.core

/** Marken nach dem ersten Wort der Markenangabe, z. B. „ORLEN Express“ oder „OIL! (Automatenstation)“ */
private val BRANDS = mapOf(
    "ARAL" to "www.aral.de", "SHELL" to "www.shell.de", "ESSO" to "www.esso.de", "TOTALENERGIES" to "totalenergies.de", "TOTAL" to "totalenergies.de",
    "JET" to "www.jet.de", "ORLEN" to "www.orlen-deutschland.de", "HEM" to "www.hem-tankstelle.de", "OIL!" to "www.oil-tankstellen.de",
    "AGIP" to "www.enilive.de", "ENI" to "www.enilive.de", "ENILIVE" to "www.enilive.de", "AVIA" to "www.avia.de", "Q1" to "www.q1.eu", "OMV" to "www.omv.de",
    "SPRINT" to "go-sprint.de", "WESTFALEN" to "westfalen.com", "MARKANT" to "westfalen.com", "TANKPOOL24" to "www.tankpool24.eu", "HOYER" to "www.hoyer.de/tankstellen/",
    "ALLGUTH" to "www.allguth.de", "V-MARKT" to "www.v-markt.de", "KAUFLAND" to "www.kaufland.de", "NORDOEL" to "nordoel.de",
    "CLEANCAR" to "www.cleancar.de", "BAVARIA" to "www.bavaria-petrol.de", "GREENLINE" to "greenline.de", "LOTHER" to "lother.de", "BAYWA" to "www.baywa.de",
)
/** Alltagswörter: nur, wenn die Marke genau so heißt */
private val EXACT = mapOf("STAR" to "www.star.de", "GO" to "go-sprint.de", "SUN" to "www.sun-tankstellen.de", "TEAM" to "www.team.de", "CLASSIC" to "www.classic-oil.de/tankstellen/", "GLOBUS" to "www.globus.de", "ROTH" to "www.roth-energie.de")

/** Webseite der Marke; Tankerkönig liefert keine Adressen je Tankstelle */
fun brandSite(s: Station): String? { val b = s.brand.trim().uppercase(); return (EXACT[b] ?: BRANDS[b.split(' ', '-').first()] ?: BRANDS[b.substringBefore(' ')])?.let { "https://$it" } }

private val URL_RE = Regex("(https?://)?[^\\s/?#@:]+(\\.[^\\s/?#@:.]{2,})(:\\d{1,5})?([/?#]\\S*)?", RegexOption.IGNORE_CASE)
/** Eingabe als Web-Adresse mit https://, oder null, wenn es keine ist */
fun webAddress(t: String): String? = t.trim().takeIf { it.length <= 2000 && URL_RE.matches(it) }?.let { u ->
    val i = u.indexOf("://"); if (i in 4..5 && u.startsWith("http", true)) u.substring(0, i).lowercase() + u.substring(i) else "https://$u" }?.takeIf { it.length <= 2000 }
/** Name für Karten-Apps: Organic Maps sucht die letzte öffnende Klammer, Klammern im Namen landeten sonst im Suchfeld */
fun mapLabel(name: String) = name.replace(Regex("[()\\s]+"), " ").trim()
/** kurze Form für die Anzeige */
fun webLabel(u: String) = u.substringAfter("://").removePrefix("www.").removeSuffix("/")
