package okio

// okio publishes no gzip codec for Kotlin/Wasm, and Listen Together compresses its payloads with it.
// The sink writes stored (uncompressed) deflate blocks, which every gzip reader accepts; the source
// inflates any deflate stream and checks the gzip trailer.

private const val MAX_INFLATED_BYTES = 16 * 1024 * 1024

public class GzipSink(
    private val sink: Sink,
) : Sink {
    private val pending = Buffer()
    private var closed = false

    override fun write(
        source: Buffer,
        byteCount: Long,
    ) {
        check(!closed) { "closed" }
        pending.write(source, byteCount)
    }

    override fun flush(): Unit = sink.flush()

    override fun timeout(): Timeout = sink.timeout()

    override fun close() {
        if (closed) return
        closed = true
        val output = Buffer().write(gzipStored(pending.readByteArray()))
        sink.write(output, output.size)
        sink.flush()
        sink.close()
    }
}

public class GzipSource(
    private val source: Source,
) : Source {
    private var inflated: Buffer? = null

    override fun read(
        sink: Buffer,
        byteCount: Long,
    ): Long {
        val buffer =
            inflated ?: Buffer().also { buffer ->
                val compressed = Buffer().apply { writeAll(source) }.readByteArray()
                buffer.write(gunzip(compressed))
                inflated = buffer
            }
        if (buffer.size == 0L) return -1L
        return buffer.read(sink, byteCount)
    }

    override fun timeout(): Timeout = source.timeout()

    override fun close(): Unit = source.close()
}

private val crcTable =
    IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

private fun crc32(data: ByteArray): Int {
    var crc = -1
    for (byte in data) crc = crcTable[(crc xor byte.toInt()) and 0xFF] xor (crc ushr 8)
    return crc.inv()
}

private fun Buffer.writeIntLe(value: Int): Buffer = writeByte(value).writeByte(value ushr 8).writeByte(value ushr 16).writeByte(value ushr 24)

private fun gzipStored(data: ByteArray): ByteArray {
    val out = Buffer()
    out.write(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0, 0, 0, 0, 0xff.toByte()))
    var offset = 0
    do {
        val length = minOf(0xFFFF, data.size - offset)
        val final = offset + length == data.size
        out.writeByte(if (final) 1 else 0)
        out.writeByte(length).writeByte(length ushr 8)
        out.writeByte(length.inv()).writeByte(length.inv() ushr 8)
        out.write(data, offset, length)
        offset += length
    } while (!final)
    out.writeIntLe(crc32(data)).writeIntLe(data.size)
    return out.readByteArray()
}

private fun gunzip(data: ByteArray): ByteArray {
    fun byteAt(index: Int): Int {
        if (index >= data.size) throw IOException("Truncated gzip header")
        return data[index].toInt() and 0xFF
    }
    if (byteAt(0) != 0x1f || byteAt(1) != 0x8b || byteAt(2) != 8) throw IOException("Not a gzip stream")
    val flags = byteAt(3)
    var position = 10
    if (flags and 0x04 != 0) position += 2 + (byteAt(position) or (byteAt(position + 1) shl 8))
    if (flags and 0x08 != 0) while (byteAt(position++) != 0) Unit
    if (flags and 0x10 != 0) while (byteAt(position++) != 0) Unit
    if (flags and 0x02 != 0) position += 2
    val inflater = Inflater(data, position)
    val output = inflater.inflate()
    val trailer = inflater.position
    if (trailer + 8 > data.size) throw IOException("Truncated gzip trailer")
    fun intAt(index: Int): Int = byteAt(index) or (byteAt(index + 1) shl 8) or (byteAt(index + 2) shl 16) or (byteAt(index + 3) shl 24)
    if (intAt(trailer) != crc32(output)) throw IOException("gzip CRC mismatch")
    if (intAt(trailer + 4) != output.size) throw IOException("gzip length mismatch")
    return output
}

private class Huffman(
    symbols: Int,
) {
    val count = IntArray(16)
    val symbol = IntArray(symbols)

    /** Returns 0 for a complete code, a positive value for an incomplete one and a negative value if over-subscribed. */
    fun build(
        lengths: IntArray,
        offset: Int,
        n: Int,
    ): Int {
        count.fill(0)
        for (i in 0 until n) count[lengths[offset + i]]++
        if (count[0] == n) return 0
        var left = 1
        for (length in 1..15) {
            left = (left shl 1) - count[length]
            if (left < 0) return left
        }
        val offsets = IntArray(16)
        for (length in 1 until 15) offsets[length + 1] = offsets[length] + count[length]
        for (i in 0 until n) {
            val length = lengths[offset + i]
            if (length != 0) symbol[offsets[length]++] = i
        }
        return left
    }
}

