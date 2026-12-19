package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class NearbyTest {
    @get:org.junit.Rule val directory = org.junit.rules.TemporaryFolder()

    @Test fun anOfflineEditSurvivesProcessDeathBeforeTheDeviceListWasSaved() {
        val peer = digest(byteArrayOf(2))
        val initial = Replica.record(TimerState(), TimerState(focusMinutes = 34))
        val saved = initial.replica!!
        val edited = Replica.record(initial, initial.withDurations(focus = 39)).replica!!
        directory.root.resolve("nearby.properties").writeText(
            "peer.$peer=Phone\nlast.$peer=1234\nagreed.$peer=${saved.hash}\n")
        fun restored(replica: Replica) = Nearby(directory.root, "Laptop", replica) { error("Offline") }
            .status().devices.single()
        assertFalse(restored(saved).pending)
        assertTrue(restored(edited).pending)
        assertEquals(1234L, restored(edited).lastSync)
    }

    @Test fun connectionAloneDoesNotImplyAgreementAndDisabledSyncCannotLookLive() {
        val device = Device("p", "Tablet", online = true)
        assertEquals("Connected · Synchronizing", device.stateLabel(true))
        val agreed = device.copy(lastSync = 345)
        assertEquals("Connected · Up to date", agreed.stateLabel(true))
        assertEquals("Sync off", agreed.stateLabel(false))
        val edited = agreed.copy(pending = true)
        assertEquals("Connected · Synchronizing", edited.stateLabel(true))
        assertEquals("Offline · Changes pending", edited.copy(online = false).stateLabel(true))
        assertEquals("Updated just now", agreed.lastUpdate(350))
        assertEquals("Updated 12 min ago", agreed.lastUpdate(345 + 12 * MINUTE))
        assertEquals("No confirmed sync yet", device.lastUpdate(350))
        val status = NearbyStatus(true, "Here", "", listOf(agreed, edited), null, null, "q", false)
        assertEquals("Devices · 1/2", status.heading)
        assertEquals("Devices", status.copy(enabled = false).heading)
    }

    @Test fun failedRenameAndRevocationDoNotReportUnsavedTrustChanges() {
        val file = directory.root.resolve("nearby.properties")
        val peer = digest(byteArrayOf(2))
        file.writeText("name=Tablet\npeer.$peer=Phone\n")
        val nearby = Nearby(directory.root, "Test") { it(TimerState()) }
        check(file.delete() && file.mkdir())
        assertThrows(java.io.IOException::class.java) { nearby.rename("Work") }
        assertEquals("Tablet", nearby.status().name)
        assertThrows(java.io.IOException::class.java) { nearby.revoke(peer) }
        assertEquals("Phone", nearby.status().devices.single().name)
        check(file.delete())
        nearby.revoke(peer)
        assertTrue(Nearby(directory.root, "Test") { it(TimerState()) }.status().devices.isEmpty())
    }
    private val token = "TL1:" + digest(byteArrayOf(1)) + ":96304470-2f1e-4882-931a-3614899740d7"

    @Test fun codeRetainsLegacyTokenAndExpiresAtTwoMinutes() {
        val legacy = Invitation.parse(token, 0)
        assertNull(legacy.endpoint)
        val code = "$token@192.168.10.8:65535"
        val invitation = Invitation.parse(PairingQr.read(PairingQr.pixels(code, 360), 360, 360), 5)
        assertEquals(token, invitation.token)
        assertEquals("192.168.10.8:65535", invitation.endpoint?.literal())
        assertFalse(invitation.expired(120_000_000_004))
        assertTrue(invitation.expired(120_000_000_005))
    }

    @Test fun rejectsMalformedOrNonPrivateHints() {
        for (invalid in listOf("", "host:3000", "127.0.0.1:3000", "169.254.1.2:3000",
            "172.32.0.1:3000", "8.8.8.8:3000", "[::1]:3000", "10.0.1:3000", "10.0.0.256:3000",
            "010.0.0.1:3000", "10.0.0.1:1023", "10.0.0.1:65536", "10.0.0.1:+3000",
            "10.0.0.1:3000@10.0.0.2:3000", "x".repeat(200))) {
            assertThrows(IllegalArgumentException::class.java) { Invitation.parse("$token@$invalid", 0) }
        }
        assertThrows(IllegalArgumentException::class.java) { Invitation.parse(token.replaceFirst(':', '.'), 0) }
    }

    @Test fun onlyAttachedUnicastAddressesQualify() {
        val local = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 4))
        fun attached(ip: String) = onSubnet(local, 23, requireNotNull(endpoint("$ip:3000")).address)
        assertTrue(attached("10.0.1.254"))
        assertFalse(attached("10.0.2.1"))
        assertFalse(attached("10.0.0.0"))
        assertFalse(attached("10.0.1.255"))
        assertFalse(onSubnet(local, 0, local))
    }
}
