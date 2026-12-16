package dev.tajchert.dsim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DsimModelTest {
    private fun fixture() = javaClass.getResource("/state.json")!!.readText()

    @Test
    fun parsesRealDsimState() {
        val s = DsimSnapshot.parse(fixture())
        assertEquals("0.2.0", s.version)
        assertEquals(listOf(5600, 5602), s.devices.map { it.port })
        assertTrue(s.devices[0].isStudio)
        assertFalse(s.devices[0].appRunning)
        assertNull(s.devices[0].live)
        val agent = s.devices[1]
        assertTrue(agent.appRunning)
        assertEquals("set", agent.settings.locationKind)
        assertEquals(listOf(52.2297, 21.0122), agent.settings.locationArgs)
        assertEquals("yes", agent.settings.night)
        assertEquals(1080, agent.live!!.display!!.width)
        assertEquals(411, agent.live!!.display!!.widthDp)
        assertEquals(52.2297, agent.live!!.position!!.latitude, 1e-9)
        val tablet = s.presets.first { it.name == "tablet" }
        assertEquals(1280 to 800, tablet.widthDp to tablet.heightDp)
        assertTrue("flat" in s.poses)
    }

    @Test
    fun routeSettings() {
        val json = """{"version":"0.2.0","presets":{},"poses":[],"devices":[{"port":5602,"serial":"127.0.0.1:5602",
            "role":"agent","settings":{"location":{"kind":"route","points":"52,21,0;52.1,21,10","loop":true},
            "size":[2560,1600],"rotate":90},"live":null}]}"""
        val d = DsimSnapshot.parse(json).devices.single()
        assertEquals("route", d.settings.locationKind)
        assertTrue(d.settings.routeLoop)
        assertEquals(listOf(2560, 1600), d.settings.size)
        assertEquals(90, d.settings.rotate)
        assertFalse(d.settings.isEmpty)
    }
}

class LiveSensorsTest {
    private fun json(live: String) = """{"version":"0.3.4","presets":{},"poses":[],"devices":[{"port":5602,
        "serial":"127.0.0.1:5602","role":"agent","settings":{},"live":$live}]}"""

    @Test
    fun parsesSensorsText() {
        val d = DsimSnapshot.parse(json("""{"night":"no","sensors":"light values=300.0 listeners=1"}""")).devices.single()
        assertEquals("light values=300.0 listeners=1", d.live!!.sensors)
        assertEquals(300.0, dev.tajchert.dsim.sensors.SensorListParser.parse(d.live!!.sensors!!)["light"]!!.values[0], 0.0)
    }

    @Test
    fun missingOrNullSensorsIsNull() {
        assertNull(DsimSnapshot.parse(json("""{"night":"no"}""")).devices.single().live!!.sensors)
        assertNull(DsimSnapshot.parse(json("""{"sensors":null}""")).devices.single().live!!.sensors)
    }
}

class DsimCliVersionTest {
    @Test
    fun versionCheck() {
        assertTrue(DsimCli.isTooOld("0.2.0"))
        assertTrue(DsimCli.isTooOld("0.3.0"))
        assertFalse(DsimCli.isTooOld("0.3.1"))
        assertFalse(DsimCli.isTooOld("0.10.1"))
        assertFalse(DsimCli.isTooOld("1.0"))
    }
}
