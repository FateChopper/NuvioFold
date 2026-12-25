package com.nuvio.app.foldable.hinge

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowSensor

private val sensors get() = RuntimeEnvironment.getApplication().getSystemService(Context.SENSOR_SERVICE) as SensorManager

/** Gives the device a hinge angle sensor, if it has none yet. */
internal fun hingeSensor(): Sensor = sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)
    ?: ShadowSensor.newInstance(Sensor.TYPE_HINGE_ANGLE).also { shadowOf(sensors).addSensor(it) }

internal fun sendHingeAngle(degrees: Float) {
    val event = SensorEventBuilder.newBuilder().setSensor(hingeSensor()).setValues(floatArrayOf(degrees)).setTimestamp(0L).build()
    shadowOf(sensors).sendSensorEventToListeners(event)
}

internal fun hingeIsWatched(): Boolean = shadowOf(sensors).listeners.isNotEmpty()
