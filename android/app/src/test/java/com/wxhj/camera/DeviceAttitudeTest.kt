package com.wxhj.camera

import com.wxhj.camera.composition.DeviceAttitude
import com.wxhj.camera.composition.quarterTurns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class DeviceAttitudeTest {
    private fun rolled(degrees: Double): DeviceAttitude {
        val radians = degrees * PI / 180
        return DeviceAttitude.fromGravity(sin(radians), -cos(radians), 0.0)
    }

    @Test
    fun uprightPhoneIsLevel() {
        val attitude = rolled(0.0)
        assertEquals(0.0, attitude.tilt!!, 0.001)
        assertEquals(0.0, attitude.pitch, 0.001)
    }

    @Test
    fun clockwiseTiltIsPositive() = assertEquals(10.0, rolled(10.0).tilt!!, 0.001)

    @Test
    fun landscapeIsAlsoLevel() = assertEquals(0.0, rolled(-90.0).tilt!!, 0.001)

    @Test
    fun phoneFlatOnTablePointsDown() {
        val attitude = DeviceAttitude.fromGravity(0.0, 0.0, -1.0)
        assertNull(attitude.tilt)
        assertEquals(-90.0, attitude.pitch, 0.001)
        assertEquals("放平时保持原来的方向", 1, quarterTurns(attitude, current = 1))
    }

    @Test
    fun guideTurnsAgainstThePhone() {
        assertEquals(0, quarterTurns(rolled(5.0), current = 0))
        assertEquals("手机逆时针横过来", 1, quarterTurns(rolled(-90.0), current = 0))
        assertEquals("手机顺时针横过来", 3, quarterTurns(rolled(90.0), current = 0))
        assertEquals(2, quarterTurns(rolled(180.0), current = 0))
        assertEquals("45 度附近不切换", 0, quarterTurns(rolled(50.0), current = 0))
    }
}
