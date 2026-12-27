package com.binoycherian.purespeed

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.provider.Settings
import android.location.LocationManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

internal val Night = Color(0xFF080C0A)
internal val Panel = Color(0xFF121A16)
internal val Green = Color(0xFF69E6A4)
internal val Muted = Color(0xFF91A198)
internal val Amber = Color(0xFFE6B45C)

private enum class Page { SPEEDOMETER, ABOUT, LOGS, MAP, TRIPS, SAVED_TRIP }

class MainActivity : ComponentActivity() {
    private lateinit var tracker: Tracker
    private var page by mutableStateOf(Page.SPEEDOMETER)
    private var openedTrip by mutableStateOf<SavedTrip?>(null)
    private var permissionBlocked by mutableStateOf(false)
    private var confirmReset by mutableStateOf(false)
    private var explainBackground by mutableStateOf(false)

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        tracker.logEvent("Permission result: fine=${grants[Manifest.permission.ACCESS_FINE_LOCATION]}, coarse=${grants[Manifest.permission.ACCESS_COARSE_LOCATION]}")
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            permissionBlocked = false
            tracker.beginLocationUpdates()
        } else {
            tracker.wantsTracking = false
            permissionBlocked = !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
            tracker.logEvent("ERROR: Precise location permission is required for GPS speed tracking")
            Toast.makeText(this, "Allow precise location to use PureSpeed", Toast.LENGTH_LONG).show()
        }
    }

    // Recording still works if notifications are refused; Android then hides the notification.
    private val notificationRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { tracker.chooseBackgroundRecording(true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tracker = Tracker.get(this)
        tracker.restore()
        // Android may end the app in the background; onResume then continues the trip.
        if (!tracker.tracking) tracker.wantsTracking = savedInstanceState?.getBoolean(STATE_WANTS_TRACKING) ?: false
        tracker.logEvent("App started; device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}; Android SDK=${android.os.Build.VERSION.SDK_INT}")
        tracker.logEvent("Location permission: fine=${tracker.hasFineLocationPermission()}, coarse=${checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED}")
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Night, surface = Panel, primary = Green,
                onBackground = Color(0xFFF2F7F4), onSurface = Color(0xFFF2F7F4)
            )) {
                // Keeps a car-mounted speedometer visible while moving or charging.
                val view = LocalView.current
                DisposableEffect(view, tracker.tracking, tracker.keepAwake) {
                    view.keepScreenOn = tracker.tracking && tracker.keepAwake
                    onDispose { view.keepScreenOn = false }
                }
                BackHandler(enabled = page != Page.SPEEDOMETER) { goBack() }
                val distance = TripMath.formatDistance(tracker.distanceMeters, tracker.mph, Locale.getDefault())
                val unit = if (tracker.mph) "MPH" else "KM/H"
                when (page) {
                    Page.LOGS -> DebugLogScreen(
                        logs = tracker.debugLogs,
                        onBack = { goBack() },
                        onCopy = { copyDebugLogs() },
                        onClear = { tracker.debugLogs.clear(); tracker.logEvent("Log cleared by user") }
                    )
                    Page.ABOUT -> AboutScreen(onBack = { goBack() }, onOpenLogs = { page = Page.LOGS })
                    Page.MAP -> TripMapScreen(
                        title = "THIS TRIP",
                        points = tracker.route,
                        distance = distance,
                        activeTime = formatDuration(tracker.activeSeconds()),
                        maxSpeed = "${convert(tracker.maxSpeedMps)} $unit",
                        liveSpeed = if (tracker.tracking && tracker.speedKnown) "${convert(tracker.speedMps)} $unit" else null,
                        onBack = { goBack() },
                        onPastTrips = { page = Page.TRIPS }
                    )
                    Page.TRIPS -> PastTripsScreen(
                        store = tracker.store,
                        mph = tracker.mph,
                        onBack = { goBack() },
                        onOpen = { openedTrip = it; page = Page.SAVED_TRIP },
                        onDeleteAll = { done -> tracker.deleteEverything(done) }
                    )
                    Page.SAVED_TRIP -> openedTrip?.let { trip ->
                        SavedTripScreen(tracker.store, trip, tracker.mph, onBack = { goBack() })
                    }
                    Page.SPEEDOMETER -> SpeedometerScreen(
                        speed = if (tracker.tracking && !tracker.speedKnown) "--" else convert(tracker.speedMps).toString(),
                        maxSpeed = convert(tracker.maxSpeedMps),
                        averageSpeed = convert(tracker.averageMps),
                        distance = distance,
                        route = tracker.route,
                        accuracyMeters = tracker.accuracyMeters?.roundToInt(),
                        unit = unit,
                        tracking = tracker.tracking,
                        gpsReady = tracker.freshGpsFix,
                        gpsEnabled = tracker.locationEnabled,
                        permissionBlocked = permissionBlocked,
                        recordInBackground = tracker.recordInBackground,
                        onToggleUnit = { tracker.toggleUnit() },
                        onStartPause = { if (tracker.tracking) tracker.pauseTracking() else requestTracking() },
                        onReset = {
                            if (tracker.distanceMeters > 0f || tracker.maxSpeedMps > 0f) confirmReset = true
                            else tracker.resetTrip(keep = false)
                        },
                        onToggleBackground = {
                            if (tracker.recordInBackground) tracker.chooseBackgroundRecording(false)
                            else explainBackground = true
                        },
                        onOpenMap = { page = Page.MAP },
                        onOpenAbout = { page = Page.ABOUT },
                        onFixLocation = { openSettings() }
                    )
                }
                if (confirmReset) {
                    ResetDialog(
                        onSave = { confirmReset = false; tracker.resetTrip(keep = true) },
                        onDiscard = { confirmReset = false; tracker.resetTrip(keep = false) },
                        onCancel = { confirmReset = false }
                    )
                }
                if (explainBackground) {
                    AlertDialog(
                        onDismissRequest = { explainBackground = false },
                        title = { Text("Record with screen off?") },
                        text = { Text("While a trip is running, PureSpeed will keep using your location when the screen is off or another app is open, and show a notification. It stops when you pause, reset or swipe the app away. Your route stays on this phone. This uses more battery.") },
                        confirmButton = { TextButton(onClick = { explainBackground = false; enableBackgroundRecording() }) { Text("Turn on") } },
                        dismissButton = { TextButton(onClick = { explainBackground = false }) { Text("Cancel") } }
                    )
                }
            }
        }
    }

    private fun goBack() {
        page = when (page) {
            Page.LOGS -> Page.ABOUT
            Page.TRIPS -> Page.MAP
            Page.SAVED_TRIP -> Page.TRIPS
            else -> Page.SPEEDOMETER
        }
    }

    private fun enableBackgroundRecording() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        else tracker.chooseBackgroundRecording(true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_WANTS_TRACKING, tracker.wantsTracking)
    }

    private fun openSettings() {
        val intent = if (permissionBlocked) {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        } else Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun copyDebugLogs() {
        val locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        val fine = tracker.hasFineLocationPermission()
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val gps = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val location = tracker.isDeviceLocationEnabled()
        val header = "PureSpeed diagnostic log\nDevice: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\nAndroid SDK: ${android.os.Build.VERSION.SDK_INT}\nFine permission: $fine; coarse permission: $coarse\nDevice Location enabled: $location; GPS provider enabled: $gps\nTracking: ${tracker.tracking}\n"
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("PureSpeed logs", header + "\n" + tracker.debugLogs.joinToString("\n")))
        Toast.makeText(this, "Logs copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    private fun convert(value: Float): Int = TripMath.toDisplaySpeed(value, mph)

    private fun convert(value: Float): Int = TripMath.toDisplaySpeed(value, tracker.mph)

    private fun requestTracking() {
        tracker.logEvent("START pressed")
        tracker.wantsTracking = true
        if (!tracker.hasFineLocationPermission()) {
            tracker.logEvent("Precise location permission missing; requesting permission")
            permissionRequest.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ))
        } else tracker.beginLocationUpdates()
    }

    override fun onResume() {
        super.onResume()
        tracker.refreshLocationState()
        if (tracker.hasFineLocationPermission()) permissionBlocked = false
        tracker.logEvent("Activity resumed; device Location enabled=" + tracker.locationEnabled + "; wantsTracking=" + tracker.wantsTracking)
        if (tracker.locationEnabled && tracker.wantsTracking && tracker.hasFineLocationPermission() && !tracker.tracking) {
            tracker.logEvent("Resuming requested GPS tracking after returning to app")
            tracker.beginLocationUpdates()
        }
    }

    override fun onStop() {
        // GPS only stays on out of sight when the user turned on screen-off recording.
        if (!tracker.recordingInBackground) tracker.suspendTracking()
        super.onStop()
    }

    companion object {
        const val PREFS_NAME = Tracker.PREFS_NAME
        private const val STATE_WANTS_TRACKING = "wants_tracking"
    }
}

