package com.lulabs.consolu.desktop.discovery

import java.io.ByteArrayOutputStream

/**
 * A small DNS wire-format encoder / decoder, just enough for one-shot mDNS queries (RFC 1035 + RFC 6762):
 * questions out, answers back with A / AAAA / PTR / SRV / TXT records and name compression. Other record types keep
 * their rdata raw.
 */
object Dns {
    const val TYPE_A = 1
    const val TYPE_PTR = 12
    const val TYPE_TXT = 16
    const val TYPE_AAAA = 28
    const val TYPE_SRV = 33
    const val TYPE_ANY = 255
    const val CLASS_IN = 1
    /** Top bit of the question class: "unicast response requested" (QU, RFC 6762 §5.4). */
    const val QU_BIT = 0x8000
    /** Top bit of a record class: cache flush (RFC 6762 §10.2); not part of the class. */
    const val CACHE_FLUSH = 0x8000

    data class Question(val name: String, val type: Int, val unicastResponse: Boolean = true)

    sealed class Data {
        data class A(val address: String) : Data()
        data class Aaaa(val address: String) : Data()
        data class Ptr(val target: String) : Data()
        data class Srv(val priority: Int, val weight: Int, val port: Int, val target: String) : Data()
        /** TXT strings as `key=value` (or a bare key) in wire order. */
        data class Txt(val entries: List<String>) : Data() {
            fun value(key: String): String? = entries.firstOrNull { it.contains('=') && it.substringBefore('=').equals(key, ignoreCase = true) }?.substringAfter('=')
        }
        class Raw(val bytes: ByteArray) : Data()
    }

    data class Record(val name: String, val type: Int, val cls: Int, val ttl: Long, val data: Data)

    data class Message(val id: Int, val flags: Int, val questions: List<Question>, val answers: List<Record>,
                       val authority: List<Record> = emptyList(), val additional: List<Record> = emptyList()) {
        val isResponse: Boolean get() = flags and 0x8000 != 0
        val records: List<Record> get() = answers + authority + additional
    }

    class FormatException(msg: String) : Exception(msg)

    // ------------------------------------------------------------------------------------------------ encode

    /** A query with [questions]. */
    fun encodeQuery(id: Int, questions: List<Question>): ByteArray = encode(Message(id, 0, questions, emptyList()))

    /** Full message encoder (responses too: the test responder and fixtures use it), with name compression. */
    fun encode(m: Message): ByteArray {
        val w = Writer()
        w.u16(m.id); w.u16(m.flags); w.u16(m.questions.size); w.u16(m.answers.size); w.u16(m.authority.size); w.u16(m.additional.size)
        for (q in m.questions) { w.name(q.name); w.u16(q.type); w.u16(CLASS_IN or (if (q.unicastResponse) QU_BIT else 0)) }
        for (r in m.answers + m.authority + m.additional) w.record(r)
        return w.bytes()
    }

    private class Writer {
        private var buf = ByteArray(512)
        var size = 0; private set
        val offsets = HashMap<String, Int>()
        fun u8(v: Int) { if (size == buf.size) buf = buf.copyOf(buf.size * 2); buf[size++] = v.toByte() }
        fun u16(v: Int) { u8(v shr 8); u8(v) }
        fun u32(v: Long) { u16((v shr 16).toInt()); u16(v.toInt()) }
        fun raw(b: ByteArray, len: Int = b.size) { for (i in 0 until len) u8(b[i].toInt()) }
        fun patch16(at: Int, v: Int) { buf[at] = (v shr 8).toByte(); buf[at + 1] = v.toByte() }
        fun bytes(): ByteArray = buf.copyOf(size)

        fun name(n: String) {
            val labels = splitName(n)
            for (i in labels.indices) {
                val suffix = labels.subList(i, labels.size).joinToString("\u0000").lowercase()
                val at = offsets[suffix]
                if (at != null) { u16(0xC000 or at); return }
                if (size < 0x3FFF) offsets[suffix] = size
                val b = labels[i].toByteArray(Charsets.UTF_8)
                if (b.isEmpty() || b.size > 63) throw FormatException("bad label")
                u8(b.size); raw(b)
            }
            u8(0)
        }

        fun record(r: Record) {
            name(r.name); u16(r.type); u16(r.cls); u32(r.ttl)
            val lenAt = size; u16(0)
            val start = size
            when (val d = r.data) {
                is Data.A -> d.address.split('.').forEach { u8(it.toInt()) }
                is Data.Aaaa -> raw(java.net.InetAddress.getByName(d.address).address)
                is Data.Ptr -> name(d.target)
                is Data.Srv -> { u16(d.priority); u16(d.weight); u16(d.port); name(d.target) }
                is Data.Txt -> if (d.entries.isEmpty()) u8(0) else d.entries.forEach { val b = it.toByteArray(Charsets.UTF_8); val l = minOf(255, b.size); u8(l); raw(b, l) }
                is Data.Raw -> raw(d.bytes)
            }
            patch16(lenAt, size - start)
        }
    }

