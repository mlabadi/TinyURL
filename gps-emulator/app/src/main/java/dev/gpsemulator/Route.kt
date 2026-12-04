package dev.gpsemulator

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(val lat: Double, val lon: Double, val alt: Double = 0.0)

/** One emulated fix: where the device is, which way it is heading, and how fast. */
data class Fix(
    val point: GeoPoint,
    val bearingDeg: Float,
    val speedMps: Float,
    val finished: Boolean,
)

object Geo {
    private const val EARTH_RADIUS_M = 6_371_008.8

    /** Great-circle distance in metres (haversine). */
    fun distance(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Initial bearing from [a] to [b], 0..360 degrees clockwise from true north. */
    fun bearing(a: GeoPoint, b: GeoPoint): Double {
        val phi1 = Math.toRadians(a.lat)
        val phi2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /**
     * Point a fraction [t] (0..1) of the way from [a] to [b]. Linear in lat/lon, which is
     * accurate to well under a metre for the short segments of a typical test route.
     */
    fun interpolate(a: GeoPoint, b: GeoPoint, t: Double): GeoPoint {
        var dLon = b.lon - a.lon
        if (dLon > 180) dLon -= 360 else if (dLon < -180) dLon += 360 // cross the antimeridian the short way
        var lon = a.lon + dLon * t
        if (lon > 180) lon -= 360 else if (lon < -180) lon += 360
        return GeoPoint(a.lat + (b.lat - a.lat) * t, lon, a.alt + (b.alt - a.alt) * t)
    }
}

/** Moves along a polyline at constant speed. Pure logic, so it is unit-tested on the JVM. */
class RoutePlayer(points: List<GeoPoint>, private val speedMps: Double, private val loop: Boolean) {
    private val path: List<GeoPoint>
    private val cumulative: DoubleArray
    val totalLengthM: Double

    init {
        require(points.size >= 2) { "A route needs at least 2 points" }
        require(speedMps > 0) { "Speed must be greater than 0" }
        // When looping, close the path so the device drives back to the start instead of jumping.
        path = if (loop && points.first() != points.last()) points + points.first() else points
        cumulative = DoubleArray(path.size)
        for (i in 1 until path.size) cumulative[i] = cumulative[i - 1] + Geo.distance(path[i - 1], path[i])
        totalLengthM = cumulative.last()
        require(totalLengthM > 0) { "Route points are all identical" }
    }

    fun fixAt(elapsedSeconds: Double): Fix {
        var d = elapsedSeconds.coerceAtLeast(0.0) * speedMps
        if (d >= totalLengthM) {
            if (!loop) {
                val n = path.size
                return Fix(path[n - 1], Geo.bearing(path[n - 2], path[n - 1]).toFloat(), 0f, finished = true)
            }
            d %= totalLengthM
        }
        // Find the segment containing distance d (binary search over cumulative distances).
        var i = cumulative.binarySearch(d).let { if (it >= 0) it else -it - 2 }
        i = i.coerceIn(0, path.size - 2)
        // Skip zero-length segments (duplicate consecutive points).
        while (i < path.size - 2 && cumulative[i + 1] - cumulative[i] == 0.0) i++
        val a = path[i]
        val b = path[i + 1]
        val segLen = cumulative[i + 1] - cumulative[i]
        val t = if (segLen == 0.0) 0.0 else ((d - cumulative[i]) / segLen).coerceIn(0.0, 1.0)
        return Fix(Geo.interpolate(a, b, t), Geo.bearing(a, b).toFloat(), speedMps.toFloat(), finished = false)
    }
}

object RouteParser {
    /** Parses lines of "lat,lon[,alt]". Blank lines and lines starting with # are ignored. */
    fun parse(text: String): List<GeoPoint> =
        text.lineSequence().withIndex().mapNotNull { (idx, raw) ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
            val parts = line.split(',', ';').map { it.trim() }
            val nums = parts.map {
                it.toDoubleOrNull() ?: throw IllegalArgumentException("Line ${idx + 1}: '$it' is not a number")
            }
            if (nums.size !in 2..3) throw IllegalArgumentException("Line ${idx + 1}: expected lat,lon[,alt]")
            val (lat, lon) = nums
            if (lat !in -90.0..90.0) throw IllegalArgumentException("Line ${idx + 1}: latitude $lat out of range")
            if (lon !in -180.0..180.0) throw IllegalArgumentException("Line ${idx + 1}: longitude $lon out of range")
            GeoPoint(lat, lon, nums.getOrElse(2) { 0.0 })
        }.toList()
}
