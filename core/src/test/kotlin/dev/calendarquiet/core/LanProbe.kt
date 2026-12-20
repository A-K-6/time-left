package dev.calendarquiet.core

import java.io.File
import java.net.DatagramSocket
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.file.Files

/** Two independent JVMs on a disposable, multicast-capable test LAN.
 * Only the one-time invitation and synchronization barriers use the test directory.
 * All timer data travels over the production transport. */
object LanProbe {
    // The dual-interface fixture lets us observe both dials in the same private namespace.
    private fun revokeDuringDial(directory: File, addresses: List<java.net.InetSocketAddress>) {
        directory.mkdirs()
        Identity(directory)
        val peer = digest(byteArrayOf(91))
        ServerSocket(0, 1, addresses[0].address).use { first ->
            ServerSocket(0, 1, addresses[1].address).use { fallback ->
                directory.resolve("nearby.properties").writeText("""
                    peer.$peer=Test
                    endpoint.$peer=${first.inetAddress.hostAddress}:${first.localPort}
                    previous.$peer=${fallback.inetAddress.hostAddress}:${fallback.localPort}
                """.trimIndent())
                Nearby(directory, "Test") { error("Unapproved session") }.use { client ->
                    client.enable(true)
                    first.soTimeout = 5000
                    first.accept().use { client.revoke(peer) }
                    fallback.soTimeout = 1500
                    try {
                        fallback.accept().use { error("Dialed a second address after revocation") }
                    } catch (_: SocketTimeoutException) {
                        println("revocation stopped the second dial")
                    }
                }
            }
        }
    }

