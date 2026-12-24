package com.nova.agent

import java.io.ByteArrayInputStream
import java.io.File
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Host-side protocol checks for the live websocket transport. */
object LiveWssFixture {
    private var checks = 0
    private var failures = 0

    private fun check(name: String, ok: Boolean, detail: String = "") {
        checks++
        if (ok) println("PASS $name") else {
            failures++
            println("FAIL $name $detail")
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val root = File(args[0])
        val url = NovaLiveWss.parseUrl("wss://voice.example:8443/v1/path?agent=abc")
        check("url.host-port-path-query", url?.host == "voice.example" && url.port == 8443 && url.path == "/v1/path?agent=abc")

        for (size in listOf(0, 5, 126, 65536)) {
            val payload = ByteArray(size) { (it * 17).toByte() }
            val encoded = NovaLiveWss.encodeFrame(0x2, payload, byteArrayOf(1, 2, 3, 4))
            check("frame.roundtrip-$size", NovaLiveWss.decodeFrame(ByteArrayInputStream(encoded))?.payload?.contentEquals(payload) == true)
            check("frame.masked-$size", encoded.size >= 2 && (encoded[1].toInt() and 0x80) != 0)
        }

        // Exercise the HTTP upgrade and first client frame against a local
        // server. A TLS trust fixture would require an external cert; the
        // framing/upgrade contract is otherwise identical over ws://.
        val server = ServerSocket(0)
        var request = ""
        var clientPayload: NovaLiveWss.Frame? = null
        var closePayload: NovaLiveWss.Frame? = null
        var serverFailure: Throwable? = null
        val worker = thread(isDaemon = true) {
            try {
                server.accept().use { socket ->
                    socket.soTimeout = 3000
                    val input = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                    val lines = ArrayList<String>()
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                        lines.add(line)
                    }
                    request = lines.joinToString("\n")
                    val key = lines.firstOrNull { it.startsWith("Sec-WebSocket-Key:", true) }
                        ?.substringAfter(':')?.trim() ?: error("missing websocket key")
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
                    )
                    val out = socket.getOutputStream()
                    out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\nSec-WebSocket-Protocol: convai\r\n\r\n").toByteArray(StandardCharsets.US_ASCII))
                    out.flush()
                    clientPayload = NovaLiveWss.decodeFrame(socket.getInputStream())
                    closePayload = NovaLiveWss.decodeFrame(socket.getInputStream())
                }
            } catch (e: Throwable) { serverFailure = e }
        }
        val client = NovaLiveWss.Client("ws://127.0.0.1:${server.localPort}/convai?agent_id=x", "convai")
        var connected = false
        try {
            client.connect(3000)
            connected = client.sendText("first-frame")
        } catch (_: Exception) { }
        client.close()
        worker.join(4000)
        server.close()
        check("upgrade.convai-subprotocol", request.contains("Sec-WebSocket-Protocol: convai"))
        check("upgrade.first-client-frame-masked", clientPayload != null && clientPayload!!.opcode == 0x1 && String(clientPayload!!.payload, StandardCharsets.UTF_8) == "first-frame", "frame=$clientPayload server=$serverFailure")
        check("upgrade.close-frame-sent", closePayload?.opcode == 0x8, "frame=$closePayload server=$serverFailure")
        check("upgrade.connect-and-send", connected && serverFailure == null, "connected=$connected server=$serverFailure")

        val badServer = ServerSocket(0)
        val badWorker = thread(isDaemon = true) {
            try {
                badServer.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                    while (input.readLine()?.isNotEmpty() == true) { }
                    socket.getOutputStream().write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: wrong\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                    socket.getOutputStream().flush()
                }
            } catch (_: Exception) { }
        }
        var rejectedBadAccept = false
        try {
            NovaLiveWss.Client("ws://127.0.0.1:${badServer.localPort}/", "convai").connect(3000)
        } catch (_: Exception) { rejectedBadAccept = true }
        badWorker.join(4000)
        badServer.close()
        check("upgrade.bad-accept-rejected", rejectedBadAccept)

        println("LiveWssFixture: $checks checks, $failures failures")
        if (failures > 0) exitProcess(1)
    }
}
