package dev.calendarquiet

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import android.provider.CalendarContract
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import dev.calendarquiet.core.CalendarEvent
import org.junit.Assert.assertNull
import org.junit.Rule
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Drive the real activity against a read-only, synthetic CalendarContract provider. */
abstract class CalendarActivityFixture {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    protected lateinit var provider: ReminderCalendars
    protected val app get() = ui.activity.quietApp

    protected fun render(name: String) {
        val dir = System.getenv("TIME_LEFT_CALENDAR_EVIDENCE") ?: return
        val images = ui.runOnIdle {
            val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            listOfNotNull(ui.activity.window.decorView, dialog?.window?.decorView).map { it.drawToBitmap() }
        }
        for ((index, image) in images.withIndex()) File(dir, "$name-$index.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    protected fun connect(events: List<CalendarEvent>, access: Int? = CalendarContract.Calendars.CAL_ACCESS_EDITOR,
        workName: String = "Work", configure: ReminderCalendars.() -> Unit = {}) {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        provider = Robolectric.setupContentProvider(ReminderCalendars::class.java, CalendarContract.AUTHORITY)
        provider.workName = workName
        provider.workAccess = access
        provider.events = events
        provider.onRead = { check(Looper.myLooper() != Looper.getMainLooper()) { "Calendar read on the UI thread" } }
        provider.configure()
        ui.activityRule.scenario.recreate()
    }

    protected fun block(name: String) = hasContentDescription(name, substring = true) and hasClickAction()

    protected fun singleIntent(): Intent {
        val activity = shadowOf(ui.activity)
        ui.waitUntil(5_000) { activity.peekNextStartedActivity() != null }
        val intent = activity.nextStartedActivity
        ui.waitForIdle()
        val extra = activity.nextStartedActivity
        assertNull("Multiple launches with fields ${intent.extras?.keySet()?.toList()} and ${extra?.extras?.keySet()?.toList()}", extra)
        return intent
    }
}
