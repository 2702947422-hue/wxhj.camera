package com.wxhj.camera

import com.wxhj.camera.composition.Advice
import com.wxhj.camera.composition.AdviceKind
import com.wxhj.camera.composition.AdviceStabilizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdviceStabilizerTest {
    @Test
    fun staysQuietWhileTheModeIsExplained() {
        val advice = Advice(AdviceKind.MOVE_CLOSER, "走近一点", "")
        val stabilizer = AdviceStabilizer()
        stabilizer.holdSpeech(now = 0.0, seconds = 5.0)
        stabilizer.update(advice, 0.0)
        assertEquals(false, stabilizer.update(advice, 4.0)?.shouldSpeak)
        assertEquals(true, stabilizer.update(advice, 5.5)?.shouldSpeak)
    }

    private val closer = Advice(AdviceKind.MOVE_CLOSER, "走近一点", "")
    private val back = Advice(AdviceKind.STEP_BACK, "退后一点", "")
    private val perfect = Advice(AdviceKind.PERFECT, "拍", "")

    @Test
    fun waitsForAStableJudgement() {
        val stabilizer = AdviceStabilizer()
        assertNull(stabilizer.update(closer, now = 0.0))
        assertNull(stabilizer.update(back, now = 0.3))
        assertNull(stabilizer.update(closer, now = 0.6))
        assertEquals(true, stabilizer.update(closer, now = 1.2)?.shouldSpeak)
    }

    @Test
    fun keepsAGapBetweenSentences() {
        val stabilizer = AdviceStabilizer()
        stabilizer.update(closer, now = 0.0)
        assertEquals(true, stabilizer.update(closer, now = 1.0)?.shouldSpeak)
        stabilizer.update(back, now = 1.2)
        val early = stabilizer.update(back, now = 2.0)
        assertEquals(AdviceKind.STEP_BACK, early?.advice?.kind)
        assertEquals(false, early?.shouldSpeak)
        assertEquals(true, stabilizer.update(back, now = 3.5)?.shouldSpeak)
    }

    @Test
    fun stopsNaggingAfterThreeTimes() {
        val stabilizer = AdviceStabilizer()
        var spoken = 0
        repeat(60) { second ->
            if (stabilizer.update(closer, now = second.toDouble())?.shouldSpeak == true) spoken += 1
        }
        assertEquals(3, spoken)
    }

    @Test
    fun perfectIsSpokenOnce() {
        val stabilizer = AdviceStabilizer()
        var spoken = 0
        repeat(30) { second ->
            if (stabilizer.update(perfect, now = second.toDouble())?.shouldSpeak == true) spoken += 1
        }
        assertEquals(1, spoken)
    }
}
