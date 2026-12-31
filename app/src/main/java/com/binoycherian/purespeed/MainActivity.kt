package com.binoycherian.purespeed

import android.content.res.Configuration
import android.content.Context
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/** Text on [Night] and [Panel]. */
internal val Ink get() = if (Appearance.dark) Color.White else Color(0xFF101814)
internal val Night get() = if (Appearance.dark) Color(0xFF080C0A) else Color(0xFFF3F6F4)
internal val Panel get() = if (Appearance.dark) Color(0xFF121A16) else Color(0xFFFFFFFF)
internal val Green get() = if (Appearance.dark) Color(0xFF69E6A4) else Color(0xFF0B7044)
internal val Muted get() = if (Appearance.dark) Color(0xFF91A198) else Color(0xFF4F5E56)
internal val Amber get() = if (Appearance.dark) Color(0xFFE6B45C) else Color(0xFF855500)

private enum class Page { SPEEDOMETER, SETTINGS, ABOUT, LOGS, MAP, TRIPS, SAVED_TRIP }

class MainActivity : ComponentActivity() {
    private lateinit var tracker: Tracker
    private var page by mutableStateOf(Page.SPEEDOMETER)
    private var openedTrip by mutableStateOf<SavedTrip?>(null)
    private var permissionBlocked by mutableStateOf(false)
    private var aboutFromSettings = false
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
            Toast.makeText(this, R.string.need_precise, Toast.LENGTH_LONG).show()
        }
    }

    // Recording still works if notifications are refused; Android then hides the notification.
    private val notificationRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { tracker.chooseBackgroundRecording(true) }

    override fun attachBaseContext(base: Context) {
        Appearance.load(base)
        super.attachBaseContext(AppLanguage.wrap(base))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Before Android 13, a rotation puts dates and numbers back to the phone's language.
        AppLanguage.wrap(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tracker = Tracker.get(this)
        tracker.restore()
        savedInstanceState?.getString(STATE_PAGE)?.let { saved ->
            // Only pages that need nothing else to be shown again.
            page = Page.entries.firstOrNull { it.name == saved && it != Page.SAVED_TRIP } ?: Page.SPEEDOMETER
            aboutFromSettings = savedInstanceState.getBoolean(STATE_ABOUT_FROM_SETTINGS)
        }
        // Android may end the app in the background; onResume then continues the trip.
        if (!tracker.tracking) tracker.wantsTracking = savedInstanceState?.getBoolean(STATE_WANTS_TRACKING) ?: false
        tracker.logEvent("App started; device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}; Android SDK=${android.os.Build.VERSION.SDK_INT}")
        tracker.logEvent("Location permission: fine=${tracker.hasFineLocationPermission()}, coarse=${checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED}")
        Appearance.applyTo(this)
        setContent {
            MaterialTheme(colorScheme = (if (Appearance.dark) darkColorScheme() else lightColorScheme()).copy(
                background = Night, surface = Panel, primary = Green,
                onBackground = Ink, onSurface = Ink
            )) {
                TermsGate {
                    // Keeps a car-mounted speedometer visible while moving or charging.
                    val view = LocalView.current
                    DisposableEffect(view, tracker.tracking, tracker.keepAwake) {
                        view.keepScreenOn = tracker.tracking && tracker.keepAwake
                        onDispose { view.keepScreenOn = false }
                    }
                    val stopped = tracker.finished
                    BackHandler(enabled = stopped != null || page != Page.SPEEDOMETER) {
                        if (stopped != null) closeSummary() else goBack()
                    }
                    val distance = TripMath.formatDistance(tracker.distanceMeters, tracker.mph, Locale.getDefault())
                    val unit = if (tracker.mph) "MPH" else "KM/H"
                    // A stopped trip's summary covers whichever page was open.
                    if (stopped != null) TripSavedScreen(
                        store = tracker.store,
                        trip = stopped,
                        mph = tracker.mph,
                        onDone = { closeSummary() },
                        onContinue = {
                            tracker.continueTrip()
                            page = Page.SPEEDOMETER
                            requestTracking()
                        }
                    ) else when (page) {
                        Page.LOGS -> DebugLogScreen(
                            logs = tracker.debugLogs,
                            onBack = { goBack() },
                            onCopy = { copyDebugLogs() },
                            onClear = { tracker.debugLogs.clear(); tracker.logEvent("Log cleared by user") }
                        )
                        Page.ABOUT -> AboutScreen(onBack = { goBack() }, onOpenLogs = { page = Page.LOGS })
                        Page.SETTINGS -> SettingsScreen(
                            recordInBackground = tracker.recordInBackground,
                            onToggleBackground = {
                                if (tracker.recordInBackground) tracker.chooseBackgroundRecording(false)
                                else explainBackground = true
                            },
                            onOpenAbout = { aboutFromSettings = true; page = Page.ABOUT },
                            onBack = { goBack() }
                        )
                        Page.MAP -> TripMapScreen(
                            title = stringResource(R.string.this_trip),
                            points = tracker.route,
                            distance = distance,
                            activeTime = formatDuration(tracker.activeSeconds()),
                            maxSpeed = "${convert(tracker.maxSpeedMps)} $unit",
                            unit = unit,
                            liveSpeed = if (tracker.tracking && !tracker.speedKnown) "--" else convert(tracker.speedMps).toString(),
                            tracking = tracker.tracking,
                            onBack = { goBack() },
                            onToggleTracking = { if (tracker.tracking) tracker.finishTrip() else requestTracking() }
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
                            hasTrip = tracker.hasTrip,
                            activeTime = formatDuration(tracker.activeSeconds()),
                            gpsReady = tracker.freshGpsFix,
                            gpsEnabled = tracker.locationEnabled,
                            permissionBlocked = permissionBlocked,
                            onToggleUnit = { tracker.toggleUnit() },
                            onStart = { requestTracking() },
                            onStop = { tracker.finishTrip() },
                            onOpenMap = { page = Page.MAP },
                            onOpenTrips = { page = Page.TRIPS },
                            onOpenSettings = { page = Page.SETTINGS },
                            onOpenAbout = { aboutFromSettings = false; page = Page.ABOUT },
                            onFixLocation = { openSettings() }
                        )
                    }
                    if (explainBackground) {
                        AlertDialog(
                            onDismissRequest = { explainBackground = false },
                            title = { Text(stringResource(R.string.record_off_title)) },
                            text = { Text(stringResource(R.string.record_off_body)) },
                            confirmButton = { TextButton(onClick = { explainBackground = false; enableBackgroundRecording() }) { Text(stringResource(R.string.turn_on)) } },
                            dismissButton = { TextButton(onClick = { explainBackground = false }) { Text(stringResource(R.string.cancel)) } }
                        )
                    }
                }
            }
        }
    }

    private fun closeSummary() {
        tracker.dismissFinished()
        page = Page.SPEEDOMETER
    }

    private fun goBack() {
        page = when (page) {
            Page.LOGS -> Page.ABOUT
            Page.ABOUT -> if (aboutFromSettings) Page.SETTINGS else Page.SPEEDOMETER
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
        outState.putString(STATE_PAGE, page.name)
        outState.putBoolean(STATE_ABOUT_FROM_SETTINGS, aboutFromSettings)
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
        Toast.makeText(this, R.string.logs_copied, Toast.LENGTH_SHORT).show()
    }

    private fun convert(value: Float): Int = TripMath.toDisplaySpeed(value, tracker.mph)

    private fun requestTracking() {
        tracker.logEvent("START pressed")
        tracker.markStarted()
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
        tracker.stopIfLeftIdle()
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
        private const val STATE_PAGE = "page"
        private const val STATE_ABOUT_FROM_SETTINGS = "about_from_settings"
    }
}

@Composable
private fun SpeedometerScreen(
    speed: String, maxSpeed: Int, averageSpeed: Int, distance: String,
    route: List<RoutePoint>, accuracyMeters: Int?, unit: String, tracking: Boolean, hasTrip: Boolean,
    activeTime: String, gpsReady: Boolean, gpsEnabled: Boolean, permissionBlocked: Boolean,
    onToggleUnit: () -> Unit, onStart: () -> Unit, onStop: () -> Unit, onOpenMap: () -> Unit, onOpenTrips: () -> Unit, onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit, onFixLocation: () -> Unit
) {
    val header: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val about = stringResource(R.string.about)
            Column(modifier = Modifier.clickable(onClick = onOpenAbout).semantics { contentDescription = about }) {
                Text("PURE", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("SPEED", color = Green, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Nothing to browse or change while driving.
                if (tracking) Text(stringResource(R.string.recording, activeTime), color = Green, fontSize = 13.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
                else {
                TextButton(onClick = onOpenTrips, modifier = Modifier.heightIn(min = 48.dp).background(Panel, RoundedCornerShape(24.dp))) {
                    Text(stringResource(R.string.trips), color = Ink)
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp).background(Panel, CircleShape)) {
                    Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings))
                }
                }
                Box(
                    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 64.dp)
                        .clip(RoundedCornerShape(30.dp)).background(Panel).clickable(onClick = onToggleUnit),
                    contentAlignment = Alignment.Center
                ) {
                    Text(unit, color = Green, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
    val readout: @Composable (Dp) -> Unit = { digits ->
        // Sized from the screen, not the font setting, so three digits always fit.
        val digitSize = with(LocalDensity.current) { digits.toSp() }
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(speed, color = Ink, fontSize = digitSize, lineHeight = digitSize,
                fontWeight = FontWeight.Light, textAlign = TextAlign.Center, maxLines = 1)
            Text(unit, color = Green, fontSize = 18.sp, letterSpacing = 4.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            val signal = accuracyMeters?.let { "±$it m" }
            val weak = accuracyMeters == null || accuracyMeters > 20
            val message = when {
                permissionBlocked -> stringResource(R.string.status_permission)
                !gpsEnabled -> stringResource(R.string.status_location_off)
                !tracking && hasTrip -> stringResource(R.string.status_unfinished)
                !tracking -> stringResource(R.string.status_ready)
                gpsReady && !weak -> stringResource(R.string.status_signal_ready, signal.orEmpty())
                gpsReady -> stringResource(R.string.status_speed_ready) + (signal?.let { " · $it" } ?: "")
                signal != null -> stringResource(R.string.status_searching_signal, signal)
                else -> stringResource(R.string.status_searching)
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
    val controls: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tracking || hasTrip) {
                Row(modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(vertical = 14.dp)) {
                    Stat(stringResource(R.string.distance), distance, Modifier.weight(1f))
                    Stat(stringResource(R.string.max), maxSpeed.toString(), Modifier.weight(1f))
                    Stat(stringResource(R.string.average), averageSpeed.toString(), Modifier.weight(1f))
                }
                val openMap = stringResource(R.string.open_map)
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
                        .clickable(onClick = onOpenMap).semantics { contentDescription = openMap }
                        .heightIn(min = 60.dp).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RouteSketch(remember(route.size) { RouteFormats.thin(route.toList(), 120) }, Modifier.size(90.dp, 44.dp))
                    Text(stringResource(R.string.view_route), color = Green, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (tracking) StopButton(onStop, Modifier.fillMaxWidth().heightIn(min = 88.dp))
            else {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)) {
                    Text(stringResource(if (hasTrip) R.string.continue_button else R.string.start),
                        fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                }
                // Only for a trip left open, for example after the app was closed mid-drive.
                if (hasTrip) OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                    shape = RoundedCornerShape(18.dp)) { Text(stringResource(R.string.stop_and_save), fontSize = 16.sp) }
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
                val digits = minOf(maxHeight * 0.55f, maxWidth * 0.26f)
                Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        readout(digits)
                    }
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        header()
                        controls()
                    }
                }
            } else {
                // Scrolls only when a small screen or large font size leaves too little room.
                val digits = minOf(maxHeight * 0.21f, maxWidth * 0.48f)
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    header()
                    readout(digits)
                    controls()
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Text(value, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsScreen(
    recordInBackground: Boolean, onToggleBackground: () -> Unit, onOpenAbout: () -> Unit, onBack: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                    Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                }
                Text(stringResource(R.string.settings_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
                    .toggleable(value = recordInBackground, role = Role.Switch, onValueChange = { onToggleBackground() })
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.keep_recording), fontSize = 15.sp)
                    Text(stringResource(R.string.keep_recording_detail), color = Muted, fontSize = 12.sp)
                }
                Switch(checked = recordInBackground, onCheckedChange = null)
            }
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)) {
                AboutLink(R.drawable.ic_info, stringResource(R.string.about_privacy), onClick = onOpenAbout)
            }
        }
    }
}

