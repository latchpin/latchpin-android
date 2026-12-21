package app.latchpin.android

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import android.app.NotificationManager
import android.app.Notification
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class NotificationHubTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    @org.junit.Before fun completeIntro() {
        ui.onNodeWithText("Continue").performScrollTo().performClick()
    }
    private val app get() = ui.activity.application as Latchpin
    private val manager get() = app.getSystemService(NotificationManager::class.java)!!

    private fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().performClick()
    private fun open() {
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Notification hub")
    }

    @Test fun optInAndConfigureLocalAlertsWithoutStartingMonitoring() {
        open()
        for (name in listOf("Android alerts", "ntfy", "Matrix")) ui.onNodeWithText(name).assertIsOff()
        tap("Android alerts")
        ui.onNodeWithText("Save changes").performClick()
        assertNull(shadowOf(app).nextStartedService)
        assertNull(shadowOf(ui.activity).lastRequestedPermission)
        assertTrue(manager.activeNotifications.isEmpty())
        open()
        ui.onNodeWithText("Android alerts").assertIsOn()
        ui.onNodeWithText("Back").performClick()
        ui.onNodeWithText("Latchpin is off").assertExists()
    }

    @Test fun sensorNameIsOptionalSavedAndSharedWithLocalAlerts() {
        shadowOf(manager).setNotificationsEnabled(true)
        shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS")
        open()
        val name = ui.onNodeWithText("Sensor name")
        name.performTextReplacement("  Hallway  ")
        tap("Android alerts")
        ui.onNodeWithText("Save changes").performClick()
        assertNull(shadowOf(app).nextStartedService)
        assertNull(shadowOf(ui.activity).lastRequestedPermission)
        assertTrue(manager.activeNotifications.isEmpty())
        open()
        name.assertTextContains("Hallway")
        name.performTextReplacement("Kitchen")
        ui.onNodeWithText("Back").performClick()
        app.record(Entry("a", Kind.POWER_DISCONNECTED))
        ui.waitUntil(5000) { manager.activeNotifications.isNotEmpty() }
        val alert = manager.activeNotifications.single().notification
        assertEquals("Hallway · Latchpin event", alert.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(alert.extras.getString(Notification.EXTRA_TEXT)!!.contains("Power disconnected"))
        open()
        name.performTextReplacement("x".repeat(33))
        ui.onNodeWithText("Save changes").performClick()
        ui.onNodeWithText("32",substring=true).assertExists()
        name.performTextClearance()
        ui.onNodeWithText("Save changes").performClick()
        open()
        name.assertTextEquals("Sensor name","")
    }

    @Test fun localEventsAreSeparateFromOngoingMonitoring() {
        shadowOf(manager).setNotificationsEnabled(true)
        shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS")
        open()
        tap("Android alerts")
        ui.onNodeWithText("Save changes").performClick()
        app.record(Entry("a", Kind.MOTION, delta = 10f, threshold = 5f))
        ui.waitUntil(5000) { manager.activeNotifications.isNotEmpty() }
        val alert = manager.activeNotifications.single()
        assertNotEquals(1, alert.id)
        assertEquals("events", alert.notification.channelId)
        assertEquals("Latchpin events", manager.getNotificationChannel("events").name)
        assertEquals("Latchpin event", alert.notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(Notification.VISIBILITY_PRIVATE, alert.notification.visibility)
        assertNotNull(alert.notification.publicVersion)
        assertNull(alert.notification.publicVersion.extras.getString(Notification.EXTRA_TEXT))
        assertNull(alert.notification.publicVersion.actions)
        assertTrue(alert.notification.extras.getString(Notification.EXTRA_TEXT)!!.contains("Device motion"))
        assertFalse(app.status.value.running)
        ui.waitUntil(5000) { ui.onAllNodesWithText("Android · Posted", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun settingsCanEnableMediaAndHeartbeatAndFilterSources() {
        open()
        tap("Android alerts")
        tap("Power")
        tap("Power")
        tap("Device motion")
        tap("Include photos and audio")
        ui.onNodeWithText("Heartbeat photos").assertDoesNotExist()
        tap("Heartbeat")
        ui.onNodeWithText("Heartbeat photos").assertIsOff()
        ui.onNodeWithText("Heartbeat audio").assertIsOff()
        tap("Heartbeat photos")
        tap("Heartbeat audio")
        val minutes = ui.onNodeWithText("Minutes (1–1440)")
        minutes.performScrollTo().performTextReplacement("abc")
        ui.onNodeWithText("Save changes").performClick()
        ui.onNodeWithText("Choose 1",substring = true).assertExists()
        minutes.performScrollTo().performTextReplacement("10")
        tap("Retry pending alerts")
        ui.onNodeWithText("Save changes").performClick()
        val local = app.alerts.routes.value.getValue(Target.LOCAL)
        assertEquals(10,local.minutes)
        assertTrue(local.heartbeat)
        val saved = app.getSharedPreferences("alerts",0).getString("LOCAL","")!!
        assertTrue(org.json.JSONObject(saved).getBoolean("beatAudio"))
        assertTrue(org.json.JSONObject(saved).getBoolean("beatPhotos"))
        assertTrue(local.media)
        assertFalse(Source.MOTION in local.sources)
        ui.onNodeWithText("Attachments enabled", substring = true).assertExists()
        open()
        tap("Android alerts")
        ui.onNodeWithText("Save changes").performClick()
        assertTrue(app.alerts.routes.value.isEmpty())
    }

    @Test fun validDraftChecksEncryptionOnlyWhenRequested() {
        val hub = AlertHub(app,{error("no key")}) { throw java.io.IOException() }
        hub.routes.value = mapOf(Target.MATRIX to Route(true,server="https://test.invalid",token="test",
            destination="!test:example.org",receiver="@user:test",device="PHONE",fingerprint="A".repeat(43)))
        ui.runOnIdle { ui.activity.setContent { LatchpinTheme { HubScreen(hub) {} } } }
        ui.onNodeWithText("Each delivery checks",substring=true).assertExists()
        tap("Discover devices")
        ui.waitUntil(5000) { ui.onAllNodesWithText("Discovery failed",substring=true).fetchSemanticsNodes().isNotEmpty() }
        tap("Close")
        tap("Check device keys")
        ui.waitUntil(5000) { ui.onAllNodesWithText("Matrix blocked",substring=true).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(app.status.value.running)
    }

    @Test fun remoteRequiresValidDestinationAndKeyStorage() {
        open()
        tap("ntfy")
        val save = ui.onNodeWithText("Save changes")
        save.performClick()
        ui.onNodeWithText("Use an HTTPS",substring = true).assertExists()
        fun field(name: String, text: String) {
            ui.onNodeWithText(name).performScrollTo().performTextReplacement(text)
        }
        field("HTTPS server","https://ntfy.example.org")
        field("Topic","private")
        field("Token (optional)","dummy")
        tap("ntfy")
        tap("Matrix")
        ui.onNodeWithText("Sign in with matrix.org").assertExists()
        field("HTTPS server","https://matrix.example.org")
        field("Room ID","!room:example.org")
        field("Access token","dummy")
        ui.onNodeWithText("Matrix · encryption required",substring = true).assertExists()
        tap("Discover devices")
        ui.onNodeWithText("Enter the recipient Matrix ID.",substring=true).assertExists()
        tap("Check device keys")
        ui.onNodeWithText("Enter the recipient Matrix ID.",substring=true).assertExists()
        field("Recipient Matrix ID","@me:example.org")
        field("Recipient device ID","PHONE")
        field("Verified Ed25519 fingerprint","A".repeat(43))
        save.performClick()
        ui.onNodeWithText("Could not save securely",substring = true).assertExists()
        assertTrue(app.alerts.routes.value.isEmpty())
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
    }

    @Test fun emojiPairingKeepsSelectionInDraftUntilSaved() {
        val hub = org.mockito.Mockito.spy(AlertHub(app,{javax.crypto.spec.SecretKeySpec(ByteArray(32),"AES")}))
        val draft = Route(true,server="https://test.invalid",token="test",destination="!a:test",receiver="@bob:test")
        val device = Candidate("PHONE","iPhone","A".repeat(43))
        val verified = draft.copy(device=device.id,fingerprint=device.signingKey)
        val jobs = java.util.ArrayDeque<Runnable>()
        val wizard = PairingSession({ jobs.add(it) },{listOf(device,device.copy(name="",id="OTHER"))},{_,_->verified})
        org.mockito.Mockito.doReturn(wizard).`when`(hub).pairing(draft)
        hub.routes.value = mapOf(Target.MATRIX to draft)
        ui.runOnIdle { ui.activity.setContent { LatchpinTheme { HubScreen(hub) {} } } }
        tap("Discover devices")
        ui.onNodeWithText("Looking up",substring=true).assertExists()
        jobs.remove().run()
        ui.onNodeWithText("Device · OTHER").assertExists()
        tap("iPhone · PHONE")
        ui.onNodeWithText("Open Element X",substring=true).assertExists()
        wizard.exchange.symbols.value = listOf(0,1,2,3,4,5,63)
        ui.onNodeWithText("Dog",substring=true).assertExists()
        ui.onNodeWithText("Pin",substring=true).assertExists()
        tap("All seven match")
        ui.onNodeWithText("Waiting for",substring=true).assertExists()
        jobs.remove().run()
        tap("Use verified device")
        ui.onNodeWithText("Emoji verified",substring=true).assertExists()
        assertEquals("",hub.routes.value.getValue(Target.MATRIX).device)
        ui.onNodeWithText("Save changes").performClick()
        assertEquals(device.signingKey,hub.routes.value.getValue(Target.MATRIX).fingerprint)
    }

    @Test fun mismatchDiscardsTheCandidate() {
        val hub = org.mockito.Mockito.spy(AlertHub(app))
        val draft = Route(true,server="https://test.invalid",token="test",destination="!a:test",receiver="@bob:test")
        val device = Candidate("PHONE","iPhone","A".repeat(43))
        val wizard = PairingSession({it.run()},{listOf(device)},{_,_->error("cancel")})
        org.mockito.Mockito.doReturn(wizard).`when`(hub).pairing(draft)
        hub.routes.value = mapOf(Target.MATRIX to draft)
        ui.runOnIdle { ui.activity.setContent { LatchpinTheme { HubScreen(hub) {} } } }
        tap("Discover devices")
        wizard.exchange.symbols.value = listOf(0,1,2,3,4,5,63)
        tap("Cancel verification")
        assertTrue(wizard.exchange.cancelled)
        assertEquals("",hub.routes.value.getValue(Target.MATRIX).fingerprint)
    }

    @Test fun browserLoginRequiresExplicitAcceptanceAndSave() {
        val hub = org.mockito.Mockito.spy(AlertHub(app))
        val route = Route(true,server=MATRIX_ORG,oauth="session",sender="@sender:matrix.org")
        val flow = org.mockito.Mockito.mock(MatrixSignIn::class.java)
        val state = mutableStateFlowForLogin()
        org.mockito.Mockito.`when`(flow.state).thenReturn(state)
        org.mockito.Mockito.doReturn(flow).`when`(hub).signIn(Route(true))
        ui.runOnIdle { ui.activity.setContent { LatchpinTheme { HubScreen(hub) {} } } }
        tap("Matrix")
        tap("Sign in with matrix.org")
        ui.onNodeWithText("Starting",substring=true).assertExists()
        state.value = LoginStep("ABCD-EFGH","https://account.matrix.org/link")
        tap("Open matrix.org")
        val intent = shadowOf(ui.activity).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_VIEW,intent.action)
        assertEquals("https://account.matrix.org/link",intent.dataString)
        assertTrue(hub.routes.value.isEmpty())
        shadowOf(app).checkActivities(true)
        try {
            tap("Open matrix.org")
            ui.onNodeWithText("No browser available",substring=true).assertExists()
        } finally { shadowOf(app).checkActivities(false) }
        state.value = LoginStep("Signed in",account=route)
        tap("Use this account")
        ui.onNodeWithText("@sender:matrix.org",substring=true).assertExists()
        ui.onNodeWithText("Access token").assertDoesNotExist()
        assertTrue(hub.routes.value.isEmpty())
        tap("Use manual token")
        ui.onNodeWithText("Access token").assertExists()
        tap("Sign in with matrix.org")
        tap("Cancel sign-in")
        org.mockito.Mockito.verify(flow,org.mockito.Mockito.atLeastOnce()).cancel()
    }

    private fun mutableStateFlowForLogin() = kotlinx.coroutines.flow.MutableStateFlow(LoginStep("Starting sign-in…"))

    @Test fun receiptsOnlyAppearOnTheirOwnEvents() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true)))
        app.write { append(Entry("s", Kind.START)) }
        app.record(Entry("s",Kind.POWER_CONNECTED))
        ui.waitUntil(5000) { ui.onAllNodesWithText("Android · ",substring=true).fetchSemanticsNodes().size == 1 }
        ui.onNodeWithText("Arming started").assertExists()
    }
    @Test fun replacingSaveCallbackUsesLatestOwnerAndKeepsDraft() {
        val first = AlertHub(app)
        val second = AlertHub(app)
        val hub = mutableStateOf(first)
        var closed = false
        val close = mutableStateOf<() -> Unit>({ fail("stale owner") })
        ui.runOnIdle {
            ui.activity.setContent { LatchpinTheme { HubScreen(hub.value, close.value) } }
        }
        tap("Android alerts")
        ui.runOnIdle { close.value = { closed = true } }
        ui.waitForIdle()
        ui.runOnIdle { hub.value = second }
        ui.waitForIdle()
        tap("Retry pending alerts")
        ui.onNodeWithText("Save changes").performClick()
        assertTrue(closed)
        assertTrue(first.routes.value.isEmpty())
        assertTrue(second.routes.value.containsKey(Target.LOCAL))
    }

    @Test fun heartbeatOnlyDisclosureForEitherInput() {
        for (audio in listOf(true,false)) {
            val route = Route(true,heartbeat=true,beatAudio=audio,beatPhotos=!audio)
            app.alerts.save(mapOf(Target.LOCAL to route))
            ui.onNodeWithText("Attachments enabled",substring=true).assertExists()
            app.alerts.save(mapOf(Target.LOCAL to Route(true)))
            ui.onNodeWithText("Attachments enabled",substring=true).assertDoesNotExist()
        }
    }

}