    @JvmStatic fun main(args: Array<String>) {
        val dir = File(args[0])
        val host = args[1] == "home"
        val local = File(args[2]).apply { mkdirs() }
        var state = TimerState()
        val lock = Any()
        fun read() = synchronized(lock) { state }

        fun open() = Nearby(local, args[1]) { update ->
            synchronized(lock) { state = update(state); state }
        }
        val mode = args.getOrNull(3)
        // Occupy the real discovery port without SO_REUSEADDR on both peers.
        val blocker = if (mode in setOf("direct", "dual", "refresh")) DatagramSocket(42878) else null
        var app = open()
        fun edit(change: (TimerState) -> TimerState) = synchronized(lock) {
            state = Replica.record(state, change(state))
            app.changed()
        }
        fun await(label: String, condition: () -> Boolean) {
            repeat(200) { if (condition()) { println(label); return }; Thread.sleep(100) }
            error("Timeout $label, " + app.status().copy(code = null))
        }
        val qr = dir.resolve("invite")
        val revoke = dir.resolve("revoked")
        try {
            app.enable(true)
            if (host) {
                if (mode == "dual") await("second network") { dir.resolve("attached").exists() }
                app.invite()
                val full = app.status().code!!
                if (blocker != null) check('@' in full)
                if (mode == "dual") {
                    val addresses = Invitation.parse(full).endpoints
                    check(addresses.size == 2)
                    revokeDuringDial(local.resolve("revocation"), addresses)
                }
                val code = if (mode == "legacy") full.substringBefore('@') else full
                val pixels = PairingQr.pixels(code, 360)
                qr.writeText(PairingQr.read(pixels, 360, 360))
                await("pair request") { app.status().request != null }
                check(app.status().devices.isEmpty())
                val requester = app.status().request!!.id
                if (mode == "expiry") {
                    Thread.sleep(120_000)
                    check(runCatching { app.approve(requester) }.isFailure)
                    check(app.status().let { it.request == null && it.code == null && it.devices.isEmpty() })
                    println("expired approval refused")
                    return
                }
                app.approve(requester)
            } else {
                await("scan") { qr.exists() && qr.length() > 0 }
                val code = qr.readText()
                if (blocker != null) {
                    app.join(code.replace(code.split(':')[1], digest(byteArrayOf(1))))
                    await("wrong pin rejected") { app.status().message.startsWith("Cannot connect") }
                    check(app.status().devices.isEmpty() && read().replica == null)
                    check(!local.resolve("nearby.properties").readText().contains("endpoint."))
                }
                app.join(code)
                if (mode == "expiry") {
                    Thread.sleep(120_000)
                    check(!app.status().joining && app.status().devices.isEmpty())
                    println("expired join cleared")
                    return
                }
            }
            await("mutual approval") { app.status().devices.singleOrNull()?.online == true }
            if (mode == "refresh") {
                val peer = app.status().devices.single().id
                await("initial agreement") { app.status().devices.single().current }
                dir.resolve("ready-${args[1]}").createNewFile()
                await("both addresses changed") {
                    dir.resolve("moved").exists() && !app.status().devices.single().online
                }
                val fresh = dir.resolve("fresh")
                if (host) {
                    edit { it.copy(focusMinutes = 41) }
                    app.invite()
                    fresh.writeText(app.status().code!!)
                    dir.resolve("issued").createNewFile()
                } else {
                    await("fresh code") { dir.resolve("issued").exists() }
                    app.join(fresh.readText())
                }
                await("fresh address without pairing again") {
                    val view = app.status()
                    check(view.request == null && view.devices.single().id == peer)
                    view.devices.single().current && !view.joining && view.code == null && read().focusMinutes == 41
                }
                dir.resolve("synced-${args[1]}").createNewFile()
                await("confirmed on both devices") {
                    dir.resolve("synced-home").exists() && dir.resolve("synced-phone").exists()
                }
                return
            }
            if (mode == "skew") {
                await("initial agreement") { app.status().devices.single().current }
                dir.resolve("ready-${args[1]}").createNewFile()
                await("both ready") { dir.resolve("ready-home").exists() && dir.resolve("ready-phone").exists() }
                if (!host) synchronized(lock) {
                    // This edit is outside TL1's five-minute window for eight seconds.
                    // Let the receiver's real clock catch up without touching the host clock.
                    state = Replica.record(state, state.withDurations(focus = 39),
                        System.currentTimeMillis() + 5 * MINUTE + 8000)
                    app.changed()
                }
                if (host) {
                    await("clock warning") {
                        app.status().devices.single().let {
                            it.blocked && it.pending && !it.online && "clock" in it.detail.orEmpty().lowercase()
                        }
                    }
                    check(read().focusMinutes == 25)
                }
                await("automatic clock recovery") {
                    read().focusMinutes == 39 && app.status().devices.single().current
                }
                dir.resolve("done-${args[1]}").createNewFile()
                await("both recovered") { dir.resolve("done-home").exists() && dir.resolve("done-phone").exists() }
                return
            }
            if (mode == "dual") {
                if (host) {
                    edit { it.copy(breakMinutes = 21) }
                    await("second network acknowledged") { dir.resolve("verified").exists() }
                } else {
                    await("two-network direct QR") { read().breakMinutes == 21 && app.status().devices.single().current }
                    dir.resolve("verified").createNewFile()
                }
                return
            }
            if (mode == "timing" || mode == "direct") {
                val saved = local.resolve("nearby.properties")
                val secret = qr.readText().substringBefore('@').substringAfterLast(':')
                check(saved.readText().let { "endpoint." in it && secret !in it })
                check(Files.getPosixFilePermissions(saved.toPath()).all { it.name.startsWith("OWNER_") })
                // The containers share a clock. Alternate senders, discarding one warmup per side.
                val times = mutableListOf<Long>()
                repeat(42) { i ->
                    if ((i % 2 == 0) == host) {
                        Thread.sleep(35)
                        edit { it.copy(active = Countdown.duration(TimerKind.FOCUS, i + 1,
                            System.currentTimeMillis(), 0, -1), focusMinutes = i + 1) }
                    } else {
                        val deadline = System.nanoTime() + 6_000_000_000L
                        while (read().focusMinutes != i + 1) {
                            check(System.nanoTime() < deadline)
                            Thread.sleep(2)
                        }
                        val delay = System.currentTimeMillis() - read().active!!.startedAt
                        if (i >= 2) times += delay
                    }
                }
                times.sort()
                println("${args[1]} received ${times.size} edits in ms: p50=${times[9]} p95=${times[18]} max=${times.last()}")
                check(times[18] <= 250)
                await("agreement") { app.status().devices.single().let { it.lastSync > 0 && !it.pending } }
                dir.resolve("ready-${args[1]}").createNewFile()
                await("both measured") { dir.resolve("ready-home").exists() && dir.resolve("ready-phone").exists() }
            }
            if (blocker != null) {
                val disconnected = dir.resolve("disconnect")
                val offline = dir.resolve("offline")
                if (host) {
                    disconnected.createNewFile()
                    await("offline edit queued") { offline.exists() }
                    await("direct reconnect") { read().longBreakMinutes == 32 }
                } else {
                    await("direct disconnect") { !app.status().devices.single().online }
                    val last = app.status().devices.single().lastSync
                    edit { it.copy(longBreakMinutes = 32) }
                    val pending = app.status().devices.single()
                    check(pending.pending && pending.detail != null && pending.lastSync == last)
                    offline.createNewFile()
                    await("offline edit confirmed") { app.status().devices.single().let {
                        it.online && !it.pending && it.lastSync > last
                    } }
                }
            }
            if (host) {
                edit { it.copy(active = Countdown.duration(TimerKind.FOCUS, 25, System.currentTimeMillis(), 0, -1)) }
                await("pause received") { read().active?.isPaused == true }
                if (blocker != null) {
                    app.invite()
                    app.enable(false)
                    check(app.status().let { !it.enabled && it.code == null && !it.devices.single().online })
                    check(!open().enabled)
                } else app.close()
                edit { it.copy(focusMinutes = 46) }
                app = open()
                if (blocker != null) app.enable(true) else app.start()
                await("reconnected") { app.status().devices.single().online }
                await("setting confirmed") { read().breakMinutes == 8 }
                app.revoke(app.status().devices.single().id)
                app.invite()
                revoke.createNewFile()
                Thread.sleep(5500)
                check(read().breakMinutes == 8 && app.status().devices.isEmpty())
                check(app.status().request == null)
                check(open().status().devices.isEmpty())
                check(!local.resolve("nearby.properties").readText().contains("endpoint."))
                println("revocation held")
            } else {
                await("started") { read().active?.let { it.endsAt - it.startedAt == 25 * MINUTE } == true }
                edit { it.copy(active = it.active!!.pause(System.currentTimeMillis(), 0, -1)) }
                await("offline edit received") { read().focusMinutes == 46 }
                edit { it.copy(breakMinutes = 8) }
                await("revoked") { revoke.exists() && !app.status().devices.single().online }
                app.revoke(app.status().devices.single().id)
                app.join(qr.readText()) // replay the expired invitation while a new one is open
                edit { it.copy(breakMinutes = 17) }
                Thread.sleep(4000)
                check(app.status().devices.isEmpty())
                println("stale invitation rejected")
            }
        } finally { app.close(); blocker?.close() }
    }
}
