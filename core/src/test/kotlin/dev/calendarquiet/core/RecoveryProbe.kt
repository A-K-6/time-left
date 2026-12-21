package dev.calendarquiet.core

import java.io.File
import java.net.BindException
import java.net.DatagramSocket
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

// A close can wake a blocked receive before the JDK has released the port.
// Check exclusive ownership once that thread has had a chance to unwind.
internal fun <T> afterListenerClose(bind: () -> T): T {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
    while (true) {
        try {
            return bind()
        } catch (busy: BindException) {
            if (System.nanoTime() >= deadline) throw busy
            Thread.sleep(5)
        }
    }
}

/** Separate Docker processes on one internal bridge. Signals contain only
 * invitations, barriers and test clocks. Each timing ends at a real state change. */
object RecoveryProbe {
    @JvmStatic fun main(args: Array<String>) {
        val role = args[0]
        val host = role == "publisher"
        val other = if (host) "scanner" else "publisher"
        val count = args[1].toInt().also { require(it in 1..50) }
        val mode = args[2]
        val dir = File("/signals", mode)
        val local = File("/tmp/device").apply { mkdirs() }
        val lock = Any()
        var state = TimerState()
        fun read() = synchronized(lock) { state }
        fun open() = Nearby(local, role, read().replica) { edit ->
            synchronized(lock) { state = edit(state); state }
        }
        var app = open()
        val discovery = mutableListOf<Long>()
        val approval = mutableListOf<Long>()
        val reconnect = mutableListOf<Long>()
        fun file(key: String) = dir.resolve(key)
        fun send(key: String, data: String = "") {
            val tmp = file("$key.tmp")
            tmp.writeText(data)
            check(tmp.renameTo(file(key)))
        }
        fun await(label: String, ready: () -> Boolean) {
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(25)
            while (!ready()) {
                check(System.nanoTime() < until) { "$role timeout waiting for $label" }
                Thread.sleep(5)
            }
        }
        fun waitFor(key: String) = await(key) { file(key).isFile }
        fun barrier(key: String) { send("$key-$role"); waitFor("$key-$other") }
        fun agreed() = app.status().devices.singleOrNull()?.let { it.online && !it.pending && it.lastSync > 0 } == true
        fun report(name: String, samples: List<Long>) {
            if (samples.isEmpty()) return
            val sorted = samples.sorted()
            fun percentile(fraction: Double) = sorted[ceil(samples.size * fraction).toInt() - 1]
            println("$mode $name n=${samples.size} ms p50=${percentile(.5)} p95=${percentile(.95)} max=${sorted.last()}")
        }
        try {
            waitFor("begin")
            app.enable(true)
            repeat(count) { i ->
                barrier("$i-ready")
                if (host) {
                    app.invite()
                    val code = app.status().code!!
                    send("$i-invite", if (mode == "cycles") code.substringBefore('@') else code)
                    await("pair request $i") { app.status().request != null }
                    discovery += System.currentTimeMillis() - file("$i-start").readText().toLong()
                    val begin = System.nanoTime()
                    app.approve(requireNotNull(app.status().request).id)
                    await("approval $i", ::agreed)
                    approval += TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin)
                } else {
                    waitFor("$i-invite")
                    send("$i-start", System.currentTimeMillis().toString())
                    app.join(file("$i-invite").readText())
                    await("trust $i", ::agreed)
                }
                barrier("$i-paired")
                if (host) await("offline $i") { !app.status().devices.single().online }
                else {
                    app.close()
                    app = open()
                    check(app.enabled && !app.status().devices.single().online)
                }
                synchronized(lock) {
                    val changed = if (host) state.copy(focusMinutes = 40 + i) else state.copy(breakMinutes = 10 + i)
                    state = app.record(state, changed)
                    app.changed()
                }
                barrier("$i-pending")
                if (!host) {
                    // Reconstruct from the last trusted file without a graceful close.
                    app = open()
                    check(app.status().devices.single().pending)
                }
                val begin = System.nanoTime()
                if (!host) app.start()
                await("reconnection $i") {
                    read().let { it.focusMinutes == 40 + i && it.breakMinutes == 10 + i } && agreed()
                }
                if (!host) reconnect += TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin)
                barrier("$i-agreed")
                if (host) {
                    await("offline revocation $i") { !app.status().devices.single().online }
                    app.revoke(app.status().devices.single().id)
                    send("$i-revoked")
                } else {
                    app.close()
                    waitFor("$i-revoked")
                    if (i == count - 1) {
                        app.start()
                        Thread.sleep(4500)
                        check(!app.status().devices.single().online)
                    }
                    app.revoke(app.status().devices.single().id)
                    app.start()
                }
                barrier("$i-removed")
                check(app.status().devices.isEmpty())
            }
            report("invitation-to-request", discovery)
            report("approval-to-agreement", approval)
            report("restart-to-merged-agreement", reconnect)
            app.invite()
            val port = Invitation.parse(app.status().code!!).endpoints.first().port
            app.enable(false)
            check(app.status().let { !it.enabled && it.id == null && it.code == null })
            afterListenerClose { DatagramSocket(42878) }.close()
            afterListenerClose { ServerSocket(port) }.close()
            println("$mode $role offline revocation held and both listeners released")
        } finally { app.close() }
    }
}
