package dev.tajchert.asim.display

import dev.tajchert.asim.LiveDisplay
import dev.tajchert.asim.SavedSettings
import dev.tajchert.asim.SizePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayLogicTest {
    private val presets = listOf(
        SizePreset("phone", 1080, 2400, 420),
        SizePreset("tablet", 2560, 1600, 320),
        SizePreset("tablet-portrait", 1600, 2560, 320),
        SizePreset("wear", 454, 454, 320),
    )

    private fun saved(size: List<Int>? = null, rotate: Int? = null, night: String? = null) =
        SavedSettings(size, rotate, night, null, null, null, false, null)

    @Test
    fun conversion() {
        assertEquals(411, DisplayLogic.pxToDp(1080, 420))
        assertEquals(1079, DisplayLogic.dpToPx(411, 420))
        assertEquals(1280, DisplayLogic.pxToDp(2560, 320) )
    }

    @Test
    fun activePresetFromLivePortrait() {
        assertEquals("phone", DisplayLogic.activePreset(presets, LiveDisplay(1080, 2400, 0, 420, null), null))
    }

    @Test
    fun activePresetUndoesRotation() {
        // Natural 2560x1600 rotated by 90 reports 1600x2560.
        val live = LiveDisplay(1600, 2560, 90, 320, null)
        assertEquals("tablet", DisplayLogic.activePreset(presets, live, null))
        assertEquals("tablet-portrait", DisplayLogic.activePreset(presets, LiveDisplay(1600, 2560, 0, 320, null), null))
    }

    @Test
    fun activePresetKeepsDpAcrossDensity() {
        // tablet at 420 dpi = 3360x2100 px, same dp
        assertEquals("tablet", DisplayLogic.activePreset(presets, LiveDisplay(3360, 2100, 0, 420, null), null))
    }

    @Test
    fun activePresetFallsBackToSaved() {
        assertEquals("phone", DisplayLogic.activePreset(presets, null, listOf(1080, 2400)))
        assertNull(DisplayLogic.activePreset(presets, null, listOf(999, 777)))
        assertNull(DisplayLogic.activePreset(presets, null, null))
    }

    @Test
    fun parseDp() {
        val r = DisplayLogic.parseCustom(" 411", "891 ", SizeUnit.DP, 420) as CustomSize.Valid
        assertEquals("411x891dp", r.arg)
    }

    @Test
    fun parsePx() {
        val r = DisplayLogic.parseCustom("1080", "2400", SizeUnit.PX, 420) as CustomSize.Valid
        assertEquals("1080x2400", r.arg)
    }

    @Test
    fun parseValidation() {
        assertEquals(CustomSize.Incomplete, DisplayLogic.parseCustom("", "", SizeUnit.PX, 420))
        assertEquals(CustomSize.Incomplete, DisplayLogic.parseCustom("500", "", SizeUnit.PX, 420))
        assertTrue(DisplayLogic.parseCustom("99", "500", SizeUnit.PX, 420) is CustomSize.Invalid)
        assertTrue(DisplayLogic.parseCustom("500", "8001", SizeUnit.PX, 420) is CustomSize.Invalid)
        assertTrue(DisplayLogic.parseCustom("5x", "500", SizeUnit.PX, 420) is CustomSize.Invalid)
        assertTrue(DisplayLogic.parseCustom("-5", "500", SizeUnit.PX, 420) is CustomSize.Invalid)
        // dp bounds depend on density: 8000 px at 420 dpi is 3047 dp
        assertEquals(39..3047, DisplayLogic.range(SizeUnit.DP, 420))
        assertTrue(DisplayLogic.parseCustom("3048", "500", SizeUnit.DP, 420) is CustomSize.Invalid)
        assertTrue(DisplayLogic.parseCustom("3047", "500", SizeUnit.DP, 420) is CustomSize.Valid)
    }

    @Test
    fun summaries() {
        assertEquals("Landscape", DisplayLogic.rotationLabel(90))
        assertEquals("Reverse landscape", DisplayLogic.rotationLabel(270))
        assertEquals(NightMode.ON, DisplayLogic.effectiveNight("yes", saved(night = "no")))
        assertEquals(NightMode.OFF, DisplayLogic.effectiveNight(null, saved(night = "no")))
        assertNull(DisplayLogic.effectiveNight(null, saved()))
        assertEquals("tablet, rotation 90, dark",
            DisplayLogic.savedSummary(saved(listOf(2560, 1600), 90, "yes"), presets, 320))
        assertEquals("1000×1000 px", DisplayLogic.savedSummary(saved(listOf(1000, 1000)), presets, 320))
        assertNull(DisplayLogic.savedSummary(saved(), presets))
        assertEquals("1080×2400 px · 411×914 dp · 420 dpi · rotation 0°",
            DisplayLogic.liveLine(LiveDisplay(1080, 2400, 0, 420, null)))
        assertEquals("Phone small", DisplayLogic.presetTitle("phone-small"))
        assertEquals("1280×800 dp", DisplayLogic.presetDpLabel(presets[1]))
    }
}
