package com.techdevourer.anycraft.map

import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

data class GeoPoint(val latitude: Double, val longitude: Double) {
    /** Position on the square world map used by web maps: 0..1 from west to east and from north to south. */
    val worldX: Double get() = (longitude + 180) / 360
    val worldY: Double
        get() {
            val lat = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE) * PI / 180
            return (1 - ln(tan(lat) + 1 / cos(lat)) / PI) / 2
        }

    fun distanceTo(other: GeoPoint): Double {
        val lat1 = latitude.radians
        val lat2 = other.latitude.radians
        val a = sin((lat2 - lat1) / 2).squared +
            cos(lat1) * cos(lat2) * sin((other.longitude - longitude).radians / 2).squared
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Direction to [other] in degrees, 0 = north, 90 = east. */
    fun bearingTo(other: GeoPoint): Double {
        val lat1 = latitude.radians
        val lat2 = other.latitude.radians
        val step = (other.longitude - longitude).radians
        val y = sin(step) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(step)
        return (atan2(y, x) * 180 / PI + 360) % 360
    }

    companion object {
        const val MAX_LATITUDE = 85.0511
        private const val EARTH_RADIUS_M = 6_371_000.0

        fun fromWorld(x: Double, y: Double) = GeoPoint(
            latitude = atan(sinh(PI * (1 - 2 * y))) * 180 / PI,
            longitude = (x - floor(x)) * 360 - 180,
        )
    }
}

private val Double.radians get() = this * PI / 180
private val Double.squared get() = this * this

private val compassNames = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

/** "N", "NE" and so on for a direction in degrees. */
fun compassName(degrees: Double): String = compassNames[((degrees % 360 + 360) % 360 / 45).roundToInt() % 8]

fun distanceText(meters: Double): String = when {
    meters < 1000 -> "${meters.roundToInt()} m"
    meters < 100_000 -> String.format(Locale.US, "%.1f km", meters / 1000)
    else -> "${(meters / 1000).roundToInt()} km"
}

fun ageText(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min"
    seconds < 86_400 -> "${seconds / 3600} h"
    else -> "${seconds / 86_400} days"
}
