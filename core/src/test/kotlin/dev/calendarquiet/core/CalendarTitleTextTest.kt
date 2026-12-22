package dev.calendarquiet.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Bidi

class CalendarTitleTextTest {
    private fun assertReadable(prefix: String, token: String, isolate: Boolean = true) {
        val raw = prefix + token
        val display = calendarTitleText(raw)
        val first = display.indexOf(token)
        assertTrue("The original numeric token must be intact", first >= 0)
        val bidi = Bidi(display, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
        val levels = ByteArray(display.length) { bidi.getLevelAt(it).toByte() }
        val order = Array(display.length) { it }
        Bidi.reorderVisually(levels, 0, order, 0, order.size)
        val visible = order.filter { it in first until first + token.length }.map { display[it] }
        assertEquals(token, visible.joinToString(""))
        if (isolate) assertEquals(prefix + "\u2066" + token + "\u2069", display)
        else assertSame(raw, display)
    }

    @Test fun mixedTitleKeepsRangeInReadingOrder() {
        assertReadable("Design critique · طرح و مرور برنامه · ", "24-2")
    }

    @Test fun persianPrefixKeepsAllDateComponentsInReadingOrder() {
        assertReadable("نسخه ", "2026-12-24")
    }

    @Test fun persianDigitsKeepTheirIdentifierOrder() {
        assertReadable("طرح و مرور برنامه · ", "۲۴-۲")
        assertReadable("جلسه ", "۱۲-۳")
        assertReadable("جلسه ", "۱۲-3")
    }

    @Test fun persianDateKeepsItsYearMonthDayOrder() {
        assertReadable("نسخه ", "۱۴۰۵-۱۰-۰۱")
    }

    @Test fun leftToRightTitlesAlreadyDisplayBothDigitSetsInOrder() {
        for (token in listOf("24-2", "۲۴-۲", "۱۴۰۵-۱۰-۰۱")) assertReadable("Notes ", token, isolate = false)
    }

    @Test fun onlyAffectedTokensAreIsolatedAndRepeatedFormattingIsStable() {
        val title = "Review 8-7 · جلسه (12-3) و 9-45 · Part 4-6"
        val display = calendarTitleText(title)
        assertEquals("Review 8-7 · جلسه (\u206612-3\u2069) و \u20669-45\u2069 · Part 4-6", display)
        assertSame(display, calendarTitleText(display))
    }

    @Test fun unaffectedAndAlreadyIsolatedTitlesReuseTheOriginalString() {
        for (title in listOf("", "Planning 24-2", "مرور برنامه", "نسخه 24/2", "یادداشت 42",
            "جلسه · Room 12-3", "نسخه \u20662026-12-24\u2069", "طرح و مرور · 1 - 2",
            "جلسه \u2066۱۲-۳\u2069", "جلسه 1–9", "نسخه ۲۴–۲", "جلسه 1--9", "جلسه\n12-3", "שלום 3-4")) {
            assertSame(title, calendarTitleText(title))
        }
    }

    @Test fun existingIsolateLeavesTheOuterDirectionAndTitleContentIntact() {
        val prefix = "مراجعة 📆 \u2066Room 5-6\u2069 · "
        assertReadable(prefix, "17-09")
    }

    @Test fun longDigitRunsAndRepeatedGroupsDoNotRequireBacktracking() {
        val incomplete = "جلسه " + "9".repeat(40_000) + "-"
        assertSame(incomplete, calendarTitleText(incomplete))
        val groups = "1-".repeat(10_000) + "23"
        assertTrue(calendarTitleText("جلسه $groups") == "جلسه \u2066$groups\u2069")
    }
}
