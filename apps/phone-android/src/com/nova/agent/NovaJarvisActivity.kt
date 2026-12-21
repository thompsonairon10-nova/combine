package com.nova.agent

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaJarvisActivity — the dedicated full-screen JARVIS interface.
 * It hosts the actual MIT-licensed God's Eye View engine (served by the
 * managed engine on the Mac through the existing Nova-Powers connection
 * and JARVIS session) in an embed-mode WebView, with a native HUD for
 * layers, visual modes (clearly labelled simulated), cockpit, briefing,
 * voice commands and settings. No action cards.
 */
class NovaJarvisActivity : Activity() {

    companion object {
        private const val REQ_MIC = 9401
        private val BG = Color.parseColor("#05070A")
        private val INK = Color.parseColor("#D7E6EE")
        private val CYAN = Color.parseColor("#56D6FF")
        private val AMBER = Color.parseColor("#FFB347")
        private val MUTED = Color.parseColor("#8AA0AD")
        private val PANEL = Color.parseColor("#CC0A1016")
        private val BTN_BG = Color.parseColor("#12202B")
        private val BTN_ON = Color.parseColor("#1B465A")
        private val ATTRIBUTION = "Live feeds: USGS · NOAA · adsb.lol · Open-Meteo · BBC · CelesTrak · God's Eye View (MIT)"
    }

    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var statusTv: TextView
    private lateinit var modeTv: TextView
    private lateinit var voiceTv: TextView
    private lateinit var briefTv: TextView
    private lateinit var micBtn: TextView
    private lateinit var voiceInfoTv: TextView
    private lateinit var offlineBox: LinearLayout
    private lateinit var offlineTv: TextView
    private val layerBtns = LinkedHashMap<String, TextView>()
    private val modeBtns = LinkedHashMap<String, TextView>()
    private lateinit var satBtn: TextView
    private lateinit var cockpitBtn: TextView

    private data class State(
        var lat: Double = 20.0,
        var lon: Double = 0.0,
        var altitudeM: Double = 15_000_000.0,
        var headingDeg: Double = 0.0,
        var pitchDeg: Double = -90.0,
        val layers: LinkedHashSet<String> = LinkedHashSet(),
        var style: String = "normal",
        var map: String = "esri-imagery",
        var followKind: String = "",
        var followId: String = "",
        var cockpit: Boolean = false
    )

    private var state = State()
    private var pageReady = false
    private var webLoaded = false
    private var viewSeq = 0
    private var lastCommandSeq = 0L
    private var spoolPrimed = false
    private var listening = false
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        root.setBackgroundColor(BG)

