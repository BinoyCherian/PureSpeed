package com.binoycherian.purespeed

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos

private val STYLE_URL get() = "https://tiles.openfreemap.org/styles/" + if (Appearance.dark) "dark" else "positron"
// Used without a connection: the route is still drawn, on a plain dark background.
private val OFFLINE_STYLE get() =
    """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"${if (Appearance.dark) "#0d1310" else "#e8edea"}"}}]}"""

/** A MapLibre map showing [points]. With [follow] it stays on the newest point; [recentre] shows the whole route. */
@Composable
private fun RouteMap(
    points: List<RoutePoint>, modifier: Modifier, follow: Boolean, recentre: Int, onUserMove: () -> Unit
) {
    val context = LocalContext.current
    val currentOnUserMove by rememberUpdatedState(onUserMove)
    val mapView = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .logoEnabled(false)
            .attributionEnabled(false)
            .compassEnabled(false)
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
        MapView(context, options).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    val lifecycle = (context as ComponentActivity).lifecycle
    DisposableEffect(mapView, lifecycle) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { mapView.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        var offline = false
        mapView.addOnDidFailLoadingMapListener {
            if (!offline) {
                offline = true
                map?.setStyle(Style.Builder().fromJson(OFFLINE_STYLE)) { loaded -> addRouteLayers(loaded); style = loaded }
            }
        }
        var disposed = false
        // The plain offline background is swapped for the real map once there is a connection again.
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val reconnect = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                mapView.post {
                    val ready = map
                    if (disposed || !offline || ready == null) return@post
                    offline = false
                    ready.setStyle(Style.Builder().fromUri(STYLE_URL)) { loaded -> addRouteLayers(loaded); style = loaded }
                }
            }
        }
        connectivity.registerDefaultNetworkCallback(reconnect)
        mapView.getMapAsync { ready ->
            if (disposed) return@getMapAsync
            map = ready
            ready.setMaxZoomPreference(17.5)
            ready.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) currentOnUserMove()
            }
            ready.setStyle(Style.Builder().fromUri(STYLE_URL)) { loaded -> addRouteLayers(loaded); style = loaded }
        }
        onDispose {
            disposed = true
            connectivity.unregisterNetworkCallback(reconnect)
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            map = null
            style = null
            mapView.onDestroy()
        }
    }

    // Read the size here so that new points redraw the line.
    val count = points.size
    LaunchedEffect(style, count) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        val visible = RouteFormats.thin(points.toList())
        loaded.getSourceAs<GeoJsonSource>("route")?.setGeoJson(RouteFormats.lineGeoJson(RouteFormats.segments(visible)))
        loaded.getSourceAs<GeoJsonSource>("fast")?.setGeoJson(RouteFormats.lineGeoJson(RouteFormats.fastParts(visible)))
        loaded.getSourceAs<GeoJsonSource>("start")?.setGeoJson(RouteFormats.pointGeoJson(visible.firstOrNull()))
        loaded.getSourceAs<GeoJsonSource>("end")?.setGeoJson(RouteFormats.pointGeoJson(visible.lastOrNull()))
    }
    // The whole route: when the map first has points, and when asked for.
    LaunchedEffect(style, count > 0, recentre) {
        val ready = map ?: return@LaunchedEffect
        if (style == null || points.isEmpty() || follow) return@LaunchedEffect
        val visible = RouteFormats.thin(points.toList())
        mapView.post { fit(ready, visible, mapView.width, mapView.height) }
    }
    LaunchedEffect(style, count, follow) {
        val ready = map ?: return@LaunchedEffect
        if (style == null || !follow) return@LaunchedEffect
        val last = points.lastOrNull() ?: return@LaunchedEffect
        // Keep the zoom the driver chose, unless the map is still zoomed far out.
        val zoom = ready.cameraPosition.zoom.takeIf { it >= 12.0 } ?: 15.5
        ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(last.latitude, last.longitude), zoom))
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun fit(map: MapLibreMap, points: List<RoutePoint>, width: Int, height: Int) {
    if (points.isEmpty() || width <= 0 || height <= 0) return
    val positions = points.map { LatLng(it.latitude, it.longitude) }
    val small = positions.all {
        abs(it.latitude - positions[0].latitude) < 0.0005 && abs(it.longitude - positions[0].longitude) < 0.0005
    }
    runCatching {
        if (small) {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(positions.last(), 15.5))
        } else {
            val bounds = LatLngBounds.Builder().includes(positions).build()
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, minOf(width, height) / 6))
        }
    }
}

