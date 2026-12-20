package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class NearbyTest {
    @get:org.junit.Rule val directory = org.junit.rules.TemporaryFolder()

    @Test fun startupNeedsEnabledSyncAnExistingIdentityAndAManualPairing() {
        val root = directory.root
        val prefs = root.resolve("nearby.properties")
        val key = root.resolve("nearby.pem")
        val peer = digest(byteArrayOf(1))
        val saved = "enabled=true\npeer.$peer=Phone\n"
        assertFalse(hasApprovedSync(root))
        prefs.writeText(saved)
        assertFalse(hasApprovedSync(root))
        assertFalse(key.exists())
        val id = Identity(root).id
        assertTrue(hasApprovedSync(root))
        assertEquals(saved, prefs.readText())
        assertEquals(id, Identity(root).id)
        assertEquals(setOf(prefs, key), root.listFiles()!!.toSet())
        val other = digest(byteArrayOf(2))
        val withLink = saved + "mesh=true\nlinked.$other=Laptop\nvia.$other=$peer\n"
        prefs.writeText(withLink)
        assertTrue(hasApprovedSync(root))
        prefs.writeText(saved + "revoked.$other=true")
        assertTrue(hasApprovedSync(root))
        for (invalid in listOf(
            "enabled=false\npeer.$peer=Phone", "enabled=true\nmesh=true\nlinked.$peer=Phone",
            "enabled=true\npeer.broken=Phone", "enabled=true\npeer.$id=Self",
            saved + "name=\\uXC09", saved + "revoked.$peer=true",
            saved + "peer.$other=Tablet\nrevoked.$other=true",
            withLink + "revoked.$other=true"
        )) {
            prefs.writeText(invalid)
            assertFalse(invalid, hasApprovedSync(root))
            assertEquals(invalid, prefs.readText())
        }
        prefs.writeText(saved)
        key.writeText("broken")
        assertFalse(hasApprovedSync(root))
        assertEquals("broken", key.readText())
    }

    @Test fun bluetoothConsentSurvivesNormalEditsAndIsRemovedByPairingReset() {
        val prefs = directory.root.resolve("nearby.properties")
        val peer = digest(byteArrayOf(3))
        prefs.writeText("name=Tablet\npeer.$peer=Phone\nbluetooth=true\n")
        val nearby = Nearby(directory.root, "Test") { error("Offline") }
        nearby.rename("Work tablet")
        assertTrue(prefs.readText().contains("bluetooth=true"))
        nearby.resetPairing()
        assertFalse(prefs.readText().contains("bluetooth=true"))
        assertFalse(prefs.readText().contains(peer))
    }

    @Test fun returningFromWorkRetainsBothPrivateAddressesUntilRevocation() {
        val peer = digest(byteArrayOf(2))
        val file = directory.root.resolve("nearby.properties")
        file.writeText("peer.$peer=Phone\nendpoint.$peer=10.3.0.4:3543\nprevious.$peer=192.168.1.7:3543\n")
        fun open() = Nearby(directory.root, "Laptop") { error("Offline") }
        fun saved() = java.util.Properties().apply { file.inputStream().use(::load) }
        open().rename("Mac")
        assertEquals("10.3.0.4:3543", saved()["endpoint.$peer"])
        assertEquals("192.168.1.7:3543", saved()["previous.$peer"])
        open().revoke(peer)
        assertNull(saved()["endpoint.$peer"])
        assertNull(saved()["previous.$peer"])
    }

    @Test fun invalidOrDuplicatePriorAddressesAreDiscarded() {
        val peer = digest(byteArrayOf(2))
        val file = directory.root.resolve("nearby.properties")
        for (old in listOf("8.8.8.8:3543", "host:7821", "10.3.0.4:3543", "127.0.0.1:3543")) {
            file.writeText("peer.$peer=Phone\nendpoint.$peer=10.3.0.4:3543\nprevious.$peer=$old\n")
            Nearby(directory.root, "Laptop") { error("Offline") }.rename("Mac")
            assertFalse(file.readText().contains("previous."))
        }
    }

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

    @Test fun twoDevicesWithTheSameNameRemainDistinctWhileReconnecting() {
        val pending = Device("1234567890-private", "Android", pending = true, connecting = true)
        val other = pending.copy(id = "0987654321-private", pending = false)
        assertEquals("Android · 1234567890", pending.displayName)
        assertNotEquals(pending.displayName, other.displayName)
        assertFalse(pending.toString().contains("1234567890"))
        assertEquals("Connecting · Changes pending", pending.stateLabel(true))
        assertEquals("Connecting", other.stateLabel(true))
        assertEquals("Sync off", other.stateLabel(false))
        assertEquals("Connection blocked", other.copy(blocked = true).stateLabel(true))
        assertFalse(pending.current)
    }

    @Test fun pairingDiagnosticsExcludeInvitationsDeviceIdsAndPrivateNames() {
        val device = Device("private-id", "Personal tablet")
        val status = NearbyStatus(true, "Personal laptop", "", listOf(device), device, token, "other-id", true)
        for (detail in listOf(device.toString(), status.toString())) {
            assertFalse(detail.contains("Personal"))
            assertFalse(detail.contains("private-id"))
            assertFalse(detail.contains("other-id"))
            assertFalse(detail.contains(token))
        }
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

    @Test fun pairingResetRequiresSyncOffAndOnlyForgetsTrustAndTheLocalKey() {
        val first = Identity(directory.root).id
        val peer = digest(byteArrayOf(2))
        val prefs = directory.root.resolve("nearby.properties")
        prefs.writeText("name=Tablet\npeer.$peer=Phone\nendpoint.$peer=10.0.0.2:3543\n")
        val local = directory.root.resolve("timer.properties").apply { writeText("unchanged") }
        fun open() = Nearby(directory.root, "Test") { error("Offline") }
        val nearby = open()
        nearby.enable(true, connect = false)
        assertThrows(IllegalStateException::class.java) { nearby.resetPairing() }
        assertEquals(first, Identity(directory.root).id)
        assertEquals(1, nearby.status().devices.size)
        nearby.enable(false)
        assertTrue(nearby.status().canReset)
        nearby.resetPairing()
        assertFalse(directory.root.resolve("nearby.pem").exists())
        assertFalse(prefs.readText().contains(peer))
        val reopened = open().status()
        assertTrue(reopened.devices.isEmpty())
        assertFalse(reopened.enabled)
        assertEquals("Tablet", reopened.name)
        assertEquals("unchanged", local.readText())
        assertNotEquals(first, Identity(directory.root).id)
    }

    @Test fun missingKeyDoesNotSilentlyCreateAnIdentityWithOldApprovals() {
        val prefs = directory.root.resolve("nearby.properties")
        prefs.writeText("enabled=true\npeer.${digest(byteArrayOf(4))}=Phone\n")
        val nearby = Nearby(directory.root, "Test") { error("Offline") }
        assertThrows(java.io.IOException::class.java) { nearby.start() }
        assertFalse(directory.root.resolve("nearby.pem").exists())
        assertTrue(nearby.status().message.contains("Reset pairing"))
        nearby.enable(false)
        nearby.resetPairing()
        prefs.writeText("enabled=true\nname=\\uXC09")
        val broken = Nearby(directory.root, "Test") { error("Offline") }
        assertFalse(broken.enabled)
        assertTrue(broken.status().canReset)
        assertThrows(java.io.IOException::class.java) { broken.enable(true, connect = false) }
        broken.resetPairing()
        broken.enable(true, connect = false)
        assertTrue(broken.enabled)
        assertTrue(broken.status().devices.isEmpty())
    }
    private val token = "TL1:" + digest(byteArrayOf(1)) + ":96304470-2f1e-4882-931a-3614899740d7"

    @Test fun codeRetainsLegacyTokenAndExpiresAtTwoMinutes() {
        val legacy = Invitation.parse(token, 0)
        assertTrue(legacy.endpoints.isEmpty())
        val code = "$token@192.168.10.8:65535"
        val invitation = Invitation.parse(PairingQr.read(PairingQr.pixels(code, 360), 360, 360), 5)
        assertEquals(token, invitation.token)
        assertEquals("192.168.10.8:65535", invitation.endpoints.single().literal())
        assertFalse(invitation.expired(120_000_000_004))
        assertTrue(invitation.expired(120_000_000_005))
    }

    @Test fun rejectsMalformedOrNonPrivateHints() {
        for (invalid in listOf("", "host:3000", "127.0.0.1:3000", "169.254.1.2:3000",
            "172.32.0.1:3000", "8.8.8.8:3000", "[::1]:3000", "10.0.1:3000", "10.0.0.256:3000",
            "010.0.0.1:3000", "10.0.0.1:1023", "10.0.0.1:65536", "10.0.0.1:+3000",
            "10.0.0.1:3000@10.0.0.2:3000", "x".repeat(200),
            "10.0.0.1:3000,10.0.0.1:3000", "10.0.0.1:3000,10.0.0.2:4000",
            "10.0.0.1:3000,10.0.0.2:3000,10.0.0.3:3000", "10.0.0.1:3000,8.8.8.8:3000")) {
            assertThrows(IllegalArgumentException::class.java) { Invitation.parse("$token@$invalid", 0) }
        }
        assertThrows(IllegalArgumentException::class.java) { Invitation.parse(token.replaceFirst(':', '.'), 0) }
    }

    @Test fun aTwoNetworkInvitationFitsBothScannersAndPreservesTheLegacyToken() {
        val code = "$token@192.168.123.234:65535,192.168.143.254:65535"
        assertEquals(128, code.length)
        for (size in listOf(220, 480)) {
            val scan = PairingQr.read(PairingQr.pixels(code, size), size, size)
            assertEquals(code, scan)
            assertEquals(token, Invitation.parse(scan).token)
        }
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

    @Test fun failedCachedDialsBackOffButANewNetworkOrFreshDiscoveryRetriesImmediately() {
        var clock = 0L
        val retry = RetrySchedule({ clock }) { 0 }
        val address = requireNotNull(endpoint("192.168.10.8:4000"))
        val other = requireNotNull(endpoint("10.8.8.8:4000"))
        assertTrue(retry.ready("tablet", address, false))
        for (seconds in listOf(2, 4, 8, 16, 32, 32)) {
            retry.failed("tablet", address)
            assertFalse(retry.ready("tablet", address, false))
            assertTrue(retry.ready("tablet", other, false))
            clock += seconds * 1_000_000_000L - 1
            assertFalse(retry.ready("tablet", address, false))
            clock++
            assertTrue(retry.ready("tablet", address, false))
        }
        retry.failed("tablet", address)
        assertTrue(retry.ready("tablet", address, true))
        retry.failed("tablet", address)
        assertFalse(retry.ready("tablet", address, true))
        retry.clear()
        assertTrue(retry.ready("tablet", address, false))
    }
}
