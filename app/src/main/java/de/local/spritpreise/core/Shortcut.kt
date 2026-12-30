package de.local.spritpreise.core

/** Shortcut am App-Symbol. Schlüssel: Art, bei Orten, Favoriten und Fahrzeugen mit „:ID“ */
class Shortcut(val key: String, val label: String, val kind: Kind) {
    enum class Kind { FILL, FAVS, HERE, BOOK, CHEAP, SEARCH, PLACE, STATION }
    companion object {
        val DEFAULT = listOf("fill", "favs", "here", "book")
        /** Alles, was es mit den vorhandenen Daten gibt; [every]: auch, was nicht mehr zur Wahl steht, aber noch angeheftet sein kann */
        fun all(d: AppData, every: Boolean = false): List<Shortcut> = listOfNotNull(
            if (d.car != null) Shortcut("fill", tr(S.fill_add), Kind.FILL) else null, Shortcut("favs", tr(S.widget_favs), Kind.FAVS), Shortcut("here", tr(S.my_location), Kind.HERE),
            if (d.car != null) Shortcut("book", tr(S.book), Kind.BOOK) else null, Shortcut("cheap", tr(S.sc_cheap), Kind.CHEAP), Shortcut("search", tr(S.sc_search), Kind.SEARCH)) +
            (if (d.car != null) d.vehicles.filter { every || d.vehicles.size > 1 || "fill:${it.id}" in d.settings.shortcuts }.map { Shortcut("fill:${it.id}", tr(S.sc_fill_car, it.name), Kind.FILL) } else emptyList()) +
            d.places.filter { !it.gps }.map { Shortcut("place:${it.id}", it.name, Kind.PLACE) } + d.favs.map { Shortcut("station:${it.id}", d.name(it), Kind.STATION) }
        /** Gewählte, die es gerade gibt, in der Reihenfolge des Nutzers */
        fun chosen(d: AppData): List<Shortcut> { val m = all(d).associateBy { it.key }; return d.settings.shortcuts.distinct().mapNotNull { m[it] } }
    }
}
