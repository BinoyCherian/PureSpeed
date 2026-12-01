package com.binoycherian.purespeed

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalUriHandler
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
    private var gpsProviderEnabled by mutableStateOf(false)
    private var tracking by mutableStateOf(false)
    private var mph by mutableStateOf(false)
    private var showLogs by mutableStateOf(false)
    private var showAbout by mutableStateOf(false)
    private var lastLocation: Location? = null
    private var totalActiveSeconds = 0.0
    private var activeSessionStartedNanos: Long? = null
    private var wantsTracking = false
    private var locationCount = 0
    private val debugLogs = mutableStateListOf<String>()

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        logEvent("Permission result: fine=${grants[Manifest.permission.ACCESS_FINE_LOCATION]}, coarse=${grants[Manifest.permission.ACCESS_COARSE_LOCATION]}")
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            beginLocationUpdates()
        } else {
            wantsTracking = false
            logEvent("ERROR: Precise location permission is required for GPS speed tracking")
            Toast.makeText(this, "Allow precise location to use PureSpeed", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        savedInstanceState?.let { state ->
            maxSpeedMps = state.getFloat(KEY_MAX_SPEED, 0f)
            averageMps = state.getFloat(KEY_AVERAGE, 0f)
            distanceMeters = state.getFloat(KEY_DISTANCE, 0f)
            totalActiveSeconds = state.getDouble(KEY_ACTIVE_SECONDS, 0.0)
            mph = state.getBoolean(KEY_MPH, false)
            logEvent("Trip statistics restored after Activity recreation")
        }
        logEvent("App started; device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}; Android SDK=${android.os.Build.VERSION.SDK_INT}")
        logEvent("Location permission: fine=${checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED}, coarse=${checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED}")
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Night, surface = Panel, primary = Green,
                onBackground = Color(0xFFF2F7F4), onSurface = Color(0xFFF2F7F4)
            )) {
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
                    AboutScreen(onBack = { showAbout = false })
                } else {
                    SpeedometerScreen(
                        speed = convert(speedMps),
                        maxSpeed = convert(maxSpeedMps),
                        averageSpeed = convert(averageMps),
                        distance = if (distanceMeters >= 1000f)
                            String.format(Locale.getDefault(), "%.2f km", distanceMeters / 1000f)
                        else String.format(Locale.getDefault(), "%.0f m", distanceMeters),
                        accuracy = accuracyMeters?.let { "±" + it.roundToInt() + " m" } ?: if (!gpsProviderEnabled) "GPS disabled" else "Waiting for GPS",
                        unit = if (mph) "MPH" else "KM/H",
                        tracking = tracking,
                        gpsReady = freshGpsFix,
                        gpsEnabled = gpsProviderEnabled,
                        onToggleUnit = { mph = !mph },
                        onStartPause = { if (tracking) pauseTracking() else requestTracking() },
                        onReset = { resetTrip() },
                        onOpenLogs = { showLogs = true },
                        onOpenAbout = { showAbout = true }
                    )
                }
            }
        }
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
        val header = "PureSpeed diagnostic log\nDevice: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\nAndroid SDK: ${android.os.Build.VERSION.SDK_INT}\nFine permission: $fine; coarse permission: $coarse\nGPS provider enabled: $gps\nTracking: $tracking\n"
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("PureSpeed logs", header + "\n" + debugLogs.joinToString("\n")))
        Toast.makeText(this, "Logs copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    private fun convert(value: Float): Int = TripMath.toDisplaySpeed(value, mph)

    private fun hasFineLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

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

    /** Recent cached accuracy is UI-only; never used as a trip calculation anchor. */
    private fun getRecentCachedAccuracy(): Float? {
        val now = SystemClock.elapsedRealtimeNanos()
        fun cachedFix(provider: String): Pair<Float, Double>? {
            val cached = runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
                ?: return null
            if (!cached.hasAccuracy()) return null
            val ageNanos = now - cached.elapsedRealtimeNanos
            if (ageNanos < 0L) return null
            return cached.accuracy to (ageNanos / 1_000_000_000.0)
        }
        val gps = cachedFix(LocationManager.GPS_PROVIDER)
        val network = cachedFix(LocationManager.NETWORK_PROVIDER)
        val selected = TripMath.selectCachedAccuracy(
            gps?.first, gps?.second, network?.first, network?.second
        ) ?: return null
        logEvent("Recent cached fix for display only: selected accuracy=$selected m; GPS age=${gps?.second}; network age=${network?.second}")
        return selected
    }

    private fun beginLocationUpdates() {
        try {
            val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val gpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
            gpsProviderEnabled = gpsEnabled
            logEvent("Starting location updates; finePermission=$fine; GPS provider enabled=$gpsEnabled")
            if (!fine) {
                tracking = false
                wantsTracking = false
                activeSessionStartedNanos = null
                accuracyMeters = null
                speedMps = 0f
                lastLocation = null
                logEvent("Precise location permission is required; approximate location is not sufficient")
                Toast.makeText(this, "Allow precise location to use PureSpeed", Toast.LENGTH_LONG).show()
                return
            }
            if (!gpsEnabled) {
                tracking = false
                activeSessionStartedNanos = null
                accuracyMeters = null
                speedMps = 0f
                lastLocation = null
                logEvent("GPS is disabled in Android Location settings; tracking not started")
                return
            }
            if (tracking) fusedLocationClient.removeLocationUpdates(locationCallback)
            tracking = true
            // Start the trip timer on the first usable GPS fix, not during satellite acquisition.
            activeSessionStartedNanos = null
            lastLocation = null
            freshGpsFix = false
            accuracyMeters = getRecentCachedAccuracy()
            locationCount = 0
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L)
                .setMinUpdateIntervalMillis(500L)
                // Deliver early fixes; weak positions remain display-only until accuracy is <=20 m.
                .setWaitForAccurateLocation(false)
                .setMaxUpdateDelayMillis(0L)
                .build()
            fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
                .addOnFailureListener { error ->
                    logEvent("ERROR requesting fused location updates: ${error.javaClass.simpleName}: ${error.message}")
                    tracking = false
                    wantsTracking = false
                    activeSessionStartedNanos = null
                }
            logEvent("High-accuracy fused location request registered (1 second interval; early fixes enabled)")
        } catch (e: SecurityException) {
            tracking = false
            wantsTracking = false
            activeSessionStartedNanos = null
            logEvent("ERROR registering GPS updates: SecurityException: ${e.message}")
            Toast.makeText(this, "Location access is required to track speed", Toast.LENGTH_LONG).show()
        } catch (e: IllegalArgumentException) {
            tracking = false
            activeSessionStartedNanos = null
            logEvent("ERROR registering GPS updates: IllegalArgumentException: ${e.message}")
        }
    }

    private fun pauseTracking() {
        logEvent("PAUSE pressed")
        tracking = false
        wantsTracking = false
        activeSessionStartedNanos?.let { start -> totalActiveSeconds += (SystemClock.elapsedRealtimeNanos() - start) / 1e9 }
        activeSessionStartedNanos = null
        averageMps = TripMath.averageSpeedMetersPerSecond(distanceMeters, totalActiveSeconds)
        if (::fusedLocationClient.isInitialized) runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
        lastLocation = null
        speedMps = 0f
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
    }

    private fun onLocationChanged(location: Location) {
        if (!tracking) return
        locationCount++
        if (!TripMath.isUsableMeasurementAccuracy(location.accuracy.takeIf { location.hasAccuracy() })) {
            accuracyMeters = location.accuracy.takeIf { location.hasAccuracy() }
            freshGpsFix = false
            speedMps = 0f
            lastLocation = null
            if (locationCount == 1 || locationCount % 10 == 0) {
                val accuracy = accuracyMeters?.let { String.format(Locale.US, "%.1f m", it) } ?: "unknown"
                logEvent("Location #$locationCount not measurement-grade: accuracy=$accuracy; waiting for <=20 m")
            }
            return
        }
        if (location.hasAccuracy() && location.accuracy > 50f) {
            // Drop the stale anchor too: the next good fix must start a fresh segment.
            accuracyMeters = null
            freshGpsFix = false
            speedMps = 0f
            lastLocation = null
            // Format and store diagnostics only occasionally when GPS quality is poor.
            if (locationCount == 1 || locationCount % 10 == 0) {
                val accuracy = String.format(Locale.US, "%.1f m", location.accuracy)
                val rawSpeed = if (location.hasSpeed()) String.format(Locale.US, "%.2f m/s", location.speed) else "not provided"
                logEvent("Location #$locationCount REJECTED: accuracy=$accuracy; rawSpeed=$rawSpeed; waiting for a fresh accurate fix")
            }
            return
        }
        accuracyMeters = if (location.hasAccuracy()) location.accuracy else null
        freshGpsFix = true
        if (activeSessionStartedNanos == null) {
            activeSessionStartedNanos = SystemClock.elapsedRealtimeNanos()
            logEvent("Trip timer started on first usable GPS fix")
        }

        val previous = lastLocation
        val elapsedSeconds = previous?.let {
            (location.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1_000_000_000.0
        }
        val candidateSpeed = if (location.hasSpeed()) {
            TripMath.validSpeedMetersPerSecond(location.speed)
        } else null
        val speedAccuracy = if (android.os.Build.VERSION.SDK_INT >= 26 && location.hasSpeedAccuracy()) {
            location.speedAccuracyMetersPerSecond
        } else null
        val providerSpeed = candidateSpeed?.takeIf {
            TripMath.isReliableSpeed(
                speedMetersPerSecond = it,
                speedAccuracyMetersPerSecond = speedAccuracy,
                previousSpeedMetersPerSecond = speedMps.takeIf { previous != null && locationCount > 1 },
                elapsedSeconds = elapsedSeconds
            )
        }
        if (candidateSpeed != null && providerSpeed == null && locationCount % 10 == 0) {
            logEvent("Location #$locationCount speed rejected by plausibility/accuracy filter: speed=${String.format(Locale.US, "%.2f m/s", candidateSpeed)}; speedAccuracy=$speedAccuracy")
        }
        if (providerSpeed != null) {
            speedMps = providerSpeed
            if (speedMps > maxSpeedMps) maxSpeedMps = speedMps
        }

        if (previous == null) {
            val accuracy = if (location.hasAccuracy()) String.format(Locale.US, "%.1f m", location.accuracy) else "not provided"
            val rawSpeed = if (location.hasSpeed()) String.format(Locale.US, "%.2f m/s", location.speed) else "not provided"
            logEvent("First location #$locationCount: accuracy=$accuracy; rawSpeed=$rawSpeed")
            lastLocation = location
            return
        }

        val seconds = elapsedSeconds ?: 0.0
        val metres = previous.distanceTo(location)
        val previousAccuracy = previous.takeIf { it.hasAccuracy() }?.accuracy
        if (TripMath.isValidDistanceSegment(seconds, metres, previousAccuracy, accuracyMeters)) {
            distanceMeters += metres
            val activeSeconds = totalActiveSeconds + (activeSessionStartedNanos?.let {
                (SystemClock.elapsedRealtimeNanos() - it) / 1_000_000_000.0
            } ?: 0.0)
            averageMps = TripMath.averageSpeedMetersPerSecond(distanceMeters, activeSeconds)
            if (providerSpeed == null && seconds > 0 && accuracyMeters != null && accuracyMeters!! <= 20f) {
                val segmentSpeed = (metres / seconds).toFloat().coerceAtLeast(0f)
                if (TripMath.isReliableSpeed(
                        speedMetersPerSecond = segmentSpeed,
                        speedAccuracyMetersPerSecond = null,
                        previousSpeedMetersPerSecond = speedMps.takeIf { locationCount > 2 },
                        elapsedSeconds = seconds
                    )
                ) {
                    speedMps = segmentSpeed
                    if (speedMps > maxSpeedMps) maxSpeedMps = speedMps
                } else {
                    speedMps = 0f
                    if (locationCount % 10 == 0) {
                        logEvent("Location #$locationCount derived speed rejected as implausible: ${String.format(Locale.US, "%.1f km/h", segmentSpeed * 3.6f)}")
                    }
                }
            } else if (providerSpeed == null) {
                // Do not keep displaying an old speed when neither source produced a usable reading.
                speedMps = 0f
            }
            lastLocation = location
            // Successful fixes update the speedometer and trip metrics without diagnostic allocations.
        } else {
            // Always re-anchor after a rejected segment (large jump, stale or invalid timestamp).
            // Otherwise one bad fix can poison distance calculations for subsequent good fixes.
            lastLocation = location
            if (providerSpeed == null) speedMps = 0f
            if (locationCount % 10 == 0) {
                val accuracy = if (location.hasAccuracy()) String.format(Locale.US, "%.1f m", location.accuracy) else "not provided"
                val delta = String.format(Locale.US, "%.2f s / %.1f m", seconds, metres)
                logEvent("Location #$locationCount NOT USED for distance; anchor refreshed: accuracy=$accuracy; delta=$delta")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::locationManager.isInitialized) return
        val gpsEnabled = runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        gpsProviderEnabled = gpsEnabled
        logEvent("Activity resumed; GPS provider enabled=$gpsEnabled; wantsTracking=$wantsTracking")
        if (gpsEnabled && wantsTracking && hasFineLocationPermission() && !tracking) {
            logEvent("Resuming requested GPS tracking after returning to app")
            beginLocationUpdates()
        }
    }

    override fun onStop() {
        // PureSpeed is foreground-only: never keep GPS registered after the UI is no longer visible.
        if (::locationManager.isInitialized) {
            if (tracking) {
                logEvent("App backgrounded; tracking stopped for privacy/battery")
            }
            tracking = false
            wantsTracking = false
            activeSessionStartedNanos?.let { start ->
                totalActiveSeconds += (SystemClock.elapsedRealtimeNanos() - start) / 1e9
            }
            activeSessionStartedNanos = null
            speedMps = 0f
            lastLocation = null
            // Unregister even if our local tracking flag is already false, to guard against stale callbacks.
            runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
        }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putFloat(KEY_MAX_SPEED, maxSpeedMps)
        outState.putFloat(KEY_AVERAGE, averageMps)
        outState.putFloat(KEY_DISTANCE, distanceMeters)
        outState.putDouble(KEY_ACTIVE_SECONDS, totalActiveSeconds + (activeSessionStartedNanos?.let {
            (SystemClock.elapsedRealtimeNanos() - it) / 1e9
        } ?: 0.0))
        outState.putBoolean(KEY_MPH, mph)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (::fusedLocationClient.isInitialized) runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
        super.onDestroy()
    }

    companion object {
        private const val KEY_MAX_SPEED = "trip_max_speed"
        private const val KEY_AVERAGE = "trip_average"
        private const val KEY_DISTANCE = "trip_distance"
        private const val KEY_ACTIVE_SECONDS = "trip_active_seconds"
        private const val KEY_MPH = "speed_unit_mph"
    }
}

@Composable
private fun SpeedometerScreen(
    speed: Int, maxSpeed: Int, averageSpeed: Int, distance: String,
    accuracy: String, unit: String, tracking: Boolean, gpsReady: Boolean, gpsEnabled: Boolean,
    onToggleUnit: () -> Unit, onStartPause: () -> Unit, onReset: () -> Unit,
    onOpenLogs: () -> Unit, onOpenAbout: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.clickable(onClick = onOpenAbout)) {
                    Text("PURE", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    Text("SPEED", color = Green, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("LOGS", modifier = Modifier.background(Panel, RoundedCornerShape(30.dp))
                        .clickable(onClick = onOpenLogs).padding(horizontal = 14.dp, vertical = 10.dp),
                        color = Green, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text(unit, modifier = Modifier.background(Panel, RoundedCornerShape(30.dp))
                        .clickable(onClick = onToggleUnit).padding(horizontal = 16.dp, vertical = 10.dp),
                        color = Green, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            Text("CURRENT SPEED", color = Muted, fontSize = 12.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium)
            Text(speed.toString(), color = Color.White, fontSize = 104.sp, lineHeight = 112.sp,
                fontWeight = FontWeight.Light, textAlign = TextAlign.Center)
            Text(unit, color = Green, fontSize = 15.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("●", color = if (gpsReady) Green else Color(0xFFE6B45C), fontSize = 10.sp)
                val gpsMessage = when {
                    !gpsEnabled -> " GPS DISABLED · ENABLE LOCATION"
                    !tracking -> " GPS READY · PRESS START"
                    gpsReady && (accuracy.removePrefix("±").substringBefore(" ").toIntOrNull() ?: 999) <= 20 -> " GPS LOCKED  ·  $accuracy"
                    gpsReady -> " GPS WEAK SIGNAL  ·  $accuracy"
                    tracking && accuracy.startsWith("±") -> " GPS SEARCHING  ·  SIGNAL $accuracy"
                    else -> " GPS SEARCHING · TRY OPEN SKY"
                }
                Text(gpsMessage, color = if (!gpsEnabled || (gpsReady && (accuracy.removePrefix("±").substringBefore(" ").toIntOrNull() ?: 999) > 20)) Color(0xFFE6B45C) else Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard("MAX SPEED", "$maxSpeed $unit", Modifier.weight(1f))
                MetricCard("AVERAGE", "$averageSpeed $unit", Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            MetricCard("TRIP DISTANCE", distance, Modifier.fillMaxWidth())
            Spacer(Modifier.height(24.dp))
            Button(onClick = onStartPause, modifier = Modifier.fillMaxWidth().height(58.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)) {
                Text(if (tracking) "PAUSE" else "START", fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text("RESET TRIP", modifier = Modifier.clickable(onClick = onReset).padding(12.dp),
                color = Muted, fontSize = 12.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun AboutScreen(onBack: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("‹  BACK", modifier = Modifier.clickable(onClick = onBack).padding(vertical = 10.dp),
                    color = Green, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text("PURE", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 5.sp)
            Text("SPEED", color = Green, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 5.sp)
            Spacer(Modifier.height(12.dp))
            Text("Version 1.0.0", color = Muted, fontSize = 14.sp)
            Spacer(Modifier.height(36.dp))
            HorizontalDivider(color = Muted.copy(alpha = 0.35f))
            Spacer(Modifier.height(24.dp))
            Text("Developed by", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Text("Binoy Cherian", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = Muted.copy(alpha = 0.35f))
            Spacer(Modifier.height(20.dp))
            Text("No Ads. Ever.", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "PureSpeed will always be free to use, without advertisements or tracking.",
                color = Muted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                lineHeight = 19.sp
            )
            Spacer(Modifier.height(12.dp))
            Text("Made with ♥ for a cleaner driving experience.", color = Green, fontSize = 11.sp)
            Spacer(Modifier.height(24.dp))
            HorizontalDivider(color = Muted.copy(alpha = 0.35f))
            Spacer(Modifier.height(20.dp))
            val uriHandler = LocalUriHandler.current
            Text("Enjoying PureSpeed?", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "☕ Buy me a coffee ♥️",
                modifier = Modifier.clickable { uriHandler.openUri("https://buymeacoffee.com/binoycherian") }
                    .background(Panel, RoundedCornerShape(24.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                color = Green,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(6.dp))
            Text("Optional support · Thank you!", color = Muted, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
        }
    }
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
        Text(label, color = Muted, fontSize = 10.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(value, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
    }
}
