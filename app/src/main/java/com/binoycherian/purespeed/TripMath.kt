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
