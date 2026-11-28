package com.binoycherian.purespeed

import kotlin.math.roundToInt

/** Pure calculations shared by the speedometer and local unit tests. */
internal object TripMath {
    const val MIN_SEGMENT_SECONDS = 0.2
    const val MAX_SEGMENT_SECONDS = 15.0
    const val MAX_SEGMENT_METERS = 300f

    fun toDisplaySpeed(metersPerSecond: Float, mph: Boolean): Int {
        val factor = if (mph) 2.2369363f else 3.6f
        val converted = metersPerSecond.coerceAtLeast(0f) * factor
        return if (converted.isFinite()) converted.roundToInt() else 0
    }

    /** Returns null for invalid provider speed values instead of poisoning trip statistics. */
    fun validSpeedMetersPerSecond(speed: Float): Float? =
        speed.takeIf { it.isFinite() && it >= 0f }

    /** Rejects implausible GPS speed readings while allowing normal vehicle acceleration. */
    fun isReliableSpeed(
        speedMetersPerSecond: Float,
        speedAccuracyMetersPerSecond: Float?,
        previousSpeedMetersPerSecond: Float?,
        elapsedSeconds: Double?
    ): Boolean {
        if (!speedMetersPerSecond.isFinite() || speedMetersPerSecond < 0f ||
            speedMetersPerSecond > 100f
        ) return false
        if (speedAccuracyMetersPerSecond != null &&
            (!speedAccuracyMetersPerSecond.isFinite() ||
                speedAccuracyMetersPerSecond < 0f ||
                speedAccuracyMetersPerSecond > 5f)
        ) return false
        if (previousSpeedMetersPerSecond != null && elapsedSeconds != null) {
            if (!elapsedSeconds.isFinite() ||
                elapsedSeconds !in MIN_SEGMENT_SECONDS..MAX_SEGMENT_SECONDS
            ) return false
            val maximumChange = (12.0 * elapsedSeconds + 3.0).toFloat()
            if (kotlin.math.abs(speedMetersPerSecond - previousSpeedMetersPerSecond) > maximumChange) {
                return false
            }
        }
        return true
    }

    fun isValidSegment(seconds: Double, meters: Float): Boolean =
        seconds.isFinite() && meters.isFinite() &&
            seconds in MIN_SEGMENT_SECONDS..MAX_SEGMENT_SECONDS &&
            meters >= 0f && meters < MAX_SEGMENT_METERS

    fun averageSpeedMetersPerSecond(distanceMeters: Float, activeSeconds: Double): Float {
        if (!distanceMeters.isFinite() || distanceMeters <= 0f ||
            !activeSeconds.isFinite() || activeSeconds <= 0.0
        ) return 0f
        val result = (distanceMeters / activeSeconds).toFloat()
        return result.takeIf { it.isFinite() } ?: 0f
    }
}
