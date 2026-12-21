package app.latchpin.android

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSensor
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class SensorInventoryTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    @org.junit.Before fun completeIntro() {
        ui.onNodeWithText("Continue").performScrollTo().performClick()
    }
    private val app get() = ui.activity.application as Latchpin
    private val sensors get() = shadowOf(ui.activity.getSystemService(SensorManager::class.java)!!)

    private fun add(type: Int, name: String, mode: Int, delay: Int = 0) {
        val sensor = ShadowSensor.newInstance(type)
        shadowOf(sensor).setName(name)
        shadowOf(sensor).setMinDelay(delay)
        // Android encodes reporting mode in bits 1–3 of the sensor flags.
        ReflectionHelpers.setField(sensor, "mFlags", mode shl 1)
        sensors.addSensor(sensor)
    }

    private fun show(label: String) {
        ui.onNode(hasScrollAction()).performScrollToNode(hasText(label))
        ui.onNodeWithText(label).assertIsDisplayed()
    }

    @Test fun inventoryListsAllHardwareAndNeverSamplesIt() {
        add(Sensor.TYPE_ACCELEROMETER, "Test accelerometer", Sensor.REPORTING_MODE_CONTINUOUS, 5000)
        add(Sensor.TYPE_LIGHT, "Test light", Sensor.REPORTING_MODE_ON_CHANGE)
        add(Sensor.TYPE_SIGNIFICANT_MOTION, "Test motion", Sensor.REPORTING_MODE_ONE_SHOT, -1)
        add(Sensor.TYPE_PRESSURE, "Test pressure", Sensor.REPORTING_MODE_CONTINUOUS)
        add(Sensor.TYPE_STEP_DETECTOR, "Test steps", Sensor.REPORTING_MODE_SPECIAL_TRIGGER)
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Sensor inventory").performClick()
        for (label in listOf("Accelerometer", "Test accelerometer", "Up to 200.0 Hz",
            "Barometer", "Test pressure", "Rate unavailable", "Ambient light", "On change",
            "Significant motion", "One-shot", "Test steps", "Special trigger")) show(label)
        assertTrue(sensors.listeners.isEmpty())
        ui.onNodeWithText("Back").performClick()
        ui.onNodeWithText("Not monitoring").assertIsDisplayed()
        assertNull(shadowOf(app).nextStartedService)
        app.status.value = Status("Monitoring", true)
        ui.onNodeWithText("Sensor inventory").assertDoesNotExist()
    }

    @Test fun missingSensorsAreExplicitAndReopeningRefreshesInventory() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Sensor inventory").performClick()
        for (label in listOf("Accelerometer", "Barometer", "Ambient light", "Significant motion")) {
            show(label)
            ui.onNode(hasText("Not reported") and hasAnySibling(hasText(label))).assertExists()
        }
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        add(Sensor.TYPE_LIGHT, "New light", Sensor.REPORTING_MODE_ON_CHANGE)
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Sensor inventory").performClick()
        show("New light")
        assertTrue(sensors.listeners.isEmpty())
    }
}
