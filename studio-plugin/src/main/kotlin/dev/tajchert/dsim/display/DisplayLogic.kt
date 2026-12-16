package dev.tajchert.dsim.display

import dev.tajchert.dsim.LiveDisplay
import dev.tajchert.dsim.SavedSettings
import dev.tajchert.dsim.SizePreset
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

enum class SizeUnit(val label: String) { DP("dp"), PX("px") }

enum class NightMode(val arg: String, val label: String) {
    OFF("off", "Light"), ON("on", "Dark"), AUTO("auto", "Auto");

    companion object {
        /** Maps dsim's "yes"/"no"/"auto" (live and saved) to a mode; null when unknown. */
        fun fromState(value: String?): NightMode? = when (value) {
            "yes" -> ON
            "no" -> OFF
            "auto" -> AUTO
            else -> null
        }
    }
}

/** Result of parsing the custom size fields. */
sealed class CustomSize {
    /** Fields not filled in yet: no message, apply stays disabled. */
    object Incomplete : CustomSize()
    data class Invalid(val message: String) : CustomSize()

    /** [arg] is the argument for `dsim size`, e.g. "411x891dp" or "1080x2400". */
    data class Valid(val width: Int, val height: Int, val unit: SizeUnit, val arg: String) : CustomSize()
}

/** Pure display logic: dp/px conversion, preset matching, input parsing, labels. */
object DisplayLogic {
    const val MIN_PX = 100
    const val MAX_PX = 8000
    const val DEFAULT_DPI = 420
    private const val DP_TOLERANCE = 2

    fun pxToDp(px: Int, dpi: Int): Int = (px * 160.0 / dpi).roundToInt()
    fun dpToPx(dp: Int, dpi: Int): Int = (dp * dpi / 160.0).roundToInt()

    fun isSideways(rotation: Int) = rotation == 90 || rotation == 270

    /** Size at rotation 0: the live display is already rotated, saved sizes never are. */
    fun naturalSize(width: Int, height: Int, rotation: Int): Pair<Int, Int> =
        if (isSideways(rotation)) height to width else width to height

    /** Name of the preset whose dp size equals the live display (rotation undone), else the saved size. */
    fun activePreset(presets: List<SizePreset>, live: LiveDisplay?, savedSize: List<Int>?, savedDpi: Int = DEFAULT_DPI): String? {
        if (live != null && live.width > 0 && live.height > 0) {
            val (w, h) = naturalSize(live.width, live.height, live.rotation)
            return matchDp(presets, pxToDp(w, live.densityDpi), pxToDp(h, live.densityDpi))
        }
        if (savedSize != null && savedSize.size == 2) {
            return matchDp(presets, pxToDp(savedSize[0], savedDpi), pxToDp(savedSize[1], savedDpi))
        }
        return null
    }

    private fun matchDp(presets: List<SizePreset>, wDp: Int, hDp: Int): String? =
        presets.firstOrNull {
            abs(pxToDp(it.widthPx, it.dpi) - wDp) <= DP_TOLERANCE && abs(pxToDp(it.heightPx, it.dpi) - hDp) <= DP_TOLERANCE
        }?.name

    /** "Phone small" for "phone-small". */
    fun presetTitle(name: String): String =
        if (name == "tv") "TV" else name.replace('-', ' ').replaceFirstChar { it.uppercase() }

    fun presetDpLabel(p: SizePreset) = "${pxToDp(p.widthPx, p.dpi)}×${pxToDp(p.heightPx, p.dpi)} dp"

    /** Allowed value range for one side in [unit] at [dpi]. */
    fun range(unit: SizeUnit, dpi: Int): IntRange = when (unit) {
        SizeUnit.PX -> MIN_PX..MAX_PX
        SizeUnit.DP -> ceil(MIN_PX * 160.0 / dpi).toInt()..floor(MAX_PX * 160.0 / dpi).toInt()
    }

    fun parseCustom(widthText: String, heightText: String, unit: SizeUnit, dpi: Int): CustomSize {
        val wt = widthText.trim()
        val ht = heightText.trim()
        if (wt.isEmpty() && ht.isEmpty()) return CustomSize.Incomplete
        val range = range(unit, if (dpi > 0) dpi else DEFAULT_DPI)
        fun side(name: String, text: String): Pair<Int?, String?> {
            if (text.isEmpty()) return null to null
            val v = text.takeIf { it.length <= 6 && it.all(Char::isDigit) }?.toInt()
                ?: return null to "$name must be a whole number"
            if (v !in range) return null to "$name must be ${range.first}–${range.last} ${unit.label}"
            return v to null
        }
        val (w, wErr) = side("Width", wt)
        val (h, hErr) = side("Height", ht)
        (wErr ?: hErr)?.let { return CustomSize.Invalid(it) }
        if (w == null || h == null) return CustomSize.Incomplete
        val arg = if (unit == SizeUnit.DP) "${w}x${h}dp" else "${w}x$h"
        return CustomSize.Valid(w, h, unit, arg)
    }

    fun rotationLabel(rotation: Int): String = when (rotation) {
        90 -> "Landscape"
        180 -> "Reverse portrait"
        270 -> "Reverse landscape"
        else -> "Portrait"
    }

    /** Live rotation if the app runs, else the saved one, else 0. */
    fun effectiveRotation(live: LiveDisplay?, saved: SavedSettings): Int = live?.rotation ?: saved.rotate ?: 0

    fun effectiveNight(liveNight: String?, saved: SavedSettings): NightMode? =
        NightMode.fromState(liveNight) ?: NightMode.fromState(saved.night)

    /** "1080x2400 px · 411x914 dp · 420 dpi · rotation 0". */
    fun liveLine(d: LiveDisplay): String =
        "${d.width}×${d.height} px · ${d.widthDp}×${d.heightDp} dp · ${d.densityDpi} dpi · rotation ${d.rotation}°"

    /** What dsim keeps and re-applies on app start, e.g. "tablet, rotation 90, dark"; null when nothing is saved. */
    fun savedSummary(s: SavedSettings, presets: List<SizePreset>, dpi: Int = DEFAULT_DPI): String? {
        val parts = ArrayList<String>()
        s.size?.takeIf { it.size == 2 }?.let {
            parts += activePreset(presets, null, it, dpi) ?: "${it[0]}×${it[1]} px"
        }
        s.rotate?.let { parts += "rotation $it" }
        NightMode.fromState(s.night)?.let { parts += when (it) { NightMode.ON -> "dark"; NightMode.OFF -> "light"; NightMode.AUTO -> "auto theme" } }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
}
