package com.wxhj.camera

import com.wxhj.camera.analysis.BodyPose
import com.wxhj.camera.analysis.LightMeter
import com.wxhj.camera.analysis.NormPoint
import com.wxhj.camera.analysis.PeopleBuilder
import com.wxhj.camera.analysis.UprightMapper
import com.wxhj.camera.composition.NormRect
import com.wxhj.camera.ui.SliderScale
import com.wxhj.camera.ui.shutterText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class PeopleBuilderTest {
    private val nose = NormPoint(0.5, 0.25)
    private val shoulders = NormPoint(0.5, 0.33)
    private val pose = BodyPose(
        points = listOf(nose, NormPoint(0.45, 0.33), NormPoint(0.55, 0.33), NormPoint(0.5, 0.88)),
        nose = nose,
        shoulders = shoulders,
        lowestFoot = 0.88,
    )

    @Test
    fun poseAndItsFaceAreOnePerson() {
        val face = NormRect(0.46, 0.2, 0.54, 0.28)
        val person = PeopleBuilder.build(pose, listOf(face)).single()
        assertEquals(0.88, person.box.bottom, 0.001)
        assertTrue(person.feetVisible)
        assertTrue(person.headTop < face.top)
    }

    @Test
    fun headIsEstimatedWithoutAFace() {
        val person = PeopleBuilder.build(pose, emptyList()).single()
        assertEquals(0.1, person.headHeight, 0.001)
        assertEquals(0.0, person.lookDirection!!, 0.001)
    }

    @Test
    fun otherFacesBecomeOtherPeople() {
        val mine = NormRect(0.46, 0.2, 0.54, 0.28)
        val friend = NormRect(0.7, 0.2, 0.78, 0.28)
        val people = PeopleBuilder.build(pose, listOf(friend, mine))
        assertEquals(2, people.size)
        assertTrue("远处的人只有脸也要推算出脚", people[1].feetVisible)
    }

    @Test
    fun closeUpFaceHasNoFeet() {
        val person = PeopleBuilder.build(null, listOf(NormRect(0.3, 0.3, 0.7, 0.7))).single()
        assertFalse(person.feetVisible)
        assertNull(person.lookDirection)
    }

    @Test
    fun sensorCoordinatesAreTurnedUpright() {
        // 竖着拿手机时，传感器画面的左上角在用户眼里是右上角。
        assertEquals(NormPoint(1.0, 0.0), UprightMapper(90, false).toUpright(0.0, 0.0))
        assertEquals(NormPoint(0.0, 0.0), UprightMapper(90, true).toUpright(0.0, 0.0))
        assertEquals(NormPoint(0.0, 1.0), UprightMapper(270, false).toUpright(0.0, 0.0))
    }

    @Test
    fun darkFaceOnBrightBackground() {
        // 传感器画面左半边全黑、右半边全白；转正后就是上黑下白。
        val size = 200
        val pixels = ByteArray(size * size) { if (it % size < size / 2) 0 else 255.toByte() }
        val reading = LightMeter.read(
            ByteBuffer.wrap(pixels), size, size, size, 1,
            face = NormRect(0.2, 0.1, 0.8, 0.4),
            mapper = UprightMapper(90, false),
        )
        assertEquals(0.5, reading.mean, 0.01)
        assertEquals(0.5, reading.highlightClip, 0.01)
        assertEquals(0.0, reading.faceMean!!, 0.001)
    }

    @Test
    fun sliderRoundTrips() {
        val iso = SliderScale(50.0..3200.0, isLogarithmic = true)
        assertEquals(400.0, iso.valueAt(0.5), 0.001)
        assertEquals(0.5, iso.positionOf(400.0), 0.001)
        assertEquals("1/125", shutterText(0.008))
        assertEquals("0.5秒", shutterText(0.5))
    }
}
