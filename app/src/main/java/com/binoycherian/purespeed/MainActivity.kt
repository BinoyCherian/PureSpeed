package com.binoycherian.purespeed

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

private val Night = Color(0xFF080C0A)
private val Panel = Color(0xFF121A16)
private val Green = Color(0xFF69E6A4)
private val Muted = Color(0xFF91A198)

class MainActivity : ComponentActivity(), LocationListener {
    private lateinit var locationManager: LocationManager
    private var speedMps by mutableStateOf(0f)
    private var maxSpeedMps by mutableStateOf(0f)
    private var averageMps by mutableStateOf(0f)
    private var distanceMeters by mutableStateOf(0f)
    private var accuracyMeters by mutableStateOf<Float?>(null)
    private var tracking by mutableStateOf(false)
    private var mph by mutableStateOf(false)
    private var lastLocation: Location? = null
    private var elapsedSeconds = 0.0

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) beginLocationUpdates()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Night, surface = Panel, primary = Green,
                onBackground = Color(0xFFF2F7F4), onSurface = Color(0xFFF2F7F4)
            )) {
                SpeedometerScreen(
                    speed = convert(speedMps),
                    maxSpeed = convert(maxSpeedMps),
                    averageSpeed = convert(averageMps),
                    distance = if (distanceMeters >= 1000f)
                        String.format(Locale.getDefault(), "%.2f km", distanceMeters / 1000f)
                    else String.format(Locale.getDefault(), "%.0f m", distanceMeters),
                    accuracy = accuracyMeters?.let { "±" + it.roundToInt() + " m" } ?: "Waiting for GPS",
                    unit = if (mph) "MPH" else "KM/H",
                    tracking = tracking,
                    gpsReady = accuracyMeters != null,
                    onToggleUnit = { mph = !mph },
                    onStartPause = { if (tracking) pauseTracking() else requestTracking() },
                    onReset = { resetTrip() }
                )
            }
        }
    }

    private fun convert(value: Float): Int =
        (value * if (mph) 2.2369363f else 3.6f).roundToInt()

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestTracking() {
        if (!hasLocationPermission()) {
            permissionRequest.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ))
        } else beginLocationUpdates()
    }

    private fun beginLocationUpdates() {
        try {
            tracking = true
            lastLocation = null
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
        } catch (_: SecurityException) {
            tracking = false
        } catch (_: IllegalArgumentException) {
            tracking = false
        }
    }

    private fun pauseTracking() {
        tracking = false
        if (::locationManager.isInitialized) locationManager.removeUpdates(this)
        lastLocation = null
        speedMps = 0f
    }

    private fun resetTrip() {
        pauseTracking()
        maxSpeedMps = 0f
        averageMps = 0f
        distanceMeters = 0f
        accuracyMeters = null
        elapsedSeconds = 0.0
    }

    override fun onLocationChanged(location: Location) {
        if (!tracking || (location.hasAccuracy() && location.accuracy > 50f)) return
        accuracyMeters = if (location.hasAccuracy()) location.accuracy else null
        val previous = lastLocation
        if (previous != null) {
            val seconds = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1_000_000_000.0
            val metres = previous.distanceTo(location)
            if (seconds in 0.2..15.0 && metres < 300f) {
                distanceMeters += metres
                elapsedSeconds += seconds
                if (elapsedSeconds > 0.0) averageMps = (distanceMeters / elapsedSeconds).toFloat()
                speedMps = if (location.hasSpeed()) location.speed.coerceAtLeast(0f)
                    else (metres / seconds).toFloat()
                if (speedMps > maxSpeedMps) maxSpeedMps = speedMps
            }
        } else {
            speedMps = if (location.hasSpeed()) location.speed.coerceAtLeast(0f) else 0f
        }
        lastLocation = location
    }

    @Deprecated("Deprecated in Android API")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) { accuracyMeters = null }

    override fun onDestroy() {
        if (::locationManager.isInitialized) locationManager.removeUpdates(this)
        super.onDestroy()
    }
}

@Composable
private fun SpeedometerScreen(
    speed: Int, maxSpeed: Int, averageSpeed: Int, distance: String,
    accuracy: String, unit: String, tracking: Boolean, gpsReady: Boolean,
    onToggleUnit: () -> Unit, onStartPause: () -> Unit, onReset: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Night) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("PURE", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    Text("SPEED", color = Green, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                }
                Text(
                    unit,
                    modifier = Modifier.background(Panel, RoundedCornerShape(30.dp))
                        .clickable(onClick = onToggleUnit).padding(horizontal = 16.dp, vertical = 10.dp),
                    color = Green, fontWeight = FontWeight.Bold, fontSize = 13.sp
                )
            }
            Spacer(Modifier.weight(1f))
            Text("CURRENT SPEED", color = Muted, fontSize = 12.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium)
            Text(
                speed.toString(), color = Color.White, fontSize = 104.sp,
                lineHeight = 112.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center
            )
            Text(unit, color = Green, fontSize = 15.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("●", color = if (gpsReady) Green else Color(0xFFE6B45C), fontSize = 10.sp)
                Text(if (gpsReady) " GPS LOCKED  ·  $accuracy" else " GPS SEARCHING", color = Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard("MAX SPEED", "$maxSpeed $unit", Modifier.weight(1f))
                MetricCard("AVERAGE", "$averageSpeed $unit", Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            MetricCard("TRIP DISTANCE", distance, Modifier.fillMaxWidth())
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onStartPause, modifier = Modifier.fillMaxWidth().height(58.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Night)
            ) {
                Text(if (tracking) "PAUSE" else "START", fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "RESET TRIP", modifier = Modifier.clickable(onClick = onReset).padding(12.dp),
                color = Muted, fontSize = 12.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.background(Panel, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 17.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(label, color = Muted, fontSize = 10.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(value, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
    }
}
