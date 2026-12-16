package dev.tajchert.asim.location

import dev.tajchert.asim.AsimSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PositionParseTest {
    private fun state(position: String) = """{"devices":[{"port":5602,"app":"a/.B","settings":{},
        "live":{"location":{"enabled":true,"position":$position}}}]}"""

    @Test fun parsesBearingDuringRoute() {
        val p = AsimSnapshot.parse(state("""{"latitude":52.2299,"longitude":21.0124,"speed":13.9,
            "bearing":42.1,"source":"route"}""")).devices[0].live!!.position!!
        assertEquals(42.1, p.bearing!!, 1e-9)
        assertEquals("route", p.source)
    }

    @Test fun bearingIsOptional() {
        val p = AsimSnapshot.parse(state("""{"latitude":1,"longitude":2,"source":"fixed"}""")).devices[0].live!!.position!!
        assertNull(p.bearing)
    }
}

class RouteEditableTest {
    @org.junit.Test
    fun largeRoutesStayNonEditable() {
        org.junit.Assert.assertTrue(Routes.isEditable(Routes.MAX_EDITABLE_POINTS))
        org.junit.Assert.assertFalse(Routes.isEditable(Routes.MAX_EDITABLE_POINTS + 1))
    }

    @org.junit.Test
    fun parseAnyFromBytesDetectsEncoding() {
        val gpx = """<?xml version="1.0" encoding="ISO-8859-1"?><gpx><trk><trkseg>
            <trkpt lat="52.0" lon="21.0"><name>Łódź</name></trkpt><trkpt lat="52.1" lon="21.1"/></trkseg></trk></gpx>"""
        val d = Routes.parseAny(gpx.toByteArray(Charsets.ISO_8859_1))
        org.junit.Assert.assertEquals(2, d.points.size)
        org.junit.Assert.assertEquals(2, Routes.parseAny("﻿52,21\n52.1,21.1".toByteArray()).points.size)
    }
}
