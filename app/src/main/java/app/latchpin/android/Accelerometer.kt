package app.latchpin.android

import android.hardware.*

class Accelerometer(private val manager: SensorManager, private val emit: (Reading) -> Unit) :
    SensorEventListener {
    fun start(): Boolean {
        val sensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        return manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() = manager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        emit(Reading(event.timestamp / 1_000_000, x, y, z))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
