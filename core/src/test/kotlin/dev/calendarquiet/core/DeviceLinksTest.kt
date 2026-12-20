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
        app.setMeshEnabled(true)
        val next = open()
        assertTrue(next.status().meshEnabled)
        assertEquals(phone, next.status().devices.single().id)
    }

    @Test fun upgradeDropsOldServerAddressButKeepsDirectAndAutomaticApprovals() {
        val file = directory.root.resolve("nearby.properties")
        file.writeText("""
            relay=example.invalid:42879
            mesh=true
            peer.$phone=Phone
            endpoint.$phone=192.168.10.2:3000
            linked.$tablet=Tablet
            via.$tablet=$phone
            pending.$tablet=true
            revoked.$linux=true
        """.trimIndent())
        fun open() = Nearby(directory.root, "Mac") { error("Offline") }
        open().rename("Laptop")
        val saved = Properties().apply { file.inputStream().use(::load) }
        assertNull(saved["relay"])
        assertEquals("192.168.10.2:3000", saved["endpoint.$phone"])
        assertEquals("true", saved["revoked.$linux"])
        val status = open().status()
        assertTrue(status.meshEnabled)
        assertEquals(2, status.devices.size)
        assertTrue(status.devices.single { it.id == tablet }.pending)
        assertEquals("Phone", status.devices.single { it.id == tablet }.introducedBy)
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
