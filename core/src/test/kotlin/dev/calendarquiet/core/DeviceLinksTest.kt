package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Properties

class DeviceLinksTest {
    @get:org.junit.Rule val directory = TemporaryFolder()
    private val phone = digest(byteArrayOf(1))
    private val tablet = digest(byteArrayOf(2))
    private val mac = digest(byteArrayOf(3))
    private val linux = digest(byteArrayOf(4))

    @Test fun previousApprovalsDoNotGrantNewPermissionsOnUpgrade() {
        directory.root.resolve("nearby.properties").writeText("peer.$phone=Phone\n")
        fun open() = Nearby(directory.root, "Mac") { error("Offline") }
        val app = open()
        assertFalse(app.status().meshEnabled)
        assertFalse(app.screenTime.sharing)
        assertEquals("", app.status().relay)
        app.setMeshEnabled(true)
        app.setRelay("relay.example.org:51432")
        val next = open()
        assertTrue(next.status().meshEnabled)
        assertEquals("relay.example.org:51432", next.status().relay)
        assertEquals(phone, next.status().devices.single().id)
        assertFalse(next.status().toString().contains("relay.example.org"))
        next.setRelay("")
        assertEquals("", open().status().relay)
    }

    @Test fun onlyADirectPairMayIntroduceAndWithdrawalDropsSponsoredLinks() {
        val known = setOf(phone)
        val off = DeviceLinks()
        assertEquals(off, off.receive(phone, known, setOf(tablet)))
        val auto = off.copy(automatic = true)
        val linked = auto.receive(phone, known, setOf(tablet))
        assertEquals(mapOf(tablet to phone), linked.via)
        assertTrue(linked.mayIntroduce(phone))
        assertFalse(linked.mayIntroduce(tablet))
        assertEquals(linked, linked.receive(tablet, known + tablet, setOf(linux)))
        assertEquals(linked, linked.receive(linux, known + tablet, setOf(mac)))
        assertTrue(linked.receive(phone, known + tablet, emptySet()).via.isEmpty())
        assertTrue(linked.revoke(phone).via.isEmpty())
        assertTrue(linked.disabled().via.isEmpty())
    }

    @Test fun manualLinksWinAndRememberedRevocationsCannotBeUndoneByIntroductions() {
        val direct = setOf(phone, linux)
        val links = DeviceLinks(automatic = true).receive(phone, direct, setOf(linux, tablet))
        assertNull(links.via[linux])
        val blocked = links.revoke(tablet)
        val prefs = Properties().also(blocked::save)
        val reloaded = DeviceLinks.load(prefs)
        assertEquals(blocked, reloaded)
        assertTrue(reloaded.receive(linux, direct, setOf(tablet)).via.isEmpty())
        assertTrue(reloaded.disabled().copy(automatic = true).receive(phone, direct, setOf(tablet)).via.isEmpty())
        assertFalse(reloaded.approve(tablet).revoked.contains(tablet))
    }

    @Test fun introductionsRespectThePeerCapAndNeverReplaceAnExistingSponsor() {
        val known = (1..15).map { digest(byteArrayOf(it.toByte())) }.toSet()
        val newDevice = digest(byteArrayOf(17))
        val another = digest(byteArrayOf(18))
        val links = DeviceLinks(automatic = true).receive(phone, known, linkedSetOf(newDevice, another))
        assertEquals(mapOf(newDevice to phone), links.via)
        assertEquals(links.via, links.receive(linux, known + newDevice, setOf(newDevice)).via)
    }
}
