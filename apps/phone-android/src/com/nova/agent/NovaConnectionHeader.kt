package com.nova.agent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.Gravity
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal class NovaConnectionHeader(ctx: Context, ink: Int) : TextView(ctx) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var computer = false
    private var wireless = false
    private var generation = 0
    private var running = false
    private var probeExecutor: ExecutorService? = null
    private var probeTask: Future<*>? = null
    private val poll = Runnable { probe() }
    private val expired = Runnable { display(false, false) }

    init {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        setTextColor(ink)
        textSize = 11f
        includeFontPadding = false
        contentDescription = "Checking connections"
    }

    private fun display(pc: Boolean, adb: Boolean) {
        computer = pc
        wireless = adb
        contentDescription = when {
            pc && adb -> "Computer MCP and wireless debugging connected"
            pc -> "Computer MCP connected"
            adb -> "Wireless debugging connected"
            else -> "Connections disconnected"
        }
        invalidate()
    }

    override fun onVisibilityAggregated(visible: Boolean) {
        super.onVisibilityAggregated(visible)
        if (visible == running) return
        running = visible
        generation++
        removeCallbacks(poll)
        removeCallbacks(expired)
        if (!visible) {
            probeTask?.cancel(true)
            probeTask = null
            probeExecutor?.shutdownNow()
            probeExecutor = null
        }
        computer = false
        wireless = false
        contentDescription = if (visible) "Checking connections" else "Connections disconnected"
        invalidate()
        if (visible) post(poll)
    }

    private fun probe() {
        if (!running) return
        val ticket = generation
        val server = NovaMcp.findServer(NovaMcp.loadServers(), NovaMcp.SISTER_SERVER)
        postDelayed(expired, 8000)
        val executor = probeExecutor ?: Executors.newSingleThreadExecutor { work ->
            Thread(work, "NovaConnectionStatus").apply { isDaemon = true }
        }.also { probeExecutor = it }
        probeTask = executor.submit {
            val result = runCatching {
                requireNotNull(server)
                val ips = JSONArray()
                runCatching {
                    for (network in NetworkInterface.getNetworkInterfaces()) {
                        for (ip in network.inetAddresses) {
                            if (ip is Inet4Address && !ip.isLoopbackAddress) ips.put(ip.hostAddress)
                        }
                    }
                }
                val id = SystemClock.elapsedRealtime()
                val body = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "ping")
                    .put("params", JSONObject().put("_meta", JSONObject().put("novaPhoneIPv4", ips)))
                val (code, raw) = ConnectorHttp.request("POST", server.url, body.toString(),
                    server.token, mapOf("Accept" to "application/json, text/event-stream"), 3500)
                val msg = NovaMcp.rpcMessageFromBody(raw)
                if (code in 200..299 && msg?.optLong("id") == id && !msg.has("error"))
                    msg.optJSONObject("result") else null
            }.getOrNull()
            post {
                if (ticket == generation && running) {
                    probeTask = null
                    removeCallbacks(expired)
                    display(result != null, result?.optBoolean("wireless") == true)
                    postDelayed(poll, 3000)
                }
            }
        }
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (!computer && !wireless) return
        val animate = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled()
        val phase = if (animate) SystemClock.uptimeMillis() % 1800 / 1800f else .5f
        val d = resources.displayMetrics.density
        pen.alpha = 255
        c.save()
        c.translate(width / 2f, height - 48*d)
        c.scale(d,d)
        pen.strokeCap = Paint.Cap.ROUND
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 1.7f
        val gold = 0xffdfac4d.toInt()
        val green = 0xff19c878.toInt()
        if (computer) {
            c.save()
            c.translate(-55f,0f)
            pen.color = gold
            c.drawRoundRect(-16f,-14f,16f,9f,4f,4f,pen)
            c.drawLine(0f,9f,0f,13f,pen)
            c.drawLine(-7f,13f,7f,13f,pen)
            c.drawLine(-9f,-6f,9f,-6f,pen)
            c.drawRoundRect(-8f,0f,-1f,5f,2.5f,2.5f,pen)
            c.drawRoundRect(1f,0f,8f,5f,2.5f,2.5f,pen)
            c.drawLine(-3f,2.5f,3f,2.5f,pen)
            pen.color = green
            pen.style = Paint.Style.FILL
            for (i in -1..1) c.drawCircle(i*9f,-6f,2f + .65f*kotlin.math.sin(6.283f*phase-i*2f),pen)
            c.drawCircle(18f*phase-9f,-6f,1.3f,pen)
            c.restore()
        }
        if (wireless) {
            c.translate(55f,0f)
            pen.style = Paint.Style.STROKE
            pen.color = gold
            c.drawRoundRect(-15f,-14f,-1f,14f,3f,3f,pen)
            c.drawLine(-10f,10f,-6f,10f,pen)
            c.drawLine(-10f,-11f,-6f,-11f,pen)
            c.drawOval(9f,5f,15f,12f,pen)
            for (y in 6..10 step 4) c.drawLine(7f,y.toFloat(),17f,y.toFloat(),pen)
            for (r in 5..13 step 4) {
                pen.color = green
                if (animate) pen.alpha = (165+90*kotlin.math.sin(phase*6.283f-r*.46f)).toInt()
                c.drawArc(1f-r,-2f-r,1f+r,-2f+r,-64f,74f,false,pen)
            }
        }
        c.restore()
        if (animate) postInvalidateDelayed(40)
    }
}

