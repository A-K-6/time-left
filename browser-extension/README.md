# Time Left · Site time

**Mac and Linux** · For website time without an extension, try **History → Sites → Choose browser…**. [Supported browsers and limits](../docs/screen-time.md#website-time-without-an-extension)

This optional companion counts active time by domain as you browse. Both the app and extension start with collection off. Use **Time Left 0.9.7 or later on the same device** as the browser. Update the app first if you already use an older companion. If 0.9.6 showed **Paused**, choose **Resume site time** when you want to restart collection.

## Install on desktop

- **Chrome or Chromium 121+** — Open `chrome://extensions`, enable Developer mode, choose **Load unpacked** and select this `browser-extension` directory.
- **Firefox 127+** — Open `about:debugging#/runtime/this-firefox`, choose **Load Temporary Add-on** and select `manifest.json` in this directory. [Temporary installs](https://extensionworkshop.com/documentation/develop/temporary-installation-in-firefox/) end at restart. Firefox can retain settings between temporary installs. Use **Turn off and forget token** before removal. A regular Firefox release needs a signed add-on for permanent installation.

## Connect or pause

1. In Time Left, open **History → Recording & privacy → Optional browser extension → Receive visits from the extension** on desktop or **Screen time → Review → Manage → Optional Firefox extension → Save sites from Firefox** on Android. If you have a desktop profile selected, use **Stop & clear** first. Copy the private code. Keep it private.
2. Open **Time Left · Site time** in the browser’s extensions menu. Paste the token and choose **Enable site time**. The options page offers the same controls.
3. Keep a regular web tab focused and active for at least ten seconds. Check **Sites** in Time Left. **On** means collection is enabled. Delivery is first tested when the extension has time to send.

**Pause** stops observation and retains the token in browser-local extension storage. **Turn off and forget token** removes it. Both discard pending deliveries. Replacing the token also discards pending deliveries.

Disabling Sites or deleting screen time in the app revokes delivery access for all profiles. The companion can keep timing and retrying because a closed listener looks the same as a temporary outage. To stop observation, pause or turn off the companion in each browser profile. Re-enabling Sites in the app creates a new token.

- **Retrying** means the companion is still enabled. Open Time Left and check that Sites is on, that another instance hasn't taken port 46271 and that the browser permits access to `127.0.0.1`. Delivery resumes automatically. The companion keeps at most 12 pending intervals and retries each for less than a minute. A full queue or a longer outage can leave gaps.
- **Paused** means timing has stopped. If the token was rejected, paste the current token from the app. If the companion asks you to update Time Left, update the app on this device. Choose **Resume site time** when ready.

## Firefox for Android · experimental

Time Left 0.9.11 can also [estimate future Chrome time](../docs/screen-time.md#android) on Android without an extension. Choose one website source at a time. Use **Manage → Stop Chrome time** before enabling Firefox. To return to Chrome, pause Firefox in every profile and turn off **Save sites from Firefox** in Time Left. Switching revokes the Firefox code and keeps each source’s earlier totals separate.

[Firefox for Android](https://extensionworkshop.com/documentation/develop/developing-extensions-for-firefox-for-android/) lacks the desktop window focus API. Extract the Firefox Android ZIP and run the last command below from the extracted directory, or build the Android variant from the repository root with Node.js 22 or later. For a development install, use a dedicated Android test device or profile with Firefox 142+, remote debugging and Mozilla’s `web-ext` tool. The tool uses the browser's main profile.

```sh
node browser-extension/android.mjs
cd dist/firefox-android
web-ext run -t firefox-android
```

Connect as above, then **open the extension from the menu on each page you want to count** and return to the page. Repeat after navigation if access expires. For continuous timing across HTTPS sites, choose **Allow automatic HTTPS timing** and confirm the optional [website permission](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/manifest.json/optional_host_permissions) in Firefox. This grants access to all HTTPS pages. The companion uses it only for the active domain and focus check. Use **Remove automatic HTTPS access** to withdraw the grant. Pausing stops sampling and preserves the permission. Forgetting the token also requests permission removal. The Android build replaces desktop `tabs` access with optional HTTPS access or a temporary [activeTab grant](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/manifest.json/permissions#activetab_permission) and [scripting](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/API/scripting/executeScript). It checks only the top document’s visibility and focus. Missing permissions, restricted pages, unavailable idle or visibility signals, background suspension and OS process limits can prevent counting. This path has synthetic test coverage and still needs on-device verification. Chrome for Android is outside this build.

## What counts

- A five-second sampler checks the active tab in the focused, non-minimized desktop window and requires the browser's idle API to report active with a 60-second threshold. The Android variant also requires a visible, focused page. Private, hidden, discarded and frozen tabs are skipped.
- The companion counts time between matching checks or up to a browser event that ends a verified visit. Switching tabs or windows, navigating to another domain, closing a tab, losing focus or going idle can end an interval before five seconds. A tab switch in an unfocused desktop window leaves the foreground visit alone.
- A worker restart starts timing fresh. A browser alarm can wake a suspended worker. Clock jumps and gaps over 7.5 seconds are dropped. A switch seen only at the next check has no known time, so that interval is skipped. Missed events, brief sleeps and the idle threshold can affect estimates.
- HTTP and HTTPS domain names keep subdomains. Internationalized names use ASCII Punycode. IP addresses, single-label names, browser pages and local files are skipped. The app splits intervals at local midnight using the original end time, including after a retry. Site totals overlap browser app time. Multiple active profiles can each contribute.

## Data and access

Desktop `tabs` access lets the extension read the active tab URL. Some browser permission prompts describe this as access to browsing history. The extension never requests the `history` API. Its timing baseline holds the normalized domain, tab and window IDs and clock readings in memory. Full URLs, paths, query strings, page titles and page content are never stored or sent. There are no desktop content scripts, analytics or external requests. The remaining permissions support local settings, idle checks, alarms and loopback access. Browser match patterns cover the loopback host. The extension's content security policy limits connections to the fixed port.

Each interval goes to `http://127.0.0.1:46271/sites` by POST. The three fields, separated by a single LF, are the lowercase ASCII domain, elapsed milliseconds from 1 to 7500 and the original 13-digit Unix end time in milliseconds. Web Crypto seals them with AES-GCM using SHA-256 of the UTF-8 token as the key. A fresh 12-byte IV precedes the ciphertext and 16-byte tag. The maximum packet size is 300 bytes. The token stays off the wire. The browser rejects redirects and omits cookies and referrers.

Pending deliveries use the same sealed bytes on every attempt. Where available, the browser's in-memory `storage.session` holds those packets across worker restarts. Otherwise they last only while the worker runs. The companion never writes a queue to local disk storage. Each explicit resume creates a new random queue ID. On recovery it checks the queue ID, current token and packet age. An acknowledgement covers both a newly accepted interval and an identical retry.

Protect the browser profile as you would the app. Local extension storage is not a password vault. Domains can reveal sensitive activity. Time Left retains local daily totals for up to 30 days. Separate opt-in sharing in Time Left can share seven days of summaries, including domains, with linked devices that also opt in.

## Synthetic checks

From the repository root, with the local port free, run

```sh
node --test browser-extension/tests/*.test.mjs
./gradlew :core:test --tests '*SiteBridgeTest'
```

The tests use fake tabs, disposable tokens and local sockets. No browser profile or browsing history is needed.
