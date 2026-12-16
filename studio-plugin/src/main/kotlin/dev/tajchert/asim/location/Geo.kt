package dev.tajchert.asim.location

import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class LatLon(val lat: Double, val lon: Double) {
    val isValid get() = lat in -90.0..90.0 && lon in -180.0..180.0 && !lat.isNaN() && !lon.isNaN()

    /** "52.22970, 21.01220" (5 decimals = about 1 m). */
    fun format(): String = String.format(Locale.ROOT, "%.5f, %.5f", lat, lon)

    /** asim argument form, trailing zeros trimmed. */
    fun latArg(): String = num(lat)
    fun lonArg(): String = num(lon)

    companion object {
        fun num(v: Double): String = String.format(Locale.ROOT, "%.6f", v).trimEnd('0').trimEnd('.')
    }
}

/** Distances, durations and Web Mercator math. Same earth radius as asim's haversine. */
object Geo {
    const val EARTH_RADIUS_M = 6_371_000.0
    const val TILE_SIZE = 256
    const val MAX_LAT = 85.05112878

    fun distanceM(a: LatLon, b: LatLon): Double {
        val la1 = Math.toRadians(a.lat)
        val la2 = Math.toRadians(b.lat)
        val dLa = la2 - la1
        val dLo = Math.toRadians(b.lon - a.lon)
        val h = sin(dLa / 2).let { it * it } + cos(la1) * cos(la2) * sin(dLo / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
    }

    fun pathLengthM(pts: List<LatLon>): Double = pts.zipWithNext().sumOf { (a, b) -> distanceM(a, b) }

    /** Seconds to cover [meters] at [kmh]; 0 for a non-positive speed. */
    fun durationS(meters: Double, kmh: Double): Double = if (kmh <= 0) 0.0 else meters / (kmh / 3.6)

    /** Initial bearing a -> b in degrees, 0 = north, clockwise. */
    fun bearingDeg(a: LatLon, b: LatLon): Double {
        val la1 = Math.toRadians(a.lat)
        val la2 = Math.toRadians(b.lat)
        val dLo = Math.toRadians(b.lon - a.lon)
        val y = sin(dLo) * cos(la2)
        val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLo)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    fun formatDistance(m: Double): String = when {
        m < 1000 -> "${m.roundToInt()} m"
        m < 100_000 -> String.format(Locale.ROOT, "%.1f km", m / 1000)
        else -> "${(m / 1000).roundToInt()} km"
    }

    fun formatDuration(seconds: Double): String {
        val s = seconds.roundToLong()
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${(s + 30) / 60} min"
            else -> {
                val m = (s + 30) / 60
                String.format(Locale.ROOT, "%d h %02d min", m / 60, m % 60)
            }
        }
    }

    // Web Mercator: world pixel coordinates at a (possibly fractional) zoom, 256 px tiles.
    fun worldSize(zoom: Double): Double = TILE_SIZE * Math.pow(2.0, zoom)

    fun lonToX(lon: Double, zoom: Double): Double = (lon + 180.0) / 360.0 * worldSize(zoom)

    fun latToY(lat: Double, zoom: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * worldSize(zoom)
    }

    fun xToLon(x: Double, zoom: Double): Double = x / worldSize(zoom) * 360.0 - 180.0

    fun yToLat(y: Double, zoom: Double): Double {
        val n = PI - 2 * PI * y / worldSize(zoom)
        return Math.toDegrees(atan(0.5 * (exp(n) - exp(-n))))
    }

    /** Wraps a longitude into -180..180. */
    fun wrapLon(lon: Double): Double {
        var l = (lon + 180) % 360
        if (l < 0) l += 360
        return l - 180
    }

    /**
     * Where [p] is along the route: meters from the start to the closest point on the polyline.
     * Uses a local equirectangular projection per segment (fine for route-sized segments).
     */
    fun alongM(route: List<LatLon>, p: LatLon): Double {
        if (route.size < 2) return 0.0
        var best = Double.MAX_VALUE
        var bestAlong = 0.0
        var acc = 0.0
        for ((a, b) in route.zipWithNext()) {
            val k = cos(Math.toRadians((a.lat + b.lat) / 2))
            val bx = (b.lon - a.lon) * k
            val by = b.lat - a.lat
            val px = (p.lon - a.lon) * k
            val py = p.lat - a.lat
            val len2 = bx * bx + by * by
            val t = if (len2 == 0.0) 0.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
            val dx = px - t * bx
            val dy = py - t * by
            val d = dx * dx + dy * dy
            val seg = distanceM(a, b)
            if (d < best) {
                best = d
                bestAlong = acc + t * seg
            }
            acc += seg
        }
        return bestAlong
    }
}
