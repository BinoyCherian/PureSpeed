package com.binoycherian.purespeed

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.location.Location
import android.os.BatteryManager
import android.provider.Settings
import android.os.Looper
import android.os.Handler
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlin.math.roundToInt

private val Night = Color(0xFF080C0A)
private val Panel = Color(0xFF121A16)
private val Green = Color(0xFF69E6A4)
private val Muted = Color(0xFF91A198)
private val Amber = Color(0xFFE6B45C)

class MainActivity : ComponentActivity() {
    private lateinit var locationManager: LocationManager
    private lateinit var fusedLocationClient: com.google.android.gms.location.FusedLocationProviderClient
    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.locations.forEach { onLocationChanged(it) }
        }
    }
    private var speedMps by mutableStateOf(0f)
    private var maxSpeedMps by mutableStateOf(0f)
    private var averageMps by mutableStateOf(0f)
    private var distanceMeters by mutableStateOf(0f)
    private var accuracyMeters by mutableStateOf<Float?>(null)
    private var freshGpsFix by mutableStateOf(false)
    private var locationEnabled by mutableStateOf(false)
    private var tracking by mutableStateOf(false)
    private var mph by mutableStateOf(false)
    private var showLogs by mutableStateOf(false)
    private var showAbout by mutableStateOf(false)
    private var speedKnown by mutableStateOf(false)
    private var keepAwake by mutableStateOf(false)
    private var permissionBlocked by mutableStateOf(false)
    private var confirmReset by mutableStateOf(false)
    private var lastPositionFixNanos: Long? = null
    private var lastMovementNanos = 0L
    private var lastSaveNanos = 0L
    private val maxConfirmation = MaxSpeedConfirmation()
    private var lastLocation: Location? = null
    private var totalActiveSeconds = 0.0
    private var activeSessionStartedNanos: Long? = null
    private var wantsTracking = false
    private var locationCount = 0
    private var lastSpeedFixNanos: Long? = null
    private val speedStaleHandler = Handler(Looper.getMainLooper())
    private val speedStaleCheck = object : Runnable {
        override fun run() {
            if (!tracking) return
            val now = SystemClock.elapsedRealtimeNanos()
            locationEnabled = isDeviceLocationEnabled()
            val speedAge = lastSpeedFixNanos?.let { (now - it) / 1_000_000_000.0 }
            if (!locationEnabled || (speedAge != null && !TripMath.isFreshSpeedFix(speedAge))) {
                if (speedKnown) logEvent("Speed cleared because there is no recent reliable update")
                speedMps = 0f
                speedKnown = false
                lastSpeedFixNanos = null
            }
            val positionAge = lastPositionFixNanos?.let { (now - it) / 1_000_000_000.0 }
            if (!locationEnabled || (!speedKnown && (positionAge == null || positionAge > 5.0))) freshGpsFix = false
            updateAverage(now)
            updateKeepAwake(now)
            // Save while driving so a crash or flat battery loses only a few seconds of the trip.
            if (now - lastSaveNanos >= SAVE_INTERVAL_NANOS) {
                saveTrip()
                lastSaveNanos = now
            }
            speedStaleHandler.postDelayed(this, 1_000L)
        }
    }
    private val debugLogs = mutableStateListOf<String>()

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        logEvent("Permission result: fine=${grants[Manifest.permission.ACCESS_FINE_LOCATION]}, coarse=${grants[Manifest.permission.ACCESS_COARSE_LOCATION]}")
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            beginLocationUpdates()
        } else {
            wantsTracking = false
            permissionBlocked = !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
            logEvent("ERROR: Precise location permission is required for GPS speed tracking")
            Toast.makeText(this, "Allow precise location to use PureSpeed", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        restoreTrip()
        // Android recreates the screen for changes such as dark mode or font size; onResume then continues the trip.
        wantsTracking = savedInstanceState?.getBoolean(STATE_WANTS_TRACKING) ?: false
        logEvent("App started; device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}; Android SDK=${android.os.Build.VERSION.SDK_INT}")
        logEvent("Location permission: fine=${checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED}, coarse=${checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED}")
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Night, surface = Panel, primary = Green,
                onBackground = Color(0xFFF2F7F4), onSurface = Color(0xFFF2F7F4)
            )) {
                // A car-mounted speedometer must not time out: onStop would end the trip.
                val view = LocalView.current
                DisposableEffect(view, tracking, keepAwake) {
                    view.keepScreenOn = tracking && keepAwake
                    onDispose { view.keepScreenOn = false }
                }
                BackHandler(enabled = showLogs || showAbout) {
                    if (showLogs) showLogs = false else showAbout = false
                }
                if (showLogs) {
                    DebugLogScreen(
                        logs = debugLogs,
                        onBack = { showLogs = false },
                        onCopy = { copyDebugLogs() },
                        onClear = { debugLogs.clear(); logEvent("Log cleared by user") }
                    )
                } else if (showAbout) {
                    AboutScreen(onBack = { showAbout = false }, onOpenLogs = { showLogs = true })
                } else {
                    SpeedometerScreen(
                        speed = if (tracking && !speedKnown) "--" else convert(speedMps).toString(),
                        maxSpeed = convert(maxSpeedMps),
                        averageSpeed = convert(averageMps),
                        distance = TripMath.formatDistance(distanceMeters, mph, Locale.getDefault()),
                        accuracyMeters = accuracyMeters?.roundToInt(),
                        unit = if (mph) "MPH" else "KM/H",
                        tracking = tracking,
                        gpsReady = freshGpsFix,
                        gpsEnabled = locationEnabled,
                        permissionBlocked = permissionBlocked,
                        onToggleUnit = { mph = !mph; saveTrip() },
                        onStartPause = { if (tracking) pauseTracking() else requestTracking() },
                        onReset = {
                            if (distanceMeters > 0f || maxSpeedMps > 0f) confirmReset = true else resetTrip()
                        },
                        onOpenAbout = { showAbout = true },
                        onFixLocation = { openSettings() }
                    )
                }
                if (confirmReset) {
                    AlertDialog(
                        onDismissRequest = { confirmReset = false },
                        title = { Text("Reset trip?") },
                        text = { Text("Distance, maximum and average speed will be cleared.") },
                        confirmButton = { TextButton(onClick = { confirmReset = false; resetTrip() }) { Text("Reset") } },
                        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } }
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_WANTS_TRACKING, wantsTracking)
    }

    private fun openSettings() {
        val intent = if (permissionBlocked) {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        } else Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun preferences() = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

    private fun restoreTrip() {
        val stored = preferences()
        maxSpeedMps = stored.getFloat(KEY_MAX_SPEED, 0f)
        averageMps = stored.getFloat(KEY_AVERAGE, 0f)
        distanceMeters = stored.getFloat(KEY_DISTANCE, 0f)
        totalActiveSeconds = stored.getFloat(KEY_ACTIVE_SECONDS, 0f).toDouble()
        mph = stored.getBoolean(KEY_MPH, false)
    }

    private fun saveTrip() {
        preferences().edit()
            .putFloat(KEY_MAX_SPEED, maxSpeedMps)
            .putFloat(KEY_AVERAGE, averageMps)
            .putFloat(KEY_DISTANCE, distanceMeters)
            .putFloat(KEY_ACTIVE_SECONDS, activeSeconds(SystemClock.elapsedRealtimeNanos()).toFloat())
            .putBoolean(KEY_MPH, mph)
            .apply()
    }

    private fun activeSeconds(now: Long): Double =
        totalActiveSeconds + (activeSessionStartedNanos?.let { (now - it) / 1_000_000_000.0 } ?: 0.0)

    private fun updateAverage(now: Long) {
        averageMps = TripMath.averageSpeedMetersPerSecond(distanceMeters, activeSeconds(now))
    }

    private fun updateKeepAwake(now: Long) {
        val charging = (getSystemService(BATTERY_SERVICE) as BatteryManager).isCharging
        keepAwake = tracking && TripMath.shouldKeepScreenOn((now - lastMovementNanos) / 1_000_000_000.0, charging)
    }

    private fun logEvent(message: String) {
        val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        debugLogs.add("[$timestamp] $message")
        while (debugLogs.size > 400) debugLogs.removeAt(0)
    }

    private fun copyDebugLogs() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val gps = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val location = isDeviceLocationEnabled()
        val header = "PureSpeed diagnostic log\nDevice: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\nAndroid SDK: ${android.os.Build.VERSION.SDK_INT}\nFine permission: $fine; coarse permission: $coarse\nDevice Location enabled: $location; GPS provider enabled: $gps\nTracking: $tracking\n"
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("PureSpeed logs", header + "\n" + debugLogs.joinToString("\n")))
        Toast.makeText(this, "Logs copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    private fun convert(value: Float): Int = TripMath.toDisplaySpeed(value, mph)

    private fun hasFineLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** LocationManager.isLocationEnabled was added in API 28; support our API 26 minimum. */
    private fun isDeviceLocationEnabled(): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 28) return locationManager.isLocationEnabled
        return runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
    }

    private fun requestTracking() {
        logEvent("START pressed")
        wantsTracking = true
        if (!hasFineLocationPermission()) {
            logEvent("Precise location permission missing; requesting permission")
            permissionRequest.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ))
        } else beginLocationUpdates()
    }

    /** Cached fused position is for immediate UI context only, never a trip anchor. */
    private fun showRecentFusedLocation() {
        fusedLocationClient.lastLocation.addOnSuccessListener { cached ->
            if (!tracking || locationCount > 0 || freshGpsFix || cached == null) return@addOnSuccessListener
            val age = (SystemClock.elapsedRealtimeNanos() - cached.elapsedRealtimeNanos) / 1_000_000_000.0
            val accuracy = cached.takeIf { it.hasAccuracy() }?.accuracy
            if (age.isFinite() && age in 0.0..30.0 && accuracy != null && accuracy.isFinite() && accuracy in 0f..100f) {
                accuracyMeters = accuracy
                logEvent("Fused cached position for display only: accuracy=" + String.format(Locale.US, "%.1f m", accuracy) + "; age=" + String.format(Locale.US, "%.1f s", age))
            }
        }.addOnFailureListener { logEvent("Fused cached position unavailable: " + it.javaClass.simpleName) }
    }

    private fun beginLocationUpdates() {
        try {
            val fine = hasFineLocationPermission()
            val gpsEnabled = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
            val deviceLocationEnabled = isDeviceLocationEnabled()
            locationEnabled = deviceLocationEnabled
            logEvent("Starting fused updates; finePermission=" + fine + "; deviceLocationEnabled=" + deviceLocationEnabled + "; GPS provider enabled=" + gpsEnabled)
            if (!fine || !deviceLocationEnabled) {
                tracking = false
                wantsTracking = false
                activeSessionStartedNanos = null
                accuracyMeters = null
                speedMps = 0f
                lastLocation = null
                logEvent(if (!fine) "Precise location permission is required" else "Android Location setting is off")
                Toast.makeText(this, if (!fine) "Allow precise location to use PureSpeed" else "Turn on Location to use PureSpeed", Toast.LENGTH_LONG).show()
                return
            }
            if (tracking) fusedLocationClient.removeLocationUpdates(locationCallback)
            speedStaleHandler.removeCallbacks(speedStaleCheck)
            tracking = true
            permissionBlocked = false
            speedKnown = false
            lastPositionFixNanos = null
            maxConfirmation.reset()
            lastMovementNanos = SystemClock.elapsedRealtimeNanos()
            updateKeepAwake(lastMovementNanos)
            activeSessionStartedNanos = null
            lastLocation = null
            lastSpeedFixNanos = null
            freshGpsFix = false
            speedMps = 0f
            accuracyMeters = null
            locationCount = 0
            showRecentFusedLocation()
            fusedLocationClient.locationAvailability.addOnSuccessListener {
                logEvent("Fused location availability: " + it.isLocationAvailable)
            }.addOnFailureListener { logEvent("Fused availability check failed: " + it.javaClass.simpleName) }
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L)
                .setMinUpdateIntervalMillis(500L)
                .setWaitForAccurateLocation(false)
                .setMaxUpdateDelayMillis(0L)
                .build()
            fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
                .addOnFailureListener {
                    logEvent("ERROR requesting fused updates: " + it.javaClass.simpleName + ": " + it.message)
                    tracking = false
                    wantsTracking = false
                    activeSessionStartedNanos = null
                    speedStaleHandler.removeCallbacks(speedStaleCheck)
                }
            speedStaleHandler.postDelayed(speedStaleCheck, 1_000L)
            logEvent("High-accuracy fused request registered; early fixes enabled")
        } catch (e: SecurityException) {
            tracking = false
            wantsTracking = false
            activeSessionStartedNanos = null
            speedStaleHandler.removeCallbacks(speedStaleCheck)
            logEvent("ERROR registering fused updates: SecurityException: " + e.message)
            Toast.makeText(this, "Location access is required to track speed", Toast.LENGTH_LONG).show()
        } catch (e: IllegalArgumentException) {
            tracking = false
            wantsTracking = false
            activeSessionStartedNanos = null
            speedStaleHandler.removeCallbacks(speedStaleCheck)
            logEvent("ERROR registering fused updates: IllegalArgumentException: " + e.message)
        }
    }

    private fun pauseTracking() {
        logEvent("PAUSE pressed")
        tracking = false
        wantsTracking = false
        speedStaleHandler.removeCallbacks(speedStaleCheck)
        lastSpeedFixNanos = null
        freshGpsFix = false
        activeSessionStartedNanos?.let { start -> totalActiveSeconds += (SystemClock.elapsedRealtimeNanos() - start) / 1e9 }
        activeSessionStartedNanos = null
        keepAwake = false
        speedKnown = false
        averageMps = TripMath.averageSpeedMetersPerSecond(distanceMeters, totalActiveSeconds)
        if (::fusedLocationClient.isInitialized) runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
        lastLocation = null
        speedMps = 0f
        saveTrip()
    }

    private fun resetTrip() {
        logEvent("RESET pressed")
        pauseTracking()
        maxSpeedMps = 0f
        averageMps = 0f
        distanceMeters = 0f
        accuracyMeters = null
        totalActiveSeconds = 0.0
        activeSessionStartedNanos = null
        saveTrip()
    }

    private fun confirmMaxSpeed(metersPerSecond: Float, nowNanos: Long) {
        maxConfirmation.add(metersPerSecond, nowNanos / 1_000_000_000.0)?.let { maxSpeedMps = maxOf(maxSpeedMps, it) }
    }

    private fun onLocationChanged(location: Location) {
        if (!tracking) return
        locationCount++
        val now = SystemClock.elapsedRealtimeNanos()
        val age = (now - location.elapsedRealtimeNanos) / 1_000_000_000.0
        val horizontalAccuracy = location.accuracy.takeIf { location.hasAccuracy() }
        val speedAccuracy = if (android.os.Build.VERSION.SDK_INT >= 26 && location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else null

        // A weak horizontal position does not invalidate an independently accurate speed reading.
        val candidateSpeed = if (location.hasSpeed()) TripMath.validSpeedMetersPerSecond(location.speed) else null
        val previousSpeedAge = lastSpeedFixNanos?.let { (now - it) / 1_000_000_000.0 }
        val providerSpeed = candidateSpeed?.takeIf {
            TripMath.isFreshSpeedFix(age) && TripMath.isReliableSpeed(
                it, speedAccuracy, speedMps.takeIf { lastSpeedFixNanos != null }, previousSpeedAge
            )
        }
        if (providerSpeed != null) {
            speedMps = TripMath.suppressStandstillNoise(providerSpeed)
            speedKnown = true
            lastSpeedFixNanos = now
            freshGpsFix = true
            if (speedMps >= TripMath.MOVING_SPEED_MPS) lastMovementNanos = now
            when {
                TripMath.canSetMaxSpeed(speedAccuracy) -> {
                    maxSpeedMps = maxOf(maxSpeedMps, speedMps)
                    maxConfirmation.reset()
                }
                speedAccuracy == null -> confirmMaxSpeed(speedMps, now)
                else -> maxConfirmation.reset()
            }
            if (activeSessionStartedNanos == null) {
                activeSessionStartedNanos = now
                logEvent("Trip timer started on first reliable speed fix")
            }
        }

        // A rejected reading breaks the run, and positions must not stand in for it.
        if (candidateSpeed != null && providerSpeed == null) maxConfirmation.reset()

        if (TripMath.isUsablePositionFix(horizontalAccuracy, age)) {
            accuracyMeters = horizontalAccuracy
            freshGpsFix = true
            lastPositionFixNanos = now
            if (activeSessionStartedNanos == null) {
                activeSessionStartedNanos = now
                logEvent("Trip timer started on first accurate position fix")
            }
            val previous = lastLocation
            if (previous == null) {
                lastLocation = location
            } else {
                val seconds = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1_000_000_000.0
                val metres = previous.distanceTo(location)
                val previousAccuracy = previous.takeIf { it.hasAccuracy() }?.accuracy
                val decision = TripMath.evaluateDistanceSegment(seconds, metres, previousAccuracy, horizontalAccuracy)
                if (decision == SegmentDecision.COUNT) {
                    distanceMeters += metres
                    lastMovementNanos = now
                    updateAverage(now)
                    if (providerSpeed == null && seconds > 0.0) {
                        val derived = (metres / seconds).toFloat().coerceAtLeast(0f)
                        if (TripMath.isReliableSpeed(derived, null, speedMps.takeIf { lastSpeedFixNanos != null }, previousSpeedAge)) {
                            speedMps = TripMath.suppressStandstillNoise(derived)
                            speedKnown = true
                            lastSpeedFixNanos = now
                            if (candidateSpeed == null && TripMath.canDerivedSpeedSetMax(previousAccuracy, horizontalAccuracy)) {
                                confirmMaxSpeed(speedMps, now)
                            } else maxConfirmation.reset()
                        }
                    }
                }
                if (decision == SegmentDecision.RESET_ANCHOR) maxConfirmation.reset()
                if (decision != SegmentDecision.KEEP_ANCHOR) lastLocation = location
            }
        } else {
            // Weak/stale positions are never used for distance or as a future distance anchor.
            accuracyMeters = horizontalAccuracy
            lastLocation = null
            maxConfirmation.reset()
            if (providerSpeed == null && lastSpeedFixNanos == null) freshGpsFix = false
        }

        if (locationCount == 1 || locationCount % 10 == 0) {
            logEvent("Location diagnostics: age=" + String.format(Locale.US, "%.2f s", age) +
                "; horizontalAccuracy=" + (horizontalAccuracy?.let { String.format(Locale.US, "%.1f m", it) } ?: "not provided") +
                "; speed=" + (candidateSpeed?.let { String.format(Locale.US, "%.2f m/s", it) } ?: "not provided") +
                "; speedAccuracy=" + (speedAccuracy?.let { String.format(Locale.US, "%.2f m/s", it) } ?: "not provided") +
                "; speedAccepted=" + (providerSpeed != null) +
                "; positionAccepted=" + TripMath.isUsablePositionFix(horizontalAccuracy, age))
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::locationManager.isInitialized) return
        val deviceLocationEnabled = isDeviceLocationEnabled()
        val gpsEnabled = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        locationEnabled = deviceLocationEnabled
        if (hasFineLocationPermission()) permissionBlocked = false
        logEvent("Activity resumed; device Location enabled=" + deviceLocationEnabled + "; GPS provider enabled=" + gpsEnabled + "; wantsTracking=" + wantsTracking)
        if (deviceLocationEnabled && wantsTracking && hasFineLocationPermission() && !tracking) {
            logEvent("Resuming requested GPS tracking after returning to app")
            beginLocationUpdates()
        }
    }

    override fun onStop() {
        // PureSpeed is foreground-only: never keep GPS registered after the UI is no longer visible.
        speedStaleHandler.removeCallbacks(speedStaleCheck)
        lastSpeedFixNanos = null
        if (::locationManager.isInitialized) {
            if (tracking) {
                logEvent("App backgrounded; tracking stopped for privacy/battery")
            }
            // wantsTracking is kept so that onResume can continue the trip.
            tracking = false
            keepAwake = false
            speedKnown = false
            activeSessionStartedNanos?.let { start ->
                totalActiveSeconds += (SystemClock.elapsedRealtimeNanos() - start) / 1e9
            }
            activeSessionStartedNanos = null
            speedMps = 0f
            freshGpsFix = false
            lastLocation = null
            // Unregister even if our local tracking flag is already false, to guard against stale callbacks.
            runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
            updateAverage(SystemClock.elapsedRealtimeNanos())
            saveTrip()
        }
        super.onStop()
    }

    override fun onDestroy() {
        speedStaleHandler.removeCallbacks(speedStaleCheck)
        if (::fusedLocationClient.isInitialized) runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
        super.onDestroy()
    }

    companion object {
        const val PREFS_NAME = "trip"
        private const val SAVE_INTERVAL_NANOS = 5_000_000_000L
        private const val KEY_MAX_SPEED = "trip_max_speed"
        private const val KEY_AVERAGE = "trip_average"
        private const val KEY_DISTANCE = "trip_distance"
        private const val KEY_ACTIVE_SECONDS = "trip_active_seconds"
        private const val KEY_MPH = "speed_unit_mph"
        private const val STATE_WANTS_TRACKING = "wants_tracking"
    }
}

@Composable
private fun SpeedometerScreen(
    speed: String, maxSpeed: Int, averageSpeed: Int, distance: String,
    accuracyMeters: Int?, unit: String, tracking: Boolean, gpsReady: Boolean, gpsEnabled: Boolean,
    permissionBlocked: Boolean, onToggleUnit: () -> Unit, onStartPause: () -> Unit, onReset: () -> Unit,
    onOpenAbout: () -> Unit, onFixLocation: () -> Unit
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
    val controls: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard("MAX SPEED", "$maxSpeed $unit", Modifier.weight(1f))
                MetricCard("AVERAGE", "$averageSpeed $unit", Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            MetricCard("TRIP DISTANCE", distance, Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            Button(onClick = onStartPause, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)) {
                Text(if (tracking) "PAUSE" else "START", fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onReset, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("RESET TRIP", color = Muted, fontSize = 14.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Medium)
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
                        controls()
                    }
                }
            } else {
                // Scrolls only when a small screen or large font size leaves too little room.
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    header()
                    readout()
                    controls()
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
