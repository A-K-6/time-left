package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.*
import java.nio.file.Files
import java.time.LocalDate

class ReportIntegrityTest {
    @get:Rule val folder = TemporaryFolder()
    private val today = LocalDate.of(2026, 12, 21)
    private val id = digest(byteArrayOf(7))
    private fun store(dir: File = folder.newFolder()) = ScreenTime(dir) { today }.apply {
        enableSharing(true)
        enableMonitoring(true)
    }

    @Test fun interruptedDayReplacementIsVisibleAsOneChangeLocallyAndToPeers() {
        val source = folder.newFolder()
        val moved = folder.newFolder()
        val yesterday = today.minusDays(1)
        val reader = UsageItem("test.reader", "Reader", 8_000)
        store(source).use { it.replaceApps(yesterday, 11_000, listOf(reader)) }
        store(moved).use {
            it.replaceApps(yesterday, 0, emptyList())
            it.replaceApps(today, 11_000, listOf(reader))
        }
        val original = source.resolve("screen-time")
        val replacement = moved.resolve("screen-time")
        // After the commit, the destination has been renamed. The source is still staged.
        replacement.resolve("day.$today").copyTo(original.resolve("day.$today"))
        replacement.resolve("day.$yesterday").copyTo(original.resolve("day.$yesterday.next"))
        original.resolve("controls.properties").appendText("\nappMove=$today $yesterday\n")
        val peer = store()
        repeat(2) {
            ScreenTime(source) { today }.use { log ->
                peer.receive(id, "Phone", log.outgoing()!!)
                assertEquals(0L, peer.reports(yesterday).single { !it.local }.screenMs)
                assertEquals(11_000L, peer.reports(today).single { !it.local }.screenMs)
                assertTrue(log.localDay(yesterday).apps.isEmpty())
                assertEquals(listOf(reader), log.localDay(today).apps)
            }
        }
        assertFalse(original.resolve("day.$yesterday.next").exists())
    }

    @Test fun anUncommittedDayReplacementIsIgnoredAndDiscarded() {
        val dir = folder.newFolder()
        store(dir).use { it.addApp(today, "notes", "Notes", 4_000) }
        val pending = dir.resolve("screen-time/day.$today.next")
        pending.writeBytes(byteArrayOf(1))
        ScreenTime(dir) { today }.use {
            assertEquals(4_000L, it.localDay(today).apps.single().ms)
            assertFalse(pending.exists())
        }
    }

    @Test fun damagedMoveMetadataCannotDiscardACommittedCopyOrShareTheOldDay() {
        val dir = folder.newFolder()
        val root = dir.resolve("screen-time")
        val yesterday = today.minusDays(1)
        store(dir).use {
            it.addApp(yesterday, "reader", "Reader", 8_000)
            it.addApp(today, "reader", "Reader", 8_000)
        }
        val pending = root.resolve("day.$yesterday.next")
        root.resolve("day.$yesterday").copyTo(pending)
        root.resolve("controls.properties").appendText("\nappMove=$today invalid-date\n")
        ScreenTime(dir) { today }.use {
            assertFalse(it.settingsAvailable)
            assertNull(it.outgoing())
            assertTrue(it.localDay(yesterday).unreadable)
            assertTrue(pending.exists())
            it.clear()
            assertFalse(pending.exists())
        }
    }

    @Test fun anOverfullDestinationKeepsTheWholeOldSnapshotAndItsImportBounds() {
        val log = store()
        val yesterday = today.minusDays(1)
        val source = UsageItem("tiny", "Tiny", 1)
        val full = List(512) { UsageItem("app.$it", "App $it", 100) }
        val start = today.atStartOfDay().atOffset(java.time.ZoneOffset.UTC)
        val coverage = listOf(AppCoverage(yesterday, 1, 2))
        log.replaceApps(yesterday, null, listOf(source))
        log.replaceApps(today, null, full)
        log.rememberAppBoundary(start, coverage)
        val before = log.outgoing()!!
        assertThrows(IllegalArgumentException::class.java) {
            log.correctAppDays(start.plusHours(1), emptyList(),
                listOf(AppDay(yesterday, null, emptyList()), AppDay(today, null, full + source)))
        }
        assertEquals(start, log.appDayBoundary)
        assertEquals(coverage, log.appCoverage)
        assertArrayEquals(before, log.outgoing())
        assertEquals(listOf(source), log.localDay(yesterday).apps)
    }

