package com.nova.agent

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * NovaLink — vc102 (v15.5.15): the phone half of the one
 * connection to Nova's computer face, restored by the owner's
 * order of 2026-11-19 (the vc73 removal is history; see
 * assets/docs/product/link.md and product/connection.md).
 *
 * Modelled on the connect doors: pure,
 * Android-free parsers up top (fixture-driven), a persisted
 * verified flag that ANY failure clears, and one
 * doorState()/statusText() seam every surface reads.
 *
 * The transport is the phone's own Tailscale app: Nova embeds
 * no VPN, binds no non-default network, and never starts,
 * stops or configures Tailscale. The PC endpoint of record is
 * plain ws:// / http:// on the tailnet (confidentiality is the
 * tailnet road's, per the IDE record), so at targetSdk 35 both
 * the /health probe and the WebSocket run over RAW SOCKETS —
 * no HttpURLConnection, no networkSecurityConfig change, no
 * usesCleartextTraffic anywhere.
 *
 * Pairing is by QR code (owner order): the code carries the
 * IDE record's own payload — "NOVA1-" + base64url-no-padding
 * of {"v":1,"h":host,"p":port,"s":secret}. The secret itself
 * is a bearer secret: it is stored ONLY in the vault (slot
 * [VAULT_SLOT]) and only its SHA-256 ever leaves the phone,
 * as the x-nova-secret-hash header at WebSocket upgrade.
 *
 * Connected is claimed ONLY in the CONNECTED state: paired +
 * the authed upgrade accepted + the server's hello frame
 * received, with the session held open (presence is the held
 * connection itself — no heartbeat is invented).
 */
object NovaLink {

    /** The link socket port of record (the IDE record's
     *  default; a pairing code may name another). */
    const val DEFAULT_PORT = 17655

    /** Vault slot for the pairing secret. It is separate from
     *  the retired payment-provider Link slot. */
    const val VAULT_SLOT = "pc-link"

    private const val TAILSCALE_PACKAGE = "com.tailscale.ipn"
    private const val PAIRING_PREFIX = "NOVA1-"
    private const val MAX_FRAME_BYTES = 2 * 1024 * 1024
    private const val CHECK_TIMEOUT_MS = 10_000
    private const val WATCH_INTERVAL_MS = 30 * 60_000L
    private const val OPEN_RECHECK_AFTER_MS = 5 * 60_000L
    private const val WATCH_REQUEST_CODE = 44102

    // ---------- pure pairing-code parser (Android-free) ----------

    /** The outcome of reading one pairing code. On failure
     *  [ok] is false, [reason] says why in plain words, and
     *  every other field is empty — a refused code yields
     *  nothing, and its secret is never echoed anywhere. */
    data class ParseResult(
        val ok: Boolean,
        val host: String,
        val port: Int,
        val secret: String,
        val reason: String
    )

    private fun parseFail(reason: String): ParseResult =
        ParseResult(false, "", 0, "", reason)

