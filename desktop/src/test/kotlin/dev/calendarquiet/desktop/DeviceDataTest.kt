package dev.calendarquiet.desktop

import dev.calendarquiet.core.TimerSuggestions
import org.junit.Assert.*
import org.junit.Test

class DeviceDataTest {
    @Test fun useNativeCalendarColorsWhenAvailableWithoutRequiringANewHelper() {
        val sources = parseDeviceCalendars("""[
            {"id":"a","name":"Work","color":"#b58AEC","events":[]},
            {"id":"b","name":"Home","color":"#000000","events":[]},
            {"id":"c","name":"Old helper","events":[]},
            {"id":"d","name":"Unknown color","color":"no color","events":[]},
            {"id":"e","name":"Invalid provider","color":{},"events":[]}
        ]""").sources
        assertEquals(listOf(0xb58aec, 0, 0x346DB0, 0x346DB0, 0x346DB0), sources.map { it.color })
    }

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

    @Test fun macCalendarAccessAndEventRevisionAreBothRequiredForEditing() {
        val row = """{"id":"event","version":"rev","title":"Test","start":100,"end":200,
            "busy":true,"allDay":false,"editable":true}"""
        val json = """[{"id":"work","name":"Work · Google","writable":true,"events":[$row]}]"""
        val data = parseDeviceCalendars(json)
        assertTrue(data.sources.single().writable)
        val event = data.events.single()
        assertTrue(event.editable)
        assertEquals("event", event.id)
        assertEquals("rev", event.etag)
        for (blocked in listOf(json.replace("true", "false"), json.replace("rev", ""),
            json.replace("editable", "other"), json.replace("writable", "other"))) {
            assertFalse(parseDeviceCalendars(blocked).events.single().editable)
        }
        val two = json.replace(row, row + "," + row.replace("event", "second"))
        assertEquals(2, parseDeviceCalendars(two).events.size)
    }

    @Test fun readOnlyOccurrencesKeepProviderIdentityWithoutAnEditVersion() {
        val row = """{"title":"Test","start":100,"end":200,"busy":true,"allDay":false}"""
        fun entry(id: String) = row.replace("{", """{"id":"$id",""")
        val first = entry("first")
        val second = entry("second")
        val declined = entry("declined").replace("{", """{"declined":true,""")
        fun keys(events: String) = parseDeviceCalendars("""[{"id":"test","name":"Work","events":[$events]}]""")
            .events.map { it.reminderKey() }.toSet()
        val expected = keys("$first,$second,$row,$declined,$first")
        assertEquals(3, expected.size)
        assertEquals(expected, keys("$row,$second,${first.replace("Test", "Renamed")}"))
    }

    @Test fun gnomeHistoryCountsOnlyActiveTimeInsideDay() {
        val data = """[{"wallTimeSecs":1,"oldState":0,"newState":1},
            {"wallTimeSecs":30,"oldState":1,"newState":0},
            {"wallTimeSecs":50,"oldState":0,"newState":1}]"""
        assertEquals(20000L, gnomeUsage(data, 20000, 60000))
        assertEquals(0L, gnomeUsage(data, 30000, 50000))
        assertNull(gnomeUsage(data, 0, 900))
        assertNull(gnomeUsage("[]", 20000, 60000))
        assertThrows(IllegalArgumentException::class.java) {
            gnomeUsage(data.replace("50", "2"), 20000, 60000)
        }
    }
}