private fun addRouteLayers(style: Style) {
    fun line(id: String, color: Color, width: Float) {
        style.addSource(GeoJsonSource(id))
        style.addLayer(
            LineLayer(id, id).withProperties(
                PropertyFactory.lineColor(color.toArgb()),
                PropertyFactory.lineWidth(width),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }
    fun dot(id: String, fill: Color, ring: Color) {
        style.addSource(GeoJsonSource(id))
        style.addLayer(
            CircleLayer(id, id).withProperties(
                PropertyFactory.circleRadius(5f),
                PropertyFactory.circleColor(fill.toArgb()),
                PropertyFactory.circleStrokeWidth(3f),
                PropertyFactory.circleStrokeColor(ring.toArgb())
            )
        )
    }
    line("route", Green, 5f)
    line("fast", Amber, 5f)
    dot("start", Night, Green)
    dot("end", Ink, Green)
}

@Composable
private fun Attribution(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Text(
        "OpenFreeMap © OpenMapTiles · Data from OpenStreetMap",
        modifier = modifier.clickable {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright")))
            }
        }.padding(vertical = 4.dp),
        color = Muted, fontSize = 10.sp
    )
}

/** The route's shape without map images: cheap enough for lists and the drive screen. */
@Composable
internal fun RouteSketch(points: List<RoutePoint>, modifier: Modifier) {
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        // A degree of longitude gets shorter away from the equator.
        val stretch = cos(Math.toRadians(points[0].latitude)).toFloat()
        val xs = points.map { ((it.longitude - points[0].longitude) * stretch).toFloat() }
        val ys = points.map { (points[0].latitude - it.latitude).toFloat() }
        val left = xs.min()
        val top = ys.min()
        val wide = xs.max() - left
        val high = ys.max() - top
        val inset = 4.dp.toPx()
        val scale = minOf((size.width - 2 * inset) / maxOf(wide, 1e-5f), (size.height - 2 * inset) / maxOf(high, 1e-5f))
        val dx = (size.width - wide * scale) / 2
        val dy = (size.height - high * scale) / 2
        val path = Path()
        var segment: Long? = null
        for (i in points.indices) {
            val x = dx + (xs[i] - left) * scale
            val y = dy + (ys[i] - top) * scale
            if (points[i].segment != segment) path.moveTo(x, y) else path.lineTo(x, y)
            segment = points[i].segment
        }
        drawPath(path, Green, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * Full-screen map with the trip's figures. [liveSpeed] and [onToggleTracking] are set for the
 * current trip only.
 */
@Composable
internal fun TripMapScreen(
    title: String, points: List<RoutePoint>, distance: String, activeTime: String, maxSpeed: String,
    unit: String, liveSpeed: String?, tracking: Boolean, onBack: () -> Unit, onToggleTracking: (() -> Unit)?
) {
    val context = LocalContext.current
    var recentre by remember { mutableStateOf(0) }
    var following by remember(tracking) { mutableStateOf(tracking) }
    val hasFastPart = remember(points.size) { RouteFormats.fastParts(points).isNotEmpty() }
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val wide = maxWidth > maxHeight
            val map: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier = modifier) {
                    if (points.isEmpty()) {
                        Text(stringResource(R.string.route_empty),
                            modifier = Modifier.align(Alignment.Center).padding(32.dp),
                            color = Muted, textAlign = TextAlign.Center)
                    } else {
                        RouteMap(points, modifier = Modifier.matchParentSize(), follow = following,
                            recentre = recentre, onUserMove = { following = false })
                        TextButton(
                            onClick = { if (tracking) following = true else recentre++ },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).background(Panel, CircleShape)
                        ) {
                            Text(
                                stringResource(if (!tracking) R.string.whole_route else if (following) R.string.following else R.string.follow),
                                fontSize = 13.sp, fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                        .size(52.dp).background(Panel, CircleShape)) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                    }
                    if (liveSpeed != null && !wide) {
                        LiveSpeed(liveSpeed, unit, 56.sp, Modifier.align(Alignment.TopEnd).padding(12.dp)
                            .background(Panel, RoundedCornerShape(20.dp)).padding(horizontal = 22.dp, vertical = 6.dp))
                    }
                }
            }
            val sheet: @Composable (Modifier) -> Unit = { modifier ->
                Column(
                    modifier = modifier.background(Panel, RoundedCornerShape(24.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (liveSpeed != null && wide) LiveSpeed(liveSpeed, unit, 80.sp, Modifier.fillMaxWidth())
                    if (liveSpeed == null) Text(title, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Figure(stringResource(R.string.distance), distance)
                        Figure(stringResource(R.string.time), activeTime)
                        Figure(stringResource(R.string.max), maxSpeed)
                    }
                    if (hasFastPart) Text(stringResource(R.string.fastest_part), color = Amber, fontSize = 11.sp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (onToggleTracking != null && tracking) {
                            StopButton(onToggleTracking, Modifier.weight(1f).heightIn(min = 72.dp))
                        } else if (onToggleTracking != null) {
                            Button(
                                onClick = onToggleTracking,
                                modifier = Modifier.weight(1f).heightIn(min = 60.dp),
                                shape = RoundedCornerShape(18.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)
                            ) {
                                Text(stringResource(if (points.isEmpty()) R.string.start else R.string.continue_button),
                                    fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (!tracking) OutlinedButton(
                            onClick = { shareGpx(context, title, points.toList()) },
                            enabled = points.isNotEmpty(),
                            modifier = (if (onToggleTracking == null) Modifier.weight(1f) else Modifier).heightIn(min = 60.dp),
                            shape = RoundedCornerShape(18.dp)
                        ) { Text(stringResource(R.string.export)) }
                    }
                    Attribution()
                }
            }
            if (wide) {
                Row(modifier = Modifier.fillMaxSize()) {
                    map(Modifier.weight(1f).fillMaxHeight())
                    sheet(Modifier.padding(8.dp).width(280.dp).fillMaxHeight().verticalScroll(rememberScrollState()))
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    map(Modifier.weight(1f).fillMaxWidth())
                    sheet(Modifier.padding(8.dp).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
internal fun StopButton(onStop: () -> Unit, modifier: Modifier) {
    val ink = Ink
    Button(onClick = onStop, modifier = modifier, shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Night)) {
        Box(Modifier.size(18.dp).background(Night, RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.stop), fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
    }
}

/** Shown after a trip stops, until the driver closes it or carries on with the same trip. */
@Composable
internal fun TripSavedScreen(
    store: TripStore, trip: FinishedTrip, mph: Boolean, onDone: () -> Unit, onContinue: () -> Unit
) {
    var points by remember(trip.id) { mutableStateOf<List<RoutePoint>>(emptyList()) }
    LaunchedEffect(trip.id) { store.loadPoints(trip.id) { points = RouteFormats.thin(it, 400) } }
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("✓", color = Green, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.trip_saved), fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            }
            trip.idleSinceMillis?.let { since ->
                Text(
                    stringResource(R.string.idle_stopped, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(since))),
                    modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(16.dp),
                    color = Amber, fontSize = 14.sp
                )
            }
            if (points.size > 1) {
                RouteSketch(points, Modifier.fillMaxWidth().height(220.dp).background(Panel, RoundedCornerShape(20.dp)))
            }
            Text(TripMath.formatDistance(trip.distanceMeters, mph, Locale.getDefault()),
                fontSize = 48.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Figure(stringResource(R.string.time), formatDuration(trip.activeSeconds))
                Figure(stringResource(R.string.max), TripMath.toDisplaySpeed(trip.maxSpeedMps, mph).toString())
                Figure(stringResource(R.string.average), TripMath.toDisplaySpeed(trip.averageMps, mph).toString())
            }
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)) {
                Text(stringResource(R.string.done), fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            OutlinedButton(onClick = onContinue, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                shape = RoundedCornerShape(18.dp)) { Text(stringResource(R.string.continue_trip), fontSize = 16.sp) }
        }
    }
}

@Composable
private fun LiveSpeed(speed: String, unit: String, size: TextUnit, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(speed, color = Ink, fontSize = size, lineHeight = size, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(unit, color = Green, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Figure(label: String, value: String) {
    Column {
        Text(label, color = Muted, fontSize = 10.sp, letterSpacing = 1.sp)
        Text(value, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun SavedTripScreen(store: TripStore, trip: SavedTrip, mph: Boolean, onBack: () -> Unit) {
    val points = remember(trip.id) { mutableStateListOf<RoutePoint>() }
    LaunchedEffect(trip.id) { store.loadPoints(trip.id) { points.clear(); points.addAll(it) } }
    TripMapScreen(
        title = tripDate(trip),
        points = points,
        distance = TripMath.formatDistance(trip.distanceMeters, mph, Locale.getDefault()),
        activeTime = formatDuration(trip.activeSeconds.toDouble()),
        maxSpeed = "${TripMath.toDisplaySpeed(trip.maxSpeedMps, mph)} ${if (mph) "MPH" else "KM/H"}",
        unit = if (mph) "MPH" else "KM/H",
        liveSpeed = null,
        tracking = false,
        onBack = onBack,
        onToggleTracking = null
    )
}

@Composable
internal fun PastTripsScreen(
    store: TripStore, mph: Boolean, onBack: () -> Unit, onOpen: (SavedTrip) -> Unit,
    onDeleteAll: (done: () -> Unit) -> Unit
) {
    val context = LocalContext.current
    var trips by remember { mutableStateOf<List<SavedTrip>?>(null) }
    var deleting by remember { mutableStateOf<SavedTrip?>(null) }
    var deletingAll by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    fun reload() = store.listTrips { trips = it }
    LaunchedEffect(Unit) { reload() }

    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                    Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                }
                Text(stringResource(R.string.past_trips), modifier = Modifier.weight(1f), fontSize = 20.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.more_options))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete_all), color = Amber) },
                            onClick = { menuOpen = false; deletingAll = true }
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            val list = trips.orEmpty()
            val today = LocalDate.now()
            val todayLabel = stringResource(R.string.today)
            val weekLabel = stringResource(R.string.last_week)
            val earlierLabel = stringResource(R.string.earlier)
            val groups = list.groupBy { trip ->
                val day = Instant.ofEpochMilli(trip.savedAtMillis).atZone(ZoneId.systemDefault()).toLocalDate()
                if (day == today) todayLabel else if (day.isAfter(today.minusDays(7))) weekLabel else earlierLabel
            }
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (trips != null && list.isEmpty()) {
                    item { Text(stringResource(R.string.no_trips), color = Muted) }
                }
                for ((group, inGroup) in groups) {
                    item(key = group) { Text(group, color = Muted, fontSize = 12.sp) }
                    items(inGroup, key = { it.id }) { trip ->
                        TripRow(
                            store, trip, mph,
                            onOpen = { onOpen(trip) },
                            onExport = { store.loadPoints(trip.id) { shareGpx(context, tripDate(trip), it) } },
                            onDelete = { deleting = trip }
                        )
                    }
                }
            }
            val exportable = list.count { it.pointCount > 0 }
            if (exportable > 0) {
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        exporting = true
                        store.exportAll(::tripDate) { file ->
                            exporting = false
                            if (file != null) share(context, file, "application/zip", context.getString(R.string.export_all_title))
                            else Toast.makeText(context, R.string.export_all_failed, Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = !exporting,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)
                ) { Text(stringResource(R.string.export_all, exportable), fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                Text(stringResource(R.string.zip_hint), color = Muted, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp))
            }
            Text(stringResource(R.string.only_on_phone), modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp),
                color = Muted, fontSize = 12.sp)
        }
    }
    deleting?.let { trip ->
        ConfirmDelete(
            title = stringResource(R.string.delete_trip_title),
            text = stringResource(R.string.delete_trip_body, tripDate(trip)),
            action = stringResource(R.string.delete_caps),
            onConfirm = { deleting = null; store.deleteTrip(trip.id) { reload() } },
            onCancel = { deleting = null }
        )
    }
    if (deletingAll) {
        ConfirmDelete(
            title = stringResource(R.string.delete_all_title),
            text = stringResource(R.string.delete_all_body),
            action = stringResource(R.string.delete_all_caps),
            onConfirm = { deletingAll = false; onDeleteAll { reload() } },
            onCancel = { deletingAll = false }
        )
    }
}

@Composable
private fun TripRow(
    store: TripStore, trip: SavedTrip, mph: Boolean, onOpen: () -> Unit, onExport: () -> Unit, onDelete: () -> Unit
) {
    var sketch by remember(trip.id) { mutableStateOf<List<RoutePoint>>(emptyList()) }
    var menuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(trip.id) { store.loadPoints(trip.id) { sketch = RouteFormats.thin(it, 120) } }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
            .clickable(onClick = onOpen).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        RouteSketch(sketch, Modifier.size(60.dp).background(Night, RoundedCornerShape(10.dp)))
        Column(modifier = Modifier.weight(1f)) {
            Text(TripMath.formatDistance(trip.distanceMeters, mph, Locale.getDefault()),
                fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.row_detail, tripDate(trip), formatDuration(trip.activeSeconds.toDouble()),
                    TripMath.toDisplaySpeed(trip.maxSpeedMps, mph)),
                color = Muted, fontSize = 13.sp
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.trip_options), tint = Muted)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.export)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_share), contentDescription = null) },
                    onClick = { menuOpen = false; onExport() }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
                    onClick = { menuOpen = false; onDelete() }
                )
            }
        }
    }
}

@Composable
private fun ConfirmDelete(title: String, text: String, action: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(action, color = Amber) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } }
    )
}

internal fun formatDuration(seconds: Double): String {
    val minutes = (seconds / 60).toLong()
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

private fun tripDate(trip: SavedTrip): String =
    SimpleDateFormat("EEE d MMM · HH:mm", Locale.getDefault()).format(Date(trip.savedAtMillis))

/** Writes a GPX file and opens Android's share sheet, so no storage permission is needed. */
private fun shareGpx(context: Context, name: String, points: List<RoutePoint>) {
    if (points.isEmpty()) {
        Toast.makeText(context, R.string.no_route, Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val folder = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(folder, RouteFormats.gpxFileNames(listOf(points.first().timeMillis)).first())
        file.writeText(RouteFormats.gpx(name, points))
        share(context, file, "application/gpx+xml", context.getString(R.string.export_trip))
    }.onFailure { Toast.makeText(context, R.string.export_failed, Toast.LENGTH_SHORT).show() }
}

private fun share(context: Context, file: File, type: String, title: String) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(type)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, title))
    }.onFailure { Toast.makeText(context, R.string.share_failed, Toast.LENGTH_SHORT).show() }
}
