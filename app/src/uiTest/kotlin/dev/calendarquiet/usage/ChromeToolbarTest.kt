package dev.calendarquiet.usage

import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 35])
class ChromeToolbarTest {
    @Test fun onlyAnUnambiguousAsciiHostIsKept() {
        for (address in listOf("Mail.Example", "mail.example/one?a=b", "https://mail.example:443/a",
            "http://MAIL.EXAMPLE:8080#fragment", "mail.example?query=one", "mail.example/path@host")) {
            assertEquals("mail.example", displayedHost(address))
        }
        for (address in listOf("", "search words", "a.example other", "file://abc.example/name",
            "chrome://abc.example", "data:text/html,x", "view-source:https://mail.example/",
            "http://who:pass@demo.example/x", "alice@demo.example", "abc.example:12@evil.example",
            "abc.example:0", "abc.example:65536", "abc.example:", "abc.example:12:34",
            "abc.example\\@evil.example", "127.0.0.1", "localhost", "[::1]", "demo…example",
            "abc.example…", "abc.example\u202e", "a..example", "abc.%65xample", " ".repeat(1_000),
            "a".repeat(64) + ".example")) assertNull(displayedHost(address))
        assertNull(displayedHost(null))
    }

    @Test fun extractionDoesNotCopyTheAddressOrInspectThePath() {
        val source = object : CharSequence {
            val prefix = "example.org/"
            override val length = 50_000
            override fun get(index: Int) = prefix[index]
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = error("Copied URL")
            override fun toString(): String = error("Copied URL")
        }
        assertEquals("example.org", displayedHost(source))
    }

    private fun node(id: String, kind: String = "ImageButton") = AccessibilityNodeInfo().apply {
        packageName = "com.android.chrome"
        viewIdResourceName = "com.android.chrome:id/$id"
        className = "android.widget.$kind"
        isEnabled = true
        isVisibleToUser = true
        isClickable = kind == "ImageButton"
    }

    private val share = node("optional_toolbar_button").apply { contentDescription = "Share" }
    private val address = node("url_bar", "EditText").apply {
        isEditable = true
        text = "http://alpha.localhost:48111/private-path?q=fixture"
    }
    private val toolbar = mutableListOf(share, node("tab_switcher_button"),
        node("location_bar_status_icon", "ImageView"), address)
    private val calls = mutableListOf<String>()
    private fun read() = chromeHost(address.windowId) { id ->
        calls.add(id)
        toolbar.filter { it.viewIdResourceName == id }
    }

    @Test fun normalPageNeedsAVisibleRegularModeControlBeforeLookingUpTheAddress() {
        assertEquals("alpha.localhost", read())
        calls.clear()
        share.contentDescription = "New tab"
        assertNull(read())
        share.contentDescription = "Share"
        share.isVisibleToUser = false
        assertNull(read())
        share.isVisibleToUser = true
        share.isClickable = false
        assertNull(read())
        share.isClickable = true
        toolbar.add(node("location_bar_incognito_badge", "ImageView"))
        assertNull(read())
        assertFalse("Queried the address without a positive signal", calls.any { it.endsWith("/url_bar") })
    }

    @Test fun onlyValidatedShortcutsQualifyAndTheControlMustStillMatchAfterLookup() {
        for (verified in listOf("Share", "Start voice search", "Translate…")) {
            share.contentDescription = verified
            assertEquals("alpha.localhost", read())
        }
        for (other in listOf("New tab", "Share this page", "Translate", "share", "", null)) {
            share.contentDescription = other
            assertNull(read())
        }
        share.contentDescription = "Share"
        assertNull(chromeHost(address.windowId) { id ->
            if (id.endsWith("/url_bar")) share.contentDescription = "New tab"
            toolbar.filter { it.viewIdResourceName == id }
        })
    }

    @Test fun staleOrEditingFieldsAndConflictingViewsDoNotCount() {
        address.isFocused = true
        assertNull(read())
        address.isFocused = false
        address.isPassword = true
        assertNull(read())
        address.isPassword = false
        address.isShowingHintText = true
        assertNull(read())
        address.isShowingHintText = false
        address.packageName = "another.browser"
        assertNull(read())
        address.packageName = "com.android.chrome"
        toolbar.add(address)
        assertNull(read())
        toolbar.removeAt(toolbar.lastIndex)
        toolbar.removeAt(1)
        assertNull(read())
    }
}
