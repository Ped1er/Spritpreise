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
    val d = core.data; val set = core.view; val now = ticking(30_000); val load = core.loads[Core.FAVS] ?: Load(); val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        if (d.favs.isEmpty()) { Empty(R.ic_star, tr(S.favs_none), tr(S.favs_none_text), tr(S.to_places)) { nav.tab = 0 }; return }
        val rows = remember(d.favs, d.hours, set.fuel, now) { val t = LocalDateTime.now(BERLIN); d.favs.map { it to openInfo(it, d.hours[it.id], core.official[it.id], t, now) }.sortedWith(compareBy({ it.first.price(set.fuel) == null }, { !it.second.open }, { it.first.price(set.fuel) })) }
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr(S.widget_favs), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMediumEmphasized); Status(load, d.favs.minOf { it.at }, now) }; RefreshButton(load.busy) { core.refresh() } }
        FuelChoice(core, Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        if (load.error != null || load.card) Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) { LoadCard(load, nav, { core.dismiss(Core.FAVS) }, (core::force).takeIf { !set.strict }) { core.refresh() } }
        val st = rememberPullToRefreshState()
        PullToRefreshBox(load.busy, { core.refresh() }, Modifier.weight(1f), st, indicator = { PullToRefreshDefaults.LoadingIndicator(st, load.busy, Modifier.align(Alignment.TopCenter)) }) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (core.demo) item("demo") { Text(tr(S.demo), Modifier.padding(8.dp), cs.error, style = MaterialTheme.typography.labelLarge) }
                items(rows.size, { rows[it].first.id }) { i -> val (s, info) = rows[i]
                    Segment(i, rows.size, Modifier.animateItem(), { nav.detail = s.id }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Row(verticalAlignment = Alignment.CenterVertically) { Text(d.name(s), Modifier.weight(1f, false), style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis); d.alarms[s.id]?.let { a -> Spacer(Modifier.width(6.dp)); Ic(R.ic_notifications_active, tr(S.alarm_from, a.fuel.label, euro(a.limit)), Modifier.size(16.dp), cs.primary) } }
                                Text(s.address, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis); val clock = LocalDateTime.now(BERLIN); Text(info.label(clock, set.closingSoon) + if (info.own) tr(S.own_time) else "", style = MaterialTheme.typography.bodySmall, color = if (info.open && info.closing(clock, set.closingSoon) == null) cs.onSurfaceVariant else cs.error) }
                            Spacer(Modifier.width(12.dp)); PriceText(s.price(set.fuel), MaterialTheme.typography.headlineMediumEmphasized, if (info.open) cs.onSurface else cs.onSurfaceVariant)
                        }
                    } }
                item("quelle") { Source() }
            }
        }
    }
}