    /** "My Box._ssh._tcp.local" → labels; a `\.` inside an instance name stays in its label. */
    internal fun splitName(n: String): List<String> {
        val t = n.trimEnd('.')
        if (t.isEmpty()) return emptyList()
        val out = ArrayList<String>(); val cur = StringBuilder(); var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c == '\\' && i + 1 < t.length) { cur.append(t[i + 1]); i += 2; continue }
            if (c == '.') { out.add(cur.toString()); cur.setLength(0) } else cur.append(c)
            i++
        }
        out.add(cur.toString())
        return out
    }

    // ------------------------------------------------------------------------------------------------ decode

    fun decode(b: ByteArray, len: Int = b.size): Message {
        val r = Reader(b, len)
        val id = r.u16(); val flags = r.u16(); val qd = r.u16(); val an = r.u16(); val ns = r.u16(); val ar = r.u16()
        if (qd > 64 || an + ns + ar > 512) throw FormatException("too many records")
        val qs = (0 until qd).map { val n = r.name(); val t = r.u16(); val c = r.u16(); Question(n, t, c and QU_BIT != 0) }
        fun recs(n: Int) = (0 until n).map { r.record() }
        return Message(id, flags, qs, recs(an), recs(ns), recs(ar))
    }

    private class Reader(val b: ByteArray, val len: Int) {
        var p = 0
        fun need(n: Int) { if (p + n > len) throw FormatException("truncated") }
        fun u8(): Int { need(1); return b[p++].toInt() and 255 }
        fun u16(): Int = (u8() shl 8) or u8()
        fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()

        /** A (possibly compressed) name at the cursor; pointers must go backwards and are capped (no loops). */
        fun name(): String = nameAt(p).also { p = it.second }.first

        private fun nameAt(start: Int): Pair<String, Int> {
            val labels = ArrayList<String>()
            var q = start; var end = -1; var jumps = 0; var total = 0
            while (true) {
                if (q >= len) throw FormatException("name past end")
                val l = b[q].toInt() and 255
                when {
                    l == 0 -> { q++; break }
                    l and 0xC0 == 0xC0 -> {
                        if (q + 1 >= len) throw FormatException("bad pointer")
                        val target = ((l and 0x3F) shl 8) or (b[q + 1].toInt() and 255)
                        if (end < 0) end = q + 2
                        if (target >= q || ++jumps > 32) throw FormatException("pointer loop")
                        q = target
                    }
                    l and 0xC0 != 0 -> throw FormatException("bad label type")
                    else -> {
                        if (q + 1 + l > len) throw FormatException("label past end")
                        total += l + 1; if (total > 255) throw FormatException("name too long")
                        labels.add(String(b, q + 1, l, Charsets.UTF_8)); q += 1 + l
                    }
                }
            }
            return labels.joinToString(".") { it.replace(".", "\\.") } to (if (end >= 0) end else q)
        }

        fun record(): Record {
            val n = name(); val type = u16(); val cls = u16(); val ttl = u32(); val rdlen = u16()
            need(rdlen)
            val start = p; val stop = p + rdlen
            val data: Data = when (type) {
                TYPE_A -> if (rdlen == 4) Data.A((0 until 4).joinToString(".") { (b[start + it].toInt() and 255).toString() }) else Data.Raw(b.copyOfRange(start, stop))
                TYPE_AAAA -> if (rdlen == 16) Data.Aaaa(java.net.InetAddress.getByAddress(b.copyOfRange(start, stop)).hostAddress) else Data.Raw(b.copyOfRange(start, stop))
                TYPE_PTR -> Data.Ptr(name())
                TYPE_SRV -> Data.Srv(u16(), u16(), u16(), name())
                TYPE_TXT -> {
                    val e = ArrayList<String>(); var q = start
                    while (q < stop) { val l = b[q].toInt() and 255; if (q + 1 + l > stop) throw FormatException("txt past end"); if (l > 0) e.add(String(b, q + 1, l, Charsets.UTF_8)); q += 1 + l }
                    Data.Txt(e)
                }
                else -> Data.Raw(b.copyOfRange(start, stop))
            }
            if (p > stop) throw FormatException("rdata overrun")
            p = stop
            return Record(n, type, cls and 0x7FFF, ttl, data)
        }
    }

    /** `192.168.1.20` → `20.1.168.192.in-addr.arpa` (reverse lookup name). */
    fun reverseName(ipv4: String): String = ipv4.split('.').reversed().joinToString(".") + ".in-addr.arpa"
}
