package com.binoycherian.purespeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripMathTest {
    @Test fun convertsMetersPerSecondToKilometersPerHour() {
        assertEquals(36, TripMath.toDisplaySpeed(10f, mph = false))
    }

    @Test fun convertsMetersPerSecondToMilesPerHour() {
        assertEquals(22, TripMath.toDisplaySpeed(10f, mph = true))
    }

    @Test fun clampsNegativeSpeedToZero() {
        assertEquals(0, TripMath.toDisplaySpeed(-5f, mph = false))
    }

    @Test fun acceptsSegmentAtTimeBoundaries() {
        assertTrue(TripMath.isValidSegment(0.2, 1f))
        assertTrue(TripMath.isValidSegment(15.0, 1f))
    }

    @Test fun rejectsSegmentsOutsideTimeBounds() {
        assertFalse(TripMath.isValidSegment(0.199, 1f))
        assertFalse(TripMath.isValidSegment(15.001, 1f))
    }

    @Test fun rejectsNegativeAndExcessiveDistance() {
        assertFalse(TripMath.isValidSegment(1.0, -0.1f))
        assertFalse(TripMath.isValidSegment(1.0, 300f))
        assertTrue(TripMath.isValidSegment(1.0, 299.9f))
    }

    @Test fun rejectsNonFiniteSegmentValues() {
        assertFalse(TripMath.isValidSegment(Double.NaN, 1f))
        assertFalse(TripMath.isValidSegment(Double.POSITIVE_INFINITY, 1f))
        assertFalse(TripMath.isValidSegment(1.0, Float.NaN))
        assertFalse(TripMath.isValidSegment(1.0, Float.POSITIVE_INFINITY))
    }

    @Test fun calculatesAverageSpeed() {
        assertEquals(10f, TripMath.averageSpeedMetersPerSecond(100f, 10.0), 0.0001f)
    }

    @Test fun returnsZeroForEmptyOrInvalidAverageInputs() {
        assertEquals(0f, TripMath.averageSpeedMetersPerSecond(0f, 10.0), 0f)
        assertEquals(0f, TripMath.averageSpeedMetersPerSecond(100f, 0.0), 0f)
        assertEquals(0f, TripMath.averageSpeedMetersPerSecond(100f, -1.0), 0f)
        assertEquals(0f, TripMath.averageSpeedMetersPerSecond(Float.NaN, 10.0), 0f)
    }
}