private class Inflater(
    private val input: ByteArray,
    var position: Int,
) {
    private var bitBuffer = 0
    private var bitCount = 0
    private var output = ByteArray(maxOf(1024, (input.size - position) * 4))
    private var outputSize = 0

    fun inflate(): ByteArray {
        do {
            val last = bits(1)
            when (bits(2)) {
                0 -> stored()
                1 -> codes(fixedLength, fixedDistance)
                2 -> dynamic()
                else -> throw IOException("Invalid deflate block type")
            }
        } while (last == 0)
        return output.copyOf(outputSize)
    }

    private fun bits(need: Int): Int {
        var value = bitBuffer
        while (bitCount < need) {
            if (position >= input.size) throw IOException("Truncated deflate stream")
            value = value or ((input[position++].toInt() and 0xFF) shl bitCount)
            bitCount += 8
        }
        bitBuffer = value ushr need
        bitCount -= need
        return value and ((1 shl need) - 1)
    }

    private fun emit(byte: Byte) {
        if (outputSize == output.size) {
            if (output.size >= MAX_INFLATED_BYTES) throw IOException("Inflated gzip payload is too large")
            output = output.copyOf(minOf(MAX_INFLATED_BYTES, output.size * 2))
        }
        output[outputSize++] = byte
    }

    private fun stored() {
        bitBuffer = 0
        bitCount = 0
        if (position + 4 > input.size) throw IOException("Truncated stored block")
        val length = (input[position].toInt() and 0xFF) or ((input[position + 1].toInt() and 0xFF) shl 8)
        val complement = (input[position + 2].toInt() and 0xFF) or ((input[position + 3].toInt() and 0xFF) shl 8)
        position += 4
        if (length != complement.inv() and 0xFFFF) throw IOException("Corrupt stored block length")
        if (position + length > input.size) throw IOException("Truncated stored block")
        for (i in 0 until length) emit(input[position + i])
        position += length
    }

    private fun decode(code: Huffman): Int {
        var value = 0
        var first = 0
        var index = 0
        for (length in 1..15) {
            value = value or bits(1)
            val count = code.count[length]
            if (value - count < first) return code.symbol[index + (value - first)]
            index += count
            first = (first + count) shl 1
            value = value shl 1
        }
        throw IOException("Invalid Huffman code")
    }

    private fun codes(
        lengthCode: Huffman,
        distanceCode: Huffman,
    ) {
        while (true) {
            var symbol = decode(lengthCode)
            if (symbol < 256) {
                emit(symbol.toByte())
                continue
            }
            if (symbol == 256) return
            symbol -= 257
            if (symbol >= 29) throw IOException("Invalid length symbol")
            val length = LENGTH_BASE[symbol] + bits(LENGTH_EXTRA[symbol])
            val distanceSymbol = decode(distanceCode)
            if (distanceSymbol >= 30) throw IOException("Invalid distance symbol")
            val distance = DISTANCE_BASE[distanceSymbol] + bits(DISTANCE_EXTRA[distanceSymbol])
            if (distance > outputSize) throw IOException("Distance too far back")
            repeat(length) { emit(output[outputSize - distance]) }
        }
    }

    private fun dynamic() {
        val lengthCount = bits(5) + 257
        val distanceCount = bits(5) + 1
        val codeCount = bits(4) + 4
        if (lengthCount > 286 || distanceCount > 30) throw IOException("Too many deflate codes")
        val lengths = IntArray(320)
        for (i in 0 until codeCount) lengths[CODE_LENGTH_ORDER[i]] = bits(3)
        val codeLengthCode = Huffman(19)
        if (codeLengthCode.build(lengths, 0, 19) != 0) throw IOException("Incomplete code length code")
        lengths.fill(0)
        var index = 0
        while (index < lengthCount + distanceCount) {
            var symbol = decode(codeLengthCode)
            if (symbol < 16) {
                lengths[index++] = symbol
                continue
            }
            var repeated = 0
            when (symbol) {
                16 -> {
                    if (index == 0) throw IOException("Repeat with no previous length")
                    repeated = lengths[index - 1]
                    symbol = 3 + bits(2)
                }
                17 -> symbol = 3 + bits(3)
                else -> symbol = 11 + bits(7)
            }
            if (index + symbol > lengthCount + distanceCount) throw IOException("Too many code lengths")
            repeat(symbol) { lengths[index++] = repeated }
        }
        if (lengths[256] == 0) throw IOException("Missing end-of-block code")
        val lengthCode = Huffman(286)
        val lengthLeft = lengthCode.build(lengths, 0, lengthCount)
        if (lengthLeft < 0 || (lengthLeft > 0 && lengthCount - lengthCode.count[0] != 1)) throw IOException("Invalid literal/length code")
        val distanceCode = Huffman(30)
        val distanceLeft = distanceCode.build(lengths, lengthCount, distanceCount)
        if (distanceLeft < 0 || (distanceLeft > 0 && distanceCount - distanceCode.count[0] != 1)) throw IOException("Invalid distance code")
        codes(lengthCode, distanceCode)
    }

    private companion object {
        val LENGTH_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
        val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
        val DISTANCE_BASE =
            intArrayOf(
                1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073,
                4097, 6145, 8193, 12289, 16385, 24577,
            )
        val DISTANCE_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
        val CODE_LENGTH_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

        val fixedLength =
            Huffman(288).apply {
                val lengths = IntArray(288) { symbol -> if (symbol < 144) 8 else if (symbol < 256) 9 else if (symbol < 280) 7 else 8 }
                build(lengths, 0, 288)
            }
        val fixedDistance = Huffman(30).apply { build(IntArray(30) { 5 }, 0, 30) }
    }
}
