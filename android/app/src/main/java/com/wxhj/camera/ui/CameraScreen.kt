package com.wxhj.camera.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wxhj.camera.R
import com.wxhj.camera.composition.AdviceKind
import com.wxhj.camera.composition.CaptureStyle
import com.wxhj.camera.composition.ShootingGoal
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** 整个取景界面。画面本身由 preview 传进来，方便单独测试界面。 */
@Composable
fun CameraScreen(
    state: CameraUiState,
    tilt: () -> Double?,
    actions: CameraActions,
    isProPanelInitiallyOpen: Boolean = false,
    preview: @Composable (Modifier) -> Unit,
) {
    var isProPanelOpen by remember { mutableStateOf(isProPanelInitiallyOpen) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TopBar(state, actions)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Viewfinder(state, tilt, actions, preview, Modifier.aspectRatio(3f / 4f))
        }
        GoalPicker(state.goal, actions::setGoal)
        if (isProPanelOpen) ProPanel(state, actions)
        ShutterRow(
            state = state,
            actions = actions,
            isProPanelOpen = isProPanelOpen,
            onToggleProPanel = { isProPanelOpen = !isProPanelOpen },
        )
    }

    state.message?.let { message ->
        AlertDialog(
            onDismissRequest = actions::dismissMessage,
            confirmButton = { TextButton(onClick = actions::dismissMessage) { Text("知道了") } },
            text = { Text(message) },
        )
    }
}

@Composable
private fun TopBar(state: CameraUiState, actions: CameraActions) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        ToggleIcon(
            icon = if (state.isVoiceOn) R.drawable.ic_voice_on else R.drawable.ic_voice_off,
            label = "语音提示",
            isOn = state.isVoiceOn,
            onToggle = actions::toggleVoice,
        )
        ToggleIcon(R.drawable.ic_grid, "九宫格", state.isGridOn, actions::toggleGrid)
        if (state.isFlashAvailable) {
            ToggleIcon(
                icon = if (state.isFlashOn) R.drawable.ic_flash_on else R.drawable.ic_flash_off,
                label = "闪光灯",
                isOn = state.isFlashOn,
                onToggle = actions::toggleFlash,
            )
        }
        if (state.goal.style == CaptureStyle.TIMER) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = actions::toggleTimer)
                    .semantics { contentDescription = "倒计时 ${state.timerSeconds} 秒" },
                contentAlignment = Alignment.Center,
            ) {
                Text("${state.timerSeconds}秒", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (state.isRawAvailable) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .toggleable(state.isRawOn, role = Role.Switch) { actions.toggleRaw() }
                    .semantics { contentDescription = "RAW 格式" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "RAW",
                    color = if (state.isRawOn) Accent else Color.Gray,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Histogram(state.histogram, Modifier.padding(end = 8.dp))
    }
}

@Composable
private fun Viewfinder(
    state: CameraUiState,
    tilt: () -> Double?,
    actions: CameraActions,
    preview: @Composable (Modifier) -> Unit,
    modifier: Modifier,
) {
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    val zoom by rememberUpdatedState(state.zoom)

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(1200)
            focusPoint = null
        }
    }

    Box(modifier.clipToBounds()) {
        preview(Modifier.fillMaxSize())
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(actions) {
                    detectTapGestures {
                        focusPoint = it
                        actions.focusAt(it.x, it.y)
                    }
                }
                .pointerInput(actions) {
                    detectTransformGestures { _, _, change, _ ->
                        if (change != 1f) actions.setZoom(zoom * change)
                    }
                },
        )
        if (state.isCapturing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)))
        GuideOverlay(
            advice = state.advice,
            isGridOn = state.isGridOn,
            quarterTurns = state.quarterTurns,
            tilt = tilt,
            modifier = Modifier.fillMaxSize(),
            countdown = state.countdown,
            note = state.note,
        )

        focusPoint?.let { point ->
            Box(
                Modifier
                    .offset {
                        val half = 35.dp.roundToPx()
                        IntOffset(point.x.roundToInt() - half, point.y.roundToInt() - half)
                    }
                    .size(70.dp)
                    .border(1.5.dp, Accent, RoundedCornerShape(4.dp)),
            )
        }

        if (state.capabilities.zoomPresets.size > 1) {
            ZoomPicker(
                presets = state.capabilities.zoomPresets,
                current = state.zoom,
                onSelect = actions::setZoom,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun ZoomPicker(presets: List<Float>, current: Float, onSelect: (Float) -> Unit, modifier: Modifier) {
    // 高亮不超过当前倍数的最大一档，并显示实际倍数。
    val active = presets.lastOrNull { it <= current + 0.01f } ?: presets.first()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { preset ->
            val isActive = preset == active
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.5f))
                    .selectable(isActive, role = Role.RadioButton) { onSelect(preset) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    zoomText(if (isActive) current else preset),
                    color = if (isActive) Accent else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private fun zoomText(value: Float): String {
    val tenths = (value * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}×" else "${tenths / 10}.${tenths % 10}×"
}

@Composable
private fun GoalPicker(selected: ShootingGoal, onSelect: (ShootingGoal) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        ShootingGoal.entries.forEach { goal ->
            val isSelected = goal == selected
            val requester = remember { BringIntoViewRequester() }
            LaunchedEffect(isSelected) {
                if (isSelected) requester.bringIntoView()
            }
            Box(
                Modifier
                    .bringIntoViewRequester(requester)
                    .clip(RoundedCornerShape(8.dp))
                    .selectable(isSelected, role = Role.Tab) { onSelect(goal) }
                    .padding(horizontal = 12.dp, vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    goal.title,
                    color = if (isSelected) Accent else Color.White,
                    fontSize = 15.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ShutterRow(
    state: CameraUiState,
    actions: CameraActions,
    isProPanelOpen: Boolean,
    onToggleProPanel: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.1f))
                    .clickable(
                        enabled = state.hasPhoto,
                        role = Role.Button,
                        onClick = actions::openLatestPhoto,
                    )
                    .semantics { contentDescription = "查看照片" },
            ) {
                state.thumbnail?.let {
                    Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
        Box(
            Modifier
                .size(76.dp)
                .clip(CircleShape)
                .border(4.dp, Color.White, CircleShape)
                .clickable(
                    enabled = state.isReady && !state.isCapturing,
                    role = Role.Button,
                    onClick = actions::capture,
                )
                .semantics { contentDescription = if (state.countdown == null) "拍照" else "取消倒计时" }
                .then(
                    if (state.countdown == null) {
                        Modifier
                            .padding(8.dp)
                            .background(if (state.advice?.kind == AdviceKind.PERFECT) Good else Color.White, CircleShape)
                    } else {
                        Modifier.padding(24.dp).background(Color.Red, RoundedCornerShape(6.dp))
                    },
                ),
        )
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
            ToggleIcon(R.drawable.ic_tune, "专业参数", isProPanelOpen, onToggleProPanel)
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = actions::flipCamera),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_flip), "切换前后镜头", tint = Color.White)
            }
        }
    }
}

@Composable
private fun ToggleIcon(@DrawableRes icon: Int, label: String, isOn: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .toggleable(isOn, role = Role.Switch) { onToggle() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, tint = if (isOn) Accent else Color.White)
    }
}
