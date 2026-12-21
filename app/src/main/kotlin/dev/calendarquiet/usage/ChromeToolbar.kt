package dev.calendarquiet.usage

import android.view.accessibility.AccessibilityNodeInfo
import dev.calendarquiet.core.validSiteHost

internal const val CHROME = "com.android.chrome"

/** Chrome may omit the scheme. Stop at the authority and never copy the address or read its tail. */
internal fun displayedHost(address: CharSequence?): String? {
    if (address == null) return null
    val start = when {
        address.startsWith("https://", ignoreCase = true) -> 8
        address.startsWith("http://", ignoreCase = true) -> 7
        else -> 0
    }
    val host = StringBuilder()
    var port: Int? = null
    for (i in start until address.length) {
        val c = address[i]
        when {
            c == '/' || c == '?' || c == '#' -> break
            i - start >= 259 -> return null
            port != null -> {
                if (c !in '0'..'9' || i - start - host.length > 5) return null
                port = port * 10 + (c - '0')
            }
            c == ':' -> port = 0
            c in 'A'..'Z' -> host.append(c.lowercaseChar())
            c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' -> host.append(c)
            else -> return null
        }
    }
    if (port != null && port !in 1..65535) return null
    return host.toString().takeIf(::validSiteHost)
}

/** Only Android's native view-ID lookup. Never walk the web view or search the tree by text. */
internal fun chromeHost(
    window: Int,
    version: Int,
    find: (within: AccessibilityNodeInfo?, id: String) -> List<AccessibilityNodeInfo>
): String? {
    fun view(name: String, kind: String, within: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
        val id = "$CHROME:id/$name"
        val node = find(within, id).singleOrNull() ?: return null
        return node.takeIf {
            it.windowId == window && it.viewIdResourceName == id && it.packageName == CHROME &&
                it.className == "android.widget.$kind" && it.isVisibleToUser && it.isEnabled
        }
    }

    // A missing badge, the tab count and the site icon cannot establish regular browsing.
    // Return only a known constant. Never copy unknown descriptions or inspect account details.
    fun regularSignal(): String? {
        if (find(null, "$CHROME:id/location_bar_incognito_badge").isNotEmpty() ||
            find(null, "$CHROME:id/incognito_indicator").isNotEmpty()) return null
        val shortcut = view("optional_toolbar_button", "ImageButton")
        if (shortcut?.isClickable == true) {
            val label = shortcut.contentDescription
            if (label != null) regularChromeShortcuts.firstOrNull { label.contentEquals(it) }?.let { return it }
        }
        // Chrome may omit the tablet layout container from accessibility. Its native
        // reload button establishes the wide layout, never the browsing mode.
        if (view("refresh_button", "ImageButton")?.isClickable != true) return null
        return when {
            // From 137 Chrome can also enable this control in Incognito.
            version in 133..136 && view("save_offline_button", "ImageButton")?.isClickable == true ->
                "save_offline_button"
            // Only its presence in the native toolbar matters. Never read a profile label.
            version in 149..160 -> {
                val bar = view("toolbar", "FrameLayout") ?: return null
                if (view("avatar_button", "ImageButton", bar)?.isClickable == true) "avatar_button" else null
            }
            else -> null
        }
    }

    if (view("tab_switcher_button", "ImageButton")?.isClickable != true ||
        view("location_bar_status_icon", "ImageView") == null) return null
    val signal = regularSignal() ?: return null
    val address = view("url_bar", "EditText") ?: return null
    if (!address.isEditable || address.isFocused || address.isAccessibilityFocused ||
        address.isPassword || address.isShowingHintText || regularSignal() != signal) return null
    return displayedHost(address.text)
}
