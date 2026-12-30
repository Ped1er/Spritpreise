package de.local.spritpreise.ui

import android.graphics.*
import android.view.Gravity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.local.spritpreise.core.*
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.*
import org.maplibre.android.maps.*
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*
import org.maplibre.geojson.Point
import kotlin.math.*

private const val SRC = "tanken"
private const val SEL = "auswahl"
private const val AREA = "umkreis"

private class Colors(val bg: List<Int>, val fg: List<Int>, val closedBg: Int, val closedFg: Int, val edge: Int, val area: Int)

/** Ausschnitt der Karte. [own]: vom Nutzer gewählt, sonst passt sich die Karte dem Umkreis an */
class MapMemory { var own = false; var place: Place? = null; var camera: org.maplibre.android.camera.CameraPosition? = null
    /** Kleine Bewegungen des eigenen Standorts sind kein neuer Ort */
    fun fits(p: Place) = own && place.let { it != null && it.id == p.id && it.radius == p.radius && distanceKm(it.lat, it.lng, p.lat, p.lng) <= .3 } }

/** Karte mit Preisschildern. Alle Tankstellen erscheinen als Punkt; Preisschilder weichen sich aus, günstige zuerst. */
@Composable fun StationMap(memory: MapMemory, entries: List<Entry>, prices: List<Int>, fuel: Fuel, selected: String?, focus: Int, place: Place, /** von der Statusleiste verdeckt */ top: Dp, /** von der Liste verdeckt */ bottom: Dp, modifier: Modifier, onReady: () -> Unit, onSelect: (String?) -> Unit) {
    val ctx = LocalContext.current; val density = LocalDensity.current; val dark = LocalDark.current; val lv = LocalLevels.current; val cs = MaterialTheme.colorScheme
    val colors = remember(cs, dark) { Colors(lv.bg.map { it.toArgb() }, lv.fg.map { it.toArgb() }, cs.surfaceVariant.toArgb(), cs.onSurfaceVariant.toArgb(), cs.surface.toArgb(), cs.primary.toArgb()) }
    val view = remember { MapLibre.getInstance(ctx.applicationContext); MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx).textureMode(true).compassEnabled(false).logoEnabled(false).rotateGesturesEnabled(false).tiltGesturesEnabled(false)
        .camera(org.maplibre.android.camera.CameraPosition.Builder().target(LatLng(place.lat, place.lng)).zoom(11.0).build())).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }; var style by remember { mutableStateOf<Style?>(null) }
    val select by rememberUpdatedState(onSelect); val ready by rememberUpdatedState(onReady)

    val life = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(life) {
        var started = false; var resumed = false
        fun start() { if (!started) { view.onStart(); started = true } }; fun resume() { start(); if (!resumed) { view.onResume(); resumed = true } }
        fun pause() { if (resumed) { view.onPause(); resumed = false } }; fun stop() { pause(); if (started) { view.onStop(); started = false } }
        val o = LifecycleEventObserver { _, e -> when (e) { Lifecycle.Event.ON_START -> start(); Lifecycle.Event.ON_RESUME -> resume(); Lifecycle.Event.ON_PAUSE -> pause(); Lifecycle.Event.ON_STOP -> stop(); else -> {} } }
        life.addObserver(o); onDispose { life.removeObserver(o); stop(); view.onDestroy() }
    }
    LaunchedEffect(Unit) { view.getMapAsync { m ->
        m.setMinZoomPreference(5.0); m.setMaxZoomPreference(17.0)
        m.addOnMapClickListener { p ->
            val c = m.projection.toScreenLocation(p); val r = with(density) { 14.dp.toPx() }
            val hit = listOf("$SEL-l", "$SRC-schild").firstNotNullOfOrNull { m.queryRenderedFeatures(c, it).firstOrNull() }
                ?: m.queryRenderedFeatures(RectF(c.x - r, c.y - r, c.x + r, c.y + r), "$SRC-punkt").minByOrNull { f -> (f.geometry() as? Point)?.let { m.projection.toScreenLocation(LatLng(it.latitude(), it.longitude())).let { q -> hypot(q.x - c.x, q.y - c.y) } } ?: 1e9f }
            select(hit?.getStringProperty("id")); true
        }
        if (memory.fits(place)) memory.camera?.let { m.moveCamera(CameraUpdateFactory.newCameraPosition(it)) }
        m.addOnCameraMoveStartedListener { if (it == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) memory.own = true }; m.addOnCameraIdleListener { memory.camera = m.cameraPosition }
        view.contentDescription = tr(S.map_desc); map = m
    } }
    LaunchedEffect(map, dark) { val m = map ?: return@LaunchedEffect; style = null
        m.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/" + if (dark) "dark" else "liberty")) { s ->
            if (dark) brighten(s)
            s.addSource(GeoJsonSource(AREA)); s.addSource(GeoJsonSource(SRC)); s.addSource(GeoJsonSource(SEL))
            s.addLayer(LineLayer("$AREA-l", AREA).withProperties(lineWidth(2f), lineColor(Expression.color(colors.area)), lineOpacity(.45f), lineDasharray(arrayOf(2f, 2f))))
            s.addLayer(CircleLayer("$AREA-mitte", AREA).withProperties(circleRadius(6f), circleColor(Expression.color(colors.area)), circleStrokeWidth(3f), circleStrokeColor(Expression.color(colors.edge))).apply { setFilter(Expression.eq(Expression.geometryType(), "Point")) })
            s.addLayer(CircleLayer("$SRC-punkt", SRC).withProperties(circleRadius(5f), circleColor(Expression.toColor(Expression.get("farbe"))), circleStrokeWidth(1.5f), circleStrokeColor(Expression.color(colors.closedFg))))
            s.addLayer(SymbolLayer("$SRC-schild", SRC).withProperties(iconImage(Expression.get("bild")), iconAnchor(Property.ICON_ANCHOR_BOTTOM), iconAllowOverlap(false), iconPadding(arrayOf(1f)), symbolSortKey(Expression.toNumber(Expression.get("rang")))))
            s.addLayer(SymbolLayer("$SEL-l", SEL).withProperties(iconImage(Expression.get("bild")), iconAnchor(Property.ICON_ANCHOR_BOTTOM), iconAllowOverlap(true), iconIgnorePlacement(true)))
            style = s; ready()
        }
    }
    LaunchedEffect(style, entries, prices, fuel, selected, colors) { val s = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        fun feature(e: Entry, i: Int, sel: Boolean): Feature {
            val p = e.s.price(fuel); val l = if (e.open) level(p, prices) else null
            val bg = l?.let { colors.bg[it] } ?: colors.closedBg; val fg = l?.let { colors.fg[it] } ?: colors.closedFg
            val t = p?.let { "%d%s%02d".format(java.util.Locale.ROOT, it / 1000, point, it % 1000 / 10) } ?: "–"; val key = "$t|$bg|$fg|$sel"
            if (s.getImage(key) == null) s.addImage(key, pill(t, p?.let { "${it % 10}" } ?: "", bg, fg, if (sel) colors.area else colors.edge, density.density * if (sel) 1.25f else 1f, if (sel) 5 else 3))
            return Feature.fromGeometry(Point.fromLngLat(e.s.lng, e.s.lat)).apply { addStringProperty("id", e.s.id); addStringProperty("bild", key); addStringProperty("farbe", "#%06X".format(bg and 0xFFFFFF)); addNumberProperty("rang", (if (e.open) 0 else 100_000) + (p ?: 50_000) + i / 1000.0) }
        }
        s.getSourceAs<GeoJsonSource>(SRC)?.setGeoJson(FeatureCollection.fromFeatures(entries.mapIndexed { i, e -> feature(e, i, false) }))
        s.getSourceAs<GeoJsonSource>(SEL)?.setGeoJson(FeatureCollection.fromFeatures(entries.filter { it.s.id == selected }.map { feature(it, 0, true) }))
    }
    LaunchedEffect(style, place.lat, place.lng, place.radius) { style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>(AREA)?.setGeoJson(FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(LineString.fromLngLats(ring(place).map { Point.fromLngLat(it.longitude, it.latitude) })), Feature.fromGeometry(Point.fromLngLat(place.lng, place.lat))))) }
    // Verdeckten Bereich unter der Liste aussparen, dann den Umkreis einpassen
    var fit by remember { mutableIntStateOf(0) }; val fitted = remember { intArrayOf(0) }
    LaunchedEffect(map, bottom) { val m = map ?: return@LaunchedEffect; with(density) { val b = bottom.roundToPx(); m.uiSettings.setAttributionGravity(Gravity.BOTTOM or Gravity.END); m.uiSettings.setAttributionMargins(0, 0, 8.dp.roundToPx(), b + 8.dp.roundToPx()) } }
    // Nur bei Orts- oder Umkreiswechsel und auf Knopfdruck, damit ein selbst gewählter Ausschnitt erhalten bleibt
    LaunchedEffect(map, place.id, place.lat, place.lng, place.radius, fit) { val m = map ?: return@LaunchedEffect; if (memory.fits(place) && fit == fitted[0]) return@LaunchedEffect; fitted[0] = fit; memory.own = false; memory.place = place; with(density) {
        val b = bottom.roundToPx(); val pad = 12.dp.roundToPx(); val box = LatLngBounds.Builder().includes(ring(place)).build()
        m.animateCamera(CameraUpdateFactory.newLatLngBounds(box, pad, pad + (16.dp + top).roundToPx(), pad, b + pad), 450)
    } }
    var focused by remember { mutableIntStateOf(focus) }
    var shown by remember { mutableStateOf(selected) }
    LaunchedEffect(map, selected) { val m = map ?: return@LaunchedEffect; if (shown == selected) return@LaunchedEffect; shown = selected; if (focused != focus) return@LaunchedEffect; val e = entries.firstOrNull { it.s.id == selected } ?: return@LaunchedEffect
        val c = m.projection.toScreenLocation(LatLng(e.s.lat, e.s.lng)); val h = view.height - with(density) { bottom.toPx() }; val edge = with(density) { 48.dp.toPx() }
        if (c.x < edge || c.x > view.width - edge || c.y < edge || c.y > h - 8) { memory.own = true; m.animateCamera(CameraUpdateFactory.newLatLng(m.projection.fromScreenLocation(PointF(m.cameraPosition.target!!.let { m.projection.toScreenLocation(it) }.x + c.x - view.width / 2f, m.projection.toScreenLocation(m.cameraPosition.target!!).y + c.y - h / 2f))), 450) } }
    // Aus der Liste gewählt: Tankstelle in die Mitte des sichtbaren Bereichs holen und bei Bedarf heranzoomen
    LaunchedEffect(map, focus) { val m = map ?: return@LaunchedEffect; if (focused == focus) return@LaunchedEffect; focused = focus; val s = entries.firstOrNull { it.s.id == selected }?.s ?: return@LaunchedEffect
        memory.own = true
        // Innenabstand ausdrücklich setzen: Die Karte behält sonst den der letzten Kamerafahrt
        m.animateCamera(CameraUpdateFactory.newCameraPosition(org.maplibre.android.camera.CameraPosition.Builder(m.cameraPosition).target(LatLng(s.lat, s.lng)).zoom(maxOf(m.cameraPosition.zoom, 13.0)).padding(0.0, 0.0, 0.0, with(density) { bottom.toPx() }.toDouble()).build()), 450) }
    Box(modifier) { AndroidView({ view }, Modifier.fillMaxSize())
        FilledTonalIconButton({ fit++ }, modifier = Modifier.align(Alignment.TopEnd).padding(top = top).padding(8.dp), shapes = IconButtonDefaults.shapes()) { Ic(R.ic_zoom_out_map, tr(S.map_fit)) } }
}

