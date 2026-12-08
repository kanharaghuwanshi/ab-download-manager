package ir.amirab.downloader.downloaditem.torrent

import java.io.ByteArrayOutputStream

/**
 * MyIDM: reads and writes bencoded data (BEP 3). Strings stay bytes: names in torrents are not always UTF-8.
 * The values of a dictionary keep the place where they were found, the info hash is the SHA-1 of these bytes.
 */
sealed interface BValue {
    val start: Int
    val end: Int

    class BInt(val value: Long, override val start: Int, override val end: Int) : BValue
    class BBytes(val bytes: ByteArray, override val start: Int, override val end: Int) : BValue {
        val text get() = bytes.decodeToString()
    }

    class BList(val items: List<BValue>, override val start: Int, override val end: Int) : BValue
    class BDict(val entries: Map<String, BValue>, override val start: Int, override val end: Int) : BValue {
        operator fun get(key: String) = entries[key]
    }
}

class BencodeException(message: String) : Exception(message)

object Bencode {
    private const val MAX_DEPTH = 64

    fun decode(data: ByteArray): BValue {
        val reader = Reader(data)
        val value = reader.read(0)
        if (reader.position != data.size) throw BencodeException("data after the end at ${reader.position}")
        return value
    }

    private class Reader(val data: ByteArray) {
        var position = 0

        fun read(depth: Int): BValue {
            if (depth > MAX_DEPTH) throw BencodeException("nested too deep")
            val start = position
            return when (val c = peek()) {
                'i'.code -> {
                    position++
                    val number = readUntil('e'.code)
                    if (!Regex("-?(0|[1-9][0-9]{0,18})").matches(number) || number == "-0") {
                        throw BencodeException("bad number at $start")
                    }
                    BValue.BInt(number.toLong(), start, position)
                }

                'l'.code -> {
                    position++
                    val items = mutableListOf<BValue>()
                    while (peek() != 'e'.code) items += read(depth + 1)
                    position++
                    BValue.BList(items, start, position)
                }

                'd'.code -> {
                    position++
                    val entries = LinkedHashMap<String, BValue>()
                    while (peek() != 'e'.code) {
                        val key = readBytes().text
                        entries[key] = read(depth + 1)
                    }
                    position++
                    BValue.BDict(entries, start, position)
                }

                in '0'.code..'9'.code -> readBytes()
                else -> throw BencodeException("unexpected byte $c at $start")
            }
        }

        private fun readBytes(): BValue.BBytes {
            val start = position
            val length = readUntil(':'.code).toIntOrNull()?.takeIf { it >= 0 }
                ?: throw BencodeException("bad string length at $start")
            if (length > data.size - position) throw BencodeException("string longer than the data at $start")
            val bytes = data.copyOfRange(position, position + length)
            position += length
            return BValue.BBytes(bytes, start, position)
        }

        private fun readUntil(end: Int): String {
            val from = position
            while (peek() != end) {
                position++
                if (position - from > 20) throw BencodeException("number too long at $from")
            }
            return data.decodeToString(from, position++)
        }

        private fun peek(): Int {
            if (position >= data.size) throw BencodeException("unexpected end of data")
            return data[position].toInt() and 0xff
        }
    }

    /** [value]: Long/Int, String, ByteArray, List, Map with String keys (sorted when written) */
    fun encode(value: Any): ByteArray = ByteArrayOutputStream().also { write(it, value) }.toByteArray()

    private fun write(out: ByteArrayOutputStream, value: Any) {
        when (value) {
            is Int, is Long -> out.write("i${value}e".toByteArray())
            is String -> value.toByteArray().let { out.write("${it.size}:".toByteArray()); out.write(it) }
            is ByteArray -> {
                out.write("${value.size}:".toByteArray()); out.write(value)
            }

            is List<*> -> {
                out.write('l'.code)
                value.forEach { write(out, requireNotNull(it)) }
                out.write('e'.code)
            }

            is Map<*, *> -> {
                out.write('d'.code)
                value.entries.sortedBy { it.key as String }.forEach { (k, v) ->
                    write(out, k as String)
                    write(out, requireNotNull(v))
                }
                out.write('e'.code)
            }

            else -> error("can't encode ${value::class}")
        }
    }
}
