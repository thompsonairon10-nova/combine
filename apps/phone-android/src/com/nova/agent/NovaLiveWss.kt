package com.nova.agent

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Minimal RFC 6455 websocket client over TLS (wss) for the
 * ElevenLabs ConvAI socket — the same hand-rolled pattern as
 * NovaLink's LinkSession (masked client frames, ping→pong,
 * reassembly), generalized: SSLSocket transport, optional
 * subprotocol, arbitrary path/query from the signed URL, and
 * binary + text delivery callbacks. Pure JVM aside from the
 * socket itself, so fixtures drive the frame codec directly.
 *
 * Client frames are ALWAYS masked (RFC 6455 §5.3 — servers
 * such as ElevenLabs close unmasked client frames).
 */
object NovaLiveWss {

    const val MAX_FRAME_BYTES = 10 * 1024 * 1024

    data class ParsedUrl(val host: String, val port: Int, val path: String)

    fun parseUrl(url: String): ParsedUrl? {
        val rest = when {
            url.startsWith("wss://") -> url.removePrefix("wss://")
            url.startsWith("ws://") -> url.removePrefix("ws://")
            else -> return null
        }
        val slash = rest.indexOf('/')
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        val path = if (slash >= 0) rest.substring(slash) else "/"
        val colon = authority.lastIndexOf(':')
        val host = if (colon >= 0) authority.substring(0, colon) else authority
        val port = if (colon >= 0) authority.substring(colon + 1).toIntOrNull() ?: -1 else 443
        if (host.isEmpty() || port !in 1..65535) return null
        return ParsedUrl(host, port, path.ifEmpty { "/" })
    }

    data class Frame(val fin: Boolean, val opcode: Int, val payload: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is Frame && fin == other.fin && opcode == other.opcode && payload.contentEquals(other.payload)
        override fun hashCode(): Int = 31 * opcode + payload.contentHashCode() + fin.hashCode()
    }

    /** Encode one masked client frame (pure; fixture-tested). */
    fun encodeFrame(opcode: Int, payload: ByteArray, maskKey: ByteArray): ByteArray {
        require(maskKey.size == 4) { "mask key must be 4 bytes" }
        val out = ByteArrayOutputStream()
        out.write(0x80 or opcode)
        val len = payload.size
        when {
            len < 126 -> out.write(0x80 or len)
            len <= 0xffff -> {
                out.write(0x80 or 126)
                out.write((len shr 8) and 0xff)
                out.write(len and 0xff)
            }
            else -> {
                out.write(0x80 or 127)
                for (shift in 56 downTo 0 step 8) {
                    out.write(((len.toLong() shr shift) and 0xff).toInt())
                }
            }
        }
        out.write(maskKey)
        for (i in payload.indices) {
            out.write((payload[i].toInt() xor maskKey[i % 4].toInt()).toByte().toInt())
        }
        return out.toByteArray()
    }

