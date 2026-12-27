package com.wxhj.camera

import com.wxhj.camera.composition.AdviceKind
import com.wxhj.camera.composition.CompositionEngine
import com.wxhj.camera.composition.LightReading
import com.wxhj.camera.composition.NormRect
import com.wxhj.camera.composition.PersonObservation
import com.wxhj.camera.composition.SceneObservation
import com.wxhj.camera.composition.ShootingGoal
import org.junit.Assert.assertEquals
import org.junit.Test

/** 和 iOS 版的 CompositionEngineTests 用同一组场景，保证两个平台给出一样的提示。 */
class CompositionEngineTest {
    private fun person(
        top: Double,
        bottom: Double,
        midX: Double = 0.5,
        width: Double = 0.25,
        head: Double,
        feet: Boolean,
        look: Double? = null,
    ) = PersonObservation(NormRect(midX - width / 2, top, midX + width / 2, bottom), head, feet, look)

    private fun kind(
        scene: SceneObservation,
        goal: ShootingGoal = ShootingGoal.AUTO,
        previous: AdviceKind? = null,
    ) = CompositionEngine(goal).advise(scene, previous).kind

    private val goodFullBody = person(top = 0.2, bottom = 0.9, head = 0.1, feet = true)

    // 远近

    @Test
    fun goodFullBodyIsPerfect() {
        assertEquals(AdviceKind.PERFECT, kind(SceneObservation(people = listOf(goodFullBody), tiltDegrees = 0.0, pitchDegrees = 0.0)))
    }

    @Test
    fun smallPersonMeansMoveCloser() {
        val far = person(top = 0.4, bottom = 0.7, head = 0.04, feet = true)
        assertEquals(AdviceKind.MOVE_CLOSER, kind(SceneObservation(people = listOf(far))))
    }

    @Test
    fun cutFeetMeansStepBack() {
        val cut = person(top = 0.15, bottom = 0.98, head = 0.13, feet = false)
        assertEquals(AdviceKind.STEP_BACK, kind(SceneObservation(people = listOf(cut))))
    }

    @Test
    fun halfBodyGoalStepsBackFromCloseUp() {
        val near = person(top = 0.1, bottom = 1.0, width = 0.6, head = 0.45, feet = false)
        assertEquals(AdviceKind.STEP_BACK, kind(SceneObservation(people = listOf(near)), goal = ShootingGoal.HALF_BODY))
        assertEquals(AdviceKind.PERFECT, kind(SceneObservation(people = listOf(near)), goal = ShootingGoal.CLOSE_UP))
    }

    // 高低

    @Test
    fun shootingDownAtFullBodyMeansLowerPhone() {
        assertEquals(AdviceKind.LOWER_PHONE, kind(SceneObservation(people = listOf(goodFullBody), pitchDegrees = -15.0)))
    }

    @Test
    fun shootingUpAtFaceMeansRaisePhone() {
        val half = person(top = 0.12, bottom = 1.0, width = 0.5, head = 0.25, feet = false)
        assertEquals(AdviceKind.RAISE_PHONE, kind(SceneObservation(people = listOf(half), pitchDegrees = 20.0)))
    }

    @Test
    fun tooMuchHeadroomMeansAimDown() {
        val low = person(top = 0.4, bottom = 1.0, width = 0.5, head = 0.2, feet = false)
        assertEquals(AdviceKind.AIM_DOWN, kind(SceneObservation(people = listOf(low))))
    }

    @Test
    fun headAtTopEdgeMeansAimUp() {
        val high = person(top = 0.01, bottom = 0.8, width = 0.5, head = 0.2, feet = false)
        assertEquals(AdviceKind.AIM_UP, kind(SceneObservation(people = listOf(high))))
    }

    // 左右

    @Test
    fun personFarLeftMeansAimLeft() {
        val left = person(top = 0.2, bottom = 0.9, midX = 0.15, head = 0.1, feet = true)
        assertEquals(AdviceKind.AIM_LEFT, kind(SceneObservation(people = listOf(left))))
    }

    @Test
    fun personFarRightMeansAimRight() {
        val right = person(top = 0.2, bottom = 0.9, midX = 0.85, head = 0.1, feet = true)
        assertEquals(AdviceKind.AIM_RIGHT, kind(SceneObservation(people = listOf(right))))
    }

