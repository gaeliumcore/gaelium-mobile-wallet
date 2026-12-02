package io.gaelium.wallet.electrum

import java.io.IOException
import java.io.InputStream

/**
 * Reads newline-terminated lines from a server, bounded in SIZE.
 *
 * ElectrumX frames each message with "\n". A reader that only waits for
 * the newline lets a server that never sends one fill the memory until
 * the app is killed. Here a line may hold at most [maxLineBytes] bytes
 * (8 MiB, as on iOS): beyond that the read is refused with a network
 * error, never truncated (half a response must not reach the JSON decoder).
 *
 * Cost stays linear: each byte is searched for the newline once
 * ([scannedBytes] counts it), whatever the chunk sizes. Bytes after a
 * newline are kept for the next line, so a persistent connection that
 * receives several messages in one chunk loses nothing.
 *
 * Same results as BufferedReader.readLine for an honest server: UTF-8,
 * a trailing "\r" removed, and at end of stream the last partial line is
 * returned (null if there is none).
 */
class BoundedLineReader(
    private val input: InputStream,
    private val maxLineBytes: Int = MAX_LINE_BYTES,
) {
    private var buffer = ByteArray(INITIAL_CAPACITY)

    /** Bytes held in [buffer], from index 0. */
    private var length = 0

    /** Bytes of [buffer] already searched for a newline. */
    private var searched = 0

    private var endOfStream = false

    /** Total bytes ever searched for a newline (proof that the cost is linear). */
    internal var scannedBytes: Long = 0
        private set

    /** Largest buffer allocated so far (proof that the memory is bounded). */
    internal val bufferCapacity: Int get() = buffer.size

    /**
     * @return the next line without its terminator, or null at end of stream
     * @throws ElectrumException.NetworkError if a line exceeds [maxLineBytes]
     * @throws IOException on a read error
     */
    fun readLine(): String? {
        while (true) {
            for (i in searched until length) {
                scannedBytes++
                if (buffer[i] == NEWLINE) {
                    if (i > maxLineBytes) tooLarge()
                    return takeLine(lineEnd = i, consumed = i + 1)
                }
            }
            searched = length
            if (length > maxLineBytes) tooLarge()
            if (endOfStream) {
                return if (length == 0) null else takeLine(lineEnd = length, consumed = length)
            }
            fill()
        }
    }

    private fun fill() {
        // Room for one more chunk, never beyond the limit plus one chunk.
        val cap = maxLineBytes + 1 + CHUNK_BYTES
        if (buffer.size - length < CHUNK_BYTES && buffer.size < cap) {
            buffer = buffer.copyOf(minOf(maxOf(buffer.size * 2, length + CHUNK_BYTES), cap))
        }
        val room = minOf(CHUNK_BYTES, buffer.size - length)
        val n = input.read(buffer, length, room)
        if (n < 0) endOfStream = true else length += n
    }

    private fun takeLine(lineEnd: Int, consumed: Int): String {
        var end = lineEnd
        if (end > 0 && buffer[end - 1] == CARRIAGE_RETURN) end--
        val line = String(buffer, 0, end, Charsets.UTF_8)
        System.arraycopy(buffer, consumed, buffer, 0, length - consumed)
        length -= consumed
        searched = 0
        return line
    }

    private fun tooLarge(): Nothing {
        length = 0
        searched = 0
        throw ElectrumException.NetworkError(
            "Server response larger than ${maxLineBytes / (1024 * 1024)} MiB: connection closed",
        )
    }

    companion object {
        /** Most a single response may occupy (8 MiB, same as iOS). */
        const val MAX_LINE_BYTES = 8 * 1024 * 1024

        private const val CHUNK_BYTES = 8192
        private const val INITIAL_CAPACITY = 16 * 1024
        private const val NEWLINE = '\n'.code.toByte()
        private const val CARRIAGE_RETURN = '\r'.code.toByte()
    }
}
