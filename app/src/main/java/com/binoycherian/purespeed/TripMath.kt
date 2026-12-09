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
            // Permit stronger deceleration than acceleration so genuine braking is not frozen out.
            val maximumChange = if (speedMetersPerSecond < previousSpeedMetersPerSecond) {
                20.0 * elapsedSeconds + 3.0
            } else {
                12.0 * elapsedSeconds + 3.0
            }.toFloat()
            if (kotlin.math.abs(speedMetersPerSecond - previousSpeedMetersPerSecond) > maximumChange) {
                return false
            }
        }
        return true
    }

    /** Strict position quality gate for distance calculations. */
    fun isUsablePositionFix(accuracyMeters: Float?, ageSeconds: Double): Boolean =
        accuracyMeters != null && accuracyMeters.isFinite() && accuracyMeters in 0f..20f &&
            ageSeconds.isFinite() && ageSeconds in 0.0..10.0

    /** Speed uses its own freshness gate, independent of horizontal accuracy. */
    fun isFreshSpeedFix(ageSeconds: Double): Boolean =
        ageSeconds.isFinite() && ageSeconds in 0.0..3.0

    fun isValidSegment(seconds: Double, meters: Float): Boolean =
        seconds.isFinite() && meters.isFinite() &&
            seconds in MIN_SEGMENT_SECONDS..MAX_SEGMENT_SECONDS &&
            meters >= 0f && meters < MAX_SEGMENT_METERS

    fun isValidDistanceSegment(
        seconds: Double,
        meters: Float,
        previousAccuracyMeters: Float?,
        currentAccuracyMeters: Float?
    ): Boolean {
        if (!isValidSegment(seconds, meters) || meters / seconds > 70.0) return false
        val accuracies = listOf(previousAccuracyMeters, currentAccuracyMeters).filterNotNull()
        if (accuracies.any { !it.isFinite() || it < 0f }) return false
        if (previousAccuracyMeters != null && currentAccuracyMeters != null) {
            val noiseThreshold = ((previousAccuracyMeters + currentAccuracyMeters) * 0.25f)
                .coerceIn(1.5f, 8f)
            if (meters <= noiseThreshold) return false
        }
        return true
    }

    fun selectCachedAccuracy(
        gpsAccuracyMeters: Float?,
        gpsAgeSeconds: Double?,
        networkAccuracyMeters: Float?,
        networkAgeSeconds: Double?
    ): Float? {
        fun eligible(accuracy: Float?, age: Double?): Pair<Float, Double>? {
            if (accuracy == null || age == null || !accuracy.isFinite() ||
                accuracy !in 0f..100f || !age.isFinite() || age !in 0.0..30.0
            ) return null
            return accuracy to age
        }
        return listOfNotNull(
            eligible(gpsAccuracyMeters, gpsAgeSeconds),
            eligible(networkAccuracyMeters, networkAgeSeconds)
        ).minWithOrNull(compareBy<Pair<Float, Double>> { it.first }.thenBy { it.second })?.first
    }

    fun averageSpeedMetersPerSecond(distanceMeters: Float, activeSeconds: Double): Float {
        if (!distanceMeters.isFinite() || distanceMeters <= 0f ||
            !activeSeconds.isFinite() || activeSeconds <= 0.0
        ) return 0f
        val result = (distanceMeters / activeSeconds).toFloat()
        return result.takeIf { it.isFinite() } ?: 0f
    }
}
