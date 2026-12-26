package com.binoycherian.purespeed

import java.util.Locale
import kotlin.math.roundToInt

internal enum class SegmentDecision { COUNT, KEEP_ANCHOR, RESET_ANCHOR }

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
        val noise = noiseThresholdMeters(previousAccuracyMeters, currentAccuracyMeters)
        return noise == null || meters > noise
    }

    /**
     * Decides what to do with the distance anchor after a new accurate fix.
     * Keeping the anchor for short or noise-sized moves lets slow movement add up.
     */
    fun evaluateDistanceSegment(
        seconds: Double,
        meters: Float,
        previousAccuracyMeters: Float?,
        currentAccuracyMeters: Float?
    ): SegmentDecision {
        if (isValidDistanceSegment(seconds, meters, previousAccuracyMeters, currentAccuracyMeters)) {
            return SegmentDecision.COUNT
        }
        if (!seconds.isFinite() || seconds < 0.0 || seconds > MAX_SEGMENT_SECONDS ||
            !meters.isFinite() || meters < 0f
        ) return SegmentDecision.RESET_ANCHOR
        if (seconds < MIN_SEGMENT_SECONDS) return SegmentDecision.KEEP_ANCHOR
        val noise = noiseThresholdMeters(previousAccuracyMeters, currentAccuracyMeters)
        return if (noise != null && meters <= noise) SegmentDecision.KEEP_ANCHOR
        else SegmentDecision.RESET_ANCHOR
    }

    private fun noiseThresholdMeters(previous: Float?, current: Float?): Float? {
        if (previous == null || current == null ||
            !previous.isFinite() || !current.isFinite() || previous < 0f || current < 0f
        ) return null
        return ((previous + current) * 0.25f).coerceIn(1.5f, 8f)
    }

    /** Below this a reading is treated as standing still (about 1.8 km/h). */
    const val MOVING_SPEED_MPS = 0.5f

    fun suppressStandstillNoise(metersPerSecond: Float): Float =
        if (metersPerSecond < MOVING_SPEED_MPS) 0f else metersPerSecond

    /**
     * Speed worked out from positions has no accuracy figure and can spike, so a new
     * maximum needs two readings in a row: the lower of the two is what counts.
     */
    fun maxFromDerivedSpeeds(currentMax: Float, previous: Float?, latest: Float): Float =
        if (previous == null) currentMax else maxOf(currentMax, minOf(previous, latest))

    /** The maximum is permanent for a trip, so it needs a tighter accuracy than the live readout. */
    fun canSetMaxSpeed(speedAccuracyMetersPerSecond: Float?): Boolean =
        speedAccuracyMetersPerSecond == null || speedAccuracyMetersPerSecond <= 2f

    /** On battery, let the screen sleep after five minutes without movement. */
    fun shouldKeepScreenOn(idleSeconds: Double, charging: Boolean): Boolean =
        charging || idleSeconds < 300.0

    fun formatDistance(meters: Float, mph: Boolean, locale: Locale): String {
        if (!mph) {
            return if (meters >= 1000f) String.format(locale, "%.2f km", meters / 1000f)
            else String.format(locale, "%.0f m", meters)
        }
        val miles = meters / 1609.344f
        return if (miles >= 0.1f) String.format(locale, "%.2f mi", miles)
        else String.format(locale, "%.0f ft", meters * 3.28084f)
    }

    fun averageSpeedMetersPerSecond(distanceMeters: Float, activeSeconds: Double): Float {
        if (!distanceMeters.isFinite() || distanceMeters <= 0f ||
            !activeSeconds.isFinite() || activeSeconds <= 0.0
        ) return 0f
        val result = (distanceMeters / activeSeconds).toFloat()
        return result.takeIf { it.isFinite() } ?: 0f
    }
}