/** Der dunkle Stil ist fast schwarz: Straßen, Wasser und Ortsnamen besser sichtbar machen. */
private fun brighten(s: Style) { s.layers.forEach { l ->
    fun has(vararg k: String) = k.any { it in l.id }
    when (l) {
        is BackgroundLayer -> l.setProperties(backgroundColor("#1A1C20"))
        is FillLayer -> l.setProperties(fillColor(when { l.id == "water" -> "#22344A"; has("wood", "park") -> "#1D2A22"; has("building") -> "#24262B"; else -> "#1E2024" }))
        is LineLayer -> when { l.id == "waterway" -> l.setProperties(lineColor("#22344A")); has("motorway_inner", "motorway_subtle") -> l.setProperties(lineColor("#6B5F45")); has("major_inner", "major_subtle") -> l.setProperties(lineColor("#4A4D55")); has("minor", "path") -> l.setProperties(lineColor("#303339")) }
        is SymbolLayer -> if (has("place_")) l.setProperties(visibility(Property.NONE)) else if (has("highway_name", "water_name")) l.setProperties(textColor("#A0A4AD"), textHaloColor("#121316"), textHaloWidth(1.2f))
        else -> {}
    } }
    // Die Ortsnamen des Stils sind sehr klein und erscheinen kaum, daher eigene Ebenen
    fun names(id: String, size: Float, min: Float, color: String, vararg classes: String) = s.addLayer(SymbolLayer("namen-$id", "openmaptiles").apply { sourceLayer = "place"; minZoom = min; setFilter(Expression.match(Expression.get("class"), Expression.literal(false), *classes.map { Expression.stop(it, true) }.toTypedArray())) }.withProperties(
        textField(Expression.coalesce(Expression.get("name:de"), Expression.get("name"))), textFont(arrayOf("Noto Sans Regular")), textSize(size), textColor(color), textHaloColor("#121316"), textHaloWidth(1.4f), textMaxWidth(8f)))
    names("klein", 11f, 11.5f, "#A9AEB8", "suburb", "quarter", "neighbourhood", "hamlet"); names("dorf", 12f, 9f, "#C3C7D0", "village"); names("stadt", 14f, 6f, "#DDE0E7", "town"); names("gross", 17f, 3f, "#F0F2F6", "city")
}