@Composable
private fun SpeedometerScreen(
    speed: String, maxSpeed: Int, averageSpeed: Int, distance: String,
    route: List<RoutePoint>, accuracyMeters: Int?, unit: String, tracking: Boolean, gpsReady: Boolean, gpsEnabled: Boolean,
    permissionBlocked: Boolean, recordInBackground: Boolean, onToggleUnit: () -> Unit, onStartPause: () -> Unit, onReset: () -> Unit,
    onToggleBackground: () -> Unit, onOpenMap: () -> Unit, onOpenAbout: () -> Unit, onFixLocation: () -> Unit
) {
    val header: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.clickable(onClick = onOpenAbout)) {
                Text("PURE", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Text("SPEED", color = Green, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onOpenAbout, modifier = Modifier.size(52.dp)) {
                    Icon(painterResource(R.drawable.ic_info), contentDescription = "About", tint = Muted)
                }
                Box(
                    modifier = Modifier.heightIn(min = 52.dp).widthIn(min = 80.dp)
                        .clip(RoundedCornerShape(30.dp)).background(Panel).clickable(onClick = onToggleUnit),
                    contentAlignment = Alignment.Center
                ) {
                    Text(unit, color = Green, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
    val readout: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("CURRENT SPEED", color = Muted, fontSize = 14.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium)
            Text(speed, color = Color.White, fontSize = 112.sp, lineHeight = 120.sp,
                fontWeight = FontWeight.Light, textAlign = TextAlign.Center, maxLines = 1)
            Text(unit, color = Green, fontSize = 17.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            val signal = accuracyMeters?.let { "±$it m" }
            val weak = accuracyMeters == null || accuracyMeters > 20
            val message = when {
                permissionBlocked -> "PERMISSION NEEDED · TAP TO OPEN SETTINGS"
                !gpsEnabled -> "LOCATION DISABLED · TAP TO ENABLE"
                !tracking -> "LOCATION READY · PRESS START"
                gpsReady && !weak -> "SIGNAL READY · $signal"
                gpsReady -> "SPEED READY" + (signal?.let { " · $it" } ?: "")
                signal != null -> "SEARCHING · SIGNAL $signal"
                else -> "SEARCHING · TRY OPEN SKY"
            }
            val needsAction = permissionBlocked || !gpsEnabled
            Row(
                modifier = Modifier.heightIn(min = 48.dp)
                    .clickable(enabled = needsAction, onClick = onFixLocation),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("●", color = if (gpsReady) Green else Amber, fontSize = 11.sp)
                Text(message, color = if (needsAction || (gpsReady && weak)) Amber else Muted, fontSize = 13.sp)
            }
        }
    }
    val controls: @Composable (Int) -> Unit = { mapHeight ->
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard("MAX SPEED", "$maxSpeed $unit", Modifier.weight(1f))
                MetricCard("AVERAGE", "$averageSpeed $unit", Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            TripMapCard(distance, route, mapHeight.dp, onOpenMap)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onStartPause, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)) {
                Text(if (tracking) "PAUSE" else "START", fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = onReset, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("RESET TRIP", color = Muted, fontSize = 13.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Medium)
                }
                TextButton(onClick = onToggleBackground, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(
                        "SCREEN-OFF REC: " + if (recordInBackground) "ON" else "OFF",
                        color = if (recordInBackground) Green else Muted, fontSize = 13.sp, letterSpacing = 1.sp
                    )
                }
            }
        }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            if (maxWidth > maxHeight) {
                // Landscape: speed on the left, trip data and buttons on the right.
                Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        header()
                        readout()
                    }
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        controls(110)
                    }
                }
            } else {
                // Scrolls only when a small screen or large font size leaves too little room.
                val mapHeight = (maxHeight.value.toInt() - 510).coerceIn(96, 150)
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    header()
                    readout()
                    controls(mapHeight)
                }
            }
        }
    }
}

