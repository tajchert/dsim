package dev.tajchert.dsim.sensors

import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** One line of `dsim sensor list`. */
data class SensorReading(val name: String, val values: List<Double>, val listeners: Int?)

object SensorListParser {
    private val VALUES = Regex("""\bvalues=([^\s]*)""")
    private val LISTENERS = Regex("""\blisteners=(\d+)""")

    /** Parses `sensor list` output into readings keyed by the sensor's short name (first word of the line). */
    fun parse(output: String): Map<String, SensorReading> {
        val out = LinkedHashMap<String, SensorReading>()
        for (line in output.lineSequence()) {
            val name = line.trim().substringBefore(' ').takeIf { it.isNotEmpty() && line.contains("values=") } ?: continue
            val raw = VALUES.find(line)?.groupValues?.get(1) ?: continue
            val values = raw.split(',').mapNotNull { it.trim().toDoubleOrNull() }
            if (values.isEmpty()) continue
            out[name] = SensorReading(name, values, LISTENERS.find(line)?.groupValues?.get(1)?.toIntOrNull())
        }
        return out
    }

    fun format(v: Double): String = String.format(java.util.Locale.ROOT, "%.2f", if (v == 0.0) 0.0 else v)
}

/** Maps the light slider (0..STEPS) to lux on a logarithmic scale: 0 is dark, STEPS is [MAX_LUX]. */
object LuxScale {
    const val STEPS = 1000
    const val MAX_LUX = 40000

    val presets: List<Pair<String, Int>> = listOf(
        "Dark" to 0, "Indoor" to 300, "Office" to 500, "Overcast" to 1000, "Daylight" to 10000, "Sun" to 40000,
    )

    fun toLux(pos: Int): Int {
        val p = pos.coerceIn(0, STEPS)
        if (p == 0) return 0
        return MAX_LUX.toDouble().pow(p.toDouble() / STEPS).roundToInt().coerceIn(1, MAX_LUX)
    }

    fun toPos(lux: Double): Int {
        if (lux < 1.0) return 0
        return (log10(lux.coerceAtMost(MAX_LUX.toDouble())) / log10(MAX_LUX.toDouble()) * STEPS).roundToInt().coerceIn(1, STEPS)
    }

    fun label(lux: Int): String = if (lux >= 1000) String.format(java.util.Locale.ROOT, "%,d lux", lux) else "$lux lux"
}

/** Display names for the device poses `dsim state` reports. */
object Poses {
    fun label(pose: String): String = when (pose) {
        "portrait" -> "Upright"
        "reverse-portrait" -> "Upside down"
        "landscape" -> "Landscape left"
        "reverse-landscape" -> "Landscape right"
        "flat" -> "Flat, screen up"
        "face-down" -> "Face down"
        else -> pose.replace('-', ' ').replaceFirstChar { it.uppercase() }
    }

    /** The saved pose, or portrait when nothing is saved. */
    fun active(saved: String?): String = saved?.takeIf { it.isNotBlank() } ?: "portrait"
}
