package dev.calendarquiet.core

import java.io.File

/** Two independent JVMs on a disposable, multicast-capable test LAN.
 * Only the one-time invitation and synchronization barriers use the test directory.
 * All timer data travels over the production transport. */
object LanProbe {
    @JvmStatic fun main(args: Array<String>) {
        val dir = File(args[0])
        val host = args[1] == "home"
        val local = File(args[2]).apply { mkdirs() }
        var state = TimerState()
        val lock = Any()
        fun read() = synchronized(lock) { state }
        fun edit(change: (TimerState) -> TimerState) = synchronized(lock) {
            state = Replica.record(state, change(state))
        }
        fun open() = Nearby(local, args[1]) { update ->
            synchronized(lock) { state = update(state); state }
        }
        var app = open()
        fun await(label: String, condition: () -> Boolean) {
            repeat(200) { if (condition()) { println(label); return }; Thread.sleep(100) }
            error("Timeout $label, " + app.status().copy(code = null))
        }
        val qr = dir.resolve("invite")
        val revoke = dir.resolve("revoked")
        try {
            app.enable(true)
            if (host) {
                app.invite()
                val code = app.status().code!!
                val pixels = PairingQr.pixels(code, 360)
                qr.writeText(PairingQr.read(pixels, 360, 360))
                await("pair request") { app.status().request != null }
                check(app.status().devices.isEmpty())
                app.approve(app.status().request!!.id)
            } else {
                await("scan") { qr.exists() && qr.length() > 0 }
                app.join(qr.readText())
            }
            await("mutual approval") { app.status().devices.singleOrNull()?.online == true }
            if (host) {
                edit { it.copy(active = Countdown.duration(TimerKind.FOCUS, 25, System.currentTimeMillis(), 0, -1)) }
                await("pause received") { read().active?.isPaused == true }
                app.close()
                edit { it.copy(focusMinutes = 46) }
                app = open()
                app.start()
                await("reconnected") { app.status().devices.single().online }
                await("setting confirmed") { read().breakMinutes == 8 }
                app.revoke(app.status().devices.single().id)
                app.invite()
                revoke.createNewFile()
                Thread.sleep(5500)
                check(read().breakMinutes == 8 && app.status().devices.isEmpty())
                check(app.status().request == null)
                check(open().status().devices.isEmpty())
                println("revocation held")
            } else {
                await("started") { read().active != null }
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
        } finally { app.close() }
    }
}
