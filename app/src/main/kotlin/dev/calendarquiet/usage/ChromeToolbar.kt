package dev.calendarquiet.usage

import android.view.accessibility.AccessibilityNodeInfo
import dev.calendarquiet.core.validSiteHost

internal const val CHROME = "com.android.chrome"
private val regularShortcuts = listOf("Share", "Start voice search", "Translate…")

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
internal fun chromeHost(window: Int, find: (String) -> List<AccessibilityNodeInfo>): String? {
    fun view(name: String, kind: String): AccessibilityNodeInfo? {
        val id = "$CHROME:id/$name"
        val node = find(id).singleOrNull() ?: return null
        return node.takeIf {
            it.windowId == window && it.viewIdResourceName == id && it.packageName == CHROME &&
                it.className == "android.widget.$kind" && it.isVisibleToUser && it.isEnabled
        }
    }

    // These adaptive shortcuts are suppressed in Incognito. New tab, the tab counter
    // and even the connection icon can all appear there. Absence of a badge is insufficient.
    fun regularTab(): Boolean {
        val shortcut = view("optional_toolbar_button", "ImageButton") ?: return false
        val label = shortcut.contentDescription ?: return false
        return shortcut.isClickable && regularShortcuts.any { label.contentEquals(it) } &&
            find("$CHROME:id/location_bar_incognito_badge").isEmpty()
    }

    if (!regularTab() || view("tab_switcher_button", "ImageButton")?.isClickable != true ||
        view("location_bar_status_icon", "ImageView") == null) return null
    val address = view("url_bar", "EditText") ?: return null
    if (!address.isEditable || address.isFocused || address.isAccessibilityFocused ||
        address.isPassword || address.isShowingHintText || !regularTab()) return null
    return displayedHost(address.text)
}
