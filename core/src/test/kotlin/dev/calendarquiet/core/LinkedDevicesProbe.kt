package dev.calendarquiet.core

import java.io.File
import java.net.DatagramSocket
import java.time.LocalDate

/** Run only via scripts/check-linked-devices.sh. No real device profiles or public routes. */
object LinkedDevicesProbe {
    @JvmStatic fun main(args: Array<String>) {
        val role = args[0]
        val home = File("/tmp/test").apply { mkdirs() }
        val today = LocalDate.now()
        val lock = Any()
        var state = TimerState()
        fun value() = synchronized(lock) { state.focusMinutes }
        fun signal(name: String) = File("/signals", name)
        fun done(name: String) { signal(name).createNewFile() }
        fun open() = Nearby(home, role) { edit ->
            synchronized(lock) { state = edit(state); state }
        }
        // Force direct hints on the first LAN, including automatically introduced devices.
        val blocker = DatagramSocket(42878)
        var app = open()
        val other = if (role == "mac") "tablet" else "mac"
        fun peer() = app.status().devices.singleOrNull { it.name == other }
        fun edit(minutes: Int) = synchronized(lock) {
            state = app.record(state, state.withDurations(focus = minutes))
            app.changed()
        }
        fun await(label: String, condition: () -> Boolean) {
            repeat(540) {
                if (condition()) { println("$role · $label"); return }
                Thread.sleep(100)
            }
            error("Timed out at $label · ${app.status()} · ${app.status().devices}")
        }
        fun waitFor(name: String) = await(name) { signal(name).exists() }
        fun barrier(name: String) {
            done("$name-$role")
            waitFor("$name-$other")
        }
        try {
            app.enable(true)
            if (role == "phone") {
                for (name in listOf("mac", "tablet")) {
                    waitFor("$name-ready")
                    app.join(signal("$name-code").readText())
                    await("manual pairing with $name") { app.status().devices.any { it.name == name && it.current } }
                }
                check(!app.status().meshEnabled)
                app.setMeshEnabled(true)
                done("both-paired")
                waitFor("linked-mac")
                waitFor("linked-tablet")
                check(app.screenTime.reports(today).size == 1)
                app.enable(false)
                done("phone-away")
                waitFor("revoked")
                app.enable(true)
                await("back on LAN") { app.status().devices.count { it.current } == 2 }
                done("sponsor-back")
                waitFor("finished")
                return
            }
            app.invite()
            signal("$role-code").writeText(app.status().code!!)
            done("$role-ready")
            await("phone requests") { app.status().request?.name == "phone" }
            app.approve(app.status().request!!.id)
            waitFor("both-paired")
            check(app.status().devices.single().name == "phone")
            app.screenTime.enableMonitoring(true)
            app.screenTime.addApp(today, "$role.test", "Test $role", 60_000)
            if (role == "mac") {
                app.screenTime.enableSites(true)
                app.screenTime.addSite(today, "example.org", 15_000)
                app.screenTime.enableSharing(true)
            }
            app.setMeshEnabled(true)
            await("introduced over direct hints") { peer()?.let { it.introducedBy == "phone" && it.current } == true }
            barrier("linked")
            waitFor("phone-away")
            check(app.screenTime.reports(today).size == 1)
            if (role == "tablet") app.screenTime.enableSharing(true)
            await("mutual opt-in and per-device totals") {
                app.screenTime.reports(today).any {
                    !it.local && it.deviceId == peer()?.id && it.screenMs == 60_000L &&
                        it.apps.single().id == "$other.test" &&
                        (other != "mac" || it.sites.single().ms == 15_000L)
                }
            }
            barrier("shared")
            if (role == "tablet") {
                app.screenTime.enableSharing(false)
                check(app.screenTime.reports(today).size == 1)
                app.screenTime.enableSharing(true)
                await("re-enabled without a new edit") { app.screenTime.reports(today).size == 2 }
            }
            barrier("resumed")
            if (role == "mac") edit(49)
            await("phone offline, automatic peer syncs") { value() == 49 && peer()?.current == true }
            barrier("move")
            waitFor("different-networks")
            await("separate LANs") { peer()?.online == false }
            val key = "endpoint." + peer()!!.id
            fun endpoint() = home.resolve("nearby.properties").readLines().single { it.startsWith(key) }
            val saved = endpoint()
            app.setRelay("rendezvous:42879")
            if (role == "tablet") edit(51)
            await("encrypted sync across separate networks") { peer()?.let { it.relayed && it.current } == true && value() == 51 }
            check(endpoint() == saved)
            barrier("relayed")
            waitFor("relay-down")
            await("relay outage") { peer()?.online == false }
            if (role == "mac") edit(53)
            barrier("pending")
            waitFor("relay-up")
            await("offline edit recovered") { peer()?.let { it.current && it.relayed } == true && value() == 53 }
            blocker.close()
            barrier("return")
            waitFor("same-network")
            await("back to direct transport") { peer()?.let { it.current && !it.relayed } == true }
            app.setRelay("")
            barrier("direct")
            if (role == "mac") {
                val id = peer()!!.id
                app.revoke(id)
                check(app.screenTime.reports(today).size == 1)
                app.close()
                app.screenTime.close()
                app = open()
                app.start()
                done("revoked")
                waitFor("sponsor-back")
                Thread.sleep(5500)
                check(peer() == null && app.status().devices.single().name == "phone")
                println("revocation survived restart and sponsor reannouncement")
                done("finished")
            } else waitFor("finished")
        } finally {
            app.close()
            app.screenTime.close()
            blocker.close()
        }
    }
}
