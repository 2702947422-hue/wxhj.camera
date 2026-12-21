package com.wxhj.camera.analysis

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.wxhj.camera.composition.DeviceAttitude
import kotlin.math.sqrt

class MotionMonitor(context: Context, private val onChange: (DeviceAttitude) -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    fun start() {
        sensor?.let { manager.registerListener(this, it, 50_000) }
    }

    fun stop() = manager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        val length = sqrt(x * x + y * y + z * z).toDouble()
        if (length < 1) return
        // 安卓传感器给的是支撑力，和重力方向相反。
        onChange(DeviceAttitude.fromGravity(-x / length, -y / length, -z / length))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
