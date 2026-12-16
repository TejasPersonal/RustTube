package com.streamtube.app

import com.streamtube.app.ui.RotationExit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leaving fullscreen by turning the device upright (#488). */
class RotationExitTest {
    @Test fun phoneTurnedUprightAfterLandscapeCounts() {
        val r = RotationExit(naturalLandscape = false)
        assertFalse(r.onAngle(270))
        assertTrue(r.onAngle(5))
        assertTrue(r.onAngle(355))
    }

    @Test fun enteringFullscreenWhileUprightDoesNotCount() {
        val r = RotationExit(naturalLandscape = false)
        repeat(5) { assertFalse(r.onAngle(0)) }
    }

    @Test fun aDiagonalIsNotUpright() {
        val r = RotationExit(naturalLandscape = false)
        r.onAngle(90)
        assertFalse(r.onAngle(45))
        assertTrue(r.onAngle(15))
    }

    @Test fun tabletPortraitIsNinetyDegreesOff() {
        val r = RotationExit(naturalLandscape = true)
        assertFalse(r.onAngle(0))
        assertFalse(r.onAngle(5))
        assertTrue(r.onAngle(268))
        assertTrue(RotationExit(naturalLandscape = true, startArmed = true).onAngle(92))
    }

    @Test fun unknownAngleIsIgnored() {
        val r = RotationExit(naturalLandscape = false)
        r.onAngle(90)
        assertFalse(r.onAngle(-1))
        assertTrue(r.onAngle(0))
    }

    @Test fun startingSidewaysCountsAsArmed() {
        assertTrue(RotationExit(naturalLandscape = false, startArmed = true).onAngle(0))
        assertFalse(RotationExit(naturalLandscape = false).onAngle(0))
    }
}
