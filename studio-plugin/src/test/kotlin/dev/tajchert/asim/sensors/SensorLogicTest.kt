package dev.tajchert.asim.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorLogicTest {
    private val sample = """
        accelerometer type=1 handle=1 name="droidsim 3-axis Accelerometer" values=0,9.80665,0 listeners=0 mode=continuous
        gyroscope type=4 handle=2 name="droidsim 3-axis Gyroscope" values=0,0,0 listeners=2 mode=continuous
        light type=5 handle=3 name="droidsim Light" values=1234.0 listeners=0 mode=on-change
        garbage line
    """.trimIndent()

    @Test fun parsesSensors() {
        val m = SensorListParser.parse(sample)
        assertEquals(listOf("accelerometer", "gyroscope", "light"), m.keys.toList())
        assertEquals(listOf(0.0, 9.80665, 0.0), m.getValue("accelerometer").values)
        assertEquals(2, m.getValue("gyroscope").listeners)
        assertEquals(listOf(1234.0), m.getValue("light").values)
    }

    @Test fun emptyOutput() = assertTrue(SensorListParser.parse("").isEmpty())

    @Test fun formatsValues() {
        assertEquals("9.81", SensorListParser.format(9.80665))
        assertEquals("0.00", SensorListParser.format(-0.0))
    }

    @Test fun luxScaleEndpointsAndRoundTrip() {
        assertEquals(0, LuxScale.toLux(0))
        assertEquals(LuxScale.MAX_LUX, LuxScale.toLux(LuxScale.STEPS))
        assertEquals(0, LuxScale.toPos(0.0))
        for (lux in listOf(300, 500, 1000, 10000)) {
            val back = LuxScale.toLux(LuxScale.toPos(lux.toDouble()))
            assertTrue("$lux -> $back", Math.abs(back - lux) <= lux * 0.02)
        }
    }

    @Test fun luxScaleMonotonic() {
        var prev = -1
        for (p in 0..LuxScale.STEPS) { val l = LuxScale.toLux(p); assertTrue(l >= prev); prev = l }
    }

    @Test fun poseLabels() {
        assertEquals("Upright", Poses.label("portrait"))
        assertEquals("Some thing", Poses.label("some-thing"))
        assertEquals("portrait", Poses.active(null))
        assertEquals("flat", Poses.active("flat"))
    }
}