@Composable
private fun AboutScreen(onBack: () -> Unit, onOpenLogs: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    var choosingLanguage by rememberSaveable { mutableStateOf(false) }
    val language = AppLanguage.current(context)
    if (choosingLanguage) LanguageDialog(
        current = language,
        onChoose = { tag ->
            choosingLanguage = false
            context.findActivity()?.let { AppLanguage.choose(it, tag) }
        },
        onDismiss = { choosingLanguage = false }
    )
    var readingTerms by rememberSaveable { mutableStateOf(false) }
    if (readingTerms) {
        TermsScreen(onBack = { readingTerms = false })
        return
    }
    fun open(action: String, uri: String) {
        runCatching { context.startActivity(Intent(action, Uri.parse(uri))) }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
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
                        Text(stringResource(R.string.version, version.orEmpty()), color = Muted, fontSize = 13.sp)
                        Spacer(Modifier.height(40.dp))
                        Text(stringResource(R.string.no_ads), fontSize = 20.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.no_ads_detail),
                            modifier = Modifier.widthIn(max = 280.dp),
                            color = Muted, fontSize = 14.sp, lineHeight = 22.sp, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(40.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel)
                        ) {
                            DarkModeRow()
                            AboutDivider()
                            AboutLink(R.drawable.ic_language, stringResource(R.string.language),
                                detail = language?.let { languageName(it) } ?: stringResource(R.string.system_default),
                                external = false) { choosingLanguage = true }
                            AboutDivider()
                            AboutLink(R.drawable.ic_info, stringResource(R.string.terms_of_use), external = false) { readingTerms = true }
                            AboutDivider()
                            AboutLink(R.drawable.ic_privacy, stringResource(R.string.privacy_policy)) {
                                open(Intent.ACTION_VIEW, "https://github.com/BinoyCherian/privacy-policies/blob/main/purespeed/privacy-policy.md")
                            }
                            AboutDivider()
                            AboutLink(R.drawable.ic_mail, stringResource(R.string.contact), detail = "binoy.cherian.pro@gmail.com") {
                                open(Intent.ACTION_SENDTO, "mailto:binoy.cherian.pro@gmail.com")
                            }
                            AboutDivider()
                            AboutLink(R.drawable.ic_info, stringResource(R.string.debug_logs), onClick = onOpenLogs)
                        }
                    }
                    Text(
                        stringResource(R.string.made_by),
                        modifier = Modifier.padding(top = 24.dp, bottom = 12.dp),
                        color = Muted, fontSize = 12.sp, lineHeight = 20.sp, textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun DarkModeRow() {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = Appearance.dark, role = Role.Switch) { on ->
                context.findActivity()?.let { Appearance.choose(it, on) }
            }
            .heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(painterResource(R.drawable.ic_theme), contentDescription = null, tint = Green, modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.dark_mode), fontSize = 15.sp, modifier = Modifier.weight(1f))
        Switch(checked = Appearance.dark, onCheckedChange = null)
    }
}

