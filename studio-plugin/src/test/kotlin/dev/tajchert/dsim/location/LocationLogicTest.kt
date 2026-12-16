package dev.tajchert.dsim.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
    private val warsaw = LatLon(52.2297, 21.0122)
    private val london = LatLon(51.5074, -0.1278)

    @Test fun haversineMatchesKnownDistance() {
        assertEquals(1_449_000.0, Geo.distanceM(warsaw, london), 5_000.0)
        assertEquals(0.0, Geo.distanceM(warsaw, warsaw), 1e-9)
    }

    @Test fun pathLengthAndDuration() {
        val a = LatLon(0.0, 0.0)
        val b = LatLon(0.0, 0.01)
        val c = LatLon(0.0, 0.02)
        val len = Geo.pathLengthM(listOf(a, b, c))
        assertEquals(2 * Geo.distanceM(a, b), len, 1e-6)
        assertEquals(len / (5 / 3.6), Geo.durationS(len, 5.0), 1e-6)
        assertEquals(0.0, Geo.durationS(len, 0.0), 0.0)
    }

    @Test fun bearing() {
        assertEquals(90.0, Geo.bearingDeg(LatLon(0.0, 0.0), LatLon(0.0, 1.0)), 1e-6)
        assertEquals(0.0, Geo.bearingDeg(LatLon(0.0, 0.0), LatLon(1.0, 0.0)), 1e-6)
        assertEquals(270.0, Geo.bearingDeg(LatLon(0.0, 0.0), LatLon(0.0, -1.0)), 1e-6)
    }

    @Test fun formatting() {
        assertEquals("850 m", Geo.formatDistance(850.4))
        assertEquals("3.2 km", Geo.formatDistance(3240.0))
        assertEquals("125 km", Geo.formatDistance(125_400.0))
        assertEquals("45 s", Geo.formatDuration(45.0))
        assertEquals("12 min", Geo.formatDuration(12 * 60.0 + 10))
        assertEquals("1 h 05 min", Geo.formatDuration(3900.0))
    }

    @Test fun mercatorRoundTrip() {
        for (z in listOf(0.0, 3.0, 12.5, 18.0)) {
            val x = Geo.lonToX(warsaw.lon, z)
            val y = Geo.latToY(warsaw.lat, z)
            assertEquals(warsaw.lon, Geo.xToLon(x, z), 1e-9)
            assertEquals(warsaw.lat, Geo.yToLat(y, z), 1e-9)
        }
        assertEquals(128.0, Geo.lonToX(0.0, 0.0), 1e-9)
        assertEquals(128.0, Geo.latToY(0.0, 0.0), 1e-9)
    }

    @Test fun wrapLon() {
        assertEquals(-170.0, Geo.wrapLon(190.0), 1e-9)
        assertEquals(170.0, Geo.wrapLon(-190.0), 1e-9)
        assertEquals(21.0, Geo.wrapLon(21.0), 1e-9)
    }

    @Test fun alongRoute() {
        val route = listOf(LatLon(0.0, 0.0), LatLon(0.0, 0.01), LatLon(0.01, 0.01))
        val seg = Geo.distanceM(route[0], route[1])
        assertEquals(seg / 2, Geo.alongM(route, LatLon(0.0001, 0.005)), 5.0)
        assertEquals(seg + Geo.distanceM(route[1], route[2]) / 2, Geo.alongM(route, LatLon(0.005, 0.0101)), 5.0)
        assertEquals(0.0, Geo.alongM(route, LatLon(-1.0, -1.0)), 1e-6)
    }
}

class CoordsTest {
    @Test fun parsesPastedPairs() {
        assertEquals(LatLon(52.2297, 21.0122), Coords.parsePair("52.2297, 21.0122"))
        assertEquals(LatLon(52.2297, 21.0122), Coords.parsePair(" 52.2297 21.0122 "))
        assertEquals(LatLon(-33.8568, 151.2153), Coords.parsePair("(-33.8568,151.2153)"))
        assertNull(Coords.parsePair("52.2297"))
        assertNull(Coords.parsePair("95, 10"))
        assertNull(Coords.parsePair("abc, 10"))
        assertNull(Coords.parsePair("1, 2, 3"))
    }