    @Test
    fun personOnThirdIsAccepted() {
        val third = person(top = 0.2, bottom = 0.9, midX = 0.33, head = 0.1, feet = true)
        assertEquals(AdviceKind.PERFECT, kind(SceneObservation(people = listOf(third))))
    }

    @Test
    fun lookingRightNeedsSpaceOnTheRight() {
        // 人站在右侧三分线上本来可以，但脸朝右，前方就没空间了。
        val looking = person(top = 0.2, bottom = 0.9, midX = 0.67, head = 0.1, feet = true, look = 0.8)
        assertEquals(AdviceKind.AIM_RIGHT, kind(SceneObservation(people = listOf(looking))))
    }

    @Test
    fun groupIsCenteredAsAWhole() {
        val a = person(top = 0.2, bottom = 0.9, midX = 0.3, head = 0.1, feet = true)
        val b = person(top = 0.2, bottom = 0.9, midX = 0.7, head = 0.1, feet = true)
        assertEquals(AdviceKind.PERFECT, kind(SceneObservation(people = listOf(a, b))))
    }

    @Test
    fun distantPasserbyIsIgnored() {
        val passerby = person(top = 0.4, bottom = 0.6, midX = 0.95, width = 0.05, head = 0.03, feet = true)
        assertEquals(AdviceKind.PERFECT, kind(SceneObservation(people = listOf(goodFullBody, passerby))))
    }

    // 水平和光线

    @Test
    fun tiltDirection() {
        assertEquals(AdviceKind.TURN_LEFT, kind(SceneObservation(people = listOf(goodFullBody), tiltDegrees = 6.0)))
        assertEquals(AdviceKind.TURN_RIGHT, kind(SceneObservation(people = listOf(goodFullBody), tiltDegrees = -6.0)))
    }

    @Test
    fun darkSceneComesFirst() {
        val light = LightReading(mean = 0.05, highlightClip = 0.0, faceMean = null, histogram = emptyList())
        assertEquals(AdviceKind.MORE_LIGHT, kind(SceneObservation(people = listOf(goodFullBody), light = light)))
    }

    @Test
    fun backlitFace() {
        val light = LightReading(mean = 0.6, highlightClip = 0.1, faceMean = 0.15, histogram = emptyList())
        assertEquals(AdviceKind.BACKLIT, kind(SceneObservation(people = listOf(goodFullBody), light = light)))
    }

    // 风景和美食

    @Test
    fun horizonInTheMiddle() {
        val up = SceneObservation(pitchDegrees = 1.0, tanHalfVerticalFov = 0.7)
        assertEquals(AdviceKind.AIM_UP, kind(up, goal = ShootingGoal.SCENERY))
        val down = SceneObservation(pitchDegrees = -1.0, tanHalfVerticalFov = 0.7)
        assertEquals(AdviceKind.AIM_DOWN, kind(down, goal = ShootingGoal.SCENERY))
        val third = SceneObservation(pitchDegrees = 13.0, tanHalfVerticalFov = 0.7)
        assertEquals(AdviceKind.PERFECT, kind(third, goal = ShootingGoal.SCENERY))
    }

    @Test
    fun foodShouldBeShotFromAbove() {
        val plate = NormRect(0.25, 0.25, 0.75, 0.75)
        assertEquals(AdviceKind.RAISE_PHONE, kind(SceneObservation(salient = plate, pitchDegrees = 0.0), goal = ShootingGoal.FOOD))
        assertEquals(AdviceKind.PERFECT, kind(SceneObservation(salient = plate, pitchDegrees = -45.0), goal = ShootingGoal.FOOD))
    }

    @Test
    fun missingSubject() {
        assertEquals(AdviceKind.FIND_SUBJECT, kind(SceneObservation()))
        assertEquals(AdviceKind.FIND_SUBJECT, kind(SceneObservation(), goal = ShootingGoal.FULL_BODY))
    }

    // 夜景

    private fun light(mean: Double) = LightReading(mean, highlightClip = 0.0)

