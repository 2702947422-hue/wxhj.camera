package com.wxhj.camera

import com.wxhj.camera.camera.ActionExposure
import com.wxhj.camera.camera.ManualExposure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ActionExposureTest {
    private val iso = 50.0..6400.0
    private val shutter = 0.0001..1.0

    private fun split(light: Double) = ActionExposure.split(light, iso, shutter)

    /** 假想的相机：同样的光量，场景越亮画面越亮。 */
    private fun settle(sceneBrightness: Double, bias: Double = 0.0): Pair<ManualExposure, Double> {
        var exposure = split(1.0)
        fun seen() = (exposure.iso * exposure.shutter * sceneBrightness).pow(1 / 2.2).coerceAtMost(1.0)
        repeat(30) { exposure = ActionExposure.next(exposure, seen(), bias, iso, shutter) }
        return exposure to seen()
    }

    @Test
    fun shutterStaysFastInDaylight() {
        assertEquals(0.002, split(1.0).shutter, 1e-9)
        assertEquals(500.0, split(1.0).iso, 1e-9)
        assertTrue(split(0.01).shutter < 0.002)
    }

    @Test
    fun dimLightRaisesIsoBeforeSlowingDown() {
        val dim = split(20.0)
        assertEquals(1.0 / 125, dim.shutter, 1e-9)
        assertEquals(2500.0, dim.iso, 1e-6)
        assertEquals(ManualExposure(6400.0, 1.0 / 60), split(10_000.0))
    }

    @Test
    fun brightnessSettlesOnTarget() {
        for (scene in listOf(0.02, 0.2, 2.0)) assertEquals(0.42, settle(scene).second, 0.05)
        assertTrue(settle(0.2, bias = 1.0).second > settle(0.2).second + 0.08)
    }
}