@Composable
private fun AboutScreen(onBack: () -> Unit, onOpenLogs: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    fun open(action: String, uri: String) {
        runCatching { context.startActivity(Intent(action, Uri.parse(uri))) }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back")
            }
            // Scrolls on small screens and in landscape; the credit sits at the bottom when everything fits.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.height(24.dp))
                        Box(
                            modifier = Modifier.size(88.dp).clip(RoundedCornerShape(24.dp)).background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(painterResource(R.drawable.ic_purespeed_foreground), contentDescription = null,
                                modifier = Modifier.requiredSize(124.dp))
                        }
                        Spacer(Modifier.height(22.dp))
                        Text(
                            buildAnnotatedString {
                                append("PURE")
                                withStyle(SpanStyle(color = Green, fontWeight = FontWeight.Bold)) { append("SPEED") }
                            },
                            fontSize = 24.sp, fontWeight = FontWeight.Light, letterSpacing = 7.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("Version $version", color = Muted, fontSize = 13.sp)
                        Spacer(Modifier.height(40.dp))
                        Text("No ads. Ever.", fontSize = 20.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "PureSpeed will always be free to use, without advertisements or tracking.",
                            modifier = Modifier.widthIn(max = 280.dp),
                            color = Muted, fontSize = 14.sp, lineHeight = 22.sp, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(40.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel)
                        ) {
                            AboutLink(R.drawable.ic_privacy, "Privacy policy") {
                                open(Intent.ACTION_VIEW, "https://github.com/BinoyCherian/PureSpeed/blob/main/docs/privacy-policy.md")
                            }
                            AboutDivider()
                            AboutLink(R.drawable.ic_mail, "Contact", detail = "binoy.cherian.pro@gmail.com") {
                                open(Intent.ACTION_SENDTO, "mailto:binoy.cherian.pro@gmail.com")
                            }
                            AboutDivider()
                            AboutLink(R.drawable.ic_info, "Debug logs", onClick = onOpenLogs)
                        }
                    }
                    Text(
                        "Made by Binoy Cherian\nfor a cleaner driving experience",
                        modifier = Modifier.padding(top = 24.dp, bottom = 12.dp),
                        color = Muted, fontSize = 12.sp, lineHeight = 20.sp, textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutLink(icon: Int, title: String, detail: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = Green, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (detail != null) Text(detail, color = Muted, fontSize = 12.sp)
        }
        Icon(painterResource(R.drawable.ic_open), contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun AboutDivider() {
    HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp), color = Muted.copy(alpha = 0.18f))
}

@Composable
private fun DebugLogScreen(logs: List<String>, onBack: () -> Unit, onCopy: () -> Unit, onClear: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(20.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("DEBUG LOGS", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    Text("${logs.size} entries · stored on this device", color = Muted, fontSize = 12.sp)
                }
                Text("BACK", modifier = Modifier.background(Panel, RoundedCornerShape(24.dp))
                    .clickable(onClick = onBack).padding(horizontal = 16.dp, vertical = 10.dp),
                    color = Green, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = onCopy, modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)) {
                Text("COPY LOGS", fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text("CLEAR LOGS", modifier = Modifier.align(Alignment.End).clickable(onClick = onClear).padding(8.dp),
                color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.sp)
            Spacer(Modifier.height(8.dp))
            Column(modifier = Modifier.fillMaxSize().background(Panel, RoundedCornerShape(14.dp))
                .padding(12.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (logs.isEmpty()) Text("No events recorded yet. Return to the speedometer and press START.", color = Muted, fontSize = 13.sp)
                else logs.forEach { Text(it, color = Color(0xFFD5E2D9), fontSize = 11.sp, lineHeight = 16.sp) }
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.background(Panel, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 17.dp),
        horizontalAlignment = Alignment.Start) {
        Text(label, color = Muted, fontSize = 12.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    }
}
