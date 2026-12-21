## App and website time with just Time Left

[Android universal APK](https://github.com/A-K-6/time-left/releases/download/v0.9.10/time-left-0.9.10.apk) · [Mac and Linux downloads](https://github.com/A-K-6/time-left/blob/v0.9.10/README.md#download) · [SHA-256 checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.10/SHA256SUMS.txt)

### Mac and Linux

- Open **History → Sites → Choose browser…** and choose one Chrome, Chromium, Edge, Brave or Firefox profile. There’s no extension or pairing code to install. If asked, quit the browser to update. Time Left checks again every minute while running.
- See the time your browser measured for each domain. Some sites may be missing. Chromium can include idle time and overlapping windows. Firefox can omit visits. Time Left skips entries without usable durations. Safari and custom profile locations are unsupported.
- To track apps, turn on **History → Recording & privacy → Record time by app**. GNOME Wayland now has built-in detection for apps that report their active window. Some apps leave gaps. Mac and X11 still work with the app alone.

[See website time](https://github.com/A-K-6/time-left/blob/v0.9.10/site/screenshots/0.9.10/site-time.png) · [Recording controls](https://github.com/A-K-6/time-left/blob/v0.9.10/site/screenshots/0.9.10/recording.png)

### Android phones and tablets

Open **Progress → Screen time → Review → Manage**. Grant Usage Access for app time. Choose **Open Chrome usage** to reach Digital Wellbeing, then **Show sites** where available. Website totals stay in Android. Time Left cannot import them through Usage Access. The experimental Firefox extension remains optional.

### Privacy and updates

New installations start with tracking off. Desktop browser totals stay on this computer for up to 30 days, even if you share app reports. **Stop & clear…** removes the selection and totals while leaving browser history intact.

Upgrades keep your previous settings. If you already use a browser extension, pause it and turn off **Receive visits from the extension** before selecting a desktop profile. If switching away from the GNOME extension, disable it separately in GNOME Extensions to revoke access.

On Android 13 or later, install the signed APK and choose **Update**. On desktop, quit Time Left before installing. The Mac installers are unsigned and unnotarized. macOS can block installation or request calendar access again.

[Setup and limits](https://github.com/A-K-6/time-left/blob/v0.9.10/docs/screen-time.md) · [Verification](https://github.com/A-K-6/time-left/blob/main/VERIFICATION_0.9.10.md)
