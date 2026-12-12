package io.github.brunodalla.rotalivre.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.brunodalla.rotalivre.data.GeoPrecision
import io.github.brunodalla.rotalivre.data.Settings
import io.github.brunodalla.rotalivre.data.Stop
import io.github.brunodalla.rotalivre.data.StopStatus
import io.github.brunodalla.rotalivre.geo.LatLon
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val SRC_ROUTE = "rota-src"
private const val SRC_STOPS = "paradas-src"
private const val SRC_PICK = "escolha-src"
private const val SRC_DONE = "rota-feita-src"

/**
 * Mapa (MapLibre + OpenFreeMap, grátis e sem chave) com as paradas numeradas,
 * a linha da rota e a seta do carro.
 */
@Composable
fun RouteMap(
    modifier: Modifier,
    stops: List<Stop>,
    nextStopId: String?,
    routeShape: List<LatLon>?,
    following: Boolean,
    followLocation: android.location.Location? = null,
    progress: Pair<Int, LatLon>? = null,
    tilt3d: Boolean = false,
    recenterKey: Int = 0,
    pickedPoint: LatLon? = null,
    onMapClick: ((LatLon) -> Unit)? = null,
    onStopClick: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).also { it.onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var didFit by remember { mutableStateOf(false) }
    var followPaused by remember { mutableStateOf(false) }
    val clickHandler by rememberUpdatedState(onMapClick)
    val stopClickHandler by rememberUpdatedState(onStopClick)

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.isAttributionEnabled = true
            m.uiSettings.isLogoEnabled = false
            m.setStyle(Style.Builder().fromUri(Settings.MAP_STYLE)) { s ->
                setupLayers(s)
                enableLocation(context, m, s)
                style = s
            }
            // Se você arrastar o mapa, ele para de seguir até tocar em "centralizar"
            m.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: org.maplibre.android.gestures.MoveGestureDetector) { followPaused = true }
                override fun onMove(detector: org.maplibre.android.gestures.MoveGestureDetector) {}
                override fun onMoveEnd(detector: org.maplibre.android.gestures.MoveGestureDetector) {}
            })
            m.addOnMapClickListener { latLng ->
                val screenPoint = m.projection.toScreenLocation(latLng)
                val hits = m.queryRenderedFeatures(screenPoint, "paradas-circulo")
                val id = hits.firstOrNull()?.getStringProperty("id")
                if (id != null && stopClickHandler != null) {
                    stopClickHandler?.invoke(id)
                    true
                } else {
                    val h = clickHandler
                    if (h != null) { h(LatLon(latLng.latitude, latLng.longitude)); true } else false
                }
            }
        }
    }

    // Atualiza paradas
    LaunchedEffect(style, stops, nextStopId) {
        val s = style ?: return@LaunchedEffect
        // Paradas no mesmo ponto (ex.: dois endereços aproximados na mesma rua) viram uma bolinha só,
        // com os números juntos, para nenhuma ficar escondida embaixo da outra.
        fun stateOf(st: Stop) = when {
            st.id == nextStopId -> "next"
            st.status == StopStatus.DELIVERED -> "done"
            st.status == StopStatus.SKIPPED -> "skip"
            st.precision == GeoPrecision.APPROX -> "approx"
            else -> "pending"
        }
        val priority = listOf("next", "approx", "pending", "skip", "done")
        val groups = mutableListOf<MutableList<Stop>>()
        for (st in stops.filter { it.hasLocation }) {
            val g = groups.firstOrNull { grp ->
                io.github.brunodalla.rotalivre.geo.GeoMath.distance(
                    LatLon(grp[0].lat!!, grp[0].lon!!), LatLon(st.lat!!, st.lon!!)
                ) < 12.0
            }
            if (g != null) g += st else groups += mutableListOf(st)
        }
        val features = groups.map { grp ->
            val main = grp.minBy { priority.indexOf(stateOf(it)) }
            val label = grp.sortedBy { priority.indexOf(stateOf(it)) }.joinToString("·") { it.mainLabel }
            val state = stateOf(main)
            Feature.fromGeometry(Point.fromLngLat(main.lon!!, main.lat!!)).apply {
                addStringProperty("id", main.id)
                addStringProperty("label", label)
                addStringProperty("state", state)
                addNumberProperty("r", ((if (label.length <= 2) 13f else 11f + label.length * 2.2f).coerceAtMost(30f)) + (if (state == "next") 4f else 0f))
                addNumberProperty("size", if (label.length <= 3) 12f else 10.5f)
            }
        }
        s.getSourceAs<GeoJsonSource>(SRC_STOPS)?.setGeoJson(FeatureCollection.fromFeatures(features))
        val m = map
        if (m != null && !didFit && !following && features.isNotEmpty()) {
            didFit = true
            fitTo(m, stops.filter { it.hasLocation }.map { LatLng(it.lat!!, it.lon!!) })
        }
    }

    // Linha da rota: o que falta em azul, o que já passou em cinza
    LaunchedEffect(style, routeShape, progress) {
        val s = style ?: return@LaunchedEffect
        val src = s.getSourceAs<GeoJsonSource>(SRC_ROUTE) ?: return@LaunchedEffect
        val done = s.getSourceAs<GeoJsonSource>(SRC_DONE)
        val shape = routeShape
        val empty = FeatureCollection.fromFeatures(emptyList())
        if (shape == null || shape.size < 2) {
            src.setGeoJson(empty)
            done?.setGeoJson(empty)
            return@LaunchedEffect
        }
        fun line(points: List<LatLon>) =
            FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) })))
        val p = progress
        if (p == null) {
            src.setGeoJson(line(shape))
            done?.setGeoJson(empty)
        } else {
            val seg = p.first.coerceIn(0, shape.size - 2)
            val passed = shape.subList(0, seg + 1) + p.second
            val ahead = listOf(p.second) + shape.subList(seg + 1, shape.size)
            done?.setGeoJson(if (passed.size >= 2) line(passed) else empty)
            src.setGeoJson(if (ahead.size >= 2) line(ahead) else empty)
        }
    }

    // Ponto escolhido à mão
    LaunchedEffect(style, pickedPoint) {
        val s = style ?: return@LaunchedEffect
        val src = s.getSourceAs<GeoJsonSource>(SRC_PICK) ?: return@LaunchedEffect
        val p = pickedPoint
        src.setGeoJson(
            if (p == null) FeatureCollection.fromFeatures(emptyList())
            else FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)))
        )
    }

    // Modo navegação: câmera perto, inclinada e virada para onde o carro vai
    LaunchedEffect(recenterKey) { if (recenterKey > 0) followPaused = false }
    LaunchedEffect(style, following) {
        val m = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        runCatching {
            val lc = m.locationComponent
            if (lc.isLocationComponentActivated) {
                lc.cameraMode = CameraMode.NONE
                lc.renderMode = if (following) RenderMode.GPS else RenderMode.COMPASS
            }
        }
    }
    LaunchedEffect(style, following, followPaused, followLocation, recenterKey, tilt3d) {
        val m = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val loc = followLocation
        runCatching { if (loc != null && m.locationComponent.isLocationComponentActivated) m.locationComponent.forceLocationUpdate(loc) }
        if (following && !followPaused && loc != null) {
            val bearing = if (loc.hasBearing() && loc.speed > 1.5f) loc.bearing.toDouble() else m.cameraPosition.bearing
            val pos = CameraPosition.Builder()
                .target(LatLng(loc.latitude, loc.longitude))
                .zoom(17.0)
                .tilt(if (tilt3d) 50.0 else 0.0)
                .bearing(bearing)
                .build()
            val firstTime = m.cameraPosition.zoom < 10
            if (firstTime) m.moveCamera(CameraUpdateFactory.newCameraPosition(pos))
            else m.animateCamera(CameraUpdateFactory.newCameraPosition(pos), 900)
        } else if (!following && recenterKey > 0 && loc != null) {
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loc.latitude, loc.longitude), 15.0))
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun fitTo(m: MapLibreMap, points: List<LatLng>) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        m.moveCamera(CameraUpdateFactory.newLatLngZoom(points[0], 15.0))
        return
    }
    val bounds = LatLngBounds.Builder().includes(points).build()
    m.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 80))
}

