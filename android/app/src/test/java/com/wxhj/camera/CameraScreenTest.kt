package com.wxhj.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.wxhj.camera.camera.CameraCapabilities
import com.wxhj.camera.camera.WhiteBalance
import com.wxhj.camera.composition.Advice
import com.wxhj.camera.composition.AdviceKind
import com.wxhj.camera.composition.ShootingGoal
import com.wxhj.camera.ui.CameraActions
import com.wxhj.camera.ui.CameraScreen
import com.wxhj.camera.ui.CameraTheme
import com.wxhj.camera.ui.CameraUiState
import com.wxhj.camera.ui.ProParameter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 不需要手机就能检查界面。截图存在 app/build/screenshots。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class CameraScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = RecordingActions()
    private val state = CameraUiState(
        isReady = true,
        capabilities = CameraCapabilities(
            isoRange = 50.0..3200.0,
            shutterRange = 0.0001..1.0,
            evRange = -2.0..2.0,
            evStep = 1.0 / 6,
            nearestFocus = 10f,
            whiteBalances = WhiteBalance.entries,
            supportsRaw = true,
            supportsFlash = true,
            minZoom = 0.6f,
            maxZoom = 10f,
        ),
        advice = Advice(AdviceKind.STEP_BACK, "退后一点，把脚拍进来", "在脚踝或小腿处切断，人会显得矮"),
        histogram = List(64) { (it % 32) / 32f },
    )

    private fun show(state: CameraUiState, tilt: Double? = 4.0, isProPanelOpen: Boolean = false) {
        compose.setContent {
            CameraTheme {
                CameraScreen(state, { tilt }, actions, isProPanelOpen) { modifier ->
                    Box(modifier.background(Color(0xFF7A8B99)))
                }
            }
        }
    }

    private fun screenshot(name: String) {
        val file = File("build/screenshots/$name.png").apply { parentFile?.mkdirs() }
        // captureToImage 在没有真机时会超时，直接让界面画到图片上。
        val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { view.draw(Canvas(bitmap)) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun portraitGuide() {
        show(state)
        compose.onNodeWithText("退后一点，把脚拍进来").assertIsDisplayed()
        compose.onNodeWithContentDescription("拍照").performClick()
        compose.onNodeWithText("风景").performScrollTo().performClick()
        compose.onNodeWithText("2×").performClick()
        assertEquals(listOf("capture", "goal SCENERY", "zoom 2.0"), actions.log)
        screenshot("portrait")
    }

    @Test
    fun sidewaysGuide() {
        val turn = Advice(AdviceKind.TURN_LEFT, "手机歪了，往左转正一点", "画面摆平，看起来才稳")
        show(state.copy(quarterTurns = 1, advice = turn))
        screenshot("sideways")
    }

    @Test
    fun perfectShot() {
        show(state.copy(advice = Advice(AdviceKind.PERFECT, "很好，别动，拍！", "构图到位了")), tilt = 0.0)
        screenshot("perfect")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun proPanelFitsOnSmallPhone() {
        show(state.copy(isExposureManual = true, iso = 400.0, shutter = 0.008), isProPanelOpen = true)
        compose.onNodeWithText("1/125").assertIsDisplayed()
        compose.onNodeWithContentDescription("拍照").assertIsDisplayed()
        screenshot("pro_small")
        compose.onNodeWithText("白平衡").performClick()
        compose.onNodeWithText("阴天").performClick()
        assertEquals(listOf("whiteBalance CLOUDY"), actions.log)
    }

    @Test
    fun groupCountdown() {
        show(
            state.copy(goal = ShootingGoal.GROUP, advice = null, countdown = 7, note = "再按一次快门可以取消"),
            tilt = 0.0,
        )
        compose.onNodeWithText("7").assertIsDisplayed()
        compose.onNodeWithContentDescription("倒计时 10 秒").performClick()
        compose.onNodeWithContentDescription("取消倒计时").performClick()
        assertEquals(listOf("timer", "capture"), actions.log)
        screenshot("group_countdown")
    }

    @Test
    fun nightHidesFlashAndRaw() {
        show(state.copy(goal = ShootingGoal.NIGHT, note = ShootingGoal.NIGHT.hint))
        compose.onNodeWithContentDescription("闪光灯").assertDoesNotExist()
        compose.onNodeWithContentDescription("RAW 格式").assertDoesNotExist()
        screenshot("night")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun lastModeScrollsIntoViewOnSmallPhone() {
        show(state.copy(goal = ShootingGoal.FLAT_LAY, note = ShootingGoal.FLAT_LAY.hint, quarterTurns = 1))
        compose.onNodeWithText("俯拍").assertIsDisplayed()
        screenshot("flat_lay_small")
    }

    @Test
    fun tappingThumbnailOpensPhoto() {
        show(state.copy(hasPhoto = true))
        compose.onNodeWithContentDescription("查看照片").performClick()
        assertEquals(listOf("open photo"), actions.log)
    }

    @Test
    fun thumbnailIsDisabledWithoutPhotos() {
        show(state)
        compose.onNodeWithContentDescription("查看照片").assertIsNotEnabled()
    }

    @Test
    fun shutterIsLockedWhileCapturing() {
        show(state.copy(isCapturing = true))
        compose.onNodeWithContentDescription("拍照").assertIsNotEnabled()
    }
}

private class RecordingActions : CameraActions {
    val log = mutableListOf<String>()

    override fun setGoal(goal: ShootingGoal) = record("goal $goal")
    override fun toggleTimer() = record("timer")
    override fun toggleVoice() = record("voice")
    override fun toggleGrid() = record("grid")
    override fun toggleFlash() = record("flash")
    override fun toggleRaw() = record("raw")
    override fun flipCamera() = record("flip")
    override fun setZoom(ratio: Float) = record("zoom $ratio")
    override fun focusAt(x: Float, y: Float) = record("focus")
    override fun setExposureBias(ev: Double) = record("ev $ev")
    override fun setIso(iso: Double) = record("iso $iso")
    override fun setShutter(seconds: Double) = record("shutter $seconds")
    override fun setFocus(position: Double) = record("focus $position")
    override fun setWhiteBalance(value: WhiteBalance) = record("whiteBalance $value")
    override fun resetToAuto(parameter: ProParameter) = record("auto $parameter")
    override fun capture() = record("capture")
    override fun openLatestPhoto() = record("open photo")
    override fun dismissMessage() = record("dismiss")

    private fun record(entry: String) {
        log += entry
    }
}
