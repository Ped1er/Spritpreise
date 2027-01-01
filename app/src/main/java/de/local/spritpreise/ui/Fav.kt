package de.local.spritpreise.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.local.spritpreise.Nav
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import java.time.LocalDateTime

@Composable fun FavScreen(core: Core, nav: Nav) {
    val d = core.data; val set = core.view; val now = ticking(30_000); val load = core.loads[Core.FAVS] ?: Load(); val ls = rememberLazyListState(); val notes = reveal(core, load) { ls.animateScrollToItem(0) }; val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        if (d.favs.isEmpty()) { Empty(R.ic_star, tr(S.favs_none), tr(S.favs_none_text), tr(S.to_places)) { nav.tab = 0 }; return }
        val rows = remember(d.favs, d.hours, set.fuel, now) { val t = LocalDateTime.now(BERLIN); d.favs.map { it to openInfo(it, d.hours[it.id], core.official[it.id], t, now) }.sortedWith(compareBy({ it.first.price(set.fuel) == null }, { !it.second.open }, { it.first.price(set.fuel) })) }
        // Farbe nur, wenn die Umgebung schon geladen ist: Dafür fragt die App nie eigens ab
        val levels = remember(rows, core.caches.values.sumOf { it.at }, d.hidden) { rows.map { (s, info) -> if (info.open) level(s.price(set.fuel), core.pricesAround(s, set.fuel)) else null } }
        val open = rows.filter { it.second.open }.mapNotNull { it.first.price(set.fuel) }; val best = open.minOrNull().takeIf { open.size > 1 }; val side = side(12.dp); val ctx = androidx.compose.ui.platform.LocalContext.current
        Row(Modifier.padding(horizontal = side - 12.dp).padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.widget_favs), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized); FlowRow(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) { if (core.demo) Pill(tr(S.demo_prices), cs.errorContainer, cs.onErrorContainer); Status(load, d.favs.filter { it.at > 0 }.minOfOrNull { it.at }, now) } }; RefreshButton(load.busy) { core.refresh(); notes.up() } }
        FuelChoice(core, Modifier.fillMaxWidth().padding(horizontal = side))
        val st = rememberPullToRefreshState()
        PullToRefreshBox(load.busy, { core.refresh() }, Modifier.weight(1f), st, indicator = { PullToRefreshDefaults.LoadingIndicator(st, load.busy, Modifier.align(Alignment.TopCenter)) }) {
            LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = PaddingValues(side, 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                item("kopf") { Column { LoadCard(core, load, nav, notes, { core.dismiss(Core.FAVS) }, (core::force).takeIf { !set.strict }) { core.refresh() } } }
                items(rows.size, { rows[it].first.id }) { i -> val (s, info) = rows[i]
                    Segment(i, rows.size, Modifier.animateItem(), { nav.detail = s.id }) {
                        val p = s.price(set.fuel)
                        PriceRow({ PricePill(p, levels.getOrNull(i)); if (p != null && best != null && info.open) Text(if (p == best) tr(S.cheapest) else "+${cents(p - best)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) },
                            { IconButton({ navigate(ctx, s, d.name(s)) }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_navigation, tr(S.route_to, d.name(s)), tint = cs.primary) } }) {
                            Row(verticalAlignment = Alignment.CenterVertically) { Text(d.name(s), Modifier.weight(1f, false), style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis); d.alarms[s.id]?.let { a -> Spacer(Modifier.width(6.dp)); Ic(R.ic_notifications_active, tr(S.alarm_from, a.fuel.label, euro(a.limit)), Modifier.size(16.dp), cs.primary) } }
                            Text(s.address, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis); val clock = LocalDateTime.now(BERLIN); Text(info.label(clock, set.closingSoon) + if (info.own) tr(S.own_time) else "", style = MaterialTheme.typography.bodySmall, color = if (!info.known || info.open && info.closing(clock, set.closingSoon) == null) cs.onSurfaceVariant else cs.error)
                        }
                    } }
                item("quelle") { Source() }
            }
        }
    }
}
