package com.liqasto.app

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.roundToInt

/** Pure calculations, kept free of Android classes so they can be unit tested. */
object Geo {

    /**
     * Which way the user is facing, in degrees clockwise from magnetic north.
     *
     * [r] is the 3x3 matrix from SensorManager.getRotationMatrixFromVector. We add up the
     * direction of the phone's top edge and the direction its back faces. Lying flat, the top
     * edge decides; held upright, the back does; in between they agree. So the compass works
     * however the phone is tilted.
     */
    fun heading(r: FloatArray): Float {
        val east = r[1] - r[2]
        val north = r[4] - r[5]
        return normalize(Math.toDegrees(atan2(east, north).toDouble()).toFloat())
    }

    /** Wraps any angle into 0..360. */
    fun normalize(degrees: Float): Float = ((degrees % 360f) + 360f) % 360f

    /**
     * Whether stores must be downloaded again. We know every store within [radius] of where we
     * last searched. After moving [moved] metres, a store at [nearest] metres is guaranteed to be
     * the closest one only while the circle around us still fits inside the searched circle.
     * [nearest] is null when no known store is suitable; then we search wider, and once
     * [maxRadius] has been searched, only after moving a good distance.
     */
    fun needsNewSearch(radius: Float, maxRadius: Float, moved: Float, nearest: Float?): Boolean =
        if (nearest == null) radius < maxRadius || moved > 5_000f else moved + nearest > radius

    fun formatDistance(meters: Float, locale: Locale): String =
        if (meters < 995f) "${(meters / 5).roundToInt() * 5} m"
        else String.format(locale, "%.1f km", meters / 1000f)
}
