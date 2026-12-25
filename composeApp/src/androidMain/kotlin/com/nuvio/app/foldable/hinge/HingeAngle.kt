package com.nuvio.app.foldable.hinge

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.nuvio.app.FoldOptions

/** Bends [bend] with the hinge's angle sensor, if there is one. It is read only on the open screen, in front, with motion on. */
@Composable
internal fun FollowHingeAngle(bend: FoldBend, hinged: Boolean) {
    val context = LocalContext.current
    val wanted = hinged && FoldOptions.motion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    LifecycleResumeEffect(bend, wanted) {
        val manager = if (wanted) context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager else null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) = bend.onAngle(event.values[0])
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager?.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)?.let { manager.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
        onPauseOrDispose {
            manager?.unregisterListener(listener)
            bend.onAngle(Float.NaN)
        }
    }
}
