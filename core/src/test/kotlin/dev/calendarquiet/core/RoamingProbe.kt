package dev.calendarquiet.core

import java.io.File

/** The shared directory contains only invitation codes and test barriers.
 * scripts/check-nearby.sh moves the phone between isolated networks. */
object RoamingProbe {
    @JvmStatic fun main(args: Array<String>) {
        val role = args[0]
        fun signal(name: String) = File("/signals", name)
        fun done(name: String) { signal(name).createNewFile() }
        var state = TimerState()
        val lock = Any()
        fun read() = synchronized(lock) { state }

        val app = Nearby(File("/tmp/device").apply { mkdirs() }, role) { update ->
            synchronized(lock) { state = update(state); state }
        }
        fun edit(change: (TimerState) -> TimerState) = synchronized(lock) {
            state = Replica.record(state, change(state))
            app.changed()
        }
        fun await(label: String, condition: () -> Boolean) {
            repeat(450) {
                if (condition()) { println("$role · $label"); return }
                Thread.sleep(100)
            }
            error("$role timeout $label " + app.status().copy(code = null))
        }
        try {
            app.enable(true)
            if (role == "phone") {
                for (name in listOf("home", "mac", "tablet", "office")) {
                    if (name == "office") {
                        await("home edit") { read().active?.isPaused == true && read().focusMinutes == 48 }
                        done("to-office")
                    }
                    val qr = signal(name)
                    await("invitation from $name") { qr.length() > 0 }
                    app.join(qr.readText())
                    await("paired $name") { app.status().devices.any { it.name == name && it.online } }
                    if (name == "tablet") done("ready")
                }
                await("office edit") { read().breakMinutes == 11 && read().active?.isPaused == false }
                done("to-home")
                await("back on home LAN") {
                    app.status().devices.filter { it.online }.map { it.name }.toSet() == setOf("home", "mac", "tablet")
                }
                done("returned")
                await("complete") { signal("end").exists() }
            } else {
                app.invite()
                signal(role).writeText(app.status().code!!)
                await("phone request") { app.status().request?.name == "phone" }
                app.approve(app.status().request!!.id)
                await("approved") { app.status().devices.single().online }
                when (role) {
                    "mac" -> {
                        await("ready") { signal("ready").exists() }
                        edit { it.copy(active = Countdown.duration(TimerKind.FOCUS, 25, System.currentTimeMillis(),
                            0, -1, "Private title"), focusMinutes = 48) }
                    }
                    "tablet" -> {
                        await("Mac start") { read().active?.title == "Focus" }
                        edit { it.copy(active = it.active!!.pause(System.currentTimeMillis(), 0, -1)) }
                    }
                    "office" -> {
                        await("tablet pause and settings") { read().active?.isPaused == true && read().focusMinutes == 48 }
                        edit { it.copy(active = it.active!!.resume(System.currentTimeMillis(), 0, -1), breakMinutes = 11) }
                    }
                }
                if (role != "office") {
                    await("office resume and settings") { read().breakMinutes == 11 && read().active?.isPaused == false }
                    if (role == "mac") check(read().active!!.title == "Private title")
                    done("received-$role")
                }
                await("complete") { signal("end").exists() }
            }
        } finally { app.close() }
    }
}
