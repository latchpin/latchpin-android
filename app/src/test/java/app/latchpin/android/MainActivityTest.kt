package app.latchpin.android

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.NotificationManager
import android.content.*
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.text.DateFormat
import java.util.Date

@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.application as Latchpin
    private val manager get() = ui.activity.getSystemService(NotificationManager::class.java)!!
    private fun start() = ui.onNodeWithText("Start monitoring").performScrollTo().performClick()

    @get:Rule val testName = org.junit.rules.TestName()
    @Before fun enabled() {
        if (testName.methodName != "firstLaunchIsLocalUntilContinue") {
            ui.onNodeWithText("Continue").performScrollTo().performClick()
        }
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)!!).setIsDeviceSecure(true)
        for (feature in listOf(PackageManager.FEATURE_CAMERA_FRONT, PackageManager.FEATURE_CAMERA,
            PackageManager.FEATURE_MICROPHONE)) shadowOf(app.packageManager).setSystemFeature(feature, true)
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
    }

    @Test @org.robolectric.annotation.Config(fontScale = 2f)
    fun latchpinLargeTypeKeepsActionsReachable() {
        ui.onNodeWithContentDescription("Latchpin").assertIsDisplayed()
        ui.onNodeWithContentDescription("Settings").assertIsDisplayed()
        ui.onNodeWithText("Latchpin is off").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Start monitoring").performScrollTo().assertIsDisplayed()
        app.status.value = Status("Monitoring", true)
        ui.onNodeWithText("Stop monitoring").performScrollTo().assertIsDisplayed()
    }

    @Test fun controlsAndSettings() {
        ui.onNodeWithText("Not monitoring").assertIsDisplayed()
        ui.onNodeWithText("Device motion").assertExists()
        ui.onNodeWithText("Nothing logged yet.").performScrollTo().assertIsDisplayed()
        assertNull(shadowOf(app).nextStartedService)
        ui.onNodeWithContentDescription("Settings").performScrollTo().performClick()
        ui.onNodeWithText("Notification settings").assertDoesNotExist()
        val hub = ui.onNodeWithText("Notification hub").performScrollTo()
        assertTrue(hub.fetchSemanticsNode().boundsInRoot.top <
            ui.onNodeWithText("Sensor inventory").fetchSemanticsNode().boundsInRoot.top)
        hub.performClick()
        ui.onNodeWithText("Notification settings").performScrollTo().performClick()
        ui.onNodeWithText("Back").performClick()
        val settings = shadowOf(ui.activity).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, settings.action)
        assertEquals(app.packageName, settings.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        start()
        assertEquals(MonitorService.START, shadowOf(app).nextStartedService.action)
        app.status.value = Status("Monitoring", true)
        ui.onNodeWithText("Notification settings").assertDoesNotExist()
        ui.onNodeWithText("Stop monitoring").performScrollTo().performClick()
        assertNull(shadowOf(app).nextStartedService)
        assertEquals("app.latchpin.android.StopActivity", shadowOf(app).nextStartedActivity.component!!.className)
    }

    @Suppress("DEPRECATION") // Deliver the system result to the Activity Result registry.
    private fun permission(granted: Boolean, beforeResult: () -> Unit = {}) {
        shadowOf(app).denyPermissions(POST_NOTIFICATIONS)
        start()
        ui.runOnIdle {
            val request = shadowOf(ui.activity).lastRequestedPermission
            assertEquals(POST_NOTIFICATIONS, request.requestedPermissions.single())
            val result = if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
            beforeResult()
            ui.activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(result))
        }
    }

    private fun queueHistory() {
        app.getSharedPreferences("history-location", 0).edit().putString("next", "old.db").commit()
    }

    private fun assertSwitchBlocked() {
        assertNull(shadowOf(app).nextStartedService)
        assertFalse(app.status.value.running)
        ui.onNodeWithText("Off · Restart Latchpin to finish switching history before monitoring").assertExists()
    }

    @Test fun pendingHistorySwitchBlocksStart() {
        queueHistory()
        start()
        assertSwitchBlocked()
    }

    @Test fun pendingHistorySwitchBlocksPermissionCallback() {
        permission(true) { queueHistory() }
        assertSwitchBlocked()
    }

    @Test fun pendingHistorySwitchBlocksStartWhileWriterIsBusy() {
        val release = java.util.concurrent.CountDownLatch(1)
        val application = app
        application.selectEarlier = {
            check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
            error("Unreadable archive")
        }
        try {
            application.requestReturn("old.db")
            application.requestReturn("duplicate.db")
            start()
            assertSwitchBlocked()
        } finally { release.countDown() }
        ui.waitUntil(5000) { application.status.value.text.startsWith("Earlier history unavailable") }
        start()
        assertEquals(MonitorService.START, shadowOf(app).nextStartedService.action)
    }

    @Test fun denied() {
        permission(false)
        ui.onNodeWithText("Off · Notifications required").assertIsDisplayed()
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun granted() {
        permission(true)
        assertEquals(MonitorService.START, shadowOf(app).nextStartedService.action)
    }

    @Test fun notificationsDisabled() {
        shadowOf(manager).setNotificationsEnabled(false)
        start()
        ui.onNodeWithText("Off · Enable visible monitoring notifications").assertIsDisplayed()
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun androidBlocksForegroundLaunch() {
        val activity = ui.activity
        val blocked = object : ContextWrapper(activity.baseContext) {
            override fun startService(service: Intent): ComponentName =
                throw IllegalStateException("Background launch restricted")
        }
        ReflectionHelpers.setField(activity, "mBase", blocked)
        start()
        ui.onNodeWithText("Off · Android blocked startup", substring = true).assertExists()
    }

    @Test fun timelineRendersGroupedRowsAndMeasurement() {
        app.write {
            append(Entry("aaaaaaaa1",Kind.UNAVAILABLE,details="Android screen lock removed"))
            for (kind in Kind.entries) {
                append(Entry(if (kind == Kind.START) "aaaaaaaa1" else "bbbbbbbb2",
                    kind, 1000L * kind.ordinal, 4.5f, 2.5f, batteryPercent = if (kind == Kind.POWER_CONNECTED) 62 else null))
            }
        }
        ui.waitUntil(5000) {
            ui.onAllNodesWithText("Nothing logged yet.").fetchSemanticsNodes().isEmpty()
        }
        ui.onNodeWithText("See all").performScrollTo().performClick()
        val timestamp = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(1000))
        for (label in listOf("Session bbbbbbbb", "Front camera motion · 4.5% changed · threshold 2.5%", "Rear camera motion · 4.5% changed · threshold 2.5%", "Camera motion · 4.5% changed · threshold 2.5%", "Sound · 4.5 dBFS · threshold 2.5 dBFS", "Power disconnected · Battery unavailable", "Power connected · 62%", "Stopped · sensor or notification unavailable",
            "Monitoring ended unexpectedly · detected", "Stopped",
            "Accelerometer · Δ %.2f m/s² · threshold %.2f".format(4.5f, 2.5f), timestamp,
            "Session aaaaaaaa", "Arming started", "Stopped · Android screen lock removed")) {
            ui.onNode(hasScrollAction()).performScrollToNode(hasText(label))
            ui.onNodeWithText(label).assertIsDisplayed()
        }
        ui.onNode(hasScrollAction()).performScrollToIndex(0)
        ui.onNodeWithText("Show latest").performScrollTo().performClick()
        ui.onNodeWithText("See all").assertExists()
    }

    @Test fun writeFailureDisablesStart() {
        app.write { throw android.database.sqlite.SQLiteFullException() }
        ui.waitUntil(5000) { app.status.value.text.startsWith("Local log unavailable") }
        ui.onNodeWithText("Start monitoring").assertIsNotEnabled()
        ui.onNodeWithText("Local log unavailable. Free up storage and reopen Latchpin.").assertIsDisplayed()
    }

    @Test fun guidanceIsOptionalAndDoesNotStartMonitoring() {
        ui.onNodeWithText("Battery optimization").assertDoesNotExist()
        ui.onNodeWithContentDescription("Settings").performScrollTo().performClick()
        ui.onNodeWithText("Battery guidance").performScrollTo().performClick()
        ui.onNodeWithText("Battery optimization").assertIsDisplayed()
        ui.onNodeWithText("Latchpin is optimized.", substring = true).assertIsDisplayed()
        ui.onNodeWithText("more battery", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Close").performClick()
        ui.onNodeWithText("Battery optimization").assertDoesNotExist()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        assertNull(shadowOf(app).nextStartedService)
        start()
        assertEquals(MonitorService.START, shadowOf(app).nextStartedService.action)
        app.status.value = Status("Monitoring", true)
        ui.onNodeWithText("Battery guidance").assertDoesNotExist()
    }

    @Test fun guidanceOpensSystemListAndRefreshesOnReturn() {
        ui.onNodeWithContentDescription("Settings").performScrollTo().performClick()
        ui.onNodeWithText("Battery guidance").performScrollTo().performClick()
        ui.onNodeWithText("Open settings").performClick()
        val intent = shadowOf(ui.activity).nextStartedActivity
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, intent.action)
        assertNull(intent.data)
        val power = ui.activity.getSystemService(android.os.PowerManager::class.java)!!
        val packageName = app.packageName
        val scenario = ui.activityRule.scenario
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        shadowOf(power).setIgnoringBatteryOptimizations(packageName, true)
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.onNodeWithText("Latchpin is exempt.", substring = true).assertIsDisplayed()
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun unavailableBatterySettingsLeaveManualInstructions() {
        ui.onNodeWithContentDescription("Settings").performScrollTo().performClick()
        ui.onNodeWithText("Battery guidance").performScrollTo().performClick()
        shadowOf(app).checkActivities(true)
        try {
            ui.onNodeWithText("Open settings").performClick()
            ui.onNodeWithText("Open Android Settings", substring = true).assertIsDisplayed()
            ui.onNodeWithText("Close").performClick()
            ui.onNodeWithText("Start monitoring").assertIsEnabled()
        } finally {
            shadowOf(app).checkActivities(false)
        }
    }

    @Test fun optionalSensorsOffByDefaultAndResetAfterStart() {
        shadowOf(app).grantPermissions("android.permission.CAMERA", "android.permission.RECORD_AUDIO")
        ui.onNodeWithText("Camera off").performScrollTo().performClick()
        ui.onNodeWithText("Rear camera").performScrollTo().performClick()
        ui.onNodeWithText("Front camera").assertExists()
        ui.onNodeWithText("Mic off").performScrollTo().performClick()
        assertNull(shadowOf(app).nextStartedService)
        start()
        val session = shadowOf(app).nextStartedService
        assertEquals("FRONT", session.getStringExtra("lens"))
        assertTrue(session.getBooleanExtra("mic", false))
        ui.onNodeWithText("Camera off").assertExists()
        ui.onNodeWithText("Mic off").assertExists()
        start()
        val next = shadowOf(app).nextStartedService
        assertEquals("OFF", next.getStringExtra("lens"))
        assertFalse(next.getBooleanExtra("mic", true))
    }

    @Suppress("DEPRECATION")
    @Test fun deniedCameraDoesNotStartOrAskForMic() {
        shadowOf(app).denyPermissions("android.permission.CAMERA")
        ui.onNodeWithText("Camera off").performScrollTo().performClick()
        start()
        ui.runOnIdle {
            val req = shadowOf(ui.activity).lastRequestedPermission
            assertEquals("android.permission.CAMERA", req.requestedPermissions.single())
            ui.activity.onRequestPermissionsResult(req.requestCode, req.requestedPermissions, intArrayOf(-1))
        }
        ui.onNodeWithText("Off · Selected permissions required").assertExists()
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun canDeselectBothAndGrantDoesNotStartMediaFromCallback() {
        ui.onNodeWithText("Camera off").performScrollTo().performClick()
        ui.onNodeWithText("Rear camera").performScrollTo().performClick()
        ui.onNodeWithText("Front camera").performScrollTo().performClick()
        ui.onNodeWithText("Front + rear").performScrollTo().performClick()
        ui.onNodeWithText("Camera off").assertExists()
        ui.onNodeWithText("Mic off").performScrollTo().performClick()
        ui.onNodeWithText("Mic on").performScrollTo().performClick()
        ui.onNodeWithText("Mic off").performScrollTo().performClick()
        shadowOf(app).denyPermissions("android.permission.RECORD_AUDIO")
        start()
        ui.runOnIdle {
            val req = shadowOf(ui.activity).lastRequestedPermission
            assertEquals("android.permission.RECORD_AUDIO", req.requestedPermissions.single())
            @Suppress("DEPRECATION")
            ui.activity.onRequestPermissionsResult(req.requestCode, req.requestedPermissions, intArrayOf(0))
        }
        assertNull(shadowOf(app).nextStartedService)
        ui.onNodeWithText("Permissions granted · Tap Start").assertExists()
    }

    @Suppress("DEPRECATION")
    @Test fun cancelledCombinedRequestLeavesMonitoringOff() {
        shadowOf(app).denyPermissions(POST_NOTIFICATIONS, "android.permission.RECORD_AUDIO")
        ui.onNodeWithText("Mic off").performScrollTo().performClick()
        start()
        ui.runOnIdle {
            val req = shadowOf(ui.activity).lastRequestedPermission
            assertEquals(setOf(POST_NOTIFICATIONS, "android.permission.RECORD_AUDIO"),
                req.requestedPermissions.toSet())
            ui.activity.onRequestPermissionsResult(req.requestCode, emptyArray(), intArrayOf())
        }
        ui.onNodeWithText("Off · Selected permissions required").assertExists()
        assertNull(shadowOf(app).nextStartedService)
    }
    @Test fun launchShowsPrivateDashboardEvenWithPriorGrants() {
        shadowOf(app).grantPermissions("android.permission.CAMERA", "android.permission.RECORD_AUDIO")
        ui.onNodeWithContentDescription("Latchpin").assertIsDisplayed()
        ui.onNodeWithText("Camera motion is off").assertExists()
        ui.onNodeWithText("Sound level · last 30 s").assertDoesNotExist()
        ui.onNodeWithText("Pre-release.", substring = true).assertExists()
        assertNull(shadowOf(app).nextStartedService)
        assertNull(shadowOf(ui.activity).lastRequestedPermission)
    }

    private fun selectPair() {
        for (label in listOf("Camera off", "Rear camera", "Front camera")) {
            ui.onNodeWithText(label).performScrollTo().performClick()
        }
    }

    @Test fun unsupportedPairDoesNotPromptOrStart() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT, false)
        selectPair()
        start()
        ui.onNodeWithText("Dual cameras unsupported", substring = true).assertExists()
        assertNull(shadowOf(ui.activity).lastRequestedPermission)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun supportedPairStillNeedsExplicitStart() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT, true)
        shadowOf(app).grantPermissions("android.permission.CAMERA")
        selectPair()
        assertNull(shadowOf(app).nextStartedService)
        start()
        val intent = shadowOf(app).nextStartedService
        assertEquals("BOTH", intent.getStringExtra("lens"))
        assertFalse(intent.getBooleanExtra("mic", true))
    }
    @Test fun dashboardDistinguishesUnavailableInputsFromWaitingAndOff() {
        app.status.value = Status("Monitoring", true, Inputs(Lens.BOTH, true),
            unavailable = setOf(Kind.FRONT_CAMERA, Kind.MOTION, Kind.AUDIO))
        ui.onNodeWithText("Front · Unavailable").assertExists()
        ui.onNodeWithText("Rear · Waiting").assertExists()
        ui.onNodeWithText("Mic unavailable").assertExists()
        ui.onNodeWithText("Unavailable").assertExists()
        ui.onNodeWithText("Stop monitoring").assertIsEnabled()
    }

    @Test fun dashboardShowsOnlyActiveFeedsAndTimeBasedPeaks() {
        app.status.value = Status("Monitoring", true, Inputs(Lens.valueOf("BOTH"), true), soundGuide = SoundGuide(-45f, -40f), startedAt = 1000L)
        ui.onNodeWithText("Front · Waiting").assertExists()
        ui.onNodeWithText("Rear · Waiting").assertExists()
        ui.onAllNodesWithText("Preview clears on Stop").assertCountEquals(2)
        ui.onNodeWithText("Sound level · last 30 s").assertExists()
        val live = app.live
        ui.runOnIdle {
            live.frames[Lens.FRONT] = android.graphics.Bitmap.createBitmap(32,24,android.graphics.Bitmap.Config.ARGB_8888)
            live.sound(1000,-46f)
            live.sound(1100,-12f)
            live.sound(1500,-30f)
            live.sound(3000,-50f)
        }
        ui.onNodeWithContentDescription("Front live view").performScrollTo().assertIsDisplayed()
        ui.runOnIdle { live.frames[Lens.REAR] = live.frames.getValue(Lens.FRONT) }
        ui.onNodeWithText("Rear · Live").assertExists()
        ui.runOnIdle { live.dark[Lens.FRONT]=true }
        ui.onNodeWithText("Front · Dark").assertExists()
        ui.onNodeWithText("Now −50 dBFS").assertExists()
        ui.onNodeWithText("You started this at ", substring = true).assertExists()
        ui.onNodeWithContentDescription("Seconds at or above the trigger level — 1", substring = true).assertExists()
        ui.onNodeWithText("Dashed · trigger -40.00 dBFS").assertExists()
        val quiet = ui.onNodeWithTag("peak-29").fetchSemanticsNode().size.height
        val loud = ui.onNodeWithTag("peak-27").fetchSemanticsNode().size.height
        assertTrue(loud > quiet)
        assertTrue(quiet > ui.onNodeWithTag("peak-28").fetchSemanticsNode().size.height)
        assertEquals(30, live.levels.size)
        assertEquals(listOf(-12f,null,-50f),live.levels.takeLast(3))
        ui.runOnIdle { live.sound(33000,null) }
        assertTrue(live.levels.all { it == null })
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        assertFalse(live.visible)
        assertTrue(live.frames.isEmpty())
    }
    @Test fun missingHardwareExplainedBeforePermissionRequests() {
        val pm = shadowOf(app.packageManager)
        pm.setSystemFeature(PackageManager.FEATURE_CAMERA, false)
        pm.setSystemFeature(PackageManager.FEATURE_CAMERA_FRONT, false)
        pm.setSystemFeature(PackageManager.FEATURE_MICROPHONE, false)
        ui.onNodeWithText("Camera off").performScrollTo().performClick()
        start()
        ui.onNodeWithText("Off · Rear camera unavailable").assertExists()
        ui.onNodeWithText("Rear camera").performScrollTo().performClick()
        start()
        ui.onNodeWithText("Off · Front camera unavailable").assertExists()
        ui.onNodeWithText("Front camera").performScrollTo().performClick()
        ui.onNodeWithText("Front + rear").performScrollTo().performClick()
        ui.onNodeWithText("Mic off").performScrollTo().performClick()
        start()
        ui.onNodeWithText("Off · Microphone unavailable").assertExists()
        assertNull(shadowOf(ui.activity).lastRequestedPermission)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun marginPersistsWithoutSelectingSensorsAndLocksDuringSession() {
        ui.onNodeWithText("5%").assertIsSelected()
        ui.onNodeWithText("25%").performScrollTo().performClick()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("25%").assertIsSelected()
        assertNull(shadowOf(app).nextStartedService)
        start()
        val intent = shadowOf(app).nextStartedService
        assertEquals(25, intent.getIntExtra("margin", 0))
        assertEquals("OFF", intent.getStringExtra("lens"))
        assertFalse(intent.getBooleanExtra("mic", true))
        app.status.value = Status("Arming in 2 s", true)
        ui.onNodeWithText("25%").assertDoesNotExist()
        ui.onNodeWithText("Setting baseline…").assertExists()
        ui.onNodeWithText("Stop monitoring").assertIsEnabled()
        app.status.value = Status("Monitoring", true, calibration = "Baseline · +25%")
        ui.onNodeWithText("Baseline · +25%").performScrollTo().assertIsDisplayed()
    }

    @Test @org.robolectric.annotation.Config(qualifiers = "night")
    fun instrumentDarkThemeAndOffState() {
        ui.onNodeWithText("Latchpin is off").assertIsDisplayed()
        ui.onNodeWithText("Start monitoring").performScrollTo().assertIsEnabled()
        ui.onNodeWithText("Alert margin").assertExists()
        ui.onNodeWithText("Event log").assertExists()
        assertEquals(0xff0f1418.toInt(), ui.activity.getColor(ui.activity.resources.getIdentifier("lp_background","color",app.packageName)))
    }

    @Test fun confirmedStopKeepsEventHistory() {
        app.write { append(Entry("local", Kind.STOP)) }
        ui.waitUntil(5000) {
            ui.onAllNodesWithText("Stopped at ", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Stopped").assertExists()
        ui.onNodeWithText("Start monitoring").assertIsEnabled()
    }

    @Test fun missingGuideHasNoInventedThresholdOrLegend() {
        app.status.value = Status("Monitoring", true, Inputs(mic = true))
        ui.onNodeWithText("One-second peaks · newest on the right").assertExists()
        ui.onNodeWithText("Dashed", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Waiting").assertExists()
        ui.onNodeWithText("Mic on").assertHasNoClickAction()
    }

    @Test fun settingsCanCloseOrDisappearWhenAlreadyRunning() {
        val menu = ui.onNodeWithContentDescription("Settings")
        menu.performClick()
        ui.onNodeWithText("Sensor inventory").assertExists()
        menu.performClick()
        ui.onNodeWithText("Sensor inventory").assertDoesNotExist()
        menu.performClick()
        app.status.value = Status("Arming in 5 s", true, Inputs(Lens.REAR, true))
        ui.onNodeWithText("Sensor inventory").assertDoesNotExist()
        ui.onNodeWithText("Rear · Waiting").assertDoesNotExist()
        ui.onNodeWithText("Sound level · last 30 s").assertDoesNotExist()
        ui.onNodeWithText("Stop monitoring").assertIsEnabled()
        ui.onNodeWithText("Rear camera").assertHasNoClickAction()
    }

    @Test fun selectedPermissionAndFailureReasonsAreVisible() {
        shadowOf(app).denyPermissions("android.permission.CAMERA")
        ui.onNodeWithText("Camera off").performScrollTo().performClick()
        ui.onNodeWithText("Camera permission required", substring = true).assertExists()
        app.status.value = Status("No camera signal · Rear camera. Check camera access.")
        ui.onNodeWithText("No camera signal", substring = true).assertExists()
        ui.onNodeWithText("Start monitoring").assertIsEnabled()
    }

    @Test fun cameraSliderIsIndependentPersistsAndNeverOptsIn() {
        val slider = ui.onNodeWithContentDescription("Camera threshold")
        ui.onNodeWithText("Camera threshold · 15%").assertExists()
        ui.onNodeWithText("50%").performScrollTo().performClick()
        for (percent in listOf(1, 100, 25)) {
            slider.performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) {
                it(percent.toFloat())
            }
            ui.onNodeWithText("Camera threshold · $percent%").assertExists()
        }
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Camera threshold · 25%").assertExists()
        ui.onNodeWithText("50%").assertIsSelected()
        assertNull(shadowOf(app).nextStartedService)
        assertNull(shadowOf(ui.activity).lastRequestedPermission)
        ui.onNodeWithText("Camera off").assertExists()
        shadowOf(app).grantPermissions("android.permission.CAMERA")
        ui.onNodeWithText("Camera off").performScrollTo().performClick()
        start()
        val intent = shadowOf(app).nextStartedService
        assertEquals("REAR", intent.getStringExtra("lens"))
        assertEquals(25, intent.getIntExtra("cameraPercent", -1))
        assertEquals(50, intent.getIntExtra("margin", -1))
        app.status.value = Status("Arming in 5 s", true, Inputs(Lens.REAR))
        slider.assertDoesNotExist()
        app.status.value = Status("Monitoring", true, Inputs(Lens.REAR))
        slider.assertDoesNotExist()
    }

    @Test fun firstLaunchIsLocalUntilContinue() {
        ui.onNodeWithText("Welcome to Latchpin").assertExists()
        ui.onNodeWithText("Monitoring stays off until you tap Start monitoring.", substring=true).assertExists()
        ui.onNodeWithText("Android asks you to verify your identity", substring=true).assertExists()
        ui.onNodeWithText("Before deploying this sensor, review and comply with all applicable recording and surveillance laws, including any notice and consent requirements.", substring=true).assertExists()
        ui.onNodeWithText("We never collect your data.", substring=true).assertExists()
        ui.onNodeWithText("Start monitoring").assertDoesNotExist()
        ui.onNodeWithText("Read privacy policy").performScrollTo().performClick()
        ui.onNodeWithText("no data",substring=true).assertExists()
        ui.onNodeWithText("Open-source licenses").performScrollTo().performClick()
        ui.onNodeWithText("ZETETIC LLC",substring=true).assertExists()
        ui.onNodeWithText("Native-notices.txt").performScrollTo().performClick()
        ui.onNodeWithText("Native components and Matrix Rust", substring=true).assertExists()
        ui.onNodeWithText("GPL-3.0.txt").performScrollTo().performClick()
        ui.onNodeWithText("Version 3, 29 June 2007",substring=true).assertExists()
        ui.onNodeWithText("Back").performClick()
        ui.onNodeWithText("Back").performClick()
        ui.onNodeWithText("Continue").performScrollTo().performClick()
        assertNull(shadowOf(app).nextStartedService)
        assertNull(shadowOf(ui.activity).lastRequestedPermission)
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Start monitoring").assertExists()
    }

    @Test fun retentionDefaultsToForever() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Event retention").performScrollTo().performClick()
        ui.onNodeWithText("Keep forever").assertIsSelected()
        ui.onNodeWithText("Pending alerts · 0").assertExists()
        ui.onNodeWithText("failed alerts can keep events indefinitely", substring=true).assertExists()
        app.write {
            val job = enqueue(Entry("lost",Kind.MOTION),mapOf(Target.LOCAL to "old")).single()
            update(job.copy(state="Failed"))
            enqueue(Entry("queued",Kind.MOTION),mapOf(Target.LOCAL to "old"))
            val retry=enqueue(Entry("waiting",Kind.MOTION),mapOf(Target.LOCAL to "old")).single()
            update(retry.copy(state="Retry"))
        }
        ui.waitUntil(5000) { ui.onAllNodesWithText("Pending alerts · 3").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Privacy policy").performScrollTo().performClick()
        ui.onNodeWithText("Back").performClick()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Event retention").performScrollTo().performClick()
        ui.onNodeWithText("Cancel").performClick()
    }


    @Test fun cannotStartWithoutSecureScreenLock() {
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)!!).setIsDeviceSecure(false)
        start()
        ui.onNodeWithText("screen lock",substring=true).assertExists()
        assertNull(shadowOf(app).nextStartedService)
    }


    @Test fun authenticationProtectsShorteningRetention() {
        interceptPrompt { response ->
            ui.onNodeWithContentDescription("Settings").performClick()
            ui.onNodeWithText("Event retention").performScrollTo().performClick()
            ui.onNodeWithText("7 days").performScrollTo().performClick()
            ui.onNodeWithText("Authenticate and save").performClick()
            ui.runOnIdle { response().onAuthenticationError(1,"cancel") }
            ui.onNodeWithText("Retention unchanged",substring=true).assertExists()
            assertEquals(0,app.retention.getInt("days",0))
            ui.onNodeWithText("Authenticate and save").performClick()
            ui.runOnIdle { response().onAuthenticationSucceeded(org.mockito.Mockito.mock(android.hardware.biometrics.BiometricPrompt.AuthenticationResult::class.java)) }
            ui.waitUntil(5000) { ui.onAllNodesWithText("Authenticate and save").fetchSemanticsNodes().isEmpty() }
            assertEquals(7,app.retention.getInt("days",0))
            ui.onNodeWithText("Event retention").performScrollTo().performClick()
            ui.onNodeWithText("7 days").assertIsSelected()
            ui.onNodeWithText("Cancel").performClick()
        }
    }


    @Test fun cannotRecoverFromGenericStorageFailure() {
        app.write { error("bad disk") }
        ui.waitUntil(5000) { app.status.value.text.startsWith("Local log unavailable") }
        ui.onNodeWithText("Start new encrypted history").assertDoesNotExist()
        ui.onNodeWithText("Local log unavailable",substring=true).assertExists()
    }
    @Test fun recoveryRequiresExplicitConfirmationAndSystemApproval() {
        app.write { throw HistoryKeyLost() }
        ui.waitUntil(5000) { app.status.value.text.contains("decrypt") }
        interceptPrompt { result ->
            ui.onNodeWithText("Start new encrypted history").performScrollTo().performClick()
            ui.onNodeWithText("Cancel").performClick()
            ui.onNodeWithText("Start new encrypted history").performScrollTo().performClick()
            ui.onNodeWithText("Authenticate and start new history").performClick()
            ui.runOnIdle { result().onAuthenticationError(1,"cancel") }
            ui.onNodeWithText("History unchanged",substring=true).assertExists()
            assertTrue(app.failed)
            app.prepareHistory = { }
            ui.onNodeWithText("Authenticate and start new history").performClick()
            ui.runOnIdle { result().onAuthenticationSucceeded(org.mockito.Mockito.mock(android.hardware.biometrics.BiometricPrompt.AuthenticationResult::class.java)) }
            ui.waitUntil(5000) { !app.failed }
            assertNull(shadowOf(app).nextStartedService)
        }
    }


    @Test fun oldHistoryIsNeverBypassedByRecovery() {
        app.getDatabasePath("events.db").apply { parentFile!!.mkdirs();createNewFile() }
        app.write { throw HistoryMissing() }
        ui.waitUntil(5000) { app.status.value.text.contains("missing") }
        assertFalse(app.recovery.value)
    }
    @Test fun failedRetentionCommitKeepsOriginalPolicy() {
        val editor=org.mockito.Mockito.mock(android.content.SharedPreferences.Editor::class.java,org.mockito.Mockito.RETURNS_SELF)
        val prefs=object:android.content.SharedPreferences by app.retention {
            override fun edit()=editor
        }
        ReflectionHelpers.setField(app,"retention\$delegate",lazy { prefs })
        interceptPrompt { result ->
            ui.onNodeWithContentDescription("Settings").performClick()
            ui.onNodeWithText("Event retention").performScrollTo().performClick()
            ui.onNodeWithText("7 days").performScrollTo().performClick()
            ui.onNodeWithText("Authenticate and save").performClick()
            ui.runOnIdle { result().onAuthenticationSucceeded(org.mockito.Mockito.mock(android.hardware.biometrics.BiometricPrompt.AuthenticationResult::class.java)) }
            ui.waitUntil(5000) { ui.onAllNodesWithText("Retention unchanged",substring=true).fetchSemanticsNodes().isNotEmpty() }
            org.mockito.Mockito.verify(editor).putInt("days",0)
            assertEquals(0,app.retention.getInt("days",0))
        }
    }


    @Test fun retentionCanWarnAboutAPausedClock() {
        app.retention.edit().putInt("days",1).putLong("lastWall",1L).putLong("lastElapsed",Long.MAX_VALUE).commit()
        app.prune()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Event retention").performScrollTo().performClick()
        ui.onNodeWithText("Expiry paused",substring=true).assertExists()
    }

    @Test fun earlierSelectionRequiresAuthenticationBeforeScheduling() {
        // Startup refreshes earlier histories on the serial writer. Seed after that refresh.
        val application = app
        val histories = listOf("history.db")
        application.write { application.earlier.value = histories }
        ui.waitUntil(5000) { application.earlier.value == histories }
        ui.onNodeWithContentDescription("Settings").performClick()
        interceptPrompt { callback ->
            fun request()=ui.onNodeWithText("Use earlier history",substring=true).performScrollTo().performClick()
            request()
            ui.runOnIdle { callback().onAuthenticationError(1,"cancel") }
            assertEquals("Off",app.status.value.text)
            request()
            ui.runOnIdle { callback().onAuthenticationSucceeded(org.mockito.Mockito.mock(android.hardware.biometrics.BiometricPrompt.AuthenticationResult::class.java)) }
            ui.waitUntil(5000) { app.status.value.text.startsWith("Earlier history unavailable") }
            var chosen=""
            app.selectEarlier={ chosen=it }
            request()
            ui.runOnIdle { callback().onAuthenticationSucceeded(org.mockito.Mockito.mock(android.hardware.biometrics.BiometricPrompt.AuthenticationResult::class.java)) }
            ui.waitUntil(5000) { app.status.value.text.startsWith("History selected") }
            assertEquals("history.db",chosen)
        }
    }


    @Test fun ambiguousKeyErrorsDoNotEnableASeparateHistory() {
        app.write { throw java.security.UnrecoverableKeyException("provider error") }
        ui.waitUntil(5000) { app.status.value.text.contains("retry") }
        ui.onNodeWithText("Start new encrypted history").assertDoesNotExist()
    }

}
