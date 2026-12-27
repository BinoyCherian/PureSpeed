package com.binoycherian.purespeed

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private const val STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
// Used without a connection: the route is still drawn, on a plain dark background.
private const val OFFLINE_STYLE =
    """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#0d1310"}}]}"""

/** A MapLibre map showing [points]. A non-interactive map keeps itself centred on the whole route. */
@Composable
private fun RouteMap(points: List<RoutePoint>, interactive: Boolean, modifier: Modifier, recentre: Int = 0) {
    val context = LocalContext.current
    val mapView = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .logoEnabled(false)
            .attributionEnabled(false)
            .compassEnabled(false)
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
            .scrollGesturesEnabled(interactive)
            .zoomGesturesEnabled(interactive)
            .doubleTapGesturesEnabled(interactive)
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
        mapView.getMapAsync { ready ->
            map = ready
            ready.setMaxZoomPreference(17.5)
            ready.setStyle(Style.Builder().fromUri(STYLE_URL)) { loaded -> addRouteLayers(loaded); style = loaded }
        }
        onDispose {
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
    LaunchedEffect(style, count, recentre) {
        val loaded = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        val visible = RouteFormats.thin(points.toList())
        loaded.getSourceAs<GeoJsonSource>("route")?.setGeoJson(RouteFormats.lineGeoJson(RouteFormats.segments(visible)))
        loaded.getSourceAs<GeoJsonSource>("fast")?.setGeoJson(RouteFormats.lineGeoJson(RouteFormats.fastParts(visible)))
        loaded.getSourceAs<GeoJsonSource>("start")?.setGeoJson(RouteFormats.pointGeoJson(visible.firstOrNull()))
        loaded.getSourceAs<GeoJsonSource>("end")?.setGeoJson(RouteFormats.pointGeoJson(visible.lastOrNull()))
    }
    LaunchedEffect(style, if (interactive) count > 0 else count, recentre) {
        val ready = map ?: return@LaunchedEffect
        if (style == null || points.isEmpty()) return@LaunchedEffect
        val visible = RouteFormats.thin(points.toList())
        mapView.post { fit(ready, visible, mapView.width, mapView.height) }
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
    dot("end", Color.White, Green)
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

/** The main screen's trip distance card, with a small live map once there is a route. */
@Composable
internal fun TripMapCard(distance: String, route: List<RoutePoint>, height: Dp, onOpen: () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(16.dp)).background(Panel)) {
        if (route.isNotEmpty()) RouteMap(route, interactive = false, modifier = Modifier.matchParentSize())
        // Lies over the map so that a tap opens the full screen instead of moving the preview.
        Box(Modifier.matchParentSize().clickable(onClick = onOpen).semantics { contentDescription = "Open map" })
        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(10.dp)
                .background(Night.copy(alpha = 0.78f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text("TRIP DISTANCE", color = Muted, fontSize = 12.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Medium)
            Text(distance, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        Text("OPEN MAP ›", modifier = Modifier.align(Alignment.TopEnd).padding(14.dp),
            color = Green, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        if (route.isEmpty()) {
            Text("Your route appears here", modifier = Modifier.align(Alignment.BottomStart).padding(14.dp),
                color = Muted, fontSize = 12.sp)
        } else {
            Text("© OpenMapTiles © OpenStreetMap", modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                color = Muted, fontSize = 9.sp)
        }
    }
}

/** Full-screen map with the trip's figures, used for the current trip and for saved ones. */
@Composable
internal fun TripMapScreen(
    title: String, points: List<RoutePoint>, distance: String, activeTime: String, maxSpeed: String,
    liveSpeed: String?, onBack: () -> Unit, onPastTrips: (() -> Unit)?
) {
    val context = LocalContext.current
    var recentre by remember { mutableStateOf(0) }
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val wide = maxWidth > maxHeight
            val map: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier = modifier) {
                    if (points.isEmpty()) {
                        Text("Your route appears here once you start moving.",
                            modifier = Modifier.align(Alignment.Center).padding(32.dp),
                            color = Muted, textAlign = TextAlign.Center)
                    } else {
                        RouteMap(points, interactive = true, modifier = Modifier.matchParentSize(), recentre = recentre)
                        TextButton(
                            onClick = { recentre++ },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).background(Panel, CircleShape)
                        ) { Text("RECENTRE", fontSize = 12.sp) }
                    }
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack, modifier = Modifier.background(Panel, CircleShape)) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = "Back")
                        }
                        if (liveSpeed != null) {
                            Text(liveSpeed, modifier = Modifier.background(Panel, RoundedCornerShape(24.dp))
                                .padding(horizontal = 16.dp, vertical = 10.dp), color = Green, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            val sheet: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier = modifier.background(Panel, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Text(title, color = Muted, fontSize = 12.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Figure("DISTANCE", distance)
                        Figure("TIME", activeTime)
                        Figure("MAX", maxSpeed)
                    }
                    if (RouteFormats.fastParts(points).isNotEmpty()) {
                        Text("● Fastest part", color = Amber, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { shareGpx(context, title, points.toList()) },
                        enabled = points.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)
                    ) { Text("EXPORT TRIP", fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp) }
                    if (onPastTrips != null) {
                        TextButton(onClick = onPastTrips, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text("Past trips")
                        }
                    }
                    Text("🔒 Saved only on this phone. Export it to use it elsewhere.", color = Muted, fontSize = 11.sp)
                    Attribution()
                }
            }
            if (wide) {
                Row(modifier = Modifier.fillMaxSize()) {
                    map(Modifier.weight(1f).fillMaxHeight())
                    sheet(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()))
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    map(Modifier.weight(1f).fillMaxWidth())
                    sheet(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun Figure(label: String, value: String) {
    Column {
        Text(label, color = Muted, fontSize = 10.sp, letterSpacing = 1.sp)
        Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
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
        liveSpeed = null,
        onBack = onBack,
        onPastTrips = null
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
    fun reload() = store.listTrips { trips = it }
    LaunchedEffect(Unit) { reload() }

    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                    Icon(painterResource(R.drawable.ic_back), contentDescription = "Back")
                }
                Text("PAST TRIPS", fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            }
            Spacer(Modifier.height(12.dp))
            val list = trips
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (list != null && list.isEmpty()) {
                    item { Text("No saved trips yet. Choose SAVE AND RESET to keep a trip.", color = Muted) }
                }
                items(list.orEmpty(), key = { it.id }) { trip ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
                            .clickable { onOpen(trip) }.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tripDate(trip), fontSize = 15.sp)
                            Text(
                                TripMath.formatDistance(trip.distanceMeters, mph, Locale.getDefault()) +
                                    " · " + formatDuration(trip.activeSeconds.toDouble()),
                                color = Muted, fontSize = 12.sp
                            )
                        }
                        IconButton(onClick = {
                            store.loadPoints(trip.id) { shareGpx(context, tripDate(trip), it) }
                        }) { Icon(painterResource(R.drawable.ic_share), contentDescription = "Export trip", tint = Green) }
                        IconButton(onClick = { deleting = trip }) {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete trip", tint = Muted)
                        }
                    }
                }
            }
            TextButton(onClick = { deletingAll = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Delete all trips", color = Amber)
            }
            Text("🔒 Saved only on this phone", modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Muted, fontSize = 11.sp)
        }
    }
    deleting?.let { trip ->
        ConfirmDelete(
            title = "Delete this trip?",
            text = "${tripDate(trip)} will be removed from this phone. This cannot be undone.",
            action = "DELETE",
            onConfirm = { deleting = null; store.deleteTrip(trip.id) { reload() } },
            onCancel = { deleting = null }
        )
    }
    if (deletingAll) {
        ConfirmDelete(
            title = "Delete all trips?",
            text = "All saved trips and the current trip will be removed from this phone. This cannot be undone.",
            action = "DELETE ALL",
            onConfirm = { deletingAll = false; onDeleteAll { reload() } },
            onCancel = { deletingAll = false }
        )
    }
}

@Composable
private fun ConfirmDelete(title: String, text: String, action: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(action, color = Amber) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
internal fun ResetDialog(onSave: () -> Unit, onDiscard: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Reset this trip?") },
        text = { Text("Distance, maximum, average and route start again. Past trips are not touched.") },
        confirmButton = {
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Button(onClick = onSave, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)) {
                    Text("SAVE AND RESET", fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onDiscard) { Text("Reset without saving") }
                TextButton(onClick = onCancel) { Text("Cancel", color = Muted) }
            }
        }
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
        Toast.makeText(context, "This trip has no route to export", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val folder = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(points.first().timeMillis))
        val file = File(folder, "PureSpeed-$stamp.gpx")
        file.writeText(RouteFormats.gpx(name, points))
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/gpx+xml")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, "Export trip"))
    }.onFailure { Toast.makeText(context, "Could not export the trip", Toast.LENGTH_SHORT).show() }
}