private fun setupLayers(s: Style) {
    s.addSource(GeoJsonSource(SRC_DONE, FeatureCollection.fromFeatures(emptyList())))
    s.addSource(GeoJsonSource(SRC_ROUTE, FeatureCollection.fromFeatures(emptyList())))
    s.addSource(GeoJsonSource(SRC_STOPS, FeatureCollection.fromFeatures(emptyList())))
    s.addSource(GeoJsonSource(SRC_PICK, FeatureCollection.fromFeatures(emptyList())))

    s.addLayer(
        LineLayer("rota-feita", SRC_DONE).withProperties(
            PropertyFactory.lineColor(Color.parseColor("#9AA3AD")),
            PropertyFactory.lineWidth(7f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    s.addLayer(
        LineLayer("rota-borda", SRC_ROUTE).withProperties(
            PropertyFactory.lineColor(Color.parseColor("#0B4F8A")),
            PropertyFactory.lineWidth(11f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    s.addLayer(
        LineLayer("rota-linha", SRC_ROUTE).withProperties(
            PropertyFactory.lineColor(Color.parseColor("#2F8CFF")),
            PropertyFactory.lineWidth(7f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    s.addLayer(
        CircleLayer("paradas-circulo", SRC_STOPS).withProperties(
            PropertyFactory.circleRadius(Expression.get("r")),
            PropertyFactory.circleColor(
                Expression.match(
                    Expression.get("state"), Expression.color(Color.parseColor("#1F7A3A")),
                    Expression.stop("next", Expression.color(Color.parseColor("#E53935"))),
                    Expression.stop("done", Expression.color(Color.parseColor("#9E9E9E"))),
                    Expression.stop("skip", Expression.color(Color.parseColor("#FB8C00"))),
                    Expression.stop("approx", Expression.color(Color.parseColor("#C9A400"))),
                )
            ),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(2f),
        )
    )
    s.addLayer(
        SymbolLayer("paradas-numero", SRC_STOPS).withProperties(
            PropertyFactory.textField(Expression.get("label")),
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
            PropertyFactory.textSize(Expression.get("size")),
            PropertyFactory.textColor(Color.WHITE),
            PropertyFactory.textAllowOverlap(true),
            PropertyFactory.textIgnorePlacement(true),
        )
    )
    s.addLayer(
        CircleLayer("escolha", SRC_PICK).withProperties(
            PropertyFactory.circleRadius(12f),
            PropertyFactory.circleColor(Color.parseColor("#E53935")),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(3f),
        )
    )
}

@SuppressLint("MissingPermission")
private fun enableLocation(context: Context, m: MapLibreMap, s: Style) {
    runCatching {
        val lc = m.locationComponent
        lc.activateLocationComponent(
            LocationComponentActivationOptions.builder(context, s)
                .useDefaultLocationEngine(true)
                .build()
        )
        lc.isLocationComponentEnabled = true
        lc.renderMode = RenderMode.COMPASS
    }
}
