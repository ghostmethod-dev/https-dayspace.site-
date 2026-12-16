package dev.apkcontainer.format

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal, spec-following reader/writer for Android compiled ("binary") XML as produced by
 * aapt2 for AndroidManifest.xml. It supports exactly what the packager needs:
 *
 *  - reading the string pool, resource map and every element/attribute,
 *  - repointing attribute values at new strings (strings are APPENDED to the pool, never
 *    edited in place, so indices used by other chunks and the resource map stay valid).
 *
 * Chunk layout follows frameworks/base/libs/androidfw/include/androidfw/ResourceTypes.h.
 */
class BinaryXml private constructor(
    private val header: ByteArray,
    private val strings: MutableList<String>,
    private val pool: StringPoolMeta,
    private val chunks: List<ByteArray>,
) {
    private class StringPoolMeta(val flags: Int, val styleOffsets: IntArray, val styleData: ByteArray) {
        val utf8: Boolean get() = flags and UTF8_FLAG != 0
    }

    /** Attribute view backed by the chunk bytes; edits write straight back into the chunk. */
    inner class Attribute internal constructor(private val chunk: ByteArray, private val offset: Int) {
        private val buf get() = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val namespace: String? get() = str(buf.getInt(offset))
        val name: String get() = str(buf.getInt(offset + 4)) ?: ""
        /** Framework resource id of the attribute (e.g. 0x01010001 for android:label) or 0. */
        val resourceId: Int get() = buf.getInt(offset + 4).let { if (it in resourceIds.indices) resourceIds[it] else 0 }
        val dataType: Int get() = chunk[offset + 15].toInt() and 0xFF
        val data: Int get() = buf.getInt(offset + 16)
        val stringValue: String? get() = if (dataType == TYPE_STRING) str(data) else str(buf.getInt(offset + 8))

        fun setString(value: String) {
            val idx = indexOf(value)
            val b = buf
            b.putInt(offset + 8, idx)              // rawValue
            b.putShort(offset + 12, 8)             // Res_value.size
            chunk[offset + 14] = 0                 // res0
            chunk[offset + 15] = TYPE_STRING.toByte()
            b.putInt(offset + 16, idx)             // data
        }
    }

    class Element(val name: String, val depth: Int, val attributes: List<BinaryXml.Attribute>)

    private var resourceIds: IntArray = IntArray(0)

    init {
        chunks.firstOrNull { type(it) == RES_XML_RESOURCE_MAP_TYPE }?.let { c ->
            val b = ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN)
            val hs = b.getShort(2).toInt()
            val n = (b.getInt(4) - hs) / 4
            resourceIds = IntArray(n) { b.getInt(hs + it * 4) }
        }
    }

    private fun str(idx: Int): String? = if (idx in strings.indices) strings[idx] else null

    private fun indexOf(value: String): Int {
        val existing = strings.indexOf(value)
        // Only reuse strings that are not covered by the resource map (those are attribute names).
        if (existing >= resourceIds.size) return existing
        strings += value
        return strings.lastIndex
    }

    val elements: List<Element>
        get() {
            val out = mutableListOf<Element>()
            var depth = 0
            for (c in chunks) {
                when (type(c)) {
                    RES_XML_START_ELEMENT_TYPE -> {
                        val b = ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN)
                        val hs = b.getShort(2).toInt()
                        val name = str(b.getInt(hs + 4)) ?: ""
                        val attrStart = b.getShort(hs + 8).toInt() and 0xFFFF
                        val attrSize = b.getShort(hs + 10).toInt() and 0xFFFF
                        val attrCount = b.getShort(hs + 12).toInt() and 0xFFFF
                        val attrs = (0 until attrCount).map { Attribute(c, hs + attrStart + it * attrSize) }
                        out += Element(name, depth, attrs)
                        depth++
                    }
                    RES_XML_END_ELEMENT_TYPE -> depth--
                }
            }
            return out
        }

    fun element(name: String): Element? = elements.firstOrNull { it.name == name }

    fun toByteArray(): ByteArray {
        val poolBytes = encodeStringPool()
        val body = ByteArrayOutputStream()
        body.write(poolBytes)
        for (c in chunks) body.write(c)
        val total = header.size + body.size()
        val h = header.copyOf()
        ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).putInt(4, total)
        return h + body.toByteArray()
    }

    private fun encodeStringPool(): ByteArray {
        val data = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        strings.forEachIndexed { i, s ->
            offsets[i] = data.size()
            if (pool.utf8) {
                val bytes = s.toByteArray(Charsets.UTF_8)
                writeLen8(data, s.length)
                writeLen8(data, bytes.size)
                data.write(bytes)
                data.write(0)
            } else {
                writeLen16(data, s.length)
                for (ch in s) { data.write(ch.code and 0xFF); data.write(ch.code ushr 8) }
                data.write(0); data.write(0)
            }
        }
        while (data.size() % 4 != 0) data.write(0)
        val headerSize = 28
        val styleCount = pool.styleOffsets.size
        val stringsStart = headerSize + strings.size * 4 + styleCount * 4
        val stylesStart = if (styleCount > 0) stringsStart + data.size() else 0
        val size = stringsStart + data.size() + pool.styleData.size
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(RES_STRING_POOL_TYPE.toShort()).putShort(headerSize.toShort()).putInt(size)
        b.putInt(strings.size).putInt(styleCount)
        b.putInt(pool.flags and SORTED_FLAG.inv())
        b.putInt(stringsStart).putInt(stylesStart)
        offsets.forEach { b.putInt(it) }
        pool.styleOffsets.forEach { b.putInt(it) }
        b.put(data.toByteArray())
        b.put(pool.styleData)
        return b.array()
    }

    companion object {
        const val RES_STRING_POOL_TYPE = 0x0001
        const val RES_XML_TYPE = 0x0003
        const val RES_XML_START_ELEMENT_TYPE = 0x0102
        const val RES_XML_END_ELEMENT_TYPE = 0x0103
        const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
        const val UTF8_FLAG = 1 shl 8
        const val SORTED_FLAG = 1
        const val TYPE_REFERENCE = 0x01
        const val TYPE_STRING = 0x03

        const val ATTR_LABEL = 0x01010001
        const val ATTR_NAME = 0x01010003
        const val ATTR_AUTHORITIES = 0x01010018
        const val ATTR_ICON = 0x01010002

        private fun type(c: ByteArray) = (c[0].toInt() and 0xFF) or ((c[1].toInt() and 0xFF) shl 8)

        fun parse(bytes: ByteArray): BinaryXml {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bytes.size >= 8 && (b.getShort(0).toInt() and 0xFFFF) == RES_XML_TYPE) { "Not a binary XML document" }
            val hs = b.getShort(2).toInt() and 0xFFFF
            val total = b.getInt(4)
            require(total <= bytes.size) { "Truncated binary XML" }
            val header = bytes.copyOfRange(0, hs)
            var pos = hs
            var strings: MutableList<String>? = null
            var meta: StringPoolMeta? = null
            val chunks = mutableListOf<ByteArray>()
            while (pos < total) {
                val t = b.getShort(pos).toInt() and 0xFFFF
                val size = b.getInt(pos + 4)
                require(size >= 8 && pos + size <= total) { "Corrupt chunk at $pos" }
                val chunk = bytes.copyOfRange(pos, pos + size)
                if (t == RES_STRING_POOL_TYPE && strings == null) {
                    val (s, m) = decodeStringPool(chunk)
                    strings = s; meta = m
                } else {
                    chunks += chunk
                }
                pos += size
            }
            return BinaryXml(header, requireNotNull(strings) { "No string pool" }, meta!!, chunks)
        }

        private fun decodeStringPool(c: ByteArray): Pair<MutableList<String>, StringPoolMeta> {
            val b = ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN)
            val hs = b.getShort(2).toInt() and 0xFFFF
            val size = b.getInt(4)
            val count = b.getInt(8)
            val styleCount = b.getInt(12)
            val flags = b.getInt(16)
            val stringsStart = b.getInt(20)
            val stylesStart = b.getInt(24)
            val utf8 = flags and UTF8_FLAG != 0
            val list = ArrayList<String>(count)
            for (i in 0 until count) {
                var p = stringsStart + b.getInt(hs + i * 4)
                if (utf8) {
                    val (_, n1) = readLen8(c, p); p += n1
                    val (byteLen, n2) = readLen8(c, p); p += n2
                    list += String(c, p, byteLen, Charsets.UTF_8)
                } else {
                    var len = b.getShort(p).toInt() and 0xFFFF; p += 2
                    if (len and 0x8000 != 0) { len = ((len and 0x7FFF) shl 16) or (b.getShort(p).toInt() and 0xFFFF); p += 2 }
                    val chars = CharArray(len) { (b.getShort(p + it * 2).toInt() and 0xFFFF).toChar() }
                    list += String(chars)
                }
            }
            val styleOffsets = IntArray(styleCount) { b.getInt(hs + count * 4 + it * 4) }
            val styleData = if (styleCount > 0 && stylesStart > 0) c.copyOfRange(stylesStart, size) else ByteArray(0)
            return list to StringPoolMeta(flags, styleOffsets, styleData)
        }

        private fun readLen8(c: ByteArray, p: Int): Pair<Int, Int> {
            val first = c[p].toInt() and 0xFF
            return if (first and 0x80 != 0) (((first and 0x7F) shl 8) or (c[p + 1].toInt() and 0xFF)) to 2 else first to 1
        }

        private fun writeLen8(out: ByteArrayOutputStream, len: Int) {
            require(len <= 0x7FFF) { "String too long for UTF-8 pool" }
            if (len > 0x7F) { out.write(0x80 or (len ushr 8)); out.write(len and 0xFF) } else out.write(len)
        }

        private fun writeLen16(out: ByteArrayOutputStream, len: Int) {
            if (len > 0x7FFF) {
                val hi = 0x8000 or (len ushr 16); val lo = len and 0xFFFF
                out.write(hi and 0xFF); out.write(hi ushr 8); out.write(lo and 0xFF); out.write(lo ushr 8)
            } else { out.write(len and 0xFF); out.write(len ushr 8) }
        }
    }
}
