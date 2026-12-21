package dev.calendarquiet.core

import java.net.BindException
import java.net.Socket
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

class SiteBridgeTest {
    private val token = UUID.randomUUID().toString()

    @Test fun onlyNormalizedDomains() {
        for (host in listOf("www.example.com", "xn--bcher-kva.example", "a-b.123.example")) {
            assertTrue(host, validSiteHost(host))
        }
        for (host in listOf("", "example", "EXAMPLE.org", "bücher.example", "example.org.",
            ".org", "a..org", "-a.org", "a-.org", "a_b.org", "example.org:443", "127.0.0.1",
            "[::1]", "0x7f.0x1", "domain.123", "https://a.org", "u@a.org", "a.org/path",
            "a.org?key", "a.org#hash", "a.org\n", "a".repeat(64) + ".org", "a.".repeat(127) + "org")) {
            assertFalse(host, validSiteHost(host))
        }
    }

    @Test fun splitsElapsedMillisecondsAtReceiverMidnight() {
        val end = ZonedDateTime.parse("2026-03-09T00:00:01.250-04:00[America/New_York]")
        val day = end.toLocalDate()
        val totals = mutableMapOf<LocalDate, Long>()
        SiteBridge.split(end, 5000L) { date, ms -> totals[date] = ms }
        assertEquals(mapOf(day.minusDays(1) to 3750L, day to 1250L), totals)
        totals.clear()
        SiteBridge.split(end, 1250L) { date, ms -> totals[date] = ms }
        assertEquals(mapOf(day to 1250L), totals)
    }