        web = WebView(this)
        web.setBackgroundColor(BG)
        try {
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.settings.mediaPlaybackRequiresUserGesture = false
            web.settings.cacheMode = WebSettings.LOAD_DEFAULT
            web.settings.builtInZoomControls = true
            web.settings.displayZoomControls = false
            web.settings.setSupportZoom(true)
        } catch (e: Exception) { }
        try { WebView.setWebContentsDebuggingEnabled(false) } catch (e: Exception) { }
        web.addJavascriptInterface(Bridge(), "NovaJarvisBridge")
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                webLoaded = true
                webLoadedAt = System.currentTimeMillis()
                injectReadyProbe()
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    showOffline(true, "God's Eye View failed to load: ${error?.description ?: "network error"}")
                }
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                if (request?.isForMainFrame == true) {
                    val code = errorResponse?.statusCode ?: 0
                    if (code >= 400) showOffline(true, "God's Eye View answered HTTP $code — the engine may still be starting or offline.")
                }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
        }
        try { web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false) } catch (e: Exception) { }
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        buildHud()
        buildOfflineOverlay()
        setContentView(root)

        prepareEngine()
        refreshHud()
        refreshVoiceInfo()
    }

    // ---------- HUD ----------

    private fun hudText(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.setTextColor(color)
        tv.typeface = Typeface.create("monospace", if (bold) Typeface.BOLD else Typeface.NORMAL)
        tv.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 5), NovaUi.dp(this, 8), NovaUi.dp(this, 5))
        return tv
    }

    private fun hudButton(text: String, color: Int = INK, onClick: () -> Unit): TextView {
        val tv = hudText(text, 12f, color, bold = true)
        tv.setBackgroundColor(BTN_BG)
        tv.isClickable = true
        tv.setOnClickListener { onClick() }
        return tv
    }

    private fun buildHud() {
        val top = LinearLayout(this)
        top.orientation = LinearLayout.VERTICAL
        top.setBackgroundColor(PANEL)
        top.setPadding(NovaUi.dp(this, 6), NovaUi.dp(this, 6), NovaUi.dp(this, 6), NovaUi.dp(this, 4))

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val title = hudText("JARVIS // GOD'S EYE VIEW", 13.5f, CYAN, bold = true)
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        micBtn = hudButton("🎙", CYAN) { toggleMic() }
        head.addView(micBtn, marginLp(4))
        head.addView(hudButton("BRIEF", INK) { requestBrief() }, marginLp(4))
        head.addView(hudButton("⚙", INK) { openSettingsDialog() }, marginLp(4))
        head.addView(hudButton("✕", INK) { finish() }, marginLp(4))
        top.addView(head)

        statusTv = hudText("ENGINE: connecting…", 11.5f, MUTED)
        top.addView(statusTv)
        modeTv = hudText("", 11.5f, AMBER, bold = true)
        modeTv.visibility = View.GONE
        top.addView(modeTv)

        val layerScroll = HorizontalScrollView(this)
        layerScroll.isHorizontalScrollBarEnabled = false
        val layerRow = LinearLayout(this)
        layerRow.orientation = LinearLayout.HORIZONTAL
        layerScroll.addView(layerRow)
        for (lb in NovaJarvis.LAYER_BUTTONS) {
            val b = hudButton(lb.label, INK) { toggleLayer(lb.id) }
            layerBtns[lb.id] = b
            layerRow.addView(b, marginLp(4))
        }
        top.addView(layerScroll)

        val modeScroll = HorizontalScrollView(this)
        modeScroll.isHorizontalScrollBarEnabled = false
        val modeRow = LinearLayout(this)
        modeRow.orientation = LinearLayout.HORIZONTAL
        modeScroll.addView(modeRow)
        for ((label, style) in listOf("NORMAL" to "normal", "NVG" to "surveillance", "THERMAL" to "thermal", "NOIR" to "noir")) {
            val b = hudButton(label, INK) { setStyle(style) }
            modeBtns[style] = b
            modeRow.addView(b, marginLp(4))
        }
        satBtn = hudButton("SAT IMAGERY", INK) { toggleImagery() }
        modeRow.addView(satBtn, marginLp(6))
        cockpitBtn = hudButton("COCKPIT", INK) { toggleCockpit() }
        modeRow.addView(cockpitBtn, marginLp(6))
        modeRow.addView(hudButton("ZOOM +", INK) { zoom(0.5) }, marginLp(4))
        modeRow.addView(hudButton("ZOOM −", INK) { zoom(2.0) }, marginLp(4))
        modeRow.addView(hudButton("RESET", INK) { resetGlobe() }, marginLp(4))
        top.addView(modeScroll)

        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP
        })

        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.setBackgroundColor(PANEL)
        bottom.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 4), NovaUi.dp(this, 8), NovaUi.dp(this, 8))
        briefTv = hudText("", 12f, INK)
        briefTv.visibility = View.GONE
        briefTv.maxLines = 8
        bottom.addView(briefTv)
        voiceTv = hudText("Tap 🎙 and speak, or type a command with Nova. Try: “take me to Tokyo and show flights”.", 12f, INK)
        bottom.addView(voiceTv)
        voiceInfoTv = hudText("", 10.5f, MUTED)
        bottom.addView(voiceInfoTv)
        val attr = hudText(ATTRIBUTION, 9.5f, MUTED)
        bottom.addView(attr)
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
        })
    }

    private fun marginLp(leftDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = NovaUi.dp(this@NovaJarvisActivity, leftDp)
        }

    private fun buildOfflineOverlay() {
        offlineBox = LinearLayout(this)
        offlineBox.orientation = LinearLayout.VERTICAL
        offlineBox.gravity = Gravity.CENTER
        offlineBox.setBackgroundColor(Color.parseColor("#E605070A"))
        offlineBox.setPadding(NovaUi.dp(this, 24), NovaUi.dp(this, 24), NovaUi.dp(this, 24), NovaUi.dp(this, 24))
        offlineTv = hudText("", 13.5f, INK)
        offlineTv.gravity = Gravity.CENTER
        offlineBox.addView(offlineTv)
        val retry = hudButton("RETRY ENGINE", CYAN) { prepareEngine() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(this, 14)
        offlineBox.addView(retry, lp)
        offlineBox.visibility = View.GONE
        root.addView(offlineBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun showOffline(show: Boolean, message: String) {
        offlineBox.visibility = if (show) View.VISIBLE else View.GONE
        if (show) offlineTv.text = message + "\n\nJARVIS needs the managed God's Eye View engine on your Mac through the existing Nova-Powers connection."
    }

    private fun setStatus(text: String, color: Int) {
        statusTv.text = text
        statusTv.setTextColor(color)
    }

    private fun refreshVoiceInfo() {
        voiceInfoTv.text = "JARVIS voice: ${NovaJarvisVoice.voiceName(NovaJarvisVoice.voiceId())} · simulated visual modes are labelled"
    }

    private fun openSettingsDialog() {
        NovaJarvisSettings.openVoiceDialog(this) { refreshVoiceInfo() }
    }

    // ---------- engine lifecycle + WebView ----------

    private fun prepareEngine() {
        setStatus("ENGINE: connecting…", CYAN)
        showOffline(false, "")
        Thread {
            val sess = NovaJarvis.ensureSession(force = true)
            if (!sess.ok) {
                runOnUiThread {
                    setStatus("ENGINE: OFFLINE — ${sess.error.ifEmpty { "Nova-Powers unreachable" }}", AMBER)
                    showOffline(true, "Cannot reach Nova-Powers: ${sess.error.ifEmpty { "unreachable" }}")
                }
                return@Thread
            }
            val st = NovaJarvis.engine("status")
            val healthy = engineHealthy(st.json)
            var failReason = st.error
            if (!healthy) {
                runOnUiThread { setStatus("ENGINE: starting God's Eye View…", CYAN) }
                val started = NovaJarvis.engine("start", timeoutMs = 90_000)
                failReason = started.error
                val check = NovaJarvis.engine("status")
                if (!engineHealthy(check.json)) {
                    val err = failReason.ifEmpty { started.json?.optString("error", "") ?: "engine did not become healthy" }
                    runOnUiThread {
                        setStatus("ENGINE: OFFLINE — $err", AMBER)
                        showOffline(true, "God's Eye View engine could not start: $err")
                    }
                    return@Thread
                }
            }
            val fresh = NovaJarvis.ensureSession(force = true)
            if (!fresh.ok) { runOnUiThread { showOffline(true, "Session failed: ${fresh.error}") }; return@Thread }
            runOnUiThread { loadEnginePage(fresh) }
        }.start()
    }

    private fun engineHealthy(json: JSONObject?): Boolean {
        if (json == null) return false
        val eng = json.optJSONObject("engine")
        if (eng != null) {
            if (eng.has("healthy")) return eng.optBoolean("healthy", false)
            if (eng.has("ok")) return eng.optBoolean("ok", false)
        }
        return json.optBoolean("healthy", json.optBoolean("ok", false))
    }

    private fun loadEnginePage(session: NovaJarvis.Result) {
        val s = session.json?.optString("session", "") ?: ""
        if (s.isEmpty()) { showOffline(true, "JARVIS session was not issued."); return }
        pageReady = false
        webLoaded = false
        spoolPrimed = false
        lastCommandSeq = 0L
        offlineBox.visibility = View.GONE
        setStatus("ENGINE: loading God's Eye View…", CYAN)
        web.loadUrl(NovaJarvis.pageUrl(s, embed = true))
    }

    private fun injectReadyProbe() {
        val js = "(function(){try{if(document.body.classList.contains('ui-embed')&&document.querySelector('canvas')){NovaJarvisBridge.pageReady();return;}}catch(e){} setTimeout(function(){try{if(document.body.classList.contains('ui-embed')&&document.querySelector('canvas')){NovaJarvisBridge.pageReady();}else{NovaJarvisBridge.pageNotReady();}}catch(e){}},500);})()"
        try { web.evaluateJavascript(js, null) } catch (e: Exception) { }
    }

    inner class Bridge {
        @JavascriptInterface
        fun pageReady() { handler.post { onEnginePageReady() } }

        @JavascriptInterface
        fun pageNotReady() {
            handler.post {
                if (!pageReady && webLoaded && !isFinishing) {
                    if (System.currentTimeMillis() - webLoadedAt < 60_000L) injectReadyProbe()
                    else showOffline(true, "God's Eye View did not finish loading.")
                }
            }
        }
    }

    private var webLoadedAt = 0L

    private fun onEnginePageReady() {
        if (pageReady) return
        pageReady = true
        offlineBox.visibility = View.GONE
        setStatus("ENGINE: LIVE — God's Eye View", CYAN)
        if (state.layers.isEmpty()) {
            state.layers.add("flights")
            state.layers.add("satellites")
        }
        refreshHud()
        sendView()
        primeSpool()
        startPolling()
    }

    // ---------- view control ----------

    private fun sendView() {
        if (!pageReady) return
        val view = JSONObject()
        view.put("camera", JSONObject()
            .put("lat", state.lat).put("lon", state.lon)
            .put("altitude_m", state.altitudeM)
            .put("heading_deg", state.headingDeg)
            .put("pitch_deg", state.pitchDeg))
        val arr = JSONArray()
        for (l in state.layers) arr.put(l)
        view.put("layers", arr)
        view.put("style", state.style)
        view.put("map", state.map)
        if (state.followId.isNotEmpty()) {
            val f = JSONObject().put("kind", state.followKind).put("id", state.followId)
            if (state.cockpit) f.put("cockpit", true)
            view.put("follow", f)
        }
        val msg = JSONObject().put("type", "gev:view").put("id", "nova-" + (++viewSeq)).put("view", view)
        val js = "(function(){try{window.postMessage(" + msg.toString() + ",'*');}catch(e){}})()"
        try { web.evaluateJavascript(js, null) } catch (e: Exception) { }
        updateModeBadge()
        refreshHud()
    }

    private fun updateModeBadge() {
        val label = when (state.style) {
            "surveillance" -> "SIMULATION: NIGHT VISION (NVG) — visual filter only"
            "thermal" -> "SIMULATION: THERMAL (FLIR) — visual filter only"
            "noir" -> "SIMULATION: NOIR — visual filter only"
            "retro" -> "SIMULATION: RETRO CRT — visual filter only"
            "anime" -> "SIMULATION: STYLISED — visual filter only"
            else -> ""
        }
        modeTv.text = label
        modeTv.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun refreshHud() {
        for ((id, btn) in layerBtns) {
            val ids = NovaJarvis.layerIdsFor(id)
            val on = ids.any { state.layers.contains(it) }
            btn.setTextColor(if (on) CYAN else INK)
            btn.setBackgroundColor(if (on) BTN_ON else BTN_BG)
        }
        for ((style, btn) in modeBtns) {
            val on = state.style == style
            btn.setTextColor(if (on) CYAN else INK)
            btn.setBackgroundColor(if (on) BTN_ON else BTN_BG)
        }
        satBtn.setTextColor(if (state.map == "esri-imagery") CYAN else INK)
        satBtn.setBackgroundColor(if (state.map == "esri-imagery") BTN_ON else BTN_BG)
        val cockpitOn = state.cockpit && state.followId.isNotEmpty()
        cockpitBtn.text = if (cockpitOn) "COCKPIT ON" else "COCKPIT"
        cockpitBtn.setTextColor(if (cockpitOn) CYAN else INK)
        cockpitBtn.setBackgroundColor(if (cockpitOn) BTN_ON else BTN_BG)
        updateMicButton()
        updateModeBadge()
    }

    private fun toggleLayer(id: String) {
        val ids = NovaJarvis.layerIdsFor(id)
        val anyOn = ids.any { state.layers.contains(it) }
        if (anyOn) state.layers.removeAll(ids.toSet()) else state.layers.addAll(ids)
        sendView()
        voiceTv.text = if (anyOn) "Layers off: ${ids.joinToString(", ")}" else "Layers on: ${ids.joinToString(", ")}"
    }

    private fun setStyle(style: String) {
        state.style = style
        sendView()
        voiceTv.text = when (style) {
            "surveillance" -> "Night vision on — simulated NVG visual filter."
            "thermal" -> "Thermal on — simulated FLIR visual filter."
            "noir" -> "Noir on — simulated monochrome visual filter."
            else -> "Normal vision restored."
        }
    }

    private fun toggleImagery() {
        state.map = if (state.map == "esri-imagery") "photoreal" else "esri-imagery"
        sendView()
        voiceTv.text = if (state.map == "esri-imagery") "Satellite imagery on (Esri World Imagery, keyless)." else "Photoreal 3D map requested — needs the engine's Google key; the engine falls back honestly if absent."
    }

    private fun zoom(factor: Double) {
        state.altitudeM = (state.altitudeM * factor).coerceIn(2_000.0, 15_000_000.0)
        sendView()
        voiceTv.text = "Altitude ${Math.round(state.altitudeM / 1000)} km"
    }

    private fun resetGlobe() {
        state.lat = 20.0
        state.lon = 0.0
        state.altitudeM = 15_000_000.0
        state.headingDeg = 0.0
        state.pitchDeg = -90.0
        state.layers.clear()
        state.followKind = ""
        state.followId = ""
        state.cockpit = false
        sendView()
        voiceTv.text = "Reset to the whole Earth."
    }

    private fun toggleCockpit() {
        if (state.followId.isNotEmpty() && state.followKind != "satellite") {
            state.cockpit = !state.cockpit
            sendView()
            voiceTv.text = if (state.cockpit) "Cockpit view ON — simulated cockpit following ${state.followId}." else "Left the cockpit; still following ${state.followId}."
            return
        }
        setStatus("ENGINE: live", CYAN)
        voiceTv.text = "Finding a live aircraft for cockpit view…"
        Thread {
            var pickedHex = ""
            var pickedFlight = ""
            // Try the camera centre first, then a busy airspace fallback.
            val probes = listOf(
                state.lat to state.lon,
                40.7128 to -74.006,
                51.5074 to -0.1278
            )
            for ((plat, plon) in probes) {
                val extra = JSONObject().put("lat", plat).put("lon", plon).put("radiusNm", 200)
                val r = NovaJarvis.tool("flights", extra, 25_000)
                val j = r.json
                val items = j?.optJSONArray("items")
                if (j != null && j.optBoolean("ok", false) && items != null) {
                    for (i in 0 until items.length()) {
                        val a = items.optJSONObject(i) ?: continue
                        val hex = a.optString("hex", "").trim()
                        if (hex.isNotEmpty() && Regex("[0-9A-Za-z~_-]{1,16}").matches(hex)) {
                            pickedHex = hex.lowercase()
                            pickedFlight = a.optString("flight", "").trim()
                            break
                        }
                    }
                }
                if (pickedHex.isNotEmpty()) break
            }
            runOnUiThread {
                if (pickedHex.isEmpty()) {
                    voiceTv.text = "No live aircraft found nearby — fly closer to a city or turn on the Flights layer and pick one, then tap COCKPIT."
                } else {
                    state.followKind = "aircraft"
                    state.followId = pickedHex
                    state.cockpit = true
                    state.layers.add("flights")
                    state.layers.add("military")
                    sendView()
                    voiceTv.text = "Cockpit view ON — simulated cockpit following ${if (pickedFlight.isNotEmpty()) pickedFlight else pickedHex}."
                }
            }
        }.start()
    }

    private fun applyContext(ctx: JSONObject) {
        if (ctx.has("lat")) state.lat = ctx.optDouble("lat", state.lat)
        if (ctx.has("lon")) state.lon = ctx.optDouble("lon", state.lon)
        if (ctx.has("altitude_m")) state.altitudeM = ctx.optDouble("altitude_m", state.altitudeM)
        if (ctx.has("heading_deg")) state.headingDeg = ctx.optDouble("heading_deg", state.headingDeg)
        if (ctx.has("pitch_deg")) state.pitchDeg = ctx.optDouble("pitch_deg", state.pitchDeg)
        val layers = ctx.optJSONArray("layers")
        if (layers != null) {
            state.layers.clear()
            for (i in 0 until layers.length()) {
                val l = layers.optString(i, "")
                if (l.isNotEmpty()) state.layers.add(l)
            }
        }
        val style = ctx.optString("style", "")
        if (style.isNotEmpty()) state.style = style
        val map = ctx.optString("map", "")
        if (map.isNotEmpty()) state.map = map
        if (ctx.has("follow")) {
            val f = ctx.optJSONObject("follow")
            if (f == null) {
                state.followKind = ""
                state.followId = ""
                state.cockpit = false
            } else {
                state.followKind = f.optString("kind", "")
                state.followId = f.optString("id", "")
                state.cockpit = f.optBoolean("cockpit", false)
            }
        }
    }

    private fun applyParsed(j: JSONObject, speakIt: Boolean = true) {
        val ctx = j.optJSONObject("context")
        if (ctx != null) applyContext(ctx)
        val view = j.optJSONObject("view")
        if (view != null && ctx == null) {
            view.optJSONObject("camera")?.let { applyContext(it) }
            val l = view.optJSONArray("layers")
            if (l != null) {
                state.layers.clear()
                for (i in 0 until l.length()) l.optString(i, "").takeIf { it.isNotEmpty() }?.let { state.layers.add(it) }
            }
            view.optString("style", "").takeIf { it.isNotEmpty() }?.let { state.style = it }
            view.optString("map", "").takeIf { it.isNotEmpty() }?.let { state.map = it }
            if (view.has("follow")) {
                val f = view.optJSONObject("follow")
                if (f == null) { state.followKind = ""; state.followId = ""; state.cockpit = false }
                else {
                    state.followKind = f.optString("kind", "")
                    state.followId = f.optString("id", "")
                    state.cockpit = f.optBoolean("cockpit", false)
                }
            }
        }
        if (view != null) sendView()
        val briefing = j.optJSONObject("briefing")
        var speech = ""
        if (briefing != null) {
            val lines = briefing.optJSONArray("lines")
            val text = if (lines != null) (0 until lines.length()).joinToString("\n") { lines.optString(it) } else ""
            briefTv.text = "LIVE INTELLIGENCE BRIEF\n$text"
            briefTv.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            speech = briefing.optString("speech", "")
            if (speech.isEmpty()) speech = j.optString("say", "")
        } else {
            speech = j.optString("say", "")
        }
        if (speech.isNotEmpty()) {
            if (briefing == null) voiceTv.text = "JARVIS: $speech"
            if (speakIt) speakJarvis(speech)
        }
        val engErr = j.optString("engineError", "")
        if (engErr.isNotEmpty()) {
            setStatus("ENGINE: note — $engErr", AMBER)
        }
        refreshHud()
        refreshVoiceInfo()
    }

    private fun contextJson(): JSONObject {
        val o = JSONObject()
            .put("lat", state.lat).put("lon", state.lon)
            .put("altitude_m", state.altitudeM)
            .put("heading_deg", state.headingDeg)
            .put("pitch_deg", state.pitchDeg)
        val arr = JSONArray(); for (l in state.layers) arr.put(l)
        o.put("layers", arr)
        o.put("style", state.style)
        o.put("map", state.map)
        if (state.followId.isNotEmpty()) {
            val f = JSONObject().put("kind", state.followKind).put("id", state.followId)
            if (state.cockpit) f.put("cockpit", true)
            o.put("follow", f)
        }
        return o
    }

    // ---------- command spool polling (Nova / assistant commands) ----------

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || !pageReady) return
            Thread {
                val r = NovaJarvis.pollCommands(lastCommandSeq)
                if (r.ok && r.json != null) {
                    val seq = r.json.optLong("seq", lastCommandSeq)
                    val arr = r.json.optJSONArray("commands")
                    if (arr != null && arr.length() > 0) {
                        val list = ArrayList<JSONObject>()
                        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
                        runOnUiThread {
                            if (!spoolPrimed) {
                                spoolPrimed = true
                            } else {
                                for (c in list) {
                                    val parsed = c.optJSONObject("parsed") ?: continue
                                    applyParsed(parsed, speakIt = true)
                                    val say = c.optString("say", parsed.optString("say", ""))
                                    if (say.isNotEmpty() && parsed.optJSONObject("briefing") == null) voiceTv.text = "JARVIS: $say"
                                }
                            }
                            if (seq > lastCommandSeq) lastCommandSeq = seq
                        }
                    } else if (seq > lastCommandSeq) lastCommandSeq = seq
                }
            }.start()
            handler.postDelayed(this, 1500)
        }
    }

    private fun primeSpool() {
        spoolPrimed = false
        lastCommandSeq = 0L
        Thread {
            val r = NovaJarvis.pollCommands(0)
            if (r.ok && r.json != null) {
                val seq = r.json.optLong("seq", 0L)
                runOnUiThread { lastCommandSeq = seq; spoolPrimed = true }
            }
        }.start()
    }

    private fun startPolling() {
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, 1200)
    }

    // ---------- brief + voice ----------

    private fun requestBrief() {
        if (!pageReady) { voiceTv.text = "JARVIS engine is not live yet — wait for ENGINE: LIVE or tap RETRY."; return }
        voiceTv.text = "Pulling the live intelligence brief…"
        Thread {
            val r = NovaJarvis.tool("brief", null, 45_000)
            runOnUiThread {
                if (!r.ok) {
                    voiceTv.text = "Brief unavailable: ${r.error.ifEmpty { "feeds did not answer" }}"
                    return@runOnUiThread
                }
                val j = r.json
                val lines = j?.optJSONArray("lines")
                val text = if (lines != null) (0 until lines.length()).joinToString("\n") { lines.optString(it) } else ""
                if (text.isEmpty()) { voiceTv.text = "Brief unavailable right now."; return@runOnUiThread }
                briefTv.text = "LIVE INTELLIGENCE BRIEF\n$text"
                briefTv.visibility = View.VISIBLE
                voiceTv.text = "JARVIS: live intelligence brief ready."
                val speech = j?.optString("speech", "")?.ifEmpty { "Live intelligence brief. $text" } ?: "Live intelligence brief. $text"
                speakJarvis(speech)
            }
        }.start()
    }

    private fun speakJarvis(text: String) {
        if (text.isBlank()) return
        NovaJarvisVoice.speakStreaming(applicationContext, text, { chunk ->
            runOnUiThread { voiceTv.text = "JARVIS: $chunk"; updateMicButton() }
        }, { ok, err ->
            runOnUiThread {
                updateMicButton()
                if (!ok && err != null) voiceTv.text = "Voice unavailable: $err"
            }
        })
        micBtn.text = "■"
        micBtn.setTextColor(AMBER)
    }

    private fun stopSpeaking() {
        NovaJarvisVoice.stop()
        updateMicButton()
        voiceTv.text = "Stopped."
    }

    private fun updateMicButton() {
        if (NovaJarvisVoice.speaking || listening) {
            micBtn.text = "■"
            micBtn.setTextColor(AMBER)
        } else {
            micBtn.text = "🎙"
            micBtn.setTextColor(CYAN)
        }
    }

    private fun toggleMic() {
        if (NovaJarvisVoice.speaking) { stopSpeaking(); return }
        if (listening) { stopListening(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startListening()
    }

    private fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceTv.text = "Voice input is not available on this phone — speak to Nova in chat or type a command."
            return
        }
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer?.setRecognitionListener(recognitionListener)
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            recognizer?.startListening(intent)
            listening = true
            voiceTv.text = "Listening…"
            updateMicButton()
        } catch (e: Exception) {
            listening = false
            voiceTv.text = "Voice input unavailable: ${e.message ?: "error"}"
            updateMicButton()
        }
    }

    private fun stopListening() {
        try { recognizer?.stopListening() } catch (e: Exception) { }
        listening = false
        updateMicButton()
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { voiceTv.text = "Listening…" }
        override fun onBeginningOfSpeech() { }
        override fun onRmsChanged(rmsdB: Float) { }
        override fun onBufferReceived(buffer: ByteArray?) { }
        override fun onEndOfSpeech() { }
        override fun onEvent(eventType: Int, params: Bundle?) { }
        override fun onPartialResults(partialResults: Bundle?) {
            val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = list?.firstOrNull()?.trim().orEmpty()
            if (text.isNotEmpty()) voiceTv.text = "Listening: $text"
        }
        override fun onResults(results: Bundle?) {
            listening = false
            updateMicButton()
            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = list?.firstOrNull()?.trim().orEmpty()
            if (text.isEmpty()) { voiceTv.text = "Did not catch that — tap 🎙 and try again."; return }
            handleTranscript(text)
        }
        override fun onError(error: Int) {
            listening = false
            updateMicButton()
            val why = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Heard nothing — tap 🎙 and try again."
                SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed for voice commands."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs a network connection."
                else -> "Voice input error ($error)."
            }
            voiceTv.text = why
        }
    }

    private fun handleTranscript(text: String) {
        voiceTv.text = "“$text”"
        val ctx = contextJson()
        Thread {
            val r = NovaJarvis.command(text, ctx, "voice")
            runOnUiThread {
                if (!r.ok) {
                    voiceTv.text = "JARVIS: ${r.error.ifEmpty { "command failed" }}"
                } else {
                    val j = r.json
                    if (j != null) applyParsed(j, speakIt = true) else voiceTv.text = "JARVIS did not return a command result."
                }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) startListening() else voiceTv.text = "Microphone permission is needed for voice commands."
        }
    }

    override fun onResume() {
        super.onResume()
        refreshVoiceInfo()
        if (pageReady) startPolling()
    }

    override fun onPause() {
        handler.removeCallbacks(pollRunnable)
        stopListening()
        NovaJarvisVoice.stop()
        updateMicButton()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.destroy() } catch (e: Exception) { }
        recognizer = null
        NovaJarvisVoice.stop()
        try { web.removeJavascriptInterface("NovaJarvisBridge") } catch (e: Exception) { }
        try { web.destroy() } catch (e: Exception) { }
        super.onDestroy()
    }
}
