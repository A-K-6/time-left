package dev.calendarquiet.desktop

import dev.calendarquiet.core.TimerSuggestions
import org.junit.Assert.*
import org.junit.Test

class DeviceDataTest {
    @Test fun readOnlyEventsHandleDuplicatesAndRespectAvailability() {
        val busy = """{"title":"Test","start":100,"end":200,"busy":true,"allDay":false}"""
        val data = parseDeviceCalendars("""[{"id":"test","name":"Work","events":[
            $busy,$busy,{"title":"Open","start":10,"end":50,"busy":false,"allDay":false},
            {"title":"Day","start":1,"end":500,"busy":true,"allDay":true}]}]""")
        assertFalse(data.sources.single().writable)
        assertEquals(3, data.events.size)
        assertTrue(data.events.all { !it.editable && it.calendar == SYSTEM + "test" })
        val events = data.events.mapIndexed { i, item -> item.forTimer(i) }
        assertEquals(100L, TimerSuggestions.from(events, 20).freeUntil)
        assertEquals("Test", TimerSuggestions.from(events, 150).current.single().title)
    }

    @Test fun gnomeHistoryCountsOnlyActiveTimeInsideDay() {
        val data = """[{"wallTimeSecs":1,"oldState":0,"newState":1},
            {"wallTimeSecs":30,"oldState":1,"newState":0},
            {"wallTimeSecs":50,"oldState":0,"newState":1}]"""
        assertEquals(20000L, gnomeUsage(data, 20000, 60000))
        assertNull(gnomeUsage("[]", 20000, 60000))
        assertThrows(IllegalArgumentException::class.java) {
            gnomeUsage(data.replace("50", "2"), 20000, 60000)
        }
    }
}