    @Test
    fun nightAcceptsDarkScenes() {
        val people = listOf(goodFullBody)
        assertEquals(AdviceKind.PERFECT, kind(SceneObservation(people = people, light = light(0.06)), goal = ShootingGoal.NIGHT))
        assertEquals(AdviceKind.MORE_LIGHT, kind(SceneObservation(people = people, light = light(0.01)), goal = ShootingGoal.NIGHT))
    }

    @Test
    fun nightNeedsASteadyHand() {
        val shaky = SceneObservation(people = listOf(goodFullBody), shake = 9.0)
        assertEquals(AdviceKind.HOLD_STEADY, kind(shaky, goal = ShootingGoal.NIGHT))
        assertEquals(AdviceKind.PERFECT, kind(shaky))
        assertEquals(AdviceKind.PERFECT, kind(shaky.copy(shake = 1.5), goal = ShootingGoal.NIGHT))
    }

    // 合影

    private fun member(midX: Double) = person(top = 0.3, bottom = 0.95, midX = midX, width = 0.2, head = 0.1, feet = true)

    @Test
    fun groupStandsCloseTogether() {
        fun group(vararg x: Double) = kind(SceneObservation(people = x.map(::member)), goal = ShootingGoal.GROUP)
        assertEquals(AdviceKind.PERFECT, group(0.25, 0.5, 0.75))
        assertEquals(AdviceKind.GATHER, group(0.2, 0.8))
        assertEquals(AdviceKind.STEP_BACK, group(0.1, 0.35, 0.6))
        assertEquals(AdviceKind.FIND_SUBJECT, group(0.5))
    }

    // 抓拍

    @Test
    fun actionOnlyFixesBigProblems() {
        fun action(scene: SceneObservation) = kind(scene, goal = ShootingGoal.ACTION)
        val offCenter = NormRect(0.15, 0.3, 0.55, 0.7)
        assertEquals(AdviceKind.PERFECT, action(SceneObservation(salient = offCenter, tiltDegrees = 8.0)))
        assertEquals(AdviceKind.AIM_LEFT, action(SceneObservation(salient = NormRect(0.0, 0.3, 0.3, 0.7))))
        assertEquals(AdviceKind.STEP_BACK, action(SceneObservation(salient = NormRect(0.05, 0.05, 0.95, 0.95))))
        assertEquals(AdviceKind.MORE_LIGHT, action(SceneObservation(salient = offCenter, light = light(0.18))))
    }

    // 建筑

    @Test
    fun buildingsNeedALevelPhone() {
        fun building(pitch: Double, tilt: Double = 0.0) =
            kind(SceneObservation(tiltDegrees = tilt, pitchDegrees = pitch), goal = ShootingGoal.ARCHITECTURE)
        assertEquals(AdviceKind.AIM_DOWN, building(pitch = 20.0))
        assertEquals(AdviceKind.AIM_UP, building(pitch = -10.0))
        assertEquals(AdviceKind.TURN_LEFT, building(pitch = 0.0, tilt = 2.0))
        assertEquals(AdviceKind.PERFECT, building(pitch = 2.0, tilt = 1.0))
    }

    // 俯拍

    @Test
    fun flatLayLooksStraightDown() {
        fun flat(subject: NormRect?, pitch: Double = -88.0) =
            kind(SceneObservation(salient = subject, pitchDegrees = pitch), goal = ShootingGoal.FLAT_LAY)
        val page = NormRect(0.15, 0.15, 0.85, 0.85)
        assertEquals(AdviceKind.LAY_FLAT, flat(page, pitch = -60.0))
        assertEquals(AdviceKind.PERFECT, flat(page))
        assertEquals(AdviceKind.MOVE_CLOSER, flat(NormRect(0.4, 0.4, 0.6, 0.6)))
        assertEquals(AdviceKind.AIM_UP, flat(NormRect(0.2, 0.0, 0.8, 0.5)))
        assertEquals(AdviceKind.FIND_SUBJECT, flat(null))
    }

    // 回差

    @Test
    fun adviceIsHeldUntilClearlyFixed() {
        val borderline = person(top = 0.35, bottom = 0.88, head = 0.07, feet = true)
        val scene = SceneObservation(people = listOf(borderline))
        assertEquals(AdviceKind.PERFECT, kind(scene))
        assertEquals(AdviceKind.MOVE_CLOSER, kind(scene, previous = AdviceKind.MOVE_CLOSER))
    }
}
