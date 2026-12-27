package com.binoycherian.purespeed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleStopTest {
    private val start = 1_000_000L

    @Test
    fun tripIsIdleAfterThirtyMinutesWithoutMovement() {
        assertFalse(TripMath.isIdle(start, start + 29 * 60_000L))
        assertTrue(TripMath.isIdle(start, start + 30 * 60_000L))
    }

    @Test
    fun unknownLastMovementIsNeverIdle() {
        assertFalse(TripMath.isIdle(0L, Long.MAX_VALUE))
    }
}