    private fun seal(text: String, key: String = token): ByteArray {
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(key.toByteArray()), "AES"))
        return aes.iv + aes.doFinal(text.toByteArray())
    }

    private fun post(body: ByteArray, extra: String = "", host: String = "127.0.0.1:46271"): Int =
        Socket("127.0.0.1", 46271).use { client ->
            client.soTimeout = 3000
            val headers = "POST /sites HTTP/1.1\r\nHost: $host\r\n" +
                "Content-Length: ${body.size}\r\n$extra\r\n"
            client.getOutputStream().write(headers.toByteArray() + body)
            client.getInputStream().bufferedReader().readLine().split(" ")[1].toInt()
        }

    @Test fun authenticatesAndBoundsEachDeliveryWithoutLoggingOrReplaying() {
        val calls = CopyOnWriteArrayList<Pair<String, Long>>()
        SiteBridge(token) { _, host, ms, _ -> calls.add(host to ms) }.use {
            assertThrows(BindException::class.java) { SiteBridge(token) { _, _, _, _ -> }.close() }
            val valid = seal("a.example\n5000")
            assertEquals(401, post(seal("a.example\n5000", UUID.randomUUID().toString())))
            assertEquals(401, post(valid.clone().apply { this[lastIndex]++ }))
            assertEquals(400, post(valid, "Transfer-Encoding: chunked\r\n"))
            assertEquals(400, post(valid, "Content-Length: ${valid.size}\r\n"))
            assertEquals(400, post(valid, host = "a.example"))
            assertEquals(400, post(ByteArray(512)))
            for (bad in listOf("https://a.example/\n100", "A.example\n1", "a.example\n0",
                "a.example\n-1", "a.example\n7501", "a.example\n1\n2", "a.example\n+42")) {
                assertEquals(400, post(seal(bad)))
            }
            assertTrue(calls.isEmpty())
            assertEquals(204, post(valid))
            assertEquals(401, post(valid))
            assertEquals(setOf("a.example"), calls.map { it.first }.toSet())
            assertEquals(5000L, calls.sumOf { it.second })
        }
    }

    @Test fun timesOutAnIncompleteRequestAndAcceptsTheNextClient() {
        SiteBridge(token) { _, _, _, _ -> }.use {
            Socket("127.0.0.1", 46271).use { client ->
                client.soTimeout = 3000
                client.getOutputStream().write("POST /sites HTTP/1.1\r\nHost: ".toByteArray())
                assertEquals(-1, client.getInputStream().read())
            }
            assertEquals(204, post(seal("b.example\n7500")))
        }
    }

    @Test fun savedSiteTimeSurvivesReopeningAndRejectsAnOldBrowserToken() {
        val directory = java.nio.file.Files.createTempDirectory("browser-report").toFile()
        try {
            val saved = ScreenTime(directory).use { log ->
                log.enableSites(true)
                val old = log.siteToken
                assertEquals(204, post(seal("focus.example\n5000", old)))
                log.enableSites(false)
                log.enableSites(true)
                assertEquals(401, post(seal("other.example\n1000", old)))
                assertEquals(204, post(seal("focus.example\n2000", log.siteToken)))
                log.siteToken
            }
            ScreenTime(directory).use { log ->
                assertEquals(saved, log.siteToken)
                val today = LocalDate.now()
                val rows = listOf(today, today.minusDays(1)).flatMap { log.reports(it).single().sites }
                assertEquals(setOf("focus.example"), rows.map { it.id }.toSet())
                assertEquals(7000L, rows.sumOf { it.ms })
                assertNull(log.outgoing())
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun aTruncatedPrivateCodeCannotStartAListenerOrDiscardOtherPreferences() {
        val directory = java.nio.file.Files.createTempDirectory("browser-controls").toFile()
        try {
            val settings = directory.resolve("screen-time").apply { mkdirs() }.resolve("controls.properties")
            settings.writeText("app.notes=true\nmonitoring=true\nsiteToken=abc\n")
            ScreenTime(directory).use { log ->
                assertTrue(log.monitoring)
                assertTrue(log.isMarked("notes", false))
                assertFalse(log.sitesListening)
                assertFalse(log.sitesEnabled)
                log.enableSites(true)
                assertTrue(log.sitesListening)
                assertEquals(4, UUID.fromString(log.siteToken).version())
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun duplicateAfterReceiverRestartDoesNotAddTime() {
        val directory = java.nio.file.Files.createTempDirectory("browser-retry").toFile()
        try {
            val packet = ScreenTime(directory).use { log ->
                log.enableSites(true)
                seal("study.example\n2300", log.siteToken).also { assertEquals(204, post(it)) }
            }
            ScreenTime(directory).use { log ->
                post(packet)
                val today = LocalDate.now()
                val sites = listOf(today, today.minusDays(1)).flatMap { log.reports(it).single().sites }
                assertEquals(2300L, sites.sumOf { it.ms })
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun aTimeZoneChangeAcrossRestartCannotChargeTheSameRetryToAnotherDay() {
        val directory = java.nio.file.Files.createTempDirectory("browser-travel").toFile()
        val original = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Honolulu"))
            val packet = ScreenTime(directory).use { log ->
                log.enableSites(true)
                seal("study.example\n2300\n${System.currentTimeMillis()}", log.siteToken)
                    .also { assertEquals(204, post(it)) }
            }
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Kiritimati"))
            ScreenTime(directory).use { log ->
                assertEquals(204, post(packet))
                val sites = (0L..2L).flatMap { log.reports(LocalDate.now().minusDays(it)).single().sites }
                assertEquals(2300L, sites.sumOf { it.ms })
            }
        } finally {
            java.util.TimeZone.setDefault(original)
            directory.deleteRecursively()
        }
    }

    @Test fun shortRetriesUseTheOriginalEndTimeAndAcknowledgeASecondDeliveryOnce() {
        val receipt = ZonedDateTime.parse("2026-03-09T00:00:09.250-04:00[America/New_York]")
        val now = receipt.toInstant().toEpochMilli()
        val packet = seal("study.example\n2300\n${now - 8000}")
        val visits = CopyOnWriteArrayList<Pair<LocalDate, Long>>()
        SiteBridge(token, { receipt }) { day, _, ms, _ -> visits.add(day to ms) }.use {
            assertEquals(204, post(packet))
            assertEquals(204, post(packet))
            assertEquals(400, post(seal("study.example\n2300\n${now - 100_000}")))
            assertEquals(400, post(seal("study.example\n2300\n${now + 100_000}")))
            assertEquals(listOf(receipt.toLocalDate().minusDays(1) to 1050L,
                receipt.toLocalDate() to 1250L), visits.toList())
        }
    }

    @Test fun finishingAMidnightDeliveryAfterRestartRequiresSavingBothPartsExactlyOnce() {
        val now = ZonedDateTime.parse("2026-03-09T00:00:01.250-04:00[America/New_York]")
        val packet = seal("study.example\n5000\n${now.toInstant().toEpochMilli()}")
        val visits = mutableMapOf<String, Pair<LocalDate, Long>>()
        val today = now.toLocalDate()
        fun send(fail: Boolean) = SiteBridge(token, { now }, visits.keys) { day, _, ms, receipt ->
            if (fail && day == today) throw java.io.IOException("storage full")
            visits.putIfAbsent(receipt, day to ms)
        }.use { post(packet) }
        assertEquals(503, send(true))
        assertEquals(3750L, visits.values.single().second)
        assertEquals(204, send(false))
        assertEquals(204, send(false))
        assertEquals(listOf(today.minusDays(1) to 3750L, today to 1250L), visits.values.toList())
    }

    @Test fun aClockStepBackAcrossMidnightWaitsForBothDatesBeforeAcknowledging() {
        var now = ZonedDateTime.parse("2026-03-08T23:59:59.750Z")
        val end = now.plusNanos(500_000_000)
        val packet = seal("study.example\n1000\n${end.toInstant().toEpochMilli()}")
        val visits = CopyOnWriteArrayList<Long>()
        SiteBridge(token, { now }) { _, _, ms, _ -> visits.add(ms) }.use {
            assertEquals(503, post(packet))
            assertTrue(visits.isEmpty())
            now = end
            assertEquals(204, post(packet))
            assertEquals(listOf(750L, 250L), visits.toList())
        }
    }

    @Test fun changingZoneBetweenTheTwoMidnightWritesCanOnlyChargeTheUnpaidPart() {
        for (restart in listOf(false, true)) {
            var now = ZonedDateTime.parse("2026-03-09T00:00:01.250-04:00[America/New_York]")
            val packet = seal("study.example\n5000\n${now.toInstant().toEpochMilli()}")
            val visits = mutableMapOf<String, Long>()
            var fail = true
            fun listen() = SiteBridge(token, { now }, visits.keys) { day, _, ms, receipt ->
                if (fail && day == now.toLocalDate()) throw java.io.IOException("storage full")
                visits.putIfAbsent(receipt, ms)
            }
            listen().use { bridge ->
                assertEquals(503, post(packet))
                assertEquals(3750L, visits.values.single())
                fail = false
                now = now.withZoneSameInstant(java.time.ZoneOffset.UTC)
                if (restart) bridge.close()
                (if (restart) listen() else bridge).use {
                    assertEquals(204, post(packet))
                    assertEquals(204, post(packet))
                }
            }
            assertEquals(5000L, visits.values.sum())
        }
    }

    @Test fun aFailedWriteCanRetryWithoutLeakingReceiptsToThePeer() {
        val packet = seal("study.example\n1800\n${System.currentTimeMillis()}")
        var fail = true
        SiteBridge(token) { _, _, _, _ ->
            if (fail) throw java.io.IOException("storage full")
        }.use {
            assertEquals(503, post(packet))
            fail = false
            assertEquals(204, post(packet))
        }
        val root = java.nio.file.Files.createTempDirectory("browser-privacy").toFile()
        try {
            val saved = ScreenTime(root).use { log ->
                log.enableSharing(true)
                log.enableSites(true)
                log.mark("study.example", true, true)
                seal("study.example\n1800\n${System.currentTimeMillis()}", log.siteToken)
                    .also { assertEquals(204, post(it)) }
            }
            ScreenTime(root).use { log ->
                assertEquals(204, post(saved))
                val receipt = java.util.Base64.getEncoder().encodeToString(saved.copyOf(12))
                val snapshot = log.outgoing()!!
                assertFalse(snapshot.toString(Charsets.ISO_8859_1).contains(receipt))
                val peer = ScreenTime(root.resolve("peer"))
                peer.enableSharing(true)
                peer.receive(digest(byteArrayOf(1)), "Mac", snapshot)
                val dates = listOf(LocalDate.now(), LocalDate.now().minusDays(1))
                assertEquals(1800L, dates.sumOf { log.reports(it).single().distractingSiteMs })
                val copies = dates.flatMap { peer.reports(it) }.filterNot { it.local }
                assertEquals(1800L, copies.flatMap { it.sites }.sumOf { it.ms })
                assertEquals(0L, copies.sumOf { it.distractingSiteMs })
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun closeReleasesPortEvenDuringCallback() {
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        val bridge = SiteBridge(token) { _, _, _, _ ->
            entered.countDown()
            released.await(4, TimeUnit.SECONDS)
        }
        val caller = kotlin.concurrent.thread { runCatching { post(seal("a.example\n1")) } }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val closed = CountDownLatch(1)
            kotlin.concurrent.thread { bridge.close(); closed.countDown() }
            assertTrue(closed.await(1, TimeUnit.SECONDS))
            SiteBridge(token) { _, _, _, _ -> }.use { assertEquals(204, post(seal("b.example\n1"))) }
        } finally {
            released.countDown()
            bridge.close()
            caller.join(3000)
        }
    }
}
