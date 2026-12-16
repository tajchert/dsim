package dev.tajchert.dsim.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AppStatesTest {
    @Test
    fun parsesDsimSnapshotListJson() {
        // Captured from `dsim snapshot list --json`.
        val json = """[{"created": 1797384335524, "versionName": "3.0.0", "versionCode": 300, "apkSha256": "087d",
            "label": "Kanarek", "fromPort": 5602, "size": 18167, "name": "Onboarded user", "package": "pl.example.app"},
            {"created": 1, "versionName": null, "size": 0, "name": "x", "package": "a.b"}, {"name": "no package"}]"""
        val states = AppStates.parse(json)
        assertEquals(2, states.size)
        assertEquals(AppState("Onboarded user", "pl.example.app", 1797384335524, "3.0.0", 18167), states[0])
        assertNull(states[1].versionName)
        assertEquals(emptyList<AppState>(), AppStates.parse("[]"))
    }

    @Test
    fun namesFollowDsimRules() {
        assertNull(AppStates.nameError("Signed in (alice)", emptyList()))
        assertNull(AppStates.nameError("Zalogowany użytkownik", emptyList()))
        assertNotNull(AppStates.nameError("../x", emptyList()))
        assertNotNull(AppStates.nameError("a/b", emptyList()))
        assertNotNull(AppStates.nameError(" x", emptyList()))
        assertNotNull(AppStates.nameError("", emptyList()))
        assertNotNull(AppStates.nameError("dup", listOf("dup")))
    }
}
