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
        SiteBridge(token) { _, host, ms -> calls.add(host to ms) }.use {
            assertThrows(BindException::class.java) { SiteBridge(token) { _, _, _ -> }.close() }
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
        SiteBridge(token) { _, _, _ -> }.use {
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

    @Test fun closeReleasesPortEvenDuringCallback() {
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        val bridge = SiteBridge(token) { _, _, _ ->
            entered.countDown()
            released.await(4, TimeUnit.SECONDS)
        }
        val caller = kotlin.concurrent.thread { runCatching { post(seal("a.example\n1")) } }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val closed = CountDownLatch(1)
            kotlin.concurrent.thread { bridge.close(); closed.countDown() }
            assertTrue(closed.await(1, TimeUnit.SECONDS))
            SiteBridge(token) { _, _, _ -> }.use { assertEquals(204, post(seal("b.example\n1"))) }
        } finally {
            released.countDown()
            bridge.close()
            caller.join(3000)
        }
    }
}
