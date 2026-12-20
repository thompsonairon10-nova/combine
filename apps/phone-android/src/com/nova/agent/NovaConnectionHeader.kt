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
import android.widget.LinearLayout

internal class NovaConnectionHeader(ctx: Context, ink: Int) : LinearLayout(ctx) {
    init {
        gravity = Gravity.CENTER
        for (adb in listOf(false, true)) {
            addView(Indicator(ctx, ink, adb), LayoutParams(NovaUi.dp(ctx, 108), LayoutParams.MATCH_PARENT))
        }
    }

    private class Indicator(ctx: Context, ink: Int, private val adb: Boolean) : TextView(ctx) {
        private val label = if (adb) "ADB" else "MCP"
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        private var status = 0
        private var epoch = 0
        private var active = false
        private var task: Thread? = null
        private val poll = Runnable { probe(false) }
        private val expired = Runnable {
            epoch++
            task?.interrupt()
            task = null
            show(-1)
            if (active) postDelayed(poll, 15000L)
        }

        init {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(0, 0, NovaUi.dp(ctx, 12), 0)
            setTextColor(ink)
            textSize = 12f
            text = label
            show(0)
            setOnClickListener { probe(true) }
            if (adb) {
                setOnLongClickListener { recoveryOptions(); true }
                if (android.os.Build.VERSION.SDK_INT >= 26) tooltipText = "Hold for ADB recovery"
            }
        }

        private fun recoveryOptions() {
            val enabled = NovaAdbUi.repairEnabled(context)
            android.app.AlertDialog.Builder(context)
                .setTitle("ADB recovery")
                .setMessage("If ADB has stopped, open Developer options and enable Wireless debugging. Nova retries when you return.\n\nOptional port repair restarts ADB through an already authorized local connection if port 5555 is closed. This interrupts debugging and can expose port 5555 to other devices on the network. Use only on trusted networks. Disabling repair stops future attempts and leaves the current listener unchanged.")
                .setPositiveButton("Developer options") { _, _ ->
                    try {
                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                    } catch (_: Exception) {
                        android.widget.Toast.makeText(context, "Open Settings → Developer options", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                .setNeutralButton(if (enabled) "Disable port repair" else "Enable port repair") { _, _ ->
                    NovaAdbUi.setRepairEnabled(context.applicationContext, !enabled)
                }
                .setNegativeButton("Cancel", null).show()
        }

        private fun show(state: Int) {
            status = state
            val description = when (state) {
                1 -> "connected"
                0 -> "checking"
                -2 -> "multiple phone endpoints"
                else -> "disconnected"
            }
            contentDescription = "$label $description. Tap to retry"
            invalidate()
        }

        override fun onVisibilityAggregated(visible: Boolean) {
            super.onVisibilityAggregated(visible)
            if (visible == active) return
            active = visible
            epoch++
            removeCallbacks(poll)
            removeCallbacks(expired)
            task?.interrupt()
            task = null
            if (active) {
                show(0)
                if (adb) NovaAdbUi.reconnectAsync(context.applicationContext, true)
                post(poll)
            }
        }

        private fun probe(retry: Boolean) {
            if (!active || task != null) return
            removeCallbacks(poll)
            if (retry) show(0)
            val ticket = epoch
            val app = context.applicationContext
            postDelayed(expired, 17000)
            task = kotlin.concurrent.thread(start = false, isDaemon = true, name = "Nova-$label") {
                val state = try {
                    if (adb) NovaAdbUi.headerState(app, retry)
                    else if (ping()) 1 else -1
                } catch (_: Exception) { -1 }
                post {
                    if (active && epoch == ticket) {
                        task = null
                        removeCallbacks(expired)
                        show(state)
                        if (adb && retry && state == -1) recoveryOptions()
                        else if (retry) android.widget.Toast.makeText(context,
                            contentDescription.toString().substringBefore(". Tap"), android.widget.Toast.LENGTH_SHORT).show()
                        postDelayed(poll, if (adb) 15000L else 5000L)
                    }
                }
            }
            task?.start()
        }

        private fun ping(): Boolean {
            val server = NovaMcp.findServer(NovaMcp.loadServers(), NovaMcp.SISTER_SERVER)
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
            return if (code in 200..299 && msg?.optLong("id") == id && !msg.has("error"))
                msg.optJSONObject("result") != null else false
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val d = resources.displayMetrics.density
            c.save()
            c.translate(26f*d, height/2f)
            c.scale(d*.88f,d*.88f)
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 1.9f
            pen.strokeCap = Paint.Cap.ROUND
            pen.color = 0xffffcf74.toInt()
            if (adb) {
                c.drawRoundRect(-17f,-15f,-4f,15f,3f,3f,pen)
                c.drawLine(-13f,-12f,-9f,-12f,pen)
                c.drawLine(-16f,11f,-5f,11f,pen)
                for (r in 4..12 step 4) c.drawArc(-3f-r,-3f-r,-3f+r,-3f+r,-64f,75f,false,pen)
                c.drawOval(10f,2f,17f,11f,pen)
                for (y in 4..9 step 4) c.drawLine(8f,y.toFloat(),19f,y.toFloat(),pen)
                c.drawLine(-4f,9f,2f,9f,pen)
                c.drawLine(2f,9f,10f,7f,pen)
            } else {
                c.drawRoundRect(-16f,-13f,16f,8f,4f,4f,pen)
                c.drawLine(0f,8f,0f,13f,pen)
                c.drawLine(-7f,13f,7f,13f,pen)
                for (x in listOf(-9f,1f)) c.drawRoundRect(x,-6f,x+8f,0f,3f,3f,pen)
                c.drawLine(-4f,-3f,4f,-3f,pen)
            }
            pen.style = Paint.Style.FILL
            pen.color = when(status) { 1 -> 0xff19c878.toInt(); 0 -> 0xffffcb38.toInt(); else -> 0xffff5252.toInt() }
            c.drawCircle(if (adb) 2f else 15f,9f,4f,pen)
            c.restore()
        }
    }
}
