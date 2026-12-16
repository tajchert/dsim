package dev.tajchert.dsim.keys

/** A key droidsim accepts (`dsim key PORT <code>`), with its label and tooltip. */
data class KeySpec(val code: String, val label: String, val tooltip: String)

object KeySpecs {
    const val NO_LAUNCHER = "droidsim has no launcher"

    val back = KeySpec("BACK", "Back", "Back. On the first screen this closes the app ($NO_LAUNCHER).")
    val home = KeySpec("HOME", "Home", "Home. $NO_LAUNCHER, so the key goes to the app.")
    val recents = KeySpec("APP_SWITCH", "Recents", "Recents (APP_SWITCH). $NO_LAUNCHER, so the key goes to the app.")
    val menu = KeySpec("MENU", "Menu", "Menu")

    val navigation = listOf(back, home, recents, menu)

    val enter = KeySpec("ENTER", "Enter", "Enter")
    val tab = KeySpec("TAB", "Tab", "Tab")
    val escape = KeySpec("ESCAPE", "Esc", "Escape")
    val delete = KeySpec("DEL", "Delete", "Delete (backspace)")
    val editing = listOf(enter, tab, escape, delete)

    val dpadUp = KeySpec("DPAD_UP", "Up", "D-pad up")
    val dpadDown = KeySpec("DPAD_DOWN", "Down", "D-pad down")
    val dpadLeft = KeySpec("DPAD_LEFT", "Left", "D-pad left")
    val dpadRight = KeySpec("DPAD_RIGHT", "Right", "D-pad right")
    val dpadCenter = KeySpec("DPAD_CENTER", "OK", "D-pad center")

    val volumeUp = KeySpec("VOLUME_UP", "Volume up", "Volume up")
    val volumeDown = KeySpec("VOLUME_DOWN", "Volume down", "Volume down")
    val power = KeySpec("POWER", "Power", "Power")
    val hardware = listOf(volumeUp, volumeDown, power)
}

/** Most-recent-first list of typed strings without duplicates. */
class TextHistory(private val max: Int = 10) {
    private val items = ArrayDeque<String>()
    val entries: List<String> get() = items.toList()

    fun add(text: String) {
        if (text.isBlank()) return
        items.remove(text)
        items.addFirst(text)
        while (items.size > max) items.removeLast()
    }
}
