package app.latchpin.android

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PrivacyTest {
    @Test fun debugInstallHasSeparateLatchpinIdentity() {
        val application = RuntimeEnvironment.getApplication()
        assertEquals("app.latchpin.android.debug", application.packageName)
        assertEquals("app.latchpin.android.Latchpin", application.javaClass.superclass!!.name)
        assertEquals("app.latchpin.android.START", MonitorService.START)
        assertEquals("app.latchpin.android.STOP", MonitorService.STOP)
    }

    @Test fun targetsAndroid17AndSupportsPixel7LaunchVersion() {
        val info = RuntimeEnvironment.getApplication().applicationInfo
        assertEquals(37, info.targetSdkVersion)
        assertEquals(33, info.minSdkVersion)
    }

    @Test fun offlinePermissionsPrivateComponentsAndNoBackup() {
        val app = RuntimeEnvironment.getApplication()
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
        val info = app.packageManager.getPackageInfo(app.packageName,
            PackageManager.PackageInfoFlags.of(flags.toLong()))
        assertEquals(setOf(
            "android.permission.USE_BIOMETRIC",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.FOREGROUND_SERVICE_CAMERA",
            "android.permission.FOREGROUND_SERVICE_MICROPHONE",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        ), info.requestedPermissions.orEmpty().toSet())
        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        assertEquals(listOf(MainActivity::class.java.name),
            info.activities.orEmpty().filter { it.exported }.map { it.name })
        assertTrue(info.receivers.isNullOrEmpty())
        assertTrue(info.providers.orEmpty().none { it.exported })
        assertTrue(info.services.orEmpty().none { it.exported })
        val monitor = info.services!!.single { it.name == MonitorService::class.java.name }
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, monitor.foregroundServiceType)
        assertFalse(monitor.directBootAware)
    }

    @Test fun preferencesNeverTransferWithoutTheirKeys() {
        val xml=RuntimeEnvironment.getApplication().resources.getXml(R.xml.extraction)
        val excluded=mutableListOf<String>()
        xml.use {
            while (it.next()!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (it.eventType==2 && it.name=="exclude" && it.getAttributeValue(null,"path")==".")
                    excluded.add(it.getAttributeValue(null,"domain"))
            }
        }
        assertEquals(2,excluded.count { it=="sharedpref" })
        assertEquals(2,excluded.count { it=="database" })

    }

}
