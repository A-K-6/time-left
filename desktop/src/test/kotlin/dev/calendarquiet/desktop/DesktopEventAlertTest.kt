package dev.calendarquiet.desktop

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class DesktopEventAlertTest {
    @Test fun theOnlyVariableTextInASingleCueIsTheLocalStartClock() {
        val start = LocalDate.of(2026, 12, 21).atTime(7, 5).atZone(java.time.ZoneId.systemDefault())
            .toInstant().toEpochMilli()
        assertEquals(
            listOf("notify-send", "--app-name=Time Left", "--hint=boolean:suppress-sound:true",
                "Time Left", "Calendar reminder · 07:05"),
            DesktopEventAlert.command(mac = false, start = start),
        )
        assertEquals(
            listOf("/usr/bin/osascript", "-e",
                "display notification \"Calendar reminder · 07:05\" with title \"Time Left\""),
            DesktopEventAlert.command(mac = true, start = start),
        )
        val helper = DesktopEventAlert.helperCommand(start)
        assertEquals(listOf("/usr/bin/python3", "-I", "-c"), helper.take(3))
        assertEquals(5, helper.size)
        assertEquals("07:05", helper.last())
        assertEquals(helper.dropLast(1) + "", DesktopEventAlert.helperCommand(null))
    }

    @Test fun aBatchDoesNotAdvertiseAnyOneStartOrAction() {
        val message = "Calendar reminders · Open Time Left for details"
        assertEquals(listOf("notify-send", "--app-name=Time Left", "--hint=boolean:suppress-sound:true",
            "Time Left", message), DesktopEventAlert.command(mac = false, start = null))
        assertEquals(listOf("/usr/bin/osascript", "-e", "display notification \"$message\" with title \"Time Left\""),
            DesktopEventAlert.command(mac = true, start = null))
    }
}