private fun ring(p: Place) = (0..72).map { val a = it * PI / 36; LatLng(p.lat + p.radius / 111.32 * cos(a), p.lng + p.radius / (111.32 * cos(Math.toRadians(p.lat))) * sin(a)) }

private fun pill(text: String, sup: String, bg: Int, fg: Int, edge: Int, d: Float, /** Breite des Rands, halb verdeckt */ line: Int): Bitmap {
    val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg; textSize = 14 * d; typeface = de.local.spritpreise.boldFont() }; val g = Paint(f).apply { textSize = 9 * d }
    val w = f.measureText(text) + g.measureText(sup) + 16 * d; val h = 25 * d; val tail = 6 * d; val m = (line + 1) / 2 * d
    val b = Bitmap.createBitmap(ceil(w + 2 * m).toInt(), ceil(h + tail + 2 * m).toInt(), Bitmap.Config.ARGB_8888); val c = Canvas(b)
    val path = Path().apply { addRoundRect(m, m, m + w, m + h, h / 2, h / 2, Path.Direction.CW) }
    path.op(Path().apply { val x = m + w / 2; moveTo(x - 6 * d, m + h - d); lineTo(x + 6 * d, m + h - d); lineTo(x, m + h + tail); close() }, Path.Op.UNION)
    c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = edge; style = Paint.Style.STROKE; strokeWidth = line * d }); c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg })
    c.drawText(text, m + 8 * d, m + 17.5f * d, f); c.drawText(sup, m + 8 * d + f.measureText(text), m + 13 * d, g); return b
}
