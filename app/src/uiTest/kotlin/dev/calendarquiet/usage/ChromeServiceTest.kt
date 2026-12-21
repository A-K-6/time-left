package dev.calendarquiet.usage

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import dev.calendarquiet.quietApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.util.ReflectionHelpers
import org.xmlpull.v1.XmlPullParser

@Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
class ChromePackageManager : ShadowApplicationPackageManager() {
    @Implementation
    fun hasSigningCertificate(name: String, certificate: ByteArray, type: Int) =
        name == "com.android.chrome" && type == PackageManager.CERT_INPUT_SHA256 &&
            certificate.contentEquals(java.util.HexFormat.of().parseHex(
                "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"))
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 35])
class ChromeServiceTest {
    @Implements(AccessibilityService::class)
    class Connection : ShadowAccessibilityService() {
        var allowCacheChange = true
        var caching = true
        var disabled = false

        @Implementation fun setCacheEnabled(enabled: Boolean): Boolean {
            if (allowCacheChange) caching = enabled
            return allowCacheChange
        }

        @Implementation fun disableSelf() { disabled = true }
    }

    private fun service(test: (ChromeSiteService, Connection) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = CHROME
            versionName = "149.0.7827.5"
        })
        val controller = Robolectric.buildService(ChromeSiteService::class.java).create()
        try {
            val service = controller.get()
            test(service, shadowOf(service) as Connection)
        } finally {
            controller.destroy()
            runBlocking(AndroidUsage.dispatcher) {}
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(ChromeSiteService.ready)
        }
    }

    private fun connect(service: ChromeSiteService, beforeReady: () -> Unit = {}) {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        // The IO lane checks consent, then the main thread activates the session.
        runBlocking(AndroidUsage.dispatcher) {}
        beforeReady()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test @Config(shadows = [Connection::class, ChromePackageManager::class])
    fun androidAccessAloneAndCacheFailureBothDisableTheService() {
        service { service, connection ->
            connect(service)
            assertTrue(connection.disabled)
            assertFalse(ChromeSiteService.ready)
            assertNull(service.quietApp.timers.nearby.screenTime.siteTimingSession)
        }
        service { service, connection ->
            service.quietApp.timers.nearby.screenTime.enableSiteTiming(true)
            connection.allowCacheChange = false
            connect(service)
            assertTrue(connection.disabled)
            assertFalse(ChromeSiteService.ready)
        }
    }

    @Test @Config(shadows = [Connection::class, ChromePackageManager::class])
    fun revocationAndStopDuringStartupCannotLeaveAnActiveSession() {
        service { service, connection ->
            service.quietApp.timers.nearby.screenTime.enableSiteTiming(true)
            connect(service)
            assertFalse(connection.caching)
            assertFalse(connection.disabled)
            assertTrue(ChromeSiteService.ready)
            service.onUnbind(Intent())
            assertFalse(ChromeSiteService.ready)
        }
        service { service, connection ->
            connect(service) { ChromeSiteService.stop() }
            assertTrue(connection.disabled)
            assertFalse(ChromeSiteService.ready)
        }
    }

    private fun window(id: Int) = AccessibilityWindowInfo().apply {
        shadowOf(this).apply {
            setType(AccessibilityWindowInfo.TYPE_APPLICATION)
            setId(id)
            setDisplayId(0)
            setActive(true)
            setFocused(true)
        }
    }

    @Test fun aTransientChromeSignalCannotDisplaceTheOnlyFocusedChromeWindow() {
        val main = window(12)
        val transient = window(15)
        shadowOf(transient).setFocused(false)
        assertNull(chromeWindow(listOf(main, transient), 15, 12)) // Two active windows are ambiguous.
        shadowOf(transient).setActive(false)
        assertSame(main, chromeWindow(listOf(main, transient), 15, 12))
        assertSame(main, chromeWindow(listOf(main), 15, 12))
        assertNull(chromeWindow(listOf(main), 15))
        assertNull(chromeWindow(listOf(main), 15, 13))
        shadowOf(transient).setFocused(true)
        shadowOf(transient).setActive(true)
        assertNull(chromeWindow(listOf(main, transient), 15, 12))
        assertNull(chromeWindow(listOf(transient), 12))
    }

    @Test fun inactiveWindowsOverlaysPipAndExternalDisplaysAreExcluded() {
        val target = window(7)
        fun observe() = chromeWindow(listOf(target), 7)
        assertSame(target, observe())
        val service = shadowOf(target)
        service.setFocused(false)
        assertNull(observe())
        service.setFocused(true)
        service.setActive(false)
        assertNull(observe())
        service.setActive(true)
        service.setPictureInPicture(true)
        assertNull(observe())
        service.setPictureInPicture(false)
        service.setDisplayId(1)
        assertNull(observe())
        service.setDisplayId(0)
        service.setType(AccessibilityWindowInfo.TYPE_SYSTEM)
        assertNull(observe())
    }

    @Test fun onlyAndroidCanBindAndOnlyChromeWindowAndFocusSignalsAreRequested() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getServiceInfo(
            ComponentName(app, "dev.calendarquiet.usage.ChromeSiteService"), PackageManager.GET_META_DATA)
        assertEquals(Manifest.permission.BIND_ACCESSIBILITY_SERVICE, info.permission)
        assertTrue(info.exported)
        val ns = "http://schemas.android.com/apk/res/android"
        info.loadXmlMetaData(app.packageManager, AccessibilityService.SERVICE_META_DATA)!!.use { xml ->
            while (xml.next() != XmlPullParser.START_TAG) { }
            assertEquals("com.android.chrome", xml.getAttributeValue(ns, "packageNames"))
            assertFalse(xml.getAttributeBooleanValue(ns, "isAccessibilityTool", true))
            assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_VIEW_FOCUSED,
                xml.getAttributeIntValue(ns, "accessibilityEventTypes", 0))
            assertEquals(AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS,
                xml.getAttributeIntValue(ns, "accessibilityFlags", 0))
            assertTrue(xml.getAttributeBooleanValue(ns, "canRetrieveWindowContent", false))
            for (i in 0 until xml.attributeCount) {
                val attribute = xml.getAttributeName(i)
                if (attribute.startsWith("can") && attribute != "canRetrieveWindowContent")
                    assertFalse(attribute, xml.getAttributeBooleanValue(i, false))
            }
        }
    }
}
