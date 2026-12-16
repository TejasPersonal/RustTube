package com.streamtube.app.ui

/**
 * Decides when turning the device upright should leave fullscreen (#488). While a
 * landscape video is fullscreen the activity is locked to landscape, so the
 * configuration never reports portrait; this reads the sensor angle instead.
 *
 * Angles are OrientationEventListener degrees. On a phone 0 is upright portrait;
 * on a tablet whose natural orientation is landscape, portrait is near 90 or 270.
 * The device must first be seen (or start) in landscape, so entering fullscreen
 * while still upright doesn't exit at once. The caller then waits a moment and
 * exits only if no reading other than upright arrives meanwhile: the listener
 * reports only changes, so a device held still sends no second reading.
 */
class RotationExit(private val naturalLandscape: Boolean, startArmed: Boolean = false) {
    // already held sideways (fullscreen opened by rotating): the next upright reading counts
    private var armed = startArmed

    /** Feeds one sensor reading; true while the device is upright after having been sideways. */
    fun onAngle(angle: Int): Boolean {
        if (angle < 0) return false
        val a = angle % 360
        val near = { center: Int -> val d = Math.abs(a - center); minOf(d, 360 - d) <= 25 }
        val portrait = if (naturalLandscape) near(90) || near(270) else near(0)
        val landscape = if (naturalLandscape) near(0) || near(180) else near(90) || near(270)
        if (landscape) armed = true
        return portrait && armed
    }
}