    /**
     * Parse the IDE record's pairing code, exactly as the
     * record defines it: "NOVA1-" + base64url (RFC 4648 §5,
     * no padding) of UTF-8 JSON with keys v, h, p, s.
     * Pure and Android-free so a fixture can drive the whole
     * truth table on the host. Surrounding whitespace is
     * trimmed (a scanned or pasted code may carry it); the
     * payload itself is not altered.
     */
    fun parsePairingCode(raw: String): ParseResult {
        val code = raw.trim()
        if (code.isEmpty()) {
            return parseFail("That pairing code is empty — scan the code the PC shows first.")
        }
        if (!code.startsWith(PAIRING_PREFIX)) {
            return parseFail("That code does not start with $PAIRING_PREFIX — it is not a Nova pairing code.")
        }
        val payload = code.substring(PAIRING_PREFIX.length).trimEnd('=')
        if (payload.isEmpty()) {
            return parseFail("That pairing code carries nothing after $PAIRING_PREFIX — it is incomplete.")
        }
        val jsonText = try {
            val padded = payload + "=".repeat((4 - payload.length % 4) % 4)
            String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        } catch (e: Exception) {
            return parseFail("That pairing code could not be decoded — it may be damaged or only partly scanned.")
        }
        val root = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            return parseFail("That pairing code did not hold the expected pairing record — it may be damaged or only partly scanned.")
        }
        val v = try {
            if (root.has("v")) root.getInt("v") else -1
        } catch (e: Exception) {
            -1
        }
        if (v != 1) {
            return parseFail("That pairing code is version $v — Nova can only read version 1 codes.")
        }
        val host = root.optString("h", "").trim()
        if (host.isEmpty()) {
            return parseFail("That pairing code names no PC — the host field is empty.")
        }
        val port = try {
            if (root.has("p")) root.getInt("p") else -1
        } catch (e: Exception) {
            -1
        }
        if (port !in 1..65535) {
            return parseFail("That pairing code names a port Nova cannot use ($port) — the code may be damaged.")
        }
        val secret = root.optString("s", "")
        if (secret.length < 16) {
            return parseFail("That pairing code's secret is too short to trust — the code may be damaged or only partly scanned.")
        }
        return ParseResult(true, host, port, secret, "")
    }

    /** SHA-256 of [secret], lowercase hex — the only form of
     *  the secret that ever leaves the phone. Pure. */
    fun secretHashHex(secret: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(secret.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xff
            sb.append("0123456789abcdef"[v shr 4])
            sb.append("0123456789abcdef"[v and 0x0f])
        }
        return sb.toString()
    }

    /** True iff [body] parses as JSON carrying "ok":true —
     *  the PC server's GET /health shape ({ok:true,...}).
     *  A string "true" does not count. Pure. */
    fun healthOk(body: String): Boolean {
        return try {
            val root = JSONObject(body)
            root.has("ok") && root.get("ok") == true
        } catch (e: Exception) {
            false
        }
    }

    /** True iff [text] parses as JSON carrying
     *  "type":"hello" — the server's greeting frame
     *  ({type:"hello", text:"Nova live stream connected..."}).
     *  Pure. */
    fun isHelloFrame(text: String): Boolean {
        return try {
            val root = JSONObject(text)
            root.has("type") && root.get("type") == "hello"
        } catch (e: Exception) {
            false
        }
    }

    // ---------- pure reachability probe (java.net only) ----------

    /** The outcome of one /health probe. On failure [stage]
     *  names where it failed — "resolve", "connect", "http"
     *  or "health" — and [detail] carries the real cause (the
     *  exception's own message where there is one). */
    data class ProbeResult(val ok: Boolean, val stage: String, val detail: String)

    /**
     * Probe the PC's unauthenticated health door over a raw
     * socket: HTTP/1.1 GET /health, read the response, ok iff
     * HTTP 200 AND the body passes [healthOk]. Pure JVM
     * (java.net only) — raw socket on purpose: no
     * HttpURLConnection, so no cleartext config is needed or
     * touched. Call from a worker thread only.
     */
    fun probeHealth(host: String, port: Int, timeoutMs: Int): ProbeResult {
        val timeout = if (timeoutMs > 0) timeoutMs else CHECK_TIMEOUT_MS
        var stage = "resolve"
        val socket = Socket()
        try {
            val address = try {
                InetAddress.getByName(host)
            } catch (e: Exception) {
                return ProbeResult(false, "resolve", e.message ?: "the name $host did not resolve")
            }
            stage = "connect"
            socket.connect(InetSocketAddress(address, port), timeout)
            socket.soTimeout = timeout
            stage = "http"
            val out = socket.getOutputStream()
            val request = "GET /health HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" +
                "Accept: application/json\r\n" +
                "Connection: close\r\n\r\n"
            out.write(request.toByteArray(Charsets.UTF_8))
            out.flush()
            val input = BufferedInputStream(socket.getInputStream())
            // Status line.
            val statusLine = readHttpLine(input)
                ?: return ProbeResult(false, "http", "the PC at $host:$port closed the connection without answering")
            val statusParts = statusLine.split(" ")
            val code = if (statusParts.size >= 2) statusParts[1].toIntOrNull() ?: -1 else -1
            if (!statusLine.startsWith("HTTP/")) {
                return ProbeResult(false, "http", "the answer from $host:$port was not HTTP: ${statusLine.take(80)}")
            }
            // Headers.
            var contentLength = -1
            var chunked = false
            while (true) {
                val line = readHttpLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim().lowercase(Locale.US)
                    val value = line.substring(colon + 1).trim()
                    if (name == "content-length") contentLength = value.toIntOrNull() ?: -1
                    if (name == "transfer-encoding" && value.lowercase(Locale.US).contains("chunked")) chunked = true
                }
            }
            if (code != 200) {
                return ProbeResult(false, "http", "the PC at $host:$port answered HTTP $code, not 200")
            }
            stage = "health"
            val bodyBytes = when {
                chunked -> readChunkedBody(input)
                contentLength >= 0 -> readExactlyBytes(input, contentLength)
                else -> readUntilEof(input)
            }
            val body = String(bodyBytes, Charsets.UTF_8)
            return if (healthOk(body)) {
                ProbeResult(true, "health", "the PC at $host:$port answered its health check")
            } else {
                ProbeResult(false, "health", "the PC at $host:$port answered, but its health reply did not say ok: ${body.take(120)}")
            }
        } catch (e: Exception) {
            return ProbeResult(false, stage, e.message ?: e.javaClass.simpleName)
        } finally {
            try { socket.close() } catch (ignored: Exception) { }
        }
    }

    /** One CRLF/LF-terminated line from an HTTP stream, or
     *  null at a clean EOF before any byte. */
    private fun readHttpLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var sawAny = false
        while (true) {
            val b = input.read()
            if (b < 0) return if (sawAny) String(buf.toByteArray(), Charsets.UTF_8) else null
            sawAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 64 * 1024) break
        }
        return String(buf.toByteArray(), Charsets.UTF_8)
    }

    private fun readExactlyBytes(input: InputStream, count: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var remaining = count
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size, remaining))
            if (n < 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun readUntilEof(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_FRAME_BYTES) break
        }
        return out.toByteArray()
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readHttpLine(input) ?: break
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (size <= 0) {
                // Trailer part: consume lines to the blank line.
                while (true) {
                    val trailer = readHttpLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            out.write(readExactlyBytes(input, size))
            readHttpLine(input) // the chunk's trailing CRLF
            if (out.size() > MAX_FRAME_BYTES) break
        }
        return out.toByteArray()
    }

    // ---------- the WebSocket door (pure JVM, RFC 6455) ----------

    /** The outcome of one [LinkSession.connect]. On success
     *  [hello] carries the server's greeting text (the whole
     *  hello frame); on failure [refusal] says why in plain
     *  words — an HTTP 403 refusal names that the PC refused
     *  the proof. */
    data class WsResult(val ok: Boolean, val hello: String, val refusal: String)

    data class JobSendResult(val ok: Boolean, val jobId: String, val reason: String)

    /**
     * A hand-rolled RFC 6455 WebSocket client over a raw
     * Socket — pure JVM, no Android, no library. The upgrade
     * carries the pairing proof as the x-nova-secret-hash
     * header (the SHA-256 hex of the secret; the secret
     * itself never leaves the phone). Client frames are
     * masked, pings are answered with pongs, frames are
     * capped at 2 MB (the bridge protocol's own cap).
     *
     * After a successful [connect] the session is HELD OPEN:
     * the watcher answers pings and carries authenticated task,
     * progress, and result frames for Nova Powers.
     */
    private class LinuxJob(val session: LinkSession, val id: String) {
        val execution = NovaLinux.LinkExecution()
    }
    private val activeLinux = java.util.concurrent.atomic.AtomicReference<LinuxJob?>(null)

    private fun cancelLinux(session: LinkSession, id: String? = null) {
        val job = activeLinux.get() ?: return
        if (job.session === session && (id == null || job.id == id)) job.execution.cancel()
    }

    class LinkSession {

        @Volatile var onDropped: ((String) -> Unit)? = null
        @Volatile var onTextFrame: ((String) -> Unit)? = null

        /** Post-hello text frames from the PC (envelope jobs), when wired. */
        @Volatile var onFrame: ((String) -> Unit)? = null

        @Volatile var dropReason: String? = null
            private set

        @Volatile var greeted: Boolean = false
            private set

        @Volatile var helloText: String = ""
            private set

        @Volatile private var openFlag: Boolean = false
        @Volatile private var closedByUs: Boolean = false

        private var socket: Socket? = null
        private var input: BufferedInputStream? = null
        private var output: OutputStream? = null
        private val sendLock = Any()
        private val random = SecureRandom()

        fun isOpen(): Boolean = openFlag

        fun sendTextFrame(text: String): String? {
            if (!openFlag || !greeted) return "The authenticated PC link is not connected."
            val payload = text.toByteArray(Charsets.UTF_8)
            if (payload.size > MAX_FRAME_BYTES) return "The request is larger than Nova's 2 MB link limit."
            return try {
                if (sendFrame(0x1, payload)) null else "The PC link closed before the request could be sent."
            } catch (e: Exception) {
                "The request was not sent: ${e.message ?: e.javaClass.simpleName}."
            }
        }

        private data class Frame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

        /**
         * Connect, upgrade, and read frames until the first
         * text frame: ok iff that frame is the server's hello.
         * Blocking — call from a worker thread only. On any
         * failure the socket is closed before returning.
         */
        fun connect(host: String, port: Int, hashHex: String, timeoutMs: Int): WsResult {
            val timeout = if (timeoutMs > 0) timeoutMs else CHECK_TIMEOUT_MS
            close()
            closedByUs = false
            val sock = Socket()
            socket = sock
            try {
                val address = try {
                    InetAddress.getByName(host)
                } catch (e: UnknownHostException) {
                    return fail("The name $host did not resolve — ${e.message ?: "unknown host"}. This is a name lookup failure, not proof the PC is off.")
                }
                try {
                    sock.connect(InetSocketAddress(address, port), timeout)
                } catch (e: Exception) {
                    return fail("Nova could not connect to $host:$port — ${e.message ?: e.javaClass.simpleName}. The PC may be off, its link may not be running, or Tailscale may not be carrying Nova.")
                }
                sock.soTimeout = timeout
                val inp = BufferedInputStream(sock.getInputStream())
                input = inp
                val out = sock.getOutputStream()
                output = out
                // Handshake.
                val keyBytes = ByteArray(16)
                random.nextBytes(keyBytes)
                val key = Base64.getEncoder().encodeToString(keyBytes)
                val request = "GET / HTTP/1.1\r\n" +
                    "Host: $host:$port\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Key: $key\r\n" +
                    "Sec-WebSocket-Version: 13\r\n" +
                    "x-nova-secret-hash: $hashHex\r\n\r\n"
                out.write(request.toByteArray(Charsets.UTF_8))
                out.flush()
                val statusLine = readHttpLine(inp)
                    ?: return fail("The PC at $host:$port closed the connection without answering the upgrade.")
                val statusParts = statusLine.split(" ")
                val code = if (statusParts.size >= 2) statusParts[1].toIntOrNull() ?: -1 else -1
                // Drain the response headers before frames begin.
                while (true) {
                    val line = readHttpLine(inp) ?: break
                    if (line.isEmpty()) break
                }
                if (code == 403) {
                    return fail("The PC refused the proof — it did not accept the pairing secret's hash (HTTP 403). The pairing may be stale; pair again by scanning the PC's code.")
                }
                if (code != 101) {
                    return fail("The PC at $host:$port did not accept the connection upgrade (HTTP $code) — its link may not be running.")
                }
                // Read frames until the first text frame.
                val fragments = ByteArrayOutputStream()
                var fragmenting = false
                while (true) {
                    val frame = readFrame(inp)
                        ?: return fail("The PC at $host:$port closed the connection before greeting Nova.")
                    when (frame.opcode) {
                        0x9 -> sendFrame(0xA, frame.payload)
                        0xA -> { /* a pong — nothing to do */ }
                        0x8 -> return fail("The PC at $host:$port closed the connection before greeting Nova.")
                        0x1, 0x0 -> {
                            fragments.write(frame.payload)
                            if (fragments.size() > MAX_FRAME_BYTES) {
                                return fail("The PC at $host:$port sent a greeting larger than Nova will accept.")
                            }
                            fragmenting = !frame.fin
                            if (frame.fin) {
                                val text = String(fragments.toByteArray(), Charsets.UTF_8)
                                if (!isHelloFrame(text)) {
                                    return fail("The PC at $host:$port answered, but its greeting was not Nova's hello — this may not be her computer face, or its link is a different version.")
                                }
                                greeted = true
                                helloText = text
                                openFlag = true
                                // The held session has no read
                                // timeout: the watcher blocks
                                // until the PC speaks or the
                                // socket drops.
                                try { sock.soTimeout = 0 } catch (ignored: Exception) { }
                                startWatcher(inp)
                                return WsResult(true, text, "")
                            }
                        }
                        else -> {
                            // Binary and other frames before the
                            // greeting are skipped, not mistaken
                            // for it.
                            if (frame.opcode == 0x2) fragmenting = !frame.fin
                        }
                    }
                    if (!fragmenting && frame.opcode == 0x2 && frame.fin) {
                        // A complete binary frame: keep waiting
                        // for the text greeting.
                        continue
                    }
                }
            } catch (e: Exception) {
                return fail("The connection to $host:$port failed — ${e.message ?: e.javaClass.simpleName}.")
            }
        }

        private fun fail(reason: String): WsResult {
            openFlag = false
            try { socket?.close() } catch (ignored: Exception) { }
            return WsResult(false, "", reason)
        }

        /** Read one frame, or null at a clean EOF. Throws on a
         *  frame over the 2 MB cap or a truncated frame. */
        private fun readFrame(inp: InputStream): Frame? {
            val b0 = inp.read()
            if (b0 < 0) return null
            val b1 = inp.read()
            if (b1 < 0) throw IOException("the frame was cut off")
            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0f
            val masked = (b1 and 0x80) != 0
            var length = (b1 and 0x7f).toLong()
            if (length == 126L) {
                val hi = inp.read(); val lo = inp.read()
                if (hi < 0 || lo < 0) throw IOException("the frame was cut off")
                length = ((hi shl 8) or lo).toLong()
            } else if (length == 127L) {
                var v = 0L
                for (i in 0 until 8) {
                    val b = inp.read()
                    if (b < 0) throw IOException("the frame was cut off")
                    v = (v shl 8) or b.toLong()
                }
                length = v
            }
            if (length < 0 || length > MAX_FRAME_BYTES) {
                throw IOException("a frame of $length bytes is over the 2 MB cap")
            }
            val mask = if (masked) {
                val m = ByteArray(4)
                if (!readExactly(inp, m, 0, 4)) throw IOException("the frame was cut off")
                m
            } else {
                null
            }
            val payload = ByteArray(length.toInt())
            if (length > 0 && !readExactly(inp, payload, 0, length.toInt())) {
                throw IOException("the frame was cut off")
            }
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

        /** Send one masked client frame (RFC 6455: clients
         *  MUST mask). Synchronized — the watcher (pongs) and
         *  close() can race. */
        private fun sendFrame(opcode: Int, payload: ByteArray): Boolean {
            val out = output ?: return false
            synchronized(sendLock) {
                val mask = ByteArray(4)
                random.nextBytes(mask)
                val header = ByteArrayOutputStream()
                header.write(0x80 or opcode)
                val len = payload.size
                when {
                    len < 126 -> header.write(0x80 or len)
                    len <= 0xffff -> {
                        header.write(0x80 or 126)
                        header.write((len shr 8) and 0xff)
                        header.write(len and 0xff)
                    }
                    else -> {
                        header.write(0x80 or 127)
                        for (shift in 56 downTo 0 step 8) {
                            header.write(((len.toLong() shr shift) and 0xff).toInt())
                        }
                    }
                }
                header.write(mask)
                val masked = ByteArray(len)
                for (i in 0 until len) {
                    masked[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
                out.write(header.toByteArray())
                out.write(masked)
                out.flush()
            }
            return true
        }

        /** The held-session watcher carries server text frames
         *  and reports a drop exactly once. */
        private fun startWatcher(inp: BufferedInputStream) {
            val t = Thread {
                var reason = "the PC closed the connection."
                val fragments = ByteArrayOutputStream()
                var fragOpcode = -1
                try {
                    while (openFlag && !closedByUs) {
                        val frame = readFrame(inp) ?: break
                        when (frame.opcode) {
                            0x9 -> {
                                try { sendFrame(0xA, frame.payload) } catch (ignored: Exception) { }
                            }
                            0x8 -> {
                                reason = "the PC closed the connection."
                                break
                            }
                            0x1, 0x0 -> {
                                if (frame.opcode == 0x1) { fragments.reset(); fragOpcode = 0x1 }
                                if (fragOpcode == 0x1) {
                                    fragments.write(frame.payload)
                                    if (fragments.size() > MAX_FRAME_BYTES) {
                                        fragments.reset(); fragOpcode = -1
                                    } else if (frame.fin) {
                                        val text = String(fragments.toByteArray(), Charsets.UTF_8)
                                        fragments.reset(); fragOpcode = -1
                                        onTextFrame?.invoke(text)
                                        try { onFrame?.invoke(text) } catch (ignored: Exception) { }
                                    }
                                }
                            }
                            else -> { /* binary/other frames after hello are not carried */ }
                        }
                    }
                } catch (e: Exception) {
                    reason = "the connection broke: ${e.message ?: e.javaClass.simpleName}."
                }
                val wasOpen = openFlag
                openFlag = false
                NovaLink.cancelLinux(this@LinkSession)
                if (!closedByUs && wasOpen) {
                    dropReason = reason
                    try { socket?.close() } catch (ignored: Exception) { }
                    val cb = onDropped
                    if (cb != null) {
                        try { cb(reason) } catch (ignored: Exception) { }
                    }
                }
            }
            t.name = "nova-link-watch"
            t.isDaemon = true
            t.start()
        }

        /** Close the held session. An intentional close never
         *  fires [onDropped]. */
        fun close() {
            closedByUs = true
            val wasOpen = openFlag
            openFlag = false
            NovaLink.cancelLinux(this)
            if (wasOpen) {
                try { sendFrame(0x8, ByteArray(0)) } catch (ignored: Exception) { }
            }
            try { socket?.close() } catch (ignored: Exception) { }
            socket = null
            input = null
            output = null
        }
    }

    // ---------- Android-side state (NovaStore + NovaVault) ----------

    @Volatile private var heldSession: LinkSession? = null
    private const val PENDING_POWER_JOBS_KEY = "linkPendingPowerJobs"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingPowerJobsLock = Any()
    private val pendingPowerJobs = LinkedHashMap<String, String>()
    private var pendingPowerJobsLoaded = false
    private val seenPowerSteps = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun loadPendingPowerJobsLocked() {
        if (pendingPowerJobsLoaded) return
        if (!NovaStore.isLoaded()) throw IllegalStateException("Nova's chat store is not ready.")
        val saved = NovaStore.settings().optJSONObject(PENDING_POWER_JOBS_KEY)
        if (saved != null) {
            val keys = saved.keys()
            while (keys.hasNext()) {
                val jobId = keys.next()
                val chatId = saved.optString(jobId, "")
                if (jobId.isNotBlank() && chatId.isNotBlank()) pendingPowerJobs[jobId] = chatId
            }
        }
        pendingPowerJobsLoaded = true
    }

    private fun savePendingPowerJobsLocked() {
        val saved = JSONObject()
        for ((jobId, chatId) in pendingPowerJobs) saved.put(jobId, chatId)
        NovaStore.settings().put(PENDING_POWER_JOBS_KEY, saved)
        NovaStore.saveNow()
    }

    private fun pendingPowerChatId(jobId: String): String? {
        if (jobId.isBlank()) return null
        return try {
            synchronized(pendingPowerJobsLock) {
                loadPendingPowerJobsLocked()
                pendingPowerJobs[jobId]
            }
        } catch (e: Exception) {
            NovaJournal.logAction("Nova Powers delivery state could not be read: ${e.message ?: e.javaClass.simpleName}", "failed")
            null
        }
    }

    private fun rememberPendingPowerJob(jobId: String, chatId: String): String? {
        return try {
            synchronized(pendingPowerJobsLock) {
                loadPendingPowerJobsLocked()
                if (pendingPowerJobs.size >= 100) {
                    throw IllegalStateException("There are already 100 PC requests awaiting results.")
                }
                pendingPowerJobs[jobId] = chatId
                try {
                    savePendingPowerJobsLocked()
                } catch (e: Exception) {
                    pendingPowerJobs.remove(jobId)
                    throw e
                }
            }
            null
        } catch (e: Exception) {
            "Nova could not save the pending request before sending it: ${e.message ?: e.javaClass.simpleName}."
        }
    }

    private fun forgetPendingPowerJob(jobId: String): Boolean {
        synchronized(pendingPowerJobsLock) {
            loadPendingPowerJobsLocked()
            val oldChatId = pendingPowerJobs.remove(jobId) ?: return false
            try {
                savePendingPowerJobsLocked()
            } catch (e: Exception) {
                pendingPowerJobs[jobId] = oldChatId
                throw e
            }
            return true
        }
    }

    fun sendPcJob(text: String, chatId: String, onReserved: ((String) -> Unit)? = null, done: (JobSendResult) -> Unit) {
        val thread = Thread {
            val result = sendPcJobNow(text, chatId, onReserved)
            mainHandler.post { done(result) }
        }
        thread.name = "nova-powers-send"
        thread.start()
    }

    private fun sendPcJobNow(text: String, chatId: String, onReserved: ((String) -> Unit)?): JobSendResult {
        val request = text.trim()
        if (request.isEmpty()) return JobSendResult(false, "", "The request is empty.")
        if (!NovaStore.isLoaded()) return JobSendResult(false, "", "Nova's chat store is not ready.")
        val session = heldSession
        if (session == null || !session.isOpen() || !session.greeted) {
            return JobSendResult(false, "", "Nova is paired, but the authenticated PC link is not connected. Open Settings › Link and connect first.")
        }

        val jobId = "phone-${UUID.randomUUID().toString().replace("-", "")}"
        try { onReserved?.invoke(jobId) } catch (_: Exception) {
            return JobSendResult(false, jobId, "The original group message is no longer available.")
        }
        val saveError = rememberPendingPowerJob(jobId, chatId)
        if (saveError != null) return JobSendResult(false, jobId, saveError)

        val frame = JSONObject()
            .put("type", "envelope")
            .put(
                "job", JSONObject()
                    .put("id", jobId)
                    .put("text", request)
                    .put("road", "tunnel")
            )
        val sendError = session.sendTextFrame(frame.toString())
        if (sendError != null) {
            try {
                forgetPendingPowerJob(jobId)
            } catch (e: Exception) {
                NovaJournal.logAction("Unsent Nova Powers request $jobId could not be cleared: ${e.message ?: e.javaClass.simpleName}", "failed")
            }
            return JobSendResult(false, jobId, sendError)
        }
        return JobSendResult(true, jobId, "")
    }

    private fun onHeldSessionText(session: LinkSession, raw: String) {
        val frame = try {
            JSONObject(raw)
        } catch (e: Exception) {
            throw IOException("The PC sent a message Nova could not read.")
        }
        if (heldSession != null && heldSession !== session) return

        val type = frame.optString("type", "")
        val jobId = frame.optString("jobId", "").ifEmpty { frame.optString("id", "") }
        when (type) {
            "linux-cancel" -> cancelLinux(session, jobId)
            "linux-exec" -> {
                if (heldSession !== session || !session.isOpen()) return
                val cmd = frame.optString("command", "")
                val timeout = frame.optLong("timeoutMs", 60_000L).coerceIn(1_000L, 300_000L)
                fun reply(result: NovaLinuxCore.LinuxResult?, error: String = "") {
                    if (heldSession !== session || !session.isOpen()) return
                    val failed = result == null || result.internalError || error.isNotEmpty()
                    session.sendTextFrame(JSONObject()
                        .put("type", "linux-exec-result").put("id", jobId)
                        .put("ok", !failed && result?.exitCode == 0)
                        .put("exitCode", result?.exitCode ?: -1)
                        .put("stdout", result?.stdout.orEmpty())
                        .put("stderr", error.ifEmpty { result?.stderr.orEmpty().ifEmpty { result?.error.orEmpty() } })
                        .put("internalError", failed).toString())
                }
                if (!jobId.matches(Regex("[a-f0-9]{32}")) || cmd.isBlank() ||
                    cmd.length > 65536 || cmd.contains('\u0000')) {
                    reply(null, "Invalid Linux request")
                    return
                }
                val job = LinuxJob(session, jobId)
                if (!activeLinux.compareAndSet(null, job)) {
                    reply(null, "Linux worker busy")
                    return
                }
                val deadline = android.os.SystemClock.elapsedRealtime() + timeout
                Thread({
                    fun stopped() = job.execution.cancelled || heldSession !== session ||
                        !session.isOpen() || android.os.SystemClock.elapsedRealtime() >= deadline
                    var result: NovaLinuxCore.LinuxResult? = null
                    var error = ""
                    try {
                        val ctx = cachedCtx
                        if (ctx == null || stopped()) error = "Phone unavailable or cancelled"
                        else if (NovaGate.awaitApproval("pcjobs", "Powers Linux command: $cmd", jobId) { stopped() }
                            != NovaGate.Verdict.ALLOW) error = "Linux execution denied or cancelled"
                        else if (stopped()) error = "Linux request expired or cancelled"
                        else result = NovaLinux.execCommand(ctx, cmd,
                            (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1L), job.execution)
                    } catch (_: Exception) {
                        error = "Linux execution failed"
                    } finally {
                        activeLinux.compareAndSet(job, null)
                    }
                    if (job.execution.cancelled) error = "Linux request cancelled"
                    reply(result, error)
                }, "nova-linux-link").start()
            }
            "ack" -> {
                // Clear a queued auto-repair envelope only after the PC durably claimed it.
                val pending = synchronized(this) { pendingAutorepairFrame }
                if (pending != null && jobId.isNotEmpty()) {
                    val pendingId = runCatching { org.json.JSONObject(pending).optString("id") }.getOrDefault("")
                    if (pendingId == jobId) synchronized(this) { pendingAutorepairFrame = null }
                }
            }
            "nack" -> {
                val chatId = pendingPowerChatId(jobId) ?: return
                mainHandler.post {
                    try {
                        if (forgetPendingPowerJob(jobId)) {
                            val reason = frame.optString("error", "The PC rejected the request.")
                            NovaChat.pcRequestRejected(jobId, chatId, reason)
                        }
                    } catch (e: Exception) {
                        NovaJournal.logAction("Rejected Nova Powers request $jobId could not be recorded: ${e.message ?: e.javaClass.simpleName}", "failed")
                    }
                }
            }
            "step" -> {
                if (pendingPowerChatId(jobId) == null) return
                val text = frame.optString("text", "").trim()
                val kind = frame.optString("kind", "step")
                val key = "$jobId|$kind|$text"
                if (text.isNotEmpty() && seenPowerSteps.add(key)) {
                    mainHandler.post {
                        if (pendingPowerChatId(jobId) != null) {
                            NovaSteps.emitRemote(frame)
                        }
                    }
                }
            }
            "result" -> {
                val chatId = pendingPowerChatId(jobId)
                if (chatId == null) {
                    if (jobId.startsWith("phone-") && NovaChat.hasPcJobResult(jobId)) {
                        val ackError = session.sendTextFrame(JSONObject().put("type", "result-ack").put("id", jobId).toString())
                        if (ackError != null) NovaJournal.logAction("Duplicate Nova Powers result $jobId could not be acknowledged: $ackError", "failed")
                    }
                    return
                }
                mainHandler.post {
                    try {
                        NovaChat.surfaceResult(frame, frame.optString("road", "tunnel"), chatId)
                        NovaStore.saveNow()
                        forgetPendingPowerJob(jobId)
                        val ackError = session.sendTextFrame(JSONObject().put("type", "result-ack").put("id", jobId).toString())
                        if (ackError != null) NovaJournal.logAction("Nova Powers result $jobId could not be acknowledged: $ackError", "failed")
                        seenPowerSteps.removeIf { it.startsWith("$jobId|") }
                    } catch (e: Exception) {
                        NovaJournal.logAction("Nova Powers result $jobId could not be saved: ${e.message ?: e.javaClass.simpleName}", "failed")
                        NovaChat.appendMessage(
                            "note",
                            "Nova Powers replied, but Nova could not save the result: ${e.message ?: e.javaClass.simpleName}",
                            null,
                            chatId
                        )
                    }
                }
            }
        }
    }

    /** Bake-seed (owner 2026-12-14): when this build carries a
     *  baked pairing (pair-host + link-secret slots), store it
     *  exactly like a scanned code — only when the stored
     *  pairing differs, so relaunches are no-ops and a stale
     *  secret self-heals. Values are reassembled in memory
     *  only and never logged. */
    @Volatile private var cachedCtx: Context? = null

    fun seedBakedPairing(ctx: Context) {
        cachedCtx = ctx.applicationContext ?: ctx
        try {
            val host = NovaBakedKeys.keyFor("pair-host")
            val secret = NovaBakedKeys.keyFor("link-secret")
            if (host.isEmpty() || secret.length < 16) return
            val seeded = try { NovaStore.isLoaded() && NovaStore.settings().optBoolean("linkBakeSeeded", false) } catch (e: Exception) { false }
            if (seeded) return
            val stored = try { NovaVault.plainKey(VAULT_SLOT) } catch (e: Exception) { "" }
            if (endpointHost() == host && stored == secret) return
            val code = NovaBakedKeys.bakedPairCode()
            if (code.isNotEmpty()) pairFromCode(ctx, code)
        } catch (e: Exception) {
            // Fail closed: no seed, no pairing change.
        }
    }

    /** Paired means the pairing flag is set — it is only ever
     *  set by [pairFromCode], after the secret has landed in
     *  the vault (fail-closed). */
    fun paired(): Boolean = try {
        NovaStore.isLoaded() && NovaStore.settings().optBoolean("linkPaired", false)
    } catch (e: Exception) {
        false
    }

    /** Her endpoint: the paired host when paired, else ""
     *  (vc118, owner order 2026-11-20: there is no shipped
     *  candidate name and no default host — pairing, whose
     *  code carries the host, is the only source of a target
     *  name; an unpaired Nova has no target and probes for
     *  nothing). */
    fun endpointHost(): String {
        return try {
            if (NovaStore.isLoaded()) {
                val s = NovaStore.settings()
                val h = s.optString("linkHost", "")
                if (s.optBoolean("linkPaired", false) && h.isNotEmpty()) return h
            }
            ""
        } catch (e: Exception) {
            ""
        }
    }

    /** Her endpoint port: the paired port when paired, else
     *  the record's default. */
    fun endpointPort(): Int {
        return try {
            if (NovaStore.isLoaded()) {
                val s = NovaStore.settings()
                val p = s.optInt("linkPort", 0)
                if (s.optBoolean("linkPaired", false) && p in 1..65535) return p
            }
            DEFAULT_PORT
        } catch (e: Exception) {
            DEFAULT_PORT
        }
    }

    /**
     * Pair from a scanned (or rescued) code: parse it, store
     * the secret in the vault, and only then record the
     * pairing. Fail-closed throughout — a secret that cannot
     * be encrypted is not stored and nothing is paired.
     * Pairing voids any earlier verification and any held
     * session: the new endpoint must verify on its own.
     */
    fun pairFromCode(ctx: Context, raw: String): ParseResult {
        val parsed = parsePairingCode(raw)
        if (!parsed.ok) return parsed
        try {
            if (!NovaStore.isLoaded()) NovaStore.init(ctx)
        } catch (e: Exception) {
            // The vault/store doors below fail closed on their
            // own; pairing reports their refusal, not this one.
        }
        if (!NovaVault.storeKey(VAULT_SLOT, parsed.secret)) {
            return ParseResult(
                false, "", 0, "",
                "That code read correctly, but its secret could not be encrypted into Nova's vault — nothing was paired or saved."
            )
        }
        val old = heldSession
        heldSession = null
        old?.close()
        try {
            val s = NovaStore.settings()
            s.put("linkPaired", true)
            s.put("linkHost", parsed.host)
            s.put("linkPort", parsed.port)
            s.put("linkVerified", false)
            s.put("linkBakeSeeded", true)
            NovaStore.saveNow()
        } catch (e: Exception) {
            return ParseResult(
                false, "", 0, "",
                "That code read correctly and its secret is in the vault, but the pairing could not be recorded — nothing was paired."
            )
        }
        NovaJournal.logAction("Paired with the PC at ${parsed.host}:${parsed.port} — the secret is in the vault, shown nowhere", "done")
        return parsed
    }

    /** The ONE door-state derivation every surface reads:
     *  CONNECTED only while a greeted session is held open;
     *  PAIRED when a pairing is stored; NOT_PAIRED otherwise. */
    fun doorState(): String {
        val held = heldSession
        if (held != null && held.isOpen() && held.greeted) return "CONNECTED"
        return if (paired()) "PAIRED" else "NOT_PAIRED"
    }

    fun isConnected(): Boolean = doorState() == "CONNECTED"

    /** Tailscale installed on this phone? A fact, read through
     *  the manifest's targeted <queries> declaration for
     *  com.tailscale.ipn (never QUERY_ALL_PACKAGES). */
    fun tailscaleInstalled(ctx: Context): Boolean {
        return try {
            ctx.packageManager.getPackageInfo(TAILSCALE_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        } catch (e: Exception) {
            false
        }
    }

    /** A VPN is up on the default network? Labelled "a VPN" —
     *  no API can say WHICH VPN app it is, and this never
     *  claims it is Tailscale. */
    fun vpnUp(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } catch (e: Exception) {
            false
        }
    }

    /** The status line every surface shows, in plain words:
     *  the door state, the Tailscale/VPN facts, the pairing,
     *  and when she last checked + what that check found.
     *  "Connected" appears only in the CONNECTED state. */
    fun statusText(ctx: Context): String {
        val host = endpointHost()
        val port = endpointPort()
        val lead = when (doorState()) {
            "CONNECTED" -> "Connected — ordinary text messages go to Nova Powers on $host:$port, and replies return to this phone chat while the link stays open."
            "PAIRED" -> "Paired with $host:$port — not connected right now."
            else -> "Not paired — scan the PC's pairing code to pair."
        }
        val tailscale = if (tailscaleInstalled(ctx)) {
            "Tailscale is installed on this phone."
        } else {
            "Tailscale is not installed on this phone — the connection rides his Tailscale, so there is no road without it."
        }
        val vpn = if (vpnUp(ctx)) {
            "A VPN is up."
        } else {
            "No VPN is up — if Tailscale is not connected, the PC cannot be reached."
        }
        var lastMs = 0L
        var lastResult = ""
        try {
            if (NovaStore.isLoaded()) {
                val s = NovaStore.settings()
                lastMs = s.optLong("linkLastCheckMs", 0L)
                lastResult = s.optString("linkLastResult", "")
            }
        } catch (e: Exception) {
        }
        val last = if (lastMs > 0L) {
            val whenText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(lastMs))
            if (lastResult.isNotEmpty()) "Last checked $whenText — $lastResult" else "Last checked $whenText."
        } else {
            "She has not checked yet."
        }
        return "$lead $tailscale $vpn $last"
    }

    // ---------- the check ----------

    /** Persist one check outcome + log it + hand it to [done].
     *  Every outcome lands: linkLastCheckMs, linkLastResult
     *  and (where the caller names it) linkVerified. */
    private fun recordOutcome(ok: Boolean, result: String, verified: Boolean?) {
        try {
            if (NovaStore.isLoaded()) {
                val s = NovaStore.settings()
                s.put("linkLastCheckMs", System.currentTimeMillis())
                s.put("linkLastResult", result)
                if (verified != null) s.put("linkVerified", verified)
                NovaStore.saveNow()
            }
        } catch (e: Exception) {
            // A store failure never fakes the outcome the
            // caller reports — it reports what the check found.
        }
        NovaJournal.logAction(
            if (ok) "PC link check: $result" else "PC link check failed: $result",
            if (ok) "done" else "failed"
        )
    }

    /** A held session dropped on its own: the connected flag
     *  clears and the last-result record says so. An
     *  intentional close (pairing, disconnect) clears
     *  heldSession first, so it never lands here. */
    private fun onHeldSessionDropped(session: LinkSession, reason: String) {
        if (heldSession !== session) return
        heldSession = null
        val result = "The connection to the PC dropped — $reason Nova is no longer connected."
        recordOutcome(false, result, false)
    }

    /**
     * Run one full check on a worker thread, in the probe
     * order of record: when unpaired (or no host is stored),
     * the NOT_PAIRED outcome at once — no resolution, no
     * probe (vc118: pairing is the only source of a target
     * name). When paired: resolve the endpoint name (a failure
     * names the lookup, NEVER "the PC is off") → the /health
     * probe → the authed WebSocket door (hello = connected,
     * held as presence). Every outcome is persisted + journalled;
     * [done] (when given) runs on this worker thread with
     * (reachable-or-connected, the plain-words outcome).
     */
    fun checkNow(ctx: Context, done: ((Boolean, String) -> Unit)? = null) {
        cachedCtx = ctx.applicationContext ?: ctx
        val appCtx = try {
            ctx.applicationContext ?: ctx
        } catch (e: Exception) {
            ctx
        }
        val t = Thread { runCheck(appCtx, done) }
        t.name = "nova-link-check"
        t.start()
    }

    /** The check itself, on checkNow's worker thread. */
    private fun runCheck(appCtx: Context, done: ((Boolean, String) -> Unit)?) {
        fun finish(ok: Boolean, result: String) {
            try { armWatch(appCtx) } catch (ignored: Exception) { }
            if (done != null) {
                try { done(ok, result) } catch (ignored: Exception) { }
            }
        }
        // Cold process (the watch receiver's service leg):
        // load the store under the account seal first.
        try {
            if (!NovaStore.isLoaded()) NovaCron.ensureColdInit(appCtx)
        } catch (e: Exception) {
        }
        if (!NovaStore.isLoaded()) {
            val result = "Nova's store is not ready (she may be signed out) — the link check did not run."
            NovaJournal.logAction("PC link check failed: $result", "failed")
            finish(false, result)
            return
        }
        // vc118 (owner order 2026-11-20): unpaired — the
        // existing NOT_PAIRED outcome, before any resolution
        // or probe. There is no candidate name to resolve:
        // pairing is the only source of a target name.
        if (!paired()) {
            val result = "Not paired — scan the PC's pairing code to pair."
            recordOutcome(false, result, false)
            finish(false, result)
            return
        }
        NovaAdbUi.reconnectAsync(appCtx)
        val host = endpointHost()
        val port = endpointPort()
        if (host.isEmpty()) {
            val result = "Not paired — scan the PC's pairing code to pair."
            recordOutcome(false, result, false)
            finish(false, result)
            return
        }
        // Stage 1: resolve.
        try {
            InetAddress.getByName(host)
        } catch (e: Exception) {
            val old = heldSession
            heldSession = null
            old?.close()
            val result = "The name $host did not resolve — this is a name lookup failure, not proof the PC is off. " +
                "Possible causes: Tailscale off or not signed in, MagicDNS or \"Use Tailscale DNS\" off, " +
                "or Nova shut out of the tunnel in Tailscale's app routing. (${e.message ?: e.javaClass.simpleName})"
            recordOutcome(false, result, false)
            finish(false, result)
            return
        }
        // Stage 2: the health probe.
        val probe = probeHealth(host, port, CHECK_TIMEOUT_MS)
        if (!probe.ok) {
            val old = heldSession
            heldSession = null
            old?.close()
            val result = when (probe.stage) {
                "resolve" -> "The name $host did not resolve — this is a name lookup failure, not proof the PC is off. (${probe.detail})"
                "connect" -> "The PC at $host:$port did not answer — the name resolved, but no connection was made. The PC may be off, its link may not be running, or Tailscale may not be carrying Nova. (${probe.detail})"
                "http" -> "Something at $host:$port answered, but not with the PC link's health reply. (${probe.detail})"
                else -> "The PC at $host:$port answered, but its health reply was not OK. (${probe.detail})"
            }
            recordOutcome(false, result, false)
            finish(false, result)
            return
        }
        // Stage 3 (vc118): the authed door. (The former
        // unpaired-reachable stage is deleted with the
        // candidate fallback that fed it — an unpaired check
        // returns NOT_PAIRED above and never reaches here.)
        val secret = try {
            NovaVault.plainKey(VAULT_SLOT)
        } catch (e: Exception) {
            ""
        }
        if (secret.isEmpty()) {
            val result = "Nova is paired with $host:$port, but no link secret is saved in her vault — pair again by scanning the PC's code."
            recordOutcome(false, result, false)
            finish(false, result)
            return
        }
        val session = LinkSession()
        session.onTextFrame = { text -> onHeldSessionText(session, text) }
        session.onFrame = { frame -> onLinkFrame(appCtx, frame) }
        session.onDropped = { reason -> onHeldSessionDropped(session, reason) }
        val ws = session.connect(host, port, secretHashHex(secret), CHECK_TIMEOUT_MS)
        if (!ws.ok) {
            val result = ws.refusal.ifEmpty { "The PC at $host:$port did not open the connection." }
            recordOutcome(false, result, false)
            finish(false, result)
            return
        }
        // Hello received: hold the session (presence).
        val old = heldSession
        heldSession = session
        old?.close()
        flushPendingAutorepair()
        val result = "Connected — the PC at $host:$port accepted Nova's proof and greeted her."
        recordOutcome(true, result, true)
        if (!session.isOpen()) {
            // The watcher saw the drop before the callback
            // was wired: the drop record stands as the
            // last outcome, honestly.
            onHeldSessionDropped(session, session.dropReason ?: "the PC closed the connection.")
        }
        finish(true, result)
    }

    @Volatile private var pendingAutorepairFrame: String? = null

    /** Queue an authenticated auto-repair envelope; re-sent automatically on reconnect.
     *  Uses a stable id so the PC's durable claim deduplicates retries. */
    fun sendAuthedEnvelope(payload: org.json.JSONObject): Boolean {
        if (!payload.has("id")) {
            payload.put("id", "phone-autorepair-${java.util.UUID.randomUUID().toString().replace("-", "")}")
        }
        synchronized(this) { pendingAutorepairFrame = payload.toString() }
        return flushPendingAutorepair()
    }

    private fun flushPendingAutorepair(): Boolean {
        val frame = synchronized(this) { pendingAutorepairFrame } ?: return false
        val session = heldSession
        if (session == null || !session.isOpen() || !session.greeted) return false
        return try {
            val err = session.sendTextFrame(frame)
            if (err == null) true else false
        } catch (_: Exception) {
            false
        }
    }

    /** Reply to a PC-originated job (owner order 2026-12-13):
     *  tap/swipe/type/shot results ride back over the held
     *  session so Powers is never left waiting on silence. */
    private fun sendLinkResult(jobId: String, ok: Boolean, kind: String, text: String, imageBase64: String? = null) {
        if (jobId.isEmpty()) return
        try {
            val frame = org.json.JSONObject()
                .put("type", "result").put("id", jobId).put("ok", ok).put("kind", kind).put("text", text)
            if (!imageBase64.isNullOrEmpty()) frame.put("imageBase64", imageBase64)
            heldSession?.sendTextFrame(frame.toString())
        } catch (e: Exception) { }
    }

    /** LINK-TASK RETURN (Powers order, 2026-12-27): the settled
     *  reply for a phone-task envelope job rides back over the
     *  held session under the job's own id, so the PC waiter
     *  receives Nova's real answer — never the queued ack.
     *  Called once per job from NovaChat's settle (the append
     *  seam, or the markSettledAndNotify funnel for a turn that
     *  settled without an append); the context's linkJobReplied
     *  latch keeps it to exactly one frame. */
    fun reportLinkTaskSettled(jobId: String, ok: Boolean, text: String) {
        sendLinkResult(jobId, ok, "phone-task", text.take(12000))
    }

    /**
     * One post-hello frame from the PC. Envelope jobs are the PC link's
     * work road: a phone-task becomes a queued machine turn in chat
     * (NovaChat.sendUserQueued — the cron door's own seam), so Nova
     * herself decides and answers. Every other kind is journalled by
     * name and NOT executed here — never silently dropped. Non-envelope
     * frames (steps/notices) are ignored by design.
     */
    private fun onLinkFrame(ctx: Context, text: String) {
        val root = try { JSONObject(text) } catch (e: Exception) { return }
        if (root.optString("type", "") != "envelope") return
        val job = root.optJSONObject("job") ?: return
        val kind = job.optString("kind", "")
        val jobId = job.optString("id", "")
        when (kind) {
            "phone-task" -> {
                val task = job.optString("text", "").trim()
                if (task.isEmpty()) return
                NovaJournal.logAction("PC link task received: ${task.take(120)}", "done")
                val deliver = {
                    try {
                        NovaChat.sendUserQueued(
                            "PC task via Nova Powers link: $task", false
                        )
                    } catch (e: Exception) {
                        if (jobId.isNotEmpty()) {
                            sendLinkResult(jobId, false, "phone-task", "Nova could not queue that PC task: ${e.message ?: "unknown error"}")
                        }
                    }
                }
                val act = NovaMainActivity.current
                if (act != null) act.runOnUiThread { deliver() } else deliver()
                // LINK-TASK RETURN (2026-12-27): NO ack frame here.
                // The job id rides the turn context and the settled
                // reply fires under it exactly once at settle (see
                // NovaChat's stamp sites + reportLinkTaskSettled),
                // so the PC waiter gets Nova's real answer.
            }
            "phone-tap" -> {
                val x = job.optInt("x", -1); val y = job.optInt("y", -1)
                val ok = x >= 0 && y >= 0 && NovaAdbUi.tap(ctx, x, y)
                sendLinkResult(jobId, ok, "phone-tap", if (ok) "tapped $x,$y" else "ADB tap failed")
            }
            "phone-swipe" -> {
                val ok = NovaAdbUi.swipe(ctx, job.optInt("x1", 0), job.optInt("y1", 0), job.optInt("x2", 0), job.optInt("y2", 0), 300)
                sendLinkResult(jobId, ok, "phone-swipe", if (ok) "swiped" else "ADB swipe failed")
            }
            "phone-type" -> {
                val r = NovaAdbUi.typeText(ctx, "", job.optString("text", ""))
                sendLinkResult(jobId, r.startsWith("OK"), "phone-type", r)
            }
            "phone-shot" -> {
                val shot = NovaAdbUi.screenshotBase64(ctx)
                sendLinkResult(jobId, shot != null, "phone-shot", if (shot != null) "captured" else "ADB capture failed", shot)
            }
            else -> {
                NovaJournal.logAction("PC link job received (kind=$kind) — recorded, not executed in this build", "done")
                sendLinkResult(jobId, false, kind, "not executed in this build")
            }
        }
    }

    /** Close the held session and clear the verified flag.
     *  The pairing itself is kept — this is closing the door,
     *  not unpairing. */
    fun disconnect() {
        val old = heldSession
        heldSession = null
        old?.close()
        try {
            if (NovaStore.isLoaded()) {
                NovaStore.settings().put("linkVerified", false)
                NovaStore.saveNow()
            }
        } catch (e: Exception) {
        }
        NovaJournal.logAction("PC link disconnected — the held connection was closed", "done")
    }

    // ---------- the watch ----------

    /**
     * Arm the coarse watch: one inexact AlarmManager alarm
     * ~30 minutes out to NovaLinkReceiver, which hands the
     * check to NovaWorkService. Inexact by platform law —
     * Doze may land it late, and a late check is a late check,
     * never the PC being down. checkNow re-arms on every
     * outcome, so the chain keeps itself going.
     */
    fun armWatch(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(ctx, NovaLinkReceiver::class.java)
                .setAction(NovaLinkReceiver.ACTION_WATCH)
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= 23) flags = flags or PendingIntent.FLAG_IMMUTABLE
            val pi = PendingIntent.getBroadcast(ctx, WATCH_REQUEST_CODE, intent, flags)
            val whenMs = System.currentTimeMillis() + WATCH_INTERVAL_MS
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, pi)
            } else {
                am.set(AlarmManager.RTC_WAKEUP, whenMs, pi)
            }
        } catch (e: Exception) {
            // A refused watch is not a failed check: the
            // on-open and on-demand checks still stand.
        }
    }

    /** App-open door: keep the watch armed, and re-check when
     *  the last check is older than ~5 minutes (or never ran). */
    fun onAppOpen(ctx: Context) {
        seedBakedPairing(ctx)
        NovaAdbUi.reconnectAsync(ctx)
        NovaOpenCodeLink.seedBakedOpenCode(ctx)
        armWatch(ctx)
        try {
            var lastMs = 0L
            if (NovaStore.isLoaded()) {
                lastMs = NovaStore.settings().optLong("linkLastCheckMs", 0L)
            }
            if (lastMs == 0L || System.currentTimeMillis() - lastMs > OPEN_RECHECK_AFTER_MS) {
                checkNow(ctx)
            }
        } catch (e: Exception) {
            try { checkNow(ctx) } catch (ignored: Exception) { }
        }
    }
}