    @Test fun retentionAlsoRemovesImportHoursAndOffsetWhileSavingIsPaused() {
        var date = today
        val dir = folder.newFolder()
        val local = ScreenTime(dir) { date }
        local.enableMonitoring(true)
        local.mark("notes", false, true)
        val boundary = today.atStartOfDay().atOffset(java.time.ZoneOffset.ofHours(-5))
        val start = boundary.toInstant().toEpochMilli()
        local.rememberAppBoundary(boundary, listOf(AppCoverage(today, start, start + HOUR)))
        local.enableMonitoring(false)
        date = today.plusDays(30)
        local.localDay(today)
        assertNull(local.appDayBoundary)
        assertTrue(local.appCoverage.isEmpty())
        ScreenTime(dir) { date }.use {
            assertNull(it.appDayBoundary)
            assertTrue(it.appCoverage.isEmpty())
            assertTrue(it.isMarked("notes", false))
        }
    }

    @Test fun rollingBackAcrossMidnightKeepsSitesAndReplacesTheOldDateForPeers() {
        var date = today
        val earlier = today.minusDays(1)
        val reader = UsageItem("test.reader", "Reader", 8_000)
        val peer = store()
        val dir = folder.newFolder()
        ScreenTime(dir) { date }.use { log ->
            log.enableMonitoring(true)
            log.enableSharing(true)
            log.enableSites(true)
            try { log.addSite(today, "study.example", 2_500) } finally { log.enableSites(false) }
            log.replaceApps(today, 11_000, listOf(reader))
            peer.receive(id, "Phone", log.outgoing()!!)
            assertEquals(11_000L, peer.reports(today).single { !it.local }.screenMs)
            date = earlier
            log.correctAppDays(earlier.atStartOfDay().atOffset(java.time.ZoneOffset.UTC), emptyList(),
                listOf(AppDay(earlier, 11_000, listOf(reader)), AppDay(today, null, emptyList())))
            log.enableMonitoring(false)
            date = today
        }
        ScreenTime(dir) { date }.use { log ->
            repeat(2) { peer.receive(id, "Phone", log.outgoing()!!) }
            val original = peer.reports(today).single { !it.local }
            assertEquals(2_500L, original.sites.single().ms)
            assertNull(original.screenMs)
            assertTrue(original.apps.isEmpty())
            val corrected = peer.reports(earlier).single { !it.local }
            assertEquals(11_000L, corrected.screenMs)
            assertEquals(listOf(reader), corrected.apps)
        }
    }

    @Test fun brokenLocalDataDoesNotHideThePeerOrPreventDeletion() {
        val dir = folder.newFolder()
        val log = store(dir)
        val sender = store()
        sender.addApp(today, "editor", "Editor", 90_000)
        log.receive(id, "Tablet", sender.outgoing()!!)
        val damaged = dir.resolve("screen-time/day.$today")
        damaged.writeBytes(byteArrayOf(1))
        val days = log.reports(today)
        assertTrue(days.single { it.local }.unreadable)
        assertNull(days.single { it.local }.screenMs)
        assertEquals(90_000L, days.single { !it.local }.screenMs)
        assertArrayEquals(byteArrayOf(1), damaged.readBytes())
        log.clear()
        assertFalse(damaged.exists())
        assertFalse(log.sharing)
    }

    @Test fun anUnreadablePeerFileUsesOnlyTheApprovedNameUntilAValidReplacementArrives() {
        val dir = folder.newFolder()
        val receiver = store(dir)
        val sender = store()
        sender.addApp(today, "editor", "Editor", 7_000)
        receiver.trustOnly(mapOf(id to Device(id, "Tablet")))
        val payload = sender.outgoing()!!
        receiver.receive(id, "Old name", payload)
        val file = dir.resolve("screen-time/peer.$id")
        file.writeBytes(file.readBytes().dropLast(1).toByteArray())
        file.copyTo(file.resolveSibling("peer.${digest(byteArrayOf(8))}"))
        val broken = receiver.review(today).single { !it.local }
        assertTrue(broken.unreadable)
        assertEquals("Tablet · ${id.take(6)}", broken.deviceName)
        assertTrue(broken.availableDates.isEmpty())
        assertTrue(broken.apps.isEmpty())
        assertNull(broken.screenMs)
        assertTrue(receiver.reports(today).single().local)
        receiver.receive(id, "Tablet", payload)
        assertEquals(7_000L, receiver.reports(today).single { !it.local }.screenMs)
        receiver.enableSharing(false)
        assertTrue(receiver.review(today).single().local)
    }

