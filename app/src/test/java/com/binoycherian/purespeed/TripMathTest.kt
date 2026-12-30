package com.binoycherian.purespeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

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

    @Test fun rejectsNonFiniteAndNegativeProviderSpeeds() {
        assertNull(TripMath.validSpeedMetersPerSecond(Float.NaN))
        assertNull(TripMath.validSpeedMetersPerSecond(Float.POSITIVE_INFINITY))
        assertNull(TripMath.validSpeedMetersPerSecond(Float.NEGATIVE_INFINITY))
        assertNull(TripMath.validSpeedMetersPerSecond(-0.1f))
        assertEquals(0f, TripMath.validSpeedMetersPerSecond(0f)!!, 0f)
        assertEquals(12.5f, TripMath.validSpeedMetersPerSecond(12.5f)!!, 0f)
    }

    @Test fun acceptsReliableGpsSpeedReadings() {
        assertTrue(TripMath.isReliableSpeed(20f, 1f, 18f, 1.0))
        assertTrue(TripMath.isReliableSpeed(0f, null, 0.5f, 1.0))
        assertTrue(TripMath.isReliableSpeed(30f, null, null, null))
    }

    @Test fun rejectsGpsSpeedWithPoorOrInvalidAccuracy() {
        assertFalse(TripMath.isReliableSpeed(20f, 5.1f, null, null))
        assertFalse(TripMath.isReliableSpeed(20f, Float.NaN, null, null))
        assertFalse(TripMath.isReliableSpeed(20f, -1f, null, null))
    }

    @Test fun rejectsImpossibleGpsSpeedAndSuddenSpikes() {
        assertFalse(TripMath.isReliableSpeed(101f, null, null, null))
        assertFalse(TripMath.isReliableSpeed(Float.NaN, null, null, null))
        assertFalse(TripMath.isReliableSpeed(40f, null, 5f, 1.0))
        assertFalse(TripMath.isReliableSpeed(20f, null, 5f, 0.1))
    }

    @Test fun acceptsPlausibleAccelerationOverLongerIntervals() {
        assertTrue(TripMath.isReliableSpeed(35f, null, 10f, 3.0))
    }

    @Test fun convertsNonFiniteDisplaySpeedToZero() {
        assertEquals(0, TripMath.toDisplaySpeed(Float.NaN, mph = false))
        assertEquals(0, TripMath.toDisplaySpeed(Float.POSITIVE_INFINITY, mph = true))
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
        assertEquals(0f, TripMath.averageSpeedMetersPerSecond(Float.MAX_VALUE, 0.2), 0f)
    }

    @Test fun rejectsPhysicallyImpossibleDistanceJumps() {
        assertFalse(TripMath.isValidDistanceSegment(1.0, 100f, 3f, 3f))
        assertFalse(TripMath.isValidDistanceSegment(0.2, 20f, 3f, 3f))
    }

    @Test fun rejectsStationaryGpsDriftWithinAccuracyNoise() {
        assertFalse(TripMath.isValidDistanceSegment(1.0, 2f, 5f, 5f))
        assertTrue(TripMath.isValidDistanceSegment(1.0, 20f, 5f, 5f))
    }

    @Test fun rejectsDistanceSegmentsWithInvalidAccuracy() {
        assertFalse(TripMath.isValidDistanceSegment(1.0, 10f, Float.NaN, 5f))
        assertFalse(TripMath.isValidDistanceSegment(1.0, 10f, -1f, 5f))
    }

    @Test fun acceptsRapidDecelerationDuringHardBraking() {
        assertTrue(TripMath.isReliableSpeed(0f, 1f, 20f, 1.0))
        assertTrue(TripMath.isReliableSpeed(5f, 1f, 25f, 1.0))
    }

    @Test fun rejectsImplausibleAccelerationAndBadSpeedAccuracy() {
        assertFalse(TripMath.isReliableSpeed(40f, 1f, 5f, 1.0))
        assertFalse(TripMath.isReliableSpeed(0f, 6f, 20f, 1.0))
    }

    @Test fun onlyFreshAccuratePositionsCanDriveDistance() {
        assertTrue(TripMath.isUsablePositionFix(0f, 0.0))
        assertTrue(TripMath.isUsablePositionFix(20f, 10.0))
        assertFalse(TripMath.isUsablePositionFix(20.1f, 1.0))
        assertFalse(TripMath.isUsablePositionFix(50f, 1.0))
        assertFalse(TripMath.isUsablePositionFix(Float.NaN, 1.0))
        assertFalse(TripMath.isUsablePositionFix(null, 1.0))
        assertFalse(TripMath.isUsablePositionFix(5f, 10.1))
        assertFalse(TripMath.isUsablePositionFix(5f, -0.1))
    }

    @Test fun speedFreshnessIsIndependentOfHorizontalAccuracy() {
        assertTrue(TripMath.isFreshSpeedFix(0.0))
        assertTrue(TripMath.isFreshSpeedFix(1.0))
        assertTrue(TripMath.isFreshSpeedFix(3.0))
        assertFalse(TripMath.isFreshSpeedFix(3.01))
        assertFalse(TripMath.isFreshSpeedFix(10.0))
        assertFalse(TripMath.isFreshSpeedFix(-0.1))
        assertFalse(TripMath.isFreshSpeedFix(Double.NaN))
    }

    @Test fun treatsStandstillNoiseAsZeroButKeepsWalking() {
        assertEquals(0f, TripMath.suppressStandstillNoise(0.4f), 0f)
        assertEquals(1.2f, TripMath.suppressStandstillNoise(1.2f), 0f)
    }

    @Test fun requiresTighterAccuracyForMaximumSpeed() {
        assertFalse(TripMath.canSetMaxSpeed(null))
        assertFalse(TripMath.canSetMaxSpeed(Float.NaN))
        assertTrue(TripMath.canSetMaxSpeed(2f))
        assertFalse(TripMath.canSetMaxSpeed(2.1f))
    }

    @Test fun speedWithinItsErrorMarginIsUncertain() {
        assertTrue(TripMath.isUncertainSpeed(2f, 3f))
        assertTrue(TripMath.isUncertainSpeed(1f, 1f))
        assertFalse(TripMath.isUncertainSpeed(10f, 3f))
        assertFalse(TripMath.isUncertainSpeed(1.4f, null))
        assertFalse(TripMath.isUncertainSpeed(0f, 1f))
    }

    @Test fun onlyAConfidentZeroMeansStandingStill() {
        assertTrue(TripMath.isConfidentStandstill(0f, 0.5f))
        assertFalse(TripMath.isConfidentStandstill(0f, 3f))
        assertFalse(TripMath.isConfidentStandstill(0f, null))
        assertFalse(TripMath.isConfidentStandstill(1.4f, 0.5f))
    }

    @Test fun positionsAreNotTrustedUntilTheSignalSettles() {
        val settle = SignalSettle()
        assertFalse(settle.addUsableFix(1.0))
        assertFalse(settle.addUsableFix(2.0))
        assertFalse(settle.addUsableFix(3.0))
        assertTrue(settle.addUsableFix(4.0))
    }

    @Test fun weakFixRestartsTheWaitOnlyBeforeSettling() {
        val settle = SignalSettle()
        settle.addUsableFix(1.0)
        settle.addWeakFix()
        assertFalse(settle.addUsableFix(4.0))
        assertTrue(settle.addUsableFix(7.0))
        settle.addWeakFix()
        assertTrue(settle.addUsableFix(9.0))
    }

    @Test fun losingTheSignalOrRestartingNeedsSettlingAgain() {
        val settle = SignalSettle()
        settle.addUsableFix(1.0)
        assertTrue(settle.addUsableFix(4.0))
        assertFalse(settle.addUsableFix(30.0))
        assertTrue(settle.addUsableFix(33.0))
        settle.reset()
        assertFalse(settle.addUsableFix(34.0))
    }

    @Test fun letsScreenSleepOnlyWhenIdleOnBattery() {
        assertTrue(TripMath.shouldKeepScreenOn(299.0, charging = false))
        assertFalse(TripMath.shouldKeepScreenOn(300.0, charging = false))
        assertTrue(TripMath.shouldKeepScreenOn(3_000.0, charging = true))
    }

    @Test fun formatsDistanceInTheSelectedUnitSystem() {
        assertEquals("0 m", TripMath.formatDistance(0f, false, Locale.US))
        assertEquals("1.50 km", TripMath.formatDistance(1500f, false, Locale.US))
        assertEquals("164 ft", TripMath.formatDistance(50f, true, Locale.US))
        assertEquals("1.00 mi", TripMath.formatDistance(1609.344f, true, Locale.US))
    }

    /** Mirrors the anchor handling in MainActivity for a straight line at one fix per second. */
    private fun countedMeters(metersPerSecond: Float, accuracy: Float, seconds: Int): Float {
        var anchorTime = 0
        var total = 0f
        for (time in 1..seconds) {
            val meters = (time - anchorTime) * metersPerSecond
            val decision = TripMath.evaluateDistanceSegment(
                (time - anchorTime).toDouble(), meters, accuracy, accuracy
            )
            if (decision == SegmentDecision.COUNT) total += meters
            if (decision != SegmentDecision.KEEP_ANCHOR) anchorTime = time
        }
        return total
    }

    @Test fun slowMovementAccumulatesDistance() {
        assertEquals(84f, countedMeters(1.4f, 5f, 60), 3f)
        assertEquals(84f, countedMeters(1.4f, 20f, 60), 9f)
        assertEquals(300f, countedMeters(5f, 10f, 60), 10f)
    }

    @Test fun stationaryFixesAddNoDistance() {
        assertEquals(0f, countedMeters(0f, 5f, 120), 0f)
    }

    @Test fun resetsAnchorAfterLongGapsAndImpossibleJumps() {
        assertEquals(SegmentDecision.RESET_ANCHOR, TripMath.evaluateDistanceSegment(16.0, 2f, 5f, 5f))
        assertEquals(SegmentDecision.RESET_ANCHOR, TripMath.evaluateDistanceSegment(1.0, 100f, 5f, 5f))
        assertEquals(SegmentDecision.KEEP_ANCHOR, TripMath.evaluateDistanceSegment(0.1, 2f, 5f, 5f))
    }

    @Test
    fun positionJumpingOutAndBackDoesNotSetMaximum() {
        val confirmation = MaxSpeedConfirmation()
        assertNull(confirmation.add(10f, 1.0))
        assertNull(confirmation.add(30f, 2.0))
        assertEquals(10f, confirmation.add(30f, 3.0)!!, 0f)
        assertEquals(10f, confirmation.add(10f, 4.0)!!, 0f)
    }

    @Test
    fun sustainedUnverifiedSpeedIsConfirmed() {
        val confirmation = MaxSpeedConfirmation()
        confirmation.add(21f, 1.0)
        confirmation.add(20f, 2.0)
        assertEquals(20f, confirmation.add(22f, 3.0)!!, 0f)
    }

    @Test
    fun gapOrResetStartsConfirmationAgain() {
        val confirmation = MaxSpeedConfirmation()
        confirmation.add(20f, 1.0)
        confirmation.add(20f, 2.0)
        assertNull(confirmation.add(20f, 9.0))
        confirmation.add(20f, 10.0)
        confirmation.reset()
        assertNull(confirmation.add(20f, 11.0))
    }

    @Test
    fun derivedSpeedNeedsAccuratePositionsToSetMaximum() {
        assertTrue(TripMath.canDerivedSpeedSetMax(10f, 5f))
        assertFalse(TripMath.canDerivedSpeedSetMax(11f, 5f))
        assertFalse(TripMath.canDerivedSpeedSetMax(null, 5f))
    }
}
