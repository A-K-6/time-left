## Find your app time on Mac

**0.9.8 test candidate.** The current public download is [0.9.7](https://github.com/A-K-6/time-left/releases/tag/v0.9.7).

For the time Time Left has already recorded, open **History → Apps**. You can use this report with Apple’s Screen Time turned off. To start recording, choose **Recording & privacy → Record time by app** and keep Time Left running.

To compare with macOS, open **History**. If there is a device menu, select **This device**. Choose **System history → Open Screen Time**. The steps in the tab match your version of macOS. Come back and choose **Read app usage** for a read-only preview.

- The preview includes local visits that older versions missed, merges overlapping visits to the same app and ignores invalid timestamps. It shows app names when macOS can identify them.
- Some readable Mac records used to appear blocked after macOS finished saving them. Time Left now checks for that case and discards results if another update interrupts the read.
- If a read fails, you can tell a blocked file from a busy or missing one, retry or go back to **Apps**. Changing the day, leaving the tab or returning from Settings discards obsolete results.
- On GNOME, **Read screen time** still shows available session activity. The tab now explains missing or inaccessible history and offers a retry.

Apple can restrict, change or remove these local records. The preview may differ from Apple’s own report and cannot restore missing days. Time Left never adds this preview to saved totals, shares it with other devices or changes your recording choices. No Full Disk Access is required to use **Apps**.

[Mac setup and troubleshooting](docs/screen-time.md#system-history-on-mac) · [Test results and limits](VERIFICATION_0.9.8.md)
