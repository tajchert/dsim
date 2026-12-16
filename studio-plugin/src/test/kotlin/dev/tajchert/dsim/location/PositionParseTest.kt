package dev.tajchert.dsim.location

import dev.tajchert.dsim.DsimSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PositionParseTest {
    private fun state(position: String) = """{"devices":[{"port":5602,"app":"a/.B","settings":{},
        "live":{"location":{"enabled":true,"position":$position}}}]}"""

    @Test fun parsesBearingDuringRoute() {
        val p = DsimSnapshot.parse(state("""{"latitude":52.2299,"longitude":21.0124,"speed":13.9,
            "bearing":42.1,"source":"route"}""")).devices[0].live!!.position!!
        assertEquals(42.1, p.bearing!!, 1e-9)
        assertEquals("route", p.source)
    }

    @Test fun bearingIsOptional() {
        val p = DsimSnapshot.parse(state("""{"latitude":1,"longitude":2,"source":"fixed"}""")).devices[0].live!!.position!!
        assertNull(p.bearing)
    }
}