@Composable
private fun AboutLink(icon: Int, title: String, detail: String? = null, external: Boolean = true, onClick: () -> Unit) {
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
        if (external) Icon(painterResource(R.drawable.ic_open), contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp))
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
                    Text(stringResource(R.string.debug_logs_title), color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    Text(pluralStringResource(R.plurals.log_entries, logs.size, logs.size), color = Muted, fontSize = 12.sp)
                }
                Text(stringResource(R.string.back_button), modifier = Modifier.background(Panel, RoundedCornerShape(24.dp))
                    .clickable(onClick = onBack).padding(horizontal = 16.dp, vertical = 10.dp),
                    color = Green, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = onCopy, modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)) {
                Text(stringResource(R.string.copy_logs), fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.clear_logs), modifier = Modifier.align(Alignment.End).clickable(onClick = onClear).padding(8.dp),
                color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.sp)
            Spacer(Modifier.height(8.dp))
            Column(modifier = Modifier.fillMaxSize().background(Panel, RoundedCornerShape(14.dp))
                .padding(12.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (logs.isEmpty()) Text(stringResource(R.string.no_events), color = Muted, fontSize = 13.sp)
                else logs.forEach { Text(it, color = Ink, fontSize = 11.sp, lineHeight = 16.sp) }
            }
        }
    }
}
