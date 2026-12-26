package com.wxhj.camera

import android.content.Intent
import android.net.Uri
import com.wxhj.camera.camera.PhotoStore
import com.wxhj.camera.camera.PhotoStore.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoStoreTest {
    private val raw = Row(2, "IMG_2.dng", PhotoStore.RAW_MIME_TYPE)

    @Test
    fun jpegIsPreferredOverItsRaw() {
        val jpeg = Row(1, "IMG_2.jpg", "image/jpeg")
        assertEquals(jpeg, PhotoStore.preferViewable(listOf(raw, jpeg)))
        assertEquals(jpeg, PhotoStore.preferViewable(listOf(jpeg, raw)))
    }

    @Test
    fun newestRawWinsOverAnOlderPhoto() {
        val older = Row(1, "IMG_1.jpg", "image/jpeg")
        assertEquals(raw, PhotoStore.preferViewable(listOf(raw, older)))
        assertNull(PhotoStore.preferViewable(emptyList()))
    }

    @Test
    fun photoOpensInTheGalleryWithReadAccess() {
        val uri = Uri.parse("content://media/external/images/media/7")
        val intent = PhotoStore(RuntimeEnvironment.getApplication())
            .viewIntent(PhotoStore.Photo(uri, "image/jpeg", thumbnail = null))
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(uri, intent.data)
        assertEquals("image/jpeg", intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
