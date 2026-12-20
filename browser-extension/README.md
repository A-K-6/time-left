# Time Left · Site time

This companion counts active time by domain. Both the app and extension start with collection off. Use the app on the **same device** as the browser.

## Install on desktop

- **Chrome or Chromium 121+** — Open `chrome://extensions`, enable Developer mode, choose **Load unpacked** and select this `browser-extension` directory.
- **Firefox 127+** — Open `about:debugging#/runtime/this-firefox`, choose **Load Temporary Add-on** and select `manifest.json` in this directory. [Temporary installs](https://extensionworkshop.com/documentation/develop/temporary-installation-in-firefox/) end at restart. Firefox can retain settings between temporary installs. Use **Turn off and forget token** before removal. A regular Firefox release needs a signed add-on for permanent installation.

## Connect or pause

1. In Time Left, open **History → Recording & privacy → Record sites from the browser extension** on desktop or **Screen time → Review → Manage → Save sites** on Android. Copy the private code. Keep it private.
2. Open **Time Left · Site time** in the browser’s extensions menu. Paste the token and choose **Enable site time**. The options page offers the same controls.
3. Keep a regular web tab focused and active for at least ten seconds. Check **Sites** in Time Left. **On** means collection is enabled. Delivery is first tested when the extension has time to send.

**Pause** stops observation and retains the token in browser-local extension storage. **Turn off and forget token** removes it. To revoke access for all profiles, disable Sites in the app. Re-enabling creates a new token. These controls do not erase totals already saved in the app.

An unavailable listener, rejected token or failed delivery pauses observation. Check that the app is running and listening, that another instance hasn't taken port 46271 and that the browser permits access to `127.0.0.1`. Reopen the extension, replace a rejected token and choose **Resume site time**. Missed intervals are discarded.

## Firefox for Android · experimental

[Firefox for Android](https://extensionworkshop.com/documentation/develop/developing-extensions-for-firefox-for-android/) lacks the desktop window focus API. Extract the Firefox Android ZIP and run the last command below from the extracted directory, or build the Android variant from the repository root with Node.js 22 or later. For a development install, use a dedicated Android test device or profile with Firefox 142+, remote debugging and Mozilla’s `web-ext` tool. The tool uses the browser's main profile.

```sh
node browser-extension/android.mjs
cd dist/firefox-android
web-ext run -t firefox-android
```

Connect as above, then **open the extension from the menu on each page you want to count** and return to the page. Repeat after navigation if access expires. For continuous timing across HTTPS sites, choose **Allow automatic HTTPS timing** and confirm the optional [website permission](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/manifest.json/optional_host_permissions) in Firefox. This grants access to all HTTPS pages. The companion uses it only for the active domain and focus check. Use **Remove automatic HTTPS access** to withdraw the grant. Pausing stops sampling and preserves the permission. Forgetting the token also requests permission removal. The Android build replaces desktop `tabs` access with optional HTTPS access or a temporary [activeTab grant](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/manifest.json/permissions#activetab_permission) and [scripting](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/API/scripting/executeScript). It checks only the top document’s visibility and focus. Missing permissions, restricted pages, unavailable idle or visibility signals, background suspension and OS process limits can prevent counting. This path has synthetic test coverage and still needs on-device verification. Chrome for Android is outside this build.

## What counts

- A five-second sampler checks the active tab in the focused, non-minimized desktop window and requires the browser's idle API to report active with a 60-second threshold. The Android variant also requires a visible, focused page. Private, hidden, discarded and frozen tabs are skipped.
- Two eligible observations must agree on tab and domain. Focus, idle and tab changes reset timing. A worker restart starts fresh. Clock jumps and gaps over 7.5 seconds are dropped, including long sleep and suspension gaps. A browser alarm can wake a suspended worker. Brief visits, focus changes or short sleeps between samples can be missed. This estimates active browser time, including the idle threshold.
- HTTP and HTTPS domain names keep subdomains. Internationalized names use ASCII Punycode. IP addresses, single-label names, browser pages and local files are skipped. The app splits intervals at local midnight using receipt time. Site totals overlap browser app time. Multiple active profiles can each contribute.

## Data and access

Desktop `tabs` access lets the extension read the active tab URL. Some browser permission prompts describe this as access to browsing history. The extension never requests the `history` API. Only the normalized domain, tab ID and timing baseline are held in memory between samples. Full URLs, paths, query strings, page titles and page content are never stored or sent. There are no desktop content scripts, analytics or external requests. The remaining permissions support local settings, idle checks, alarms and loopback access. Browser match patterns cover the loopback host. The extension's content security policy limits connections to the fixed port.

Each sample is a single POST to `http://127.0.0.1:46271/sites`. The app authenticates it with the shared token. The plaintext is the lowercase ASCII domain, a newline and elapsed milliseconds from 1 to 7500. Web Crypto seals it with AES-GCM using SHA-256 of the UTF-8 token as the key. A fresh 12-byte IV precedes the ciphertext and 16-byte tag. The token stays off the wire. The bridge remembers the last 256 accepted IVs in memory to reject repeats, caps packet size at 286 bytes and binds only to IPv4 loopback. The browser rejects redirects and omits cookies and referrers. It never queues failed samples.

Protect the browser profile as you would the app. Local extension storage is not a password vault. Domains can reveal sensitive activity. Time Left retains local daily totals for up to 30 days. Separate opt-in sharing in Time Left can share seven days of summaries, including domains, with linked devices that also opt in.

## Synthetic checks

From the repository root, with the local port free, run

```sh
node --test browser-extension/tests/*.test.mjs
./gradlew :core:test --tests '*SiteBridgeTest'
```

The tests use fake tabs, disposable tokens and local sockets. No browser profile or browsing history is needed.