    /** Decode one frame from [inp] (pure IO over any stream;
     *  accepts masked and unmasked frames). Null at clean EOF. */
    fun decodeFrame(inp: InputStream): Frame? {
        val b0 = inp.read()
        if (b0 < 0) return null
        val b1 = inp.read()
        if (b1 < 0) throw java.io.IOException("frame cut off")
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0f
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7f).toLong()
        if (length == 126L) {
            val hi = inp.read(); val lo = inp.read()
            if (hi < 0 || lo < 0) throw java.io.IOException("frame cut off")
            length = ((hi shl 8) or lo).toLong()
        } else if (length == 127L) {
            var v = 0L
            for (i in 0 until 8) {
                val b = inp.read()
                if (b < 0) throw java.io.IOException("frame cut off")
                v = (v shl 8) or b.toLong()
            }
            length = v
        }
        if (length < 0 || length > MAX_FRAME_BYTES) throw java.io.IOException("frame of $length bytes over cap")
        val mask = if (masked) {
            val m = ByteArray(4)
            if (!readExactly(inp, m, 0, 4)) throw java.io.IOException("frame cut off")
            m
        } else null
        val payload = ByteArray(length.toInt())
        if (length > 0 && !readExactly(inp, payload, 0, length.toInt())) throw java.io.IOException("frame cut off")
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
        }
        return Frame(fin, opcode, payload)
    }

    private fun readExactly(inp: InputStream, buf: ByteArray, off: Int, len: Int): Boolean {
        var got = 0
        while (got < len) {
            val n = inp.read(buf, off + got, len - got)
            if (n < 0) return false
            got += n
        }
        return true
    }

    private fun readHttpLine(inp: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = inp.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) {
                val s = sb.toString()
                return if (s.endsWith("\r")) s.dropLast(1) else s
            }
            if (sb.length > 8192) return sb.toString()
            sb.append(c.toChar())
        }
    }

    /** One held-open wss session. Blocking connect; reader
     *  thread delivers callbacks; sends are thread-safe. */
    class Client(
        private val url: String,
        private val subprotocol: String? = null,
        private val extraHeaders: Map<String, String> = emptyMap()
    ) {
        @Volatile var onText: ((String) -> Unit)? = null
        @Volatile var onBinary: ((ByteArray) -> Unit)? = null
        @Volatile var onClose: ((String) -> Unit)? = null

        @Volatile private var openFlag = false
        @Volatile private var closedByUs = false
        private var socket: Socket? = null
        private var output: OutputStream? = null
        private val sendLock = Any()
        private val random = SecureRandom()

        fun isOpen(): Boolean = openFlag

        /** Connect + upgrade. Throws with a named reason on
         *  any failure (bad URL, DNS, TLS, non-101). */
        fun connect(timeoutMs: Int = 30000) {
            val parsed = parseUrl(url) ?: throw IllegalArgumentException("not a ws(s) URL: ${url.take(40)}")
            close()
            closedByUs = false
            val secure = url.startsWith("wss://")
            val sock: Socket = if (secure) {
                (SSLSocketFactory.getDefault().createSocket() as SSLSocket).apply {
                    val addr = java.net.InetAddress.getByName(parsed.host)
                    connect(InetSocketAddress(addr, parsed.port), timeoutMs)
                    soTimeout = timeoutMs
                    startHandshake()
                }
            } else {
                Socket().apply {
                    val addr = java.net.InetAddress.getByName(parsed.host)
                    connect(InetSocketAddress(addr, parsed.port), timeoutMs)
                    soTimeout = timeoutMs
                }
            }
            socket = sock
            val inp = BufferedInputStream(sock.getInputStream())
            val out = sock.getOutputStream()
            output = out
            val keyBytes = ByteArray(16)
            random.nextBytes(keyBytes)
            val key = Base64.getEncoder().encodeToString(keyBytes)
            val req = StringBuilder()
            req.append("GET ").append(parsed.path).append(" HTTP/1.1\r\n")
            req.append("Host: ").append(parsed.host).append(':').append(parsed.port).append("\r\n")
            req.append("Upgrade: websocket\r\nConnection: Upgrade\r\n")
            req.append("Sec-WebSocket-Key: ").append(key).append("\r\n")
            req.append("Sec-WebSocket-Version: 13\r\n")
            if (!subprotocol.isNullOrBlank()) req.append("Sec-WebSocket-Protocol: ").append(subprotocol).append("\r\n")
            for ((k, v) in extraHeaders) req.append(k).append(": ").append(v).append("\r\n")
            req.append("\r\n")
            out.write(req.toString().toByteArray(Charsets.UTF_8))
            out.flush()
            val statusLine = readHttpLine(inp) ?: throw java.io.IOException("server closed without answering the upgrade")
            val code = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: -1
            val responseHeaders = LinkedHashMap<String, String>()
            while (true) {
                val line = readHttpLine(inp) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) responseHeaders[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            if (code != 101) {
                try { sock.close() } catch (ignored: Exception) { }
                throw java.io.IOException("websocket upgrade refused (HTTP $code): ${statusLine.take(120)}")
            }
            val expectedAccept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
            )
            if (responseHeaders["sec-websocket-accept"] != expectedAccept) {
                try { sock.close() } catch (ignored: Exception) { }
                throw java.io.IOException("websocket upgrade returned an invalid Sec-WebSocket-Accept")
            }
            val selectedProtocol = responseHeaders["sec-websocket-protocol"]
            if (!subprotocol.isNullOrBlank() && selectedProtocol != subprotocol) {
                try { sock.close() } catch (ignored: Exception) { }
                throw java.io.IOException("websocket server did not accept the requested subprotocol")
            }
            try { sock.soTimeout = 0 } catch (ignored: Exception) { }
            openFlag = true
            startReader(inp)
        }

        fun sendText(text: String): Boolean = sendFrame(0x1, text.toByteArray(Charsets.UTF_8))

        fun sendBinary(payload: ByteArray): Boolean = sendFrame(0x2, payload)

        private fun sendFrame(opcode: Int, payload: ByteArray): Boolean {
            val out = output ?: return false
            if (!openFlag) return false
            synchronized(sendLock) {
                val mask = ByteArray(4)
                random.nextBytes(mask)
                return try {
                    out.write(encodeFrame(opcode, payload, mask))
                    out.flush()
                    true
                } catch (e: Exception) {
                    false
                }
            }
        }

        private fun startReader(inp: BufferedInputStream) {
            Thread({
                var reason = "connection closed"
                val textFrags = ByteArrayOutputStream()
                var textFrag = false
                val binFrags = ByteArrayOutputStream()
                var binFrag = false
                try {
                    while (openFlag && !closedByUs) {
                        val frame = decodeFrame(inp) ?: break
                        when (frame.opcode) {
                            0x9 -> try { sendFrame(0xA, frame.payload) } catch (ignored: Exception) { }
                            0xA -> { /* pong */ }
                            0x8 -> { reason = "server closed the connection"; break }
                            0x1, 0x0 -> {
                                if (frame.opcode == 0x1) { textFrags.reset(); textFrag = true }
                                if (textFrag) {
                                    textFrags.write(frame.payload)
                                    if (frame.fin) {
                                        textFrag = false
                                        val t = String(textFrags.toByteArray(), Charsets.UTF_8)
                                        textFrags.reset()
                                        try { onText?.invoke(t) } catch (ignored: Exception) { }
                                    }
                                }
                            }
                            0x2 -> {
                                if (!frame.fin && !binFrag) { binFrags.reset(); binFrag = true }
                                if (binFrag) {
                                    binFrags.write(frame.payload)
                                    if (frame.fin) {
                                        binFrag = false
                                        val b = binFrags.toByteArray()
                                        binFrags.reset()
                                        if (b.isNotEmpty()) try { onBinary?.invoke(b) } catch (ignored: Exception) { }
                                    }
                                } else if (frame.fin) {
                                    try { onBinary?.invoke(frame.payload) } catch (ignored: Exception) { }
                                }
                            }
                            else -> { /* unknown opcode: skip */ }
                        }
                    }
                } catch (e: Exception) {
                    reason = "connection dropped: ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    val wasOpen = openFlag
                    openFlag = false
                    if (!closedByUs && wasOpen) {
                        try { onClose?.invoke(reason) } catch (ignored: Exception) { }
                    }
                }
            }, "nova-live-wss").apply { isDaemon = true }.start()
        }

        fun close() {
            try { sendFrame(0x8, ByteArray(0)) } catch (ignored: Exception) { }
            closedByUs = true
            openFlag = false
            try { socket?.close() } catch (ignored: Exception) { }
            socket = null
            output = null
        }
    }
}