    @Test fun aTemporarilyUnreadableDayIsRetriedOnTheNextExchange() {
        val dir = folder.newFolder()
        val log = store(dir)
        log.addApp(today, "editor", "Editor", 7_000)
        val file = dir.resolve("screen-time/day.$today")
        val bytes = file.readBytes()
        file.writeBytes(byteArrayOf(1))
        assertArrayEquals(byteArrayOf(0), log.outgoing())
        file.writeBytes(bytes)
        val receiver = store()
        receiver.receive(id, "Tablet", log.outgoing()!!)
        assertEquals(7_000L, receiver.review(today).last().screenMs)
    }

    @Test fun aTemporaryPairingReadErrorHidesReportsUntilTheOriginalApprovalsAreReadable() {
        val dir = folder.newFolder()
        val date = LocalDate.now()
        val sender = ScreenTime(folder.newFolder()).apply {
            enableSharing(true)
            enableMonitoring(true)
            addApp(date, "editor", "Editor", 7_000)
        }
        val prefs = dir.resolve("nearby.properties")
        val original = "peer.$id=Tablet\n"
        prefs.writeText(original)
        fun offline() = Nearby(dir, "Phone") { error("Offline") }
        offline().use {
            it.screenTime.enableSharing(true)
            it.screenTime.receive(id, "Tablet", sender.outgoing()!!)
            assertEquals(2, it.screenTime.review(date).size)
        }
        prefs.writeText(original + "name=\\uXC09")
        offline().use { assertTrue(it.screenTime.review(date).single().local) }
        prefs.writeText(original)
        offline().use { assertEquals(7_000L, it.screenTime.review(date).last().screenMs) }
        prefs.writeText("")
        offline().use { assertTrue(it.screenTime.review(date).single().local) }
        assertFalse(dir.resolve("screen-time/peer.$id").exists())
    }

    @Test fun aNewlyReceivedWeekRemainsNavigableWhenTheSenderIsADateOrTwoBehind() {
        for (lag in 0L..2L) {
            val date = today.minusDays(lag)
            val week = (0L..6L).map { date.minusDays(it) }
            val sender = ScreenTime(folder.newFolder()) { date }.apply {
                enableMonitoring(true)
                enableSharing(true)
                week.forEach { addApp(it, "editor", "Editor", 7_000) }
            }
            var now = today
            val dir = folder.newFolder()
            val receiver = ScreenTime(dir) { now }.apply { enableSharing(true) }
            receiver.receive(id, "Tablet", sender.outgoing()!!)
            fun days() = ScreenTime(dir) { now }.review(now).single { !it.local }
            assertEquals(week, days().availableDates)
            assertEquals(7_000L, receiver.reports(week.last()).single { !it.local }.screenMs)
            now = now.plusDays(1)
            assertEquals(week.dropLast(1), days().availableDates)
        }
    }

    @Test fun clearingAndReenablingWhileTheFirstFrameIsInFlightRejectsThatRound() {
        val receiver = store()
        val sender = store()
        sender.addApp(today, "editor", "Editor", 7_000)
        val payload = sender.outgoing()!!
        val frame = ByteArrayOutputStream().apply {
            DataOutputStream(this).apply { writeInt(payload.size); write(payload) }
        }
        val sent = object : ByteArrayOutputStream() {
            override fun flush() {
                receiver.clear()
                receiver.enableSharing(true)
            }
        }
        val exchange = ReportExchange(receiver, DataInputStream(frame.toByteArray().inputStream()),
            DataOutputStream(sent), outgoing = true, bluetooth = false)
        val result = runCatching {
            exchange.exchange(true, true) { data, consent -> receiver.receive(id, "Tablet", data!!, consent) }
        }
        assertTrue(receiver.review(today).singleOrNull()?.local == true)
        assertTrue(result.exceptionOrNull() is InterruptedIOException)
    }

    @Test fun aClearDuringTheLengthWriteStopsThePayload() = revokeWhileWriting(4)

    @Test fun aClearDuringABigLanReportStopsTheRemainingBytes() = revokeWhileWriting(4 + 8192)

