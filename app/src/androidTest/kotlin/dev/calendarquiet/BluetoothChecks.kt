package dev.calendarquiet

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import dev.calendarquiet.core.BluetoothPlan
import dev.calendarquiet.core.BluetoothReceiver
import dev.calendarquiet.core.BluetoothState
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Exercise the real handler and permission gate without touching the host's radio or profile. */
internal fun checkDeniedBluetooth(context: Context) {
    val denied = object : ContextWrapper(context) {
        override fun checkSelfPermission(permission: String) = PackageManager.PERMISSION_DENIED
        override fun getSystemService(name: String): Any = error("Unexpected service access")
    }
    val states = LinkedBlockingQueue<BluetoothState>()
    val receiver = object : BluetoothReceiver {
        override fun status(value: BluetoothState) { states.add(value) }
        override fun connected(hint: String?, socket: Socket) = error("Unexpected connection")
    }
    AndroidBluetooth(denied, receiver).use { radio ->
        radio.update(BluetoothPlan("abcdefghijklmnop", setOf("ponmlkjihgfedcba")))
        check(states.poll(5, TimeUnit.SECONDS) == BluetoothState.PERMISSION)
    }
}
