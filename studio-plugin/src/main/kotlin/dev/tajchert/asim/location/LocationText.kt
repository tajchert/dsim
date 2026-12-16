package dev.tajchert.asim.location

import java.io.StringReader
import java.time.OffsetDateTime
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource

/** Parsing of user-typed coordinates. */
object Coords {
    private val SPLIT = Regex("""[\s,;]+""")

    /** "52.2297, 21.0122", "52.2297 21.0122", "52.2297;21.0122" -> LatLon, or null if not a valid pair. */
    fun parsePair(text: String): LatLon? {
        val parts = text.trim().trim('(', ')', '[', ']').split(SPLIT).filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lon = parts[1].toDoubleOrNull() ?: return null
        return LatLon(lat, lon).takeIf { it.isValid }
    }

    /** Error text for a latitude field, or null when valid. */
    fun latError(text: String): String? = axisError(text, 90.0, "Latitude")

    fun lonError(text: String): String? = axisError(text, 180.0, "Longitude")

    private fun axisError(text: String, max: Double, name: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return "Enter a $name"
        val v = t.toDoubleOrNull() ?: return "Not a number"
        return if (v.isNaN() || v < -max || v > max) "$name must be between -${max.toInt()} and ${max.toInt()}" else null
    }
}

/** A route preview: points plus whether the source had its own timing. */
data class RouteData(val points: List<LatLon>, val hasTimes: Boolean = false)

/** Route text formats the plugin previews; asim itself parses the same formats when it plays them. */
object Routes {
    private val LINE_SPLIT = Regex("[;\n\r]")
    private val FIELD_SPLIT = Regex("""[,\s]+""")

    /** asim inline route: "lat,lon;lat,lon;...". */
    fun encodeInline(pts: List<LatLon>): String = pts.joinToString(";") { "${it.latArg()},${it.lonArg()}" }

    /**
     * Text routes as asim reads them: one "LAT,LON[,DT]" per line or ';'-separated, '#' comments,
     * a header line starting with "lat" skipped. Throws IllegalArgumentException on a bad point.
     */
    fun parseText(text: String): RouteData {
        val pts = mutableListOf<LatLon>()
        var times = false
        for (raw0 in text.split(LINE_SPLIT)) {
            val raw = raw0.substringBefore('#').trim()
            if (raw.isEmpty() || raw.lowercase().startsWith("lat")) continue
            val f = raw.split(FIELD_SPLIT).filter { it.isNotEmpty() }.map {
                it.toDoubleOrNull() ?: throw IllegalArgumentException("Bad route point: $raw")
            }
            if (f.size < 2) throw IllegalArgumentException("Bad route point: $raw")
            val p = LatLon(f[0], f[1])
            if (!p.isValid) throw IllegalArgumentException("Out of range: $raw")
            if (f.size > 2) times = true
            pts += p
        }
        return RouteData(pts, times)
    }

    /**
     * Points saved by asim (`settings.location.points`): "lat,lon[,alt],dt;...". Only lat/lon are kept.
     * Returns an empty list on malformed input.
     */
    fun parseSaved(spec: String?): List<LatLon> {
        if (spec.isNullOrBlank()) return emptyList()
        return spec.split(';').mapNotNull { p ->
            val f = p.split(',')
            if (f.size < 2) return@mapNotNull null
            val lat = f[0].trim().toDoubleOrNull() ?: return@mapNotNull null
            val lon = f[1].trim().toDoubleOrNull() ?: return@mapNotNull null
            LatLon(lat, lon).takeIf { it.isValid }
        }
    }

    /** GPX: trkpt / rtept, else wpt (like asim). hasTimes when every point has a parseable <time>. */
    fun parseGpx(xml: String): RouteData = parseGpx(InputSource(StringReader(xml)))

    /** From bytes, so the XML parser detects the file's encoding itself. */
    fun parseGpx(input: java.io.InputStream): RouteData = parseGpx(InputSource(input))

    private fun parseGpx(source: InputSource): RouteData {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }
        val doc = dbf.newDocumentBuilder().parse(source)
        fun nodes(name: String): List<Element> {
            val nl = doc.getElementsByTagNameNS("*", name)
            return (0 until nl.length).map { nl.item(it) as Element }
        }
        val els = (nodes("trkpt") + nodes("rtept")).ifEmpty { nodes("wpt") }
        var allTimes = els.isNotEmpty()
        val pts = els.mapNotNull { e ->
            val time = e.getElementsByTagNameNS("*", "time").let { if (it.length > 0) it.item(0).textContent else null }
            if (time == null || runCatching { OffsetDateTime.parse(time.trim()) }.isFailure) allTimes = false
            val lat = e.getAttribute("lat").toDoubleOrNull() ?: return@mapNotNull null
            val lon = e.getAttribute("lon").toDoubleOrNull() ?: return@mapNotNull null
            LatLon(lat, lon).takeIf { it.isValid }
        }
        return RouteData(pts, allTimes && pts.size >= 2)
    }

    /** Routes longer than this stay view-only on the map (editing and undo copies get slow). */
    const val MAX_EDITABLE_POINTS = 200

    fun isEditable(pointCount: Int) = pointCount <= MAX_EDITABLE_POINTS

    /** Picks GPX or text by content, from a file's raw bytes (GPX is decoded by the XML parser). */
    fun parseAny(bytes: ByteArray): RouteData {
        val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        return if (text.trimStart().startsWith("<")) parseGpx(java.io.ByteArrayInputStream(bytes)) else parseText(text)
    }

    /** Picks GPX or text by content. */
    fun parseAny(text: String): RouteData =
        if (text.trimStart().startsWith("<")) parseGpx(text) else parseText(text)
}

data class Place(val name: String, val pos: LatLon) {
    fun encode(): String = "${name.replace('|', '/')}|${pos.latArg()}|${pos.lonArg()}"

    companion object {
        /** "name|lat|lon" -> Place, or null when malformed. */
        fun decode(s: String): Place? {
            val i = s.lastIndexOf('|')
            if (i <= 0) return null
            val j = s.lastIndexOf('|', i - 1)
            if (j < 0) return null
            val lat = s.substring(j + 1, i).toDoubleOrNull() ?: return null
            val lon = s.substring(i + 1).toDoubleOrNull() ?: return null
            val p = LatLon(lat, lon)
            val name = s.substring(0, j).trim()
            return if (p.isValid && name.isNotEmpty()) Place(name, p) else null
        }

        val DEFAULTS = listOf(
            Place("Googleplex", LatLon(37.422, -122.0841)),
            Place("London", LatLon(51.5074, -0.1278)),
            Place("Warsaw", LatLon(52.2297, 21.0122)),
            Place("New York", LatLon(40.7580, -73.9855)),
            Place("Tokyo", LatLon(35.6812, 139.7671)),
            Place("Sydney", LatLon(-33.8568, 151.2153)),
        )
    }
}
