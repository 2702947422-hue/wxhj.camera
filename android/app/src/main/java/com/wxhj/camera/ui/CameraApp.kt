package com.wxhj.camera.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel

val Accent = Color(0xFFFFCC00)

@Composable
fun CameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Color.Black,
            background = Color.Black,
            surface = Color.Black,
        ),
    ) {
        Surface(Modifier.fillMaxSize(), content = content)
    }
}

@Composable
fun CameraApp() = CameraTheme {
    val context = LocalContext.current
    var isGranted by remember { mutableStateOf(hasCameraPermission(context)) }
    var wasAsked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        isGranted = it
        wasAsked = true
    }

    LaunchedEffect(Unit) {
        if (!isGranted) launcher.launch(Manifest.permission.CAMERA)
    }
    // 用户可能去系统设置里打开权限再回来。
    LifecycleResumeEffect(Unit) {
        isGranted = hasCameraPermission(context)
        onPauseOrDispose {}
    }

    if (isGranted) {
        CameraRoute()
    } else if (wasAsked) {
        PermissionScreen {
            val uri = Uri.fromParts("package", context.packageName, null)
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
        }
    }
}

private fun hasCameraPermission(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
private fun CameraRoute(model: CameraViewModel = viewModel()) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            // 画面完整显示，不裁切，这样看到的和拍到的一致。
            scaleType = PreviewView.ScaleType.FIT_CENTER
            // 取景时屏幕不自动熄灭。
            keepScreenOn = true
        }
    }

    DisposableEffect(owner, previewView) {
        model.attach(owner, previewView)
        onDispose { model.detach() }
    }
    LifecycleStartEffect(model) {
        model.onStart()
        onStopOrDispose { model.onStop() }
    }
    LaunchedEffect(model.perfectCount) {
        if (model.perfectCount > 0) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    CameraScreen(state = model.state, tilt = { model.tilt }, actions = model) { modifier ->
        AndroidView(factory = { previewView }, modifier = modifier)
    }
}

@Composable
private fun PermissionScreen(onOpenSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("需要相机权限才能取景", style = MaterialTheme.typography.titleMedium)
        Button(onClick = onOpenSettings) { Text("去设置里打开") }
    }
}
