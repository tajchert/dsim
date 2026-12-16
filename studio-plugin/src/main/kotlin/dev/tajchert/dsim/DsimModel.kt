package dev.tajchert.dsim

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** A size preset from `dsim state`: pixels at [dpi]; dsim scales it to keep the dp size on any density. */
data class SizePreset(val name: String, val widthPx: Int, val heightPx: Int, val dpi: Int) {
    val widthDp get() = widthPx * 160 / dpi
    val heightDp get() = heightPx * 160 / dpi
}

data class Position(val latitude: Double, val longitude: Double, val altitude: Double?, val accuracy: Double?,
                    val speed: Double?, val source: String?,
                    /** Degrees clockwise from north while moving along a route; null when unknown. */
                    val bearing: Double? = null)

data class LiveDisplay(val width: Int, val height: Int, val rotation: Int, val densityDpi: Int, val profileSize: String?) {
    val widthDp get() = width * 160 / densityDpi
    val heightDp get() = height * 160 / densityDpi
}

/** What the running app currently sees. Null fields: that query failed. [sensors] is the raw `sensor list` text. */
data class LiveState(val display: LiveDisplay?, val locationEnabled: Boolean?, val position: Position?, val night: String?,
                     val sensors: String? = null)

/**
 * Settings dsim saved for a device (re-applied on every app start). Mirrors
 * `~/.apksim/dsim/<port>.settings.json`; absent = not set.
 */
data class SavedSettings(
    /** [width, height] px at rotation 0. */
    val size: List<Int>?,
    /** 0, 90, 180, 270. */
    val rotate: Int?,
    /** "yes", "no", "auto". */
    val night: String?,
    /** kind = "set" | "route" | "on" | "off". */
    val locationKind: String?,
    /** For kind "set": lat, lon[, alt[, acc]]. */
    val locationArgs: List<Double>?,
    /** For kind "route": dsim points "lat,lon[,alt],dt;...". */
    val routePoints: String?,
    val routeLoop: Boolean,
    val pose: String?,
) {
    val isEmpty get() = size == null && rotate == null && night == null && locationKind == null && pose == null
}

data class DeviceState(
    val port: Int,
    val serial: String,
    val instance: String,
    /** "studio" (port 5600, the IDE's device) or "agent". */
    val role: String,
    val pid: Int?,
    /** Resumed activity "pkg/.Activity", or null when no app runs (then [live] is null too). */
    val app: String?,
    val settings: SavedSettings,
    val live: LiveState?,
) {
    val isStudio get() = role == "studio"
    val appRunning get() = app != null || live != null
    val label get() = (if (isStudio) "droidsim" else "droidsim agent") + " ($serial)"
}

data class DsimSnapshot(
    val version: String,
    val presets: List<SizePreset>,
    val poses: List<String>,
    val devices: List<DeviceState>,
) {
    fun device(port: Int?) = devices.firstOrNull { it.port == port }

    companion object {
        val EMPTY = DsimSnapshot("", emptyList(), emptyList(), emptyList())

        /** Parses `dsim state` output. Throws on malformed JSON. */
        fun parse(json: String): DsimSnapshot {
            val root = JsonParser.parseString(json).asJsonObject
            val presets = root.obj("presets")?.entrySet()?.map { (name, v) ->
                val a = v.asJsonArray
                SizePreset(name, a[0].asInt, a[1].asInt, a[2].asInt)
            } ?: emptyList()
            return DsimSnapshot(
                version = root.str("version") ?: "",
                presets = presets,
                poses = root.get("poses")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asString } ?: emptyList(),
                devices = root.get("devices")?.asJsonArray?.map { parseDevice(it.asJsonObject) } ?: emptyList(),
            )
        }

        private fun parseDevice(o: JsonObject): DeviceState {
            val s = o.obj("settings") ?: JsonObject()
            val loc = s.obj("location")
            val settings = SavedSettings(
                size = s.get("size")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asInt },
                rotate = s.int("rotate"),
                night = s.str("night"),
                locationKind = loc?.str("kind"),
                locationArgs = loc?.get("args")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asDouble },
                routePoints = loc?.str("points"),
                routeLoop = loc?.get("loop")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
                pose = s.str("pose"),
            )
            val live = o.obj("live")?.let { l ->
                val d = l.obj("display")?.let {
                    LiveDisplay(it.int("width") ?: 0, it.int("height") ?: 0, it.int("rotation") ?: 0,
                        it.int("densityDpi") ?: 420, it.str("profileSize"))
                }
                val lo = l.obj("location")
                val p = lo?.obj("position")?.let {
                    Position(it.dbl("latitude") ?: 0.0, it.dbl("longitude") ?: 0.0, it.dbl("altitude"),
                        it.dbl("accuracy"), it.dbl("speed"), it.str("source"), it.dbl("bearing"))
                }
                LiveState(d, lo?.get("enabled")?.takeIf { it.isJsonPrimitive }?.asBoolean, p, l.str("night"), l.str("sensors"))
            }
            return DeviceState(
                port = o.int("port") ?: 0,
                serial = o.str("serial") ?: "",
                instance = o.str("instance") ?: "",
                role = o.str("role") ?: "agent",
                pid = o.int("pid"),
                app = o.str("app"),
                settings = settings,
                live = live,
            )
        }

        private fun JsonObject.prim(k: String): JsonElement? = get(k)?.takeIf { it.isJsonPrimitive }
        private fun JsonObject.obj(k: String): JsonObject? = get(k)?.takeIf { it.isJsonObject }?.asJsonObject
        private fun JsonObject.str(k: String): String? = prim(k)?.asString
        private fun JsonObject.int(k: String): Int? = prim(k)?.asNumber?.toInt()
        private fun JsonObject.dbl(k: String): Double? = prim(k)?.asDouble
    }
}