    @Test fun axisValidation() {
        assertNull(Coords.latError("52.1"))
        assertNotNull(Coords.latError("91"))
        assertNotNull(Coords.latError(""))
        assertNotNull(Coords.latError("x"))
        assertNull(Coords.lonError("-180"))
        assertNotNull(Coords.lonError("180.5"))
    }

    @Test fun formatsArgs() {
        assertEquals("52.2297", LatLon(52.2297, 0.0).latArg())
        assertEquals("-122.084123", LatLon(0.0, -122.0841234).lonArg())
        assertEquals("10", LatLon(10.0, 0.0).latArg())
        assertEquals("52.22970, 21.01220", LatLon(52.2297, 21.0122).format())
    }
}

class RoutesTest {
    @Test fun inlineRoundTrip() {
        val pts = listOf(LatLon(52.1, 21.0), LatLon(52.2, 21.05))
        val s = Routes.encodeInline(pts)
        assertEquals("52.1,21;52.2,21.05", s)
        assertEquals(pts, Routes.parseText(s).points)
    }

    @Test fun csvWithHeaderCommentsAndTimes() {
        val csv = "lat,lon,dt\n# start\n52.1,21.0\n52.2 21.1 30\n\n52.3,21.2,10 # end\n"
        val r = Routes.parseText(csv)
        assertEquals(3, r.points.size)
        assertTrue(r.hasTimes)
        assertFalse(Routes.parseText("1,2;3,4").hasTimes)
    }

    @Test(expected = IllegalArgumentException::class)
    fun badPointThrows() {
        Routes.parseText("52.1,21.0;oops")
    }

    @Test fun savedSpec() {
        val pts = Routes.parseSaved("52.100000,21.000000,0;52.200000,21.100000,120.5,30;bad")
        assertEquals(listOf(LatLon(52.1, 21.0), LatLon(52.2, 21.1)), pts)
        assertTrue(Routes.parseSaved(null).isEmpty())
    }

    @Test fun gpxTrack() {
        val gpx = """<?xml version="1.0"?>
            <gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1">
              <wpt lat="1" lon="1"/>
              <trk><trkseg>
                <trkpt lat="52.1" lon="21.0"><ele>100</ele><time>2024-01-01T10:00:00Z</time></trkpt>
                <trkpt lat="52.2" lon="21.1"><time>2024-01-01T10:01:00.5Z</time></trkpt>
              </trkseg></trk>
            </gpx>"""
        val r = Routes.parseAny(gpx)
        assertEquals(listOf(LatLon(52.1, 21.0), LatLon(52.2, 21.1)), r.points)
        assertTrue(r.hasTimes)
    }

    @Test fun gpxWaypointsFallbackWithoutTimes() {
        val gpx = """<gpx><wpt lat="1" lon="2"/><wpt lat="3" lon="4"/></gpx>"""
        val r = Routes.parseGpx(gpx)
        assertEquals(listOf(LatLon(1.0, 2.0), LatLon(3.0, 4.0)), r.points)
        assertFalse(r.hasTimes)
    }
}

class PlaceTest {
    @Test fun roundTrip() {
        val p = Place("Home | work", LatLon(52.2297, 21.0122))
        val e = p.encode()
        assertEquals("Home / work|52.2297|21.0122", e)
        assertEquals(Place("Home / work", LatLon(52.2297, 21.0122)), Place.decode(e))
    }

    @Test fun malformed() {
        assertNull(Place.decode("nope"))
        assertNull(Place.decode("x|1"))
        assertNull(Place.decode("|1|2"))
        assertNull(Place.decode("x|100|2"))
        assertNull(Place.decode("x|a|2"))
    }

    @Test fun defaultsAreValid() {
        assertTrue(Place.DEFAULTS.all { it.pos.isValid && Place.decode(it.encode()) == it })
    }
}

class PlaceSearchTest {
    @Test fun parsesFirstResult() {
        val r = PlaceSearch.parse("""[{"lat":"52.2319581","lon":"21.0067249","display_name":"Warsaw, Poland"},{"lat":"1","lon":"2"}]""")
        assertEquals(SearchResult("Warsaw, Poland", LatLon(52.2319581, 21.0067249)), r)
        assertNull(PlaceSearch.parse("[]"))
        assertNull(PlaceSearch.parse("""{"error":"x"}"""))
    }
}
