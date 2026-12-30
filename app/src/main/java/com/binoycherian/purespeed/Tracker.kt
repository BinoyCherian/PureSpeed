package com.binoycherian.purespeed

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class FinishedTrip(
    val id: Long,
    val distanceMeters: Float,
    val maxSpeedMps: Float,
    val averageMps: Float,
    val activeSeconds: Double,
    /** Set when the app stopped the trip itself: the time of the last recorded movement. */
    val idleSinceMillis: Long? = null
)

/**
 * Owns GPS tracking and the current trip. It lives as long as the app process, so recording can
 * continue with the screen off while [TrackingService] is running. Main thread only.
 */
internal class Tracker private constructor(private val context: Context) {
    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.locations.forEach { onLocationChanged(it) }
        }
    }
    val store = TripStore(context)

    /** The current trip's route, oldest first. */
    val route = mutableStateListOf<RoutePoint>()
    private val recorder = RouteRecorder()
    private var routeGeneration = 0

    var speedMps by mutableStateOf(0f)
        private set
    var maxSpeedMps by mutableStateOf(0f)
        private set
    var averageMps by mutableStateOf(0f)
        private set
    var distanceMeters by mutableStateOf(0f)
        private set
    var accuracyMeters by mutableStateOf<Float?>(null)
        private set
    var freshGpsFix by mutableStateOf(false)
        private set
    var locationEnabled by mutableStateOf(false)
        private set
    var tracking by mutableStateOf(false)
        private set
    var mph by mutableStateOf(false)
        private set
    var speedKnown by mutableStateOf(false)
        private set
    var keepAwake by mutableStateOf(false)
        private set

    /** Whether the user chose to keep recording with the screen off or another app open. */
    var recordInBackground by mutableStateOf(false)
        private set
    private var serviceRequested = false
    val recordingInBackground: Boolean get() = tracking && serviceRequested

    var wantsTracking = false

    /** The trip just stopped, until the driver closes its summary. */
    var finished by mutableStateOf<FinishedTrip?>(null)
        private set
    private var lastPositionFixNanos: Long? = null
    private var lastMovementNanos = 0L
    private var lastMovedAtMillis = 0L
    private var lastSaveNanos = 0L
    private val maxConfirmation = MaxSpeedConfirmation()
    private val signalSettle = SignalSettle()
    private var lastLocation: Location? = null
    private var totalActiveSeconds = 0.0
    private var activeSessionStartedNanos: Long? = null
    private var locationCount = 0
    private var lastSpeedFixNanos: Long? = null
    val debugLogs = mutableStateListOf<String>()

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
            if (now - lastMovementNanos >= TripMath.IDLE_STOP_MILLIS * 1_000_000L) {
                stopIdleTrip((now - lastMovementNanos) / 1e9)
                return
            }
            // Save while driving so a crash or flat battery loses only a few seconds of the trip.
            if (now - lastSaveNanos >= SAVE_INTERVAL_NANOS) {
                saveTrip()
                lastSaveNanos = now
            }
            speedStaleHandler.postDelayed(this, 1_000L)
        }
    }

    /** Reloads the saved trip and settings. Does nothing while a trip is being tracked. */
    fun restore() {
        if (tracking) return
        restoreTrip()
        val generation = ++routeGeneration
        route.clear()
        recorder.reset()
        store.loadPoints(TripStore.CURRENT) { if (generation == routeGeneration) route.addAll(0, it) }
    }

    fun toggleUnit() {
        mph = !mph
        saveTrip()
    }

    fun chooseBackgroundRecording(enabled: Boolean) {
        recordInBackground = enabled
        preferences().edit().putBoolean(KEY_BACKGROUND, enabled).apply()
        logEvent("Screen-off recording " + if (enabled) "on" else "off")
        if (!enabled) stopService() else if (tracking) startService()
    }

    private fun startService() {
        // Only ever called while the app is on screen, which Android requires for location services.
        serviceRequested = runCatching {
            context.startService(Intent(context, TrackingService::class.java))
        }.onFailure { logEvent("ERROR starting screen-off recording: " + it.javaClass.simpleName) }.isSuccess
    }

    private fun stopService() {
        if (!serviceRequested) return
        serviceRequested = false
        context.stopService(Intent(context, TrackingService::class.java))
    }

    fun refreshLocationState() {
        locationEnabled = isDeviceLocationEnabled()
    }

    fun hasFineLocationPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** LocationManager.isLocationEnabled was added in API 28; support our API 26 minimum. */
    fun isDeviceLocationEnabled(): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 28) return locationManager.isLocationEnabled
        return runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
    }

    /** Stops GPS without forgetting that the user wants the trip to continue. */
    fun suspendTracking() {
        speedStaleHandler.removeCallbacks(speedStaleCheck)
        lastSpeedFixNanos = null
        if (tracking) logEvent("GPS stopped; app is not on screen")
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
        stopService()
        // Unregister even if our local tracking flag is already false, to guard against stale callbacks.
        runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
        updateAverage(SystemClock.elapsedRealtimeNanos())
        saveTrip()
    }

    val hasTrip: Boolean get() = distanceMeters > 0f || maxSpeedMps > 0f

    /** Call when the driver presses Start or Continue. */
    fun markStarted() {
        markMoved()
        saveTrip()
    }

    private fun markMoved() {
        lastMovedAtMillis = System.currentTimeMillis()
    }

    /**
     * Stops a trip that was left open, for example after the app was closed, once nothing has moved
     * for [TripMath.IDLE_STOP_MILLIS]. A trip being tracked is checked once a second instead.
     */
    fun stopIfLeftIdle() {
        if (tracking || !TripMath.isIdle(lastMovedAtMillis, System.currentTimeMillis())) return
        stopIdleTrip(0.0)
    }

    /** [idleSeconds] were counted as trip time while standing still, so they are taken out again. */
    private fun stopIdleTrip(idleSeconds: Double) {
        logEvent("Stopping: no movement for 30 minutes")
        val idleSince = lastMovedAtMillis
        pauseTracking()
        totalActiveSeconds = (totalActiveSeconds - idleSeconds).coerceAtLeast(0.0)
        averageMps = TripMath.averageSpeedMetersPerSecond(distanceMeters, totalActiveSeconds)
        finishTrip(idleSince.takeIf { it > 0L })
    }

    /** Stops the current trip, saves it to past trips and leaves an empty one. */
    fun finishTrip(idleSinceMillis: Long? = null) {
        logEvent("Trip stopped")
        pauseTracking()
        if (!hasTrip) {
            clearTrip()
            return
        }
        val distance = distanceMeters
        val max = maxSpeedMps
        val average = averageMps
        val seconds = totalActiveSeconds
        clearFigures()
        val generation = routeGeneration
        val savedAt = idleSinceMillis ?: System.currentTimeMillis()
        store.saveCurrent(savedAt, distance, max, seconds.toFloat()) { id ->
            if (generation == routeGeneration && !tracking) {
                setFinishedTrip(FinishedTrip(id, distance, max, average, seconds, idleSinceMillis))
            }
        }
    }

    /** Turns the stopped trip back into the current one. The caller then starts tracking. */
    fun continueTrip() {
        val trip = finished ?: return
        setFinishedTrip(null)
        if (tracking || hasTrip) return
        logEvent("Continuing the stopped trip")
        distanceMeters = trip.distanceMeters
        maxSpeedMps = trip.maxSpeedMps
        averageMps = trip.averageMps
        totalActiveSeconds = trip.activeSeconds
        saveTrip()
        val generation = ++routeGeneration
        route.clear()
        recorder.reset()
        store.reopen(trip.id)
        store.loadPoints(TripStore.CURRENT) { if (generation == routeGeneration) route.addAll(0, it) }
    }

    fun dismissFinished() {
        setFinishedTrip(null)
    }

    /** Stored too, so the summary is still there if Android ends the app first. */
    private fun setFinishedTrip(trip: FinishedTrip?) {
        finished = trip
        preferences().edit().apply {
            if (trip == null) remove(KEY_SAVED_ID) else {
                putLong(KEY_SAVED_ID, trip.id)
                putFloat(KEY_SAVED_DISTANCE, trip.distanceMeters)
                putFloat(KEY_SAVED_MAX, trip.maxSpeedMps)
                putFloat(KEY_SAVED_AVERAGE, trip.averageMps)
                putFloat(KEY_SAVED_SECONDS, trip.activeSeconds.toFloat())
                putLong(KEY_SAVED_IDLE_SINCE, trip.idleSinceMillis ?: 0L)
            }
        }.apply()
    }

    private fun restoreFinishedTrip(stored: SharedPreferences): FinishedTrip? {
        val id = stored.getLong(KEY_SAVED_ID, 0L)
        if (id == 0L) return null
        return FinishedTrip(
            id,
            stored.getFloat(KEY_SAVED_DISTANCE, 0f),
            stored.getFloat(KEY_SAVED_MAX, 0f),
            stored.getFloat(KEY_SAVED_AVERAGE, 0f),
            stored.getFloat(KEY_SAVED_SECONDS, 0f).toDouble(),
            stored.getLong(KEY_SAVED_IDLE_SINCE, 0L).takeIf { it > 0L }
        )
    }

    fun deleteEverything(done: () -> Unit) {
        pauseTracking()
        clearTrip()
        store.deleteAll(done)
    }

    private fun clearTrip() {
        store.clearCurrent()
        clearFigures()
    }

    private fun clearFigures() {
        setFinishedTrip(null)
        routeGeneration++
        route.clear()
        recorder.reset()
        maxSpeedMps = 0f
        averageMps = 0f
        distanceMeters = 0f
        accuracyMeters = null
        totalActiveSeconds = 0.0
        activeSessionStartedNanos = null
        saveTrip()
    }

    private fun preferences() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun restoreTrip() {
        val stored = preferences()
        maxSpeedMps = stored.getFloat(KEY_MAX_SPEED, 0f)
        averageMps = stored.getFloat(KEY_AVERAGE, 0f)
        distanceMeters = stored.getFloat(KEY_DISTANCE, 0f)
        totalActiveSeconds = stored.getFloat(KEY_ACTIVE_SECONDS, 0f).toDouble()
        mph = stored.getBoolean(KEY_MPH, false)
        recordInBackground = stored.getBoolean(KEY_BACKGROUND, false)
        finished = restoreFinishedTrip(stored)
        lastMovedAtMillis = stored.getLong(KEY_LAST_MOVED, 0L)
        // A trip left open by an older version has no time yet: start counting now.
        if (lastMovedAtMillis == 0L && hasTrip) markStarted()
    }

    private fun saveTrip() {
        preferences().edit()
            .putFloat(KEY_MAX_SPEED, maxSpeedMps)
            .putFloat(KEY_AVERAGE, averageMps)
            .putFloat(KEY_DISTANCE, distanceMeters)
            .putFloat(KEY_ACTIVE_SECONDS, activeSeconds(SystemClock.elapsedRealtimeNanos()).toFloat())
            .putBoolean(KEY_MPH, mph)
            .putLong(KEY_LAST_MOVED, lastMovedAtMillis)
            .apply()
    }

    fun activeSeconds(now: Long = SystemClock.elapsedRealtimeNanos()): Double =
        totalActiveSeconds + (activeSessionStartedNanos?.let { (now - it) / 1_000_000_000.0 } ?: 0.0)

    private fun updateAverage(now: Long) {
        averageMps = TripMath.averageSpeedMetersPerSecond(distanceMeters, activeSeconds(now))
    }

    private fun updateKeepAwake(now: Long) {
        val charging = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).isCharging
        keepAwake = tracking && TripMath.shouldKeepScreenOn((now - lastMovementNanos) / 1_000_000_000.0, charging)
    }

    fun logEvent(message: String) {
        val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        debugLogs.add("[$timestamp] $message")
        while (debugLogs.size > 400) debugLogs.removeAt(0)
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

    fun beginLocationUpdates() {
        try {
            val fine = hasFineLocationPermission()
            val gpsEnabled = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
            val deviceLocationEnabled = isDeviceLocationEnabled()
            locationEnabled = deviceLocationEnabled
            logEvent("Starting fused updates; finePermission=" + fine + "; deviceLocationEnabled=" + deviceLocationEnabled + "; GPS provider enabled=" + gpsEnabled)
            if (!fine || !deviceLocationEnabled) {
                tracking = false
                stopService()
                wantsTracking = false
                activeSessionStartedNanos = null
                accuracyMeters = null
                speedMps = 0f
                lastLocation = null
                logEvent(if (!fine) "Precise location permission is required" else "Android Location setting is off")
                Toast.makeText(context, if (!fine) R.string.need_precise else R.string.need_location_on, Toast.LENGTH_LONG).show()
                return
            }
            if (tracking) fusedLocationClient.removeLocationUpdates(locationCallback)
            speedStaleHandler.removeCallbacks(speedStaleCheck)
            tracking = true
            setFinishedTrip(null)
            speedKnown = false
            lastPositionFixNanos = null
            maxConfirmation.reset()
            signalSettle.reset()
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
                    stopService()
                }
            speedStaleHandler.postDelayed(speedStaleCheck, 1_000L)
            if (recordInBackground) startService()
            logEvent("High-accuracy fused request registered; early fixes enabled")
        } catch (e: SecurityException) {
            tracking = false
            wantsTracking = false
            activeSessionStartedNanos = null
            speedStaleHandler.removeCallbacks(speedStaleCheck)
            stopService()
            logEvent("ERROR registering fused updates: SecurityException: " + e.message)
            Toast.makeText(context, R.string.need_location_access, Toast.LENGTH_LONG).show()
        } catch (e: IllegalArgumentException) {
            tracking = false
            wantsTracking = false
            activeSessionStartedNanos = null
            speedStaleHandler.removeCallbacks(speedStaleCheck)
            stopService()
            logEvent("ERROR registering fused updates: IllegalArgumentException: " + e.message)
        }
    }

    /** Stops GPS and the trip timer, keeping the trip open. */
    fun pauseTracking() {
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
        runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
        lastLocation = null
        stopService()
        speedMps = 0f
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
            TripMath.isFreshSpeedFix(age) && !TripMath.isUncertainSpeed(it, speedAccuracy) && TripMath.isReliableSpeed(
                it, speedAccuracy, speedMps.takeIf { lastSpeedFixNanos != null }, previousSpeedAge
            )
        }
        if (providerSpeed != null) {
            speedMps = TripMath.suppressStandstillNoise(providerSpeed)
            speedKnown = true
            lastSpeedFixNanos = now
            freshGpsFix = true
            if (speedMps >= TripMath.MOVING_SPEED_MPS) {
                lastMovementNanos = now
                markMoved()
            }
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
            val settled = signalSettle.addUsableFix(location.elapsedRealtimeNanos / 1_000_000_000.0)
            val standingStill = providerSpeed != null && TripMath.isConfidentStandstill(providerSpeed, speedAccuracy)
            val previous = lastLocation
            if (!settled || standingStill) {
                // Keep the anchor on the latest position so drift never adds up into distance.
                lastLocation = location
                maxConfirmation.reset()
            } else if (previous == null) {
                lastLocation = location
            } else {
                val seconds = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1_000_000_000.0
                val metres = previous.distanceTo(location)
                val previousAccuracy = previous.takeIf { it.hasAccuracy() }?.accuracy
                val decision = TripMath.evaluateDistanceSegment(seconds, metres, previousAccuracy, horizontalAccuracy)
                if (decision == SegmentDecision.COUNT) {
                    distanceMeters += metres
                    lastMovementNanos = now
                    markMoved()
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
                    // Only a speed measured from this very update belongs to these points.
                    val pointSpeed = if (lastSpeedFixNanos == now) speedMps else 0f
                    val points = recorder.record(previous.toFix(pointSpeed), location.toFix(pointSpeed))
                    route.addAll(points)
                    store.addPoints(points)
                }
                if (decision == SegmentDecision.RESET_ANCHOR) maxConfirmation.reset()
                if (decision != SegmentDecision.KEEP_ANCHOR) lastLocation = location
            }
        } else {
            // Weak/stale positions are never used for distance or as a future distance anchor.
            accuracyMeters = horizontalAccuracy
            signalSettle.addWeakFix()
            lastLocation = null
            maxConfirmation.reset()
            if (providerSpeed == null && lastSpeedFixNanos == null) freshGpsFix = false
        }

        // The once-a-second check may be delayed while the screen is off, so save from here too.
        if (now - lastSaveNanos >= SAVE_INTERVAL_NANOS) {
            saveTrip()
            lastSaveNanos = now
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

    private fun Location.toFix(speed: Float) = Fix(latitude, longitude, time, speed)

    companion object {
        const val PREFS_NAME = "trip"
        private const val SAVE_INTERVAL_NANOS = 5_000_000_000L
        private const val KEY_MAX_SPEED = "trip_max_speed"
        private const val KEY_AVERAGE = "trip_average"
        private const val KEY_DISTANCE = "trip_distance"
        private const val KEY_ACTIVE_SECONDS = "trip_active_seconds"
        private const val KEY_MPH = "speed_unit_mph"
        private const val KEY_BACKGROUND = "record_in_background"
        private const val KEY_LAST_MOVED = "trip_last_moved"
        private const val KEY_SAVED_ID = "saved_id"
        private const val KEY_SAVED_DISTANCE = "saved_distance"
        private const val KEY_SAVED_MAX = "saved_max"
        private const val KEY_SAVED_AVERAGE = "saved_average"
        private const val KEY_SAVED_SECONDS = "saved_seconds"
        private const val KEY_SAVED_IDLE_SINCE = "saved_idle_since"

        @Volatile private var instance: Tracker? = null

        fun get(context: Context): Tracker =
            instance ?: synchronized(this) {
                instance ?: Tracker(context.applicationContext).also { instance = it }
            }
    }
}