    private fun revokeWhileWriting(cutoff: Int) {
        val sender = store()
        sender.replaceApps(today, 30_000, List(400) { UsageItem("example.app.$it", "App $it", 100) })
        assertTrue(sender.outgoing()!!.size > cutoff)
        val stream = object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                super.write(bytes, offset, length)
                // A slow socket write can finish after the user has cleared the report.
                if (size() >= cutoff && sender.sharing) sender.clear()
            }
        }
        val exchange = ReportExchange(sender, DataInputStream(ByteArray(4).inputStream()),
            DataOutputStream(stream), outgoing = true, bluetooth = false)
        val result = runCatching { exchange.exchange(true, true) { _, _ -> fail("No incoming report") } }
        assertEquals(cutoff, stream.size())
        assertTrue(result.exceptionOrNull() is InterruptedIOException)
    }

    @Test fun anEmptyDayAndAMeasuredZeroStayDistinctOnBothDevices() {
        val sender = ScreenTime(folder.newFolder()) { today.plusDays(1) }.apply {
            enableSharing(true)
            enableMonitoring(true)
            replaceApps(today.plusDays(1), 0L, emptyList())
        }
        val receiver = store()
        receiver.trustOnly(mapOf(id to Device(id, "New name")))
        receiver.receive(id, "Old name", sender.outgoing()!!)
        val missing = receiver.review(today).single { !it.local }
        assertTrue(missing.deviceName.startsWith("New name"))
        assertNull(missing.screenMs)
        assertFalse(missing.unreadable)
        assertEquals(0L, missing.updatedAt)
        assertEquals(listOf(today.plusDays(1)), missing.availableDates)
        val zero = receiver.review(missing.availableDates.single()).single { !it.local }
        assertEquals(0L, zero.screenMs)
        assertTrue(zero.updatedAt > 0)
        receiver.forget(id)
        assertTrue(receiver.review(today).single().local)
    }

    @Test fun previewSaveAndReopenApplyTheSameLimitsLabelsAndMarksWithoutSavingThePreview() {
        val dir = folder.newFolder()
        val log = store(dir)
        val rows = (520 downTo 1).map { UsageItem("id$it", "App $it", 5_000) } +
            UsageItem("reader", "bad\nname", 6_000) + UsageItem("reader", "duplicate", 6_000)
        log.mark("reader", false, true)
        val before = log.reports(today).single()
        val preview = log.preview(before, 12_345, rows)
        assertEquals(512, preview.apps.size)
        assertEquals(UsageItem("reader", "reader", 6_000), preview.apps.first())
        assertEquals(6_000L, preview.distractingMs)
        assertEquals(before, log.reports(today).single())
        log.replaceApps(today, 12_345, rows)
        val saved = ScreenTime(dir) { today }.reports(today).single()
        assertEquals(preview.copy(updatedAt = saved.updatedAt), saved)
    }

    @Test fun aPeerCannotReviveAnOlderSnapshotAfterOptOutOrALocalClear() {
        val receiver = store()
        val sender = store()
        sender.addApp(today, "editor", "Editor", 20_000)
        val old = receiver.consentRevision
        receiver.receive(id, "Tablet", sender.outgoing()!!, old)
        assertEquals(2, receiver.review(today).size)
        receiver.enableSharing(false)
        receiver.enableSharing(true)
        receiver.receive(id, "Tablet", sender.outgoing()!!, old)
        assertEquals(1, receiver.review(today).size)
        val renewed = receiver.consentRevision
        receiver.clear()
        receiver.enableSharing(true)
        receiver.receive(id, "Tablet", sender.outgoing()!!, renewed)
        assertEquals(1, receiver.review(today).size)
    }

    @Test fun interruptedPrivateWritesAreRemovedOnReopenAndDelete() {
        val dir = folder.newFolder()
        val path = dir.resolve("screen-time").apply { mkdirs() }
        val unrelated = path.resolve("notes.tmp").apply { writeText("keep") }
        val crash = Files.createTempFile(path.toPath(), "nearby", ".tmp")
        val log = ScreenTime(dir)
        assertFalse("leftover on restart", Files.exists(crash))
        val next = Files.createTempFile(path.toPath(), "nearby", ".tmp")
        log.clear()
        assertFalse("leftover on delete", Files.exists(next))
        assertTrue(unrelated.exists())
    }

    @Test fun deleteAndOptOutTryEveryOwnedFileEvenWhenOneCannotBeRemoved() {
        for (clear in listOf(false, true)) {
            val dir = folder.newFolder()
            val log = store(dir)
            val root = dir.resolve("screen-time")
            log.addApp(today, "editor", "Editor", 1_000)
            val local = root.resolve("day.$today")
            val unrelated = root.resolve("keep.txt").apply { writeText("keep") }
            repeat(3) { root.resolve("peer.${digest(byteArrayOf(it.toByte()))}").mkdir() }
            val peers = root.listFiles()!!.filter { it.name.startsWith("peer.") }
            val blocker = peers.first().resolve("unrelated").apply { writeText("keep") }
            assertThrows(IOException::class.java) {
                if (clear) log.clear() else log.enableSharing(false)
            }
            assertFalse(log.sharing)
            assertTrue(blocker.exists() && unrelated.exists())
            assertTrue(peers.drop(1).none(File::exists))
            assertEquals(!clear, local.exists())
            assertTrue(blocker.delete())
            if (clear) log.clear() else log.enableSharing(true)
            assertFalse(peers.first().exists())
        }
    }

    @Test fun anUnavailableDayDoesNotCauseRepeatedTransfersOfAnUnchangedSnapshot() {
        val dir = folder.newFolder()
        val sender = store(dir)
        sender.addApp(today, "editor", "Editor", 1_000)
        sender.addApp(today.minusDays(1), "reader", "Reader", 2_000)
        val file = dir.resolve("screen-time/day.${today.minusDays(1)}")
        val original = file.readBytes()
        file.writeBytes(byteArrayOf(1))
        var now = 0L
        val stream = ByteArrayOutputStream()
        val exchange = ReportExchange(sender, DataInputStream(ByteArray(16).inputStream()),
            DataOutputStream(stream), outgoing = true, bluetooth = false, nanoTime = { now })
        fun round(request: Boolean = false): Int {
            stream.reset()
            now += 31_000_000_000L
            exchange.exchange(true, request) { _, _ -> fail("No incoming report") }
            return DataInputStream(stream.toByteArray().inputStream()).readInt()
        }
        val initial = round()
        assertTrue(initial > 0)
        assertEquals(0, round())
        assertEquals(initial, round(request = true))
        file.writeBytes(original)
        assertTrue(round() > initial)
    }

    @Test fun transientFailureToRemoveAWithdrawnReportIsRetried() {
        val log = store()
        val exchange = ReportExchange(log, DataInputStream(ByteArrayInputStream(byteArrayOf())),
            DataOutputStream(ByteArrayOutputStream()), outgoing = true, bluetooth = false)
        var attempts = 0
        repeat(3) {
            exchange.exchange(false, false) { payload, _ ->
                assertNull(payload)
                attempts++
                if (attempts == 1) throw IOException("temporary read-only profile")
            }
        }
        assertEquals(2, attempts)
    }

    @Test fun repeatedAndCorrectedSnapshotsStayPerDeviceAndMarksAreLocal() {
        val receiver = store()
        val sender = store()
        val other = store()
        sender.replaceApps(today, 15_000, listOf(UsageItem("left", "Reader", 12_500),
            UsageItem("right", "Player", 6_000)))
        sender.mark("right", false, true)
        val payload = sender.outgoing()!!
        receiver.addApp(today, "left", "Reader", 2_000)
        repeat(3) { receiver.receive(id, "Tablet", payload) }
        val day = receiver.reports(today).single { !it.local }
        assertEquals(15_000L, day.screenMs)
        assertEquals(0L, day.distractingMs)
        receiver.mark("left", false, true)
        assertEquals(12_500L, receiver.reports(today).last().distractingMs)
        sender.replaceApps(today, 9_000, listOf(UsageItem("left", "Reader", 7_000)))
        receiver.receive(id, "Tablet", sender.outgoing()!!)
        assertEquals(7_000L, receiver.reports(today).last().distractingMs)
        assertEquals(2_000L, receiver.reports(today).first().screenMs)
        other.receive(id, "Phone", receiver.outgoing()!!)
        assertEquals(2_000L, other.reports(today).last().screenMs)
        assertEquals(0L, other.reports(today).last().distractingMs)
        receiver.trustOnly(emptyMap())
        receiver.receive(id, "Tablet", payload)
        assertEquals(1, receiver.reports(today).size)
    }
}
