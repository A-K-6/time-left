@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

import com.google.gson.Gson
import dev.calendarquiet.core.*
import java.io.DataInputStream
import java.util.Base64
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.json.*
import kotlin.math.ceil

// A synthetic, running session with all settings and actual TL1 receipts.
// Materialize the same fields for each codec, without ever opening user storage.
@Serializable private data class Stamp(val millis: Long, val tie: String)
@Serializable private data class Setting(val version: Stamp, val value: Int)
@Serializable private data class Session(val created: Stamp, val edited: Stamp, val phase: String, val id: String,
    val kind: String, val start: Long, val end: Long, val paused: Long)
@Serializable private data class Document(val protocol: Int, val settings: List<Setting>,
    val session: Session, val receipts: Map<String, Long>)

private fun sample(n: Int): Replica {
    val now = System.currentTimeMillis() - (n * MINUTE)
    var s = TimerState(focusMinutes = 41, breakMinutes = 8, longBreakMinutes = 14, longBreakEvery = 3)
    for (i in 0..n) {
        val at = now + i * MINUTE
        val active = Countdown.duration(TimerKind.FOCUS, if (i == n) 41 else 1, at, 0, -1)
        s = Replica.record(s, s.copy(active = active, completed = null), at)
        if (i < n) s = Replica.record(s, s.completeDue(at + MINUTE, 0, -1), at + MINUTE)
    }
    return requireNotNull(s.replica)
}

private fun read(wire: String): Document = DataInputStream(Base64.getDecoder().decode(wire).inputStream()).use {
    fun stamp() = Stamp(it.readLong(), it.readUTF())
    val v = it.readUnsignedByte()
    val settings = List(5) { _ -> Setting(stamp(), it.readUnsignedByte()) }
    check(v == 1 && it.readBoolean())
    val session = Session(stamp(), stamp(), it.readUTF(), it.readUTF(), it.readUTF(),
        it.readLong(), it.readLong(), it.readLong())
    val receipts = buildMap { repeat(it.readInt()) { _ -> put(it.readUTF(), it.readLong()) } }
    check(it.available() == 0)
    Document(v, settings, session, receipts)
}

// A positional representation to isolate the cost of field names. Keep the receipt IDs intact.
private fun Document.compact() = buildJsonArray {
    add(protocol)
    for (s in settings) { add(s.version.millis); add(s.version.tie); add(s.value) }
    with(session) {
        add(created.millis); add(created.tie); add(edited.millis); add(edited.tie)
        add(phase); add(id); add(kind); add(start); add(end); add(paused)
    }
    addJsonObject { receipts.forEach { (id, time) -> put(id, time) } }
}.toString().toByteArray()

private fun expand(bytes: ByteArray): Document {
    val a = Json.parseToJsonElement(bytes.decodeToString()).jsonArray
    var i = 0
    fun next() = a[i++].jsonPrimitive
    fun stamp() = Stamp(next().long, next().content)
    val version = next().int
    val settings = List(5) { Setting(stamp(), next().int) }
    val session = Session(stamp(), stamp(), next().content, next().content, next().content,
        next().long, next().long, next().long)
    return Document(version, settings, session, a[i].jsonObject.mapValues { it.value.jsonPrimitive.long })
}

@Volatile private var sink: Any? = null

private fun measure(count: Int, newInput: () -> Any, action: (Any) -> Any): String {
    repeat(count.coerceAtMost(400)) { sink = action(newInput()) }
    val ns = LongArray(count) {
        val input = newInput()
        val start = System.nanoTime()
        sink = action(input)
        System.nanoTime() - start
    }.sorted()
    return listOf(0.5, 0.95, 1.0).joinToString("/") {
        "%.2f".format(Locale.ROOT, ns[ceil(it * count).toInt() - 1] / 1000.0)
    }
}

fun main() {
    val gson = Gson()
    val serializer = Document.serializer()
    for (n in listOf(0, 100, 1000)) {
        val replica = sample(n)
        val wire = replica.encode()
        val bytes = wire.toByteArray()
        val doc = read(wire)
        check(doc.receipts.size == n)
        val count = if (n == 1000) 300 else 1000
        println("receipts=$n samples=$count p50/p95/max microseconds")
        fun report(name: String, size: Int, encode: String, decode: String) =
            println("$name bytes=$size encode=$encode decode=$decode")
        // A fresh object for each encode avoids measuring only the immutable snapshot's cache.
        check(Replica.decode(wire) == replica)
        report("TL1", bytes.size,
            measure(count, { Replica.decode(wire) }) { (it as Replica).encode().toByteArray() },
            measure(count, { bytes }) { Replica.decode((it as ByteArray).decodeToString()) })
        fun compare(name: String, encode: (Document) -> ByteArray, decode: (ByteArray) -> Document) {
            val encoded = encode(doc)
            check(decode(encoded) == doc)
            report(name, encoded.size, measure(count, { doc }) { encode(it as Document) },
                measure(count, { encoded }) { decode(it as ByteArray) })
        }
        compare("Gson", { gson.toJson(it).toByteArray() }, { gson.fromJson(it.decodeToString(), Document::class.java) })
        compare("Kotlin-JSON", { Json.encodeToString(serializer, it).toByteArray() },
            { Json.decodeFromString(serializer, it.decodeToString()) })
        compare("Compact-JSON", Document::compact, ::expand)
        compare("Kotlin-CBOR", { Cbor.encodeToByteArray(serializer, it) }, { Cbor.decodeFromByteArray(serializer, it) })
    }
}
