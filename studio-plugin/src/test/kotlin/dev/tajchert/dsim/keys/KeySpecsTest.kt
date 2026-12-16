package dev.tajchert.dsim.keys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeySpecsTest {
    @Test fun codesAreUniqueAndUppercase() {
        val all = KeySpecs.navigation + KeySpecs.editing + KeySpecs.hardware
        assertEquals(all.size, all.map { it.code }.toSet().size)
        assertTrue(all.all { it.code == it.code.uppercase() })
    }

    @Test fun launcherNoteOnHomeRecentsBack() {
        listOf(KeySpecs.back, KeySpecs.home, KeySpecs.recents).forEach { assertTrue(it.tooltip.contains("no launcher")) }
    }

    @Test fun historyKeepsRecentUnique() {
        val h = TextHistory(3)
        listOf("a", "b", "c", "a", "d", " ").forEach(h::add)
        assertEquals(listOf("d", "a", "c"), h.entries)
    }
}
