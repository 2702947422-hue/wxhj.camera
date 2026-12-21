package com.wxhj.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wxhj.camera.camera.CameraCapabilities
import com.wxhj.camera.camera.WhiteBalance
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** 专业参数面板：选一项，用滑杆调，点“自动”恢复。 */
@Composable
fun ProPanel(state: CameraUiState, actions: CameraActions) {
    var selected by remember { mutableStateOf(ProParameter.EXPOSURE_BIAS) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth()) {
            ProParameter.entries.forEach { parameter ->
                ParameterTab(
                    title = parameter.title,
                    value = valueText(parameter, state),
                    isManual = isManual(parameter, state),
                    isSelected = parameter == selected,
                    onSelect = { selected = parameter },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            when {
                !isSupported(selected, state.capabilities) ->
                    Text("这部手机不支持调${selected.title}", color = Color.Gray, fontSize = 13.sp)
                selected == ProParameter.WHITE_BALANCE -> WhiteBalancePicker(state, actions)
                else -> ParameterSlider(selected, state, actions, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ParameterTab(
    title: String,
    value: String,
    isManual: Boolean,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) Color.White.copy(alpha = 0.15f) else Color.Transparent)
            .selectable(isSelected, role = Role.Tab, onClick = onSelect)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = Color.Gray, fontSize = 11.sp, lineHeight = 14.sp)
        Text(
            value,
            color = if (isManual) Accent else Color.White,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ParameterSlider(
    parameter: ProParameter,
    state: CameraUiState,
    actions: CameraActions,
    modifier: Modifier,
) {
    val capabilities = state.capabilities
    val unit = 0.0..1.0
    // ISO 和快门按倍数变化，手感才均匀。
    val scale = when (parameter) {
        ProParameter.EXPOSURE_BIAS -> SliderScale(capabilities.evRange, isLogarithmic = false)
        ProParameter.ISO -> SliderScale(capabilities.isoRange ?: unit, isLogarithmic = true)
        ProParameter.SHUTTER -> SliderScale(capabilities.shutterRange ?: unit, isLogarithmic = true)
        else -> SliderScale(unit, isLogarithmic = false)
    }
    val current = when (parameter) {
        ProParameter.EXPOSURE_BIAS -> state.exposureBias
        ProParameter.ISO -> state.iso
        ProParameter.SHUTTER -> state.shutter
        else -> state.focus ?: 0.0
    }
    Slider(
        value = scale.positionOf(current).toFloat(),
        onValueChange = {
            val value = scale.valueAt(it.toDouble())
            when (parameter) {
                ProParameter.EXPOSURE_BIAS ->
                    actions.setExposureBias((value / capabilities.evStep).roundToInt() * capabilities.evStep)
                ProParameter.ISO -> actions.setIso(value)
                ProParameter.SHUTTER -> actions.setShutter(value)
                else -> actions.setFocus(value)
            }
        },
        modifier = modifier.semantics { contentDescription = parameter.title },
    )
    TextButton(onClick = { actions.resetToAuto(parameter) }, enabled = isManual(parameter, state)) {
        Text("自动")
    }
}

@Composable
private fun WhiteBalancePicker(state: CameraUiState, actions: CameraActions) {
    state.capabilities.whiteBalances.forEach { option ->
        val isSelected = option == state.whiteBalance
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .selectable(isSelected, role = Role.RadioButton) { actions.setWhiteBalance(option) }
                .padding(horizontal = 12.dp, vertical = 14.dp),
        ) {
            Text(option.title, color = if (isSelected) Accent else Color.White, fontSize = 14.sp, maxLines = 1)
        }
    }
}

private fun isSupported(parameter: ProParameter, capabilities: CameraCapabilities) = when (parameter) {
    ProParameter.EXPOSURE_BIAS -> capabilities.evStep > 0
    ProParameter.ISO, ProParameter.SHUTTER -> capabilities.supportsManualExposure
    ProParameter.FOCUS -> capabilities.nearestFocus > 0
    ProParameter.WHITE_BALANCE -> capabilities.whiteBalances.size > 1
}

private fun isManual(parameter: ProParameter, state: CameraUiState) = when (parameter) {
    ProParameter.EXPOSURE_BIAS -> state.exposureBias != 0.0
    ProParameter.ISO, ProParameter.SHUTTER -> state.isExposureManual
    ProParameter.FOCUS -> state.focus != null
    ProParameter.WHITE_BALANCE -> state.whiteBalance != WhiteBalance.AUTO
}

private fun valueText(parameter: ProParameter, state: CameraUiState): String = when (parameter) {
    ProParameter.EXPOSURE_BIAS -> String.format(Locale.US, "%+.1f", state.exposureBias)
    ProParameter.ISO -> state.iso.roundToInt().toString()
    ProParameter.SHUTTER -> shutterText(state.shutter)
    ProParameter.FOCUS -> state.focus?.let { String.format(Locale.US, "%.2f", it) } ?: "自动"
    ProParameter.WHITE_BALANCE -> state.whiteBalance.title
}

fun shutterText(seconds: Double): String = when {
    seconds <= 0 -> "-"
    seconds >= 0.3 -> String.format(Locale.US, "%.1f秒", seconds)
    else -> "1/${(1 / seconds).roundToInt()}"
}

/** 滑杆位置（0..1）和实际数值的换算。 */
class SliderScale(private val range: ClosedFloatingPointRange<Double>, isLogarithmic: Boolean) {
    private val isLogarithmic = isLogarithmic && range.start > 0

    fun valueAt(position: Double): Double {
        val lower = range.start
        val upper = range.endInclusive
        return if (isLogarithmic) lower * (upper / lower).pow(position) else lower + (upper - lower) * position
    }

    fun positionOf(value: Double): Double {
        val lower = range.start
        val upper = range.endInclusive
        if (upper <= lower) return 0.0
        val clamped = value.coerceIn(lower, upper)
        return if (isLogarithmic) ln(clamped / lower) / ln(upper / lower) else (clamped - lower) / (upper - lower)
    }
}
