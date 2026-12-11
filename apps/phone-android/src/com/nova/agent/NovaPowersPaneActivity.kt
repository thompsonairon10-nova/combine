package com.nova.agent

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Powers pane (combine README step 2): a thin client beside the
 * unchanged Nova chat. The face is today's final form
 * (assets/nova-powers.html — full-head banner, matching corner
 * icons, model picker no bubble, left tabs, everything stepped
 * in the right panel, no checks/spinners/bubbles) wired to real
 * Powers: chat API + SSE steps on the PC origin, terminal sheet
 * to term-sync :17656. Chat behaviour itself is untouched; this
 * activity is an addition, reached from the chat screen door.
 *
 * PC host: pass extra "pcHost" (LAN IP from pairing); the page
 * derives term-sync as http://<host>:17656 and chat API calls
 * are rewritten to http://<host>:17660 by the bridge below.
 * Offline, the page says bridge offline plain — no fake runtime.
 *
 * Terminal road order (owner, 2026-12-10): PAIRED = PC terminal
 * first (term-sync session); NOT PAIRED = her Linux phone
 * terminal real (NovaLinux.submitTermCommand — the same
 * terminal Nova herself uses inside her Linux on this phone).
 * The page picks the road by pairing state and labels which
 * road is live. [NovaPhoneTermBridge] is that phone road: real
 * commands, real output from her term log, real exit state —
 * nothing faked, and a refusal names its real reason.
 */
class NovaPowersPaneActivity : Activity() {
    private var web: WebView? = null

    companion object {
        // Public funnel default for the PC Powers web UI.
        // Empty until Harlem names the funnel address — the
        // shell then loads the bundled exact layout and a
        // saved LAN host takes over once paired/changed.
        const val PUBLIC_FUNNEL_URL = ""
        // 167 (owner): pair code baked in source so she links
        // up automatically on launch; auto-link toggle in the
        // Pair card turns it off (manual Connect only). The PC
        // server accepts this same baked code on LAN only.
        const val BAKED_PAIR_CODE = "NOVA1-REDACTED-SEE-HARLEM"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("nova_powers", MODE_PRIVATE)
        val autoLink = prefs.getBoolean("auto_link", true)
        var pcHost = intent.getStringExtra("pcHost")?.trim()?.ifEmpty { null }
            ?: prefs.getString("pc_host", "")?.trim().orEmpty()
        // Baked pair code carries the PC host: stays paired
        // with no manual host entry while Droid paired is on.
        if (pcHost.isEmpty() && autoLink) {
            try {
                val payload = BAKED_PAIR_CODE.removePrefix("NOVA1-")
                val json = String(android.util.Base64.decode(payload,
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP))
                pcHost = JSONObject(json).optString("h").trim()
            } catch (e: Exception) { }
        }
        if (pcHost.isNotEmpty()) prefs.edit().putString("pc_host", pcHost).apply()
        val view = WebView(this)
        web = view
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
        }
        // Her real phone terminal, first road when not paired.
        view.addJavascriptInterface(NovaPhoneTermBridge(this), "NovaPhoneTerm")
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) {
                // 167: auto-link state always; baked pair code
                // enters the page only while the toggle is on.
                v.evaluateJavascript(
                    "window.__NOVA_AUTO_LINK__=" + autoLink + ";" +
                    "try{localStorage.setItem('novaAutoLink','" + (if (autoLink) "1" else "0") + "');}catch(e){}" +
                    if (autoLink) "window.__NOVA_BAKED_PAIR__=" + JSONObject.quote(BAKED_PAIR_CODE) + ";" else "",
                    null)
                if (pcHost.isNotEmpty()) {
                    // Point the page's relative /api calls at the PC
                    // Powers web UI origin (:17660, protocol.json).
                    val js = """
                        (function(){
                          var host = ${JSONObject.quote(pcHost)};
                          window.__NOVA_PC_HOST__ = host;
                          try { localStorage.setItem('novaPcHost', host); } catch(e) {}
                          var origFetch = window.fetch;
                          window.fetch = function(u, o){
                            if (typeof u === 'string' && u.indexOf('/api/') === 0)
                              u = 'http://' + host + ':17660' + u;
                            return origFetch(u, o);
                          };
                          var OrigES = window.EventSource;
                          window.EventSource = function(u){
                            if (typeof u === 'string' && u.indexOf('/api/') === 0)
                              u = 'http://' + host + ':17660' + u;
                            return new OrigES(u);
                          };
                        })();
                    """.trimIndent()
                    v.evaluateJavascript(js, null)
                }
            }
        }
        // Combine 165 crash fix: initialize accounts/store/bridge
        // host ONCE on the UI thread before the page loads. In 164
        // the page poll called ensurePhoneChat on WebView's
        // JavaBridge thread, which built a WebView inside
        // NovaBridgeHost.init off the UI thread — the crash road.
        try {
            NovaChat.appCtx = applicationContext
            NovaAccounts.init(applicationContext)
            if (NovaAccounts.gate() == NovaLoginLogic.Gate.UNLOCKED) {
                val sid = NovaAccounts.sessionId()
                if (sid.isNotEmpty()) NovaStore.initForAccount(filesDir, sid)
            }
            NovaBridgeHost.init(this)
        } catch (e: Exception) { }
        setContentView(view)
        // Wiring step 1: shell loads the PC Powers web address —
        // saved LAN host first when changed/paired, else the
        // public funnel default, else the bundled exact layout
        // (same nova-powers.html the PC serves) so the face
        // stands honest offline and pairing can happen.
        val startUrl = when {
            pcHost.isNotEmpty() -> "http://$pcHost:17660/"
            PUBLIC_FUNNEL_URL.isNotEmpty() -> PUBLIC_FUNNEL_URL
            else -> "file:///android_asset/nova-powers.html"
        }
        view.loadUrl(startUrl)
    }

    override fun onBackPressed() {
        val v = web
        if (v != null && v.canGoBack()) v.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }
}

/**
 * The phone terminal road for the Powers sheet: NovaPhone's
 * real terminal inside her Linux, the one she uses herself —
 * NovaLinux.submitTermCommand / pollTerm / readTermLogTail /
 * readTermCwd, reused, never forked. One command at a time,
 * like her own /term door; a held slot refuses plain, never
 * queues. Every answer is JSON words actually observed.
 */
class NovaPhoneTermBridge(private val ctx: Context) {

    companion object {
        // Fields her settings pages write through NovaStore —
        // the new face writes the same fields, same store.
        val SETTABLE = setOf(
            "userName", "novaName", "voice", "notifications", "memoryOn",
            "theme", "chatAccent", "avatarSize", "avatarColor", "liveAvatar",
            "character", "vibe", "tz", "voiceURI", "voiceName", "voiceSpeed",
            "lockEnabled", "connectorDefault", "apiDefault", "linuxAutoUpdate",
            "provider"
        )
    }

    private val seq = AtomicInteger(0)
    @Volatile private var currentJobId: String? = null
    @Volatile private var setupRunning = false

    // Combine 163: NovaPhone exact settings in Powers Settings.
    // Rows come from NovaSettings.CATEGORIES verbatim (key, label,
    // sub, glyph, order); pills from NovaSettings.indexPill — the
    // page's own honest readers. A tap opens the exact native
    // NovaPhone settings page (NovaPhoneSettingsActivity), so
    // values and writes are NovaPhone's own, never a copy.
    // Combine 163 (owner: "the chat is nova phone so its wired
    // the same" / "wire it like that"): Powers chat IS NovaPhone
    // chat — same brain, same session, same active chat, same
    // settings, same terminal/Linux underneath, Powers face on
    // top, one Nova. Sends go through NovaChat.sendUser, the
    // one funnel her own composer uses; transcript, busy state,
    // streaming text and live step episodes read from the same
    // NovaChat/NovaSteps runtime. Paired PC session syncs per
    // wiring steps 3/4/8 — not a separate PC-only chat.
    private fun ensurePhoneChat(): String? {
        val act = ctx as? android.app.Activity ?: return "chat door needs the phone face"
        NovaChat.appCtx = act.applicationContext
        NovaAccounts.init(act.applicationContext)
        if (NovaAccounts.gate() != NovaLoginLogic.Gate.UNLOCKED)
            return "NovaPhone account gate is locked — open NovaPhone settings/account first"
        val id = NovaAccounts.sessionId()
        if (id.isEmpty()) return "no NovaPhone account session on this phone"
        NovaStore.initForAccount(act.filesDir, id)
        // BridgeHost is initialized on the UI thread in onCreate
        // (165 crash fix) — never from this JavaBridge thread.
        return null
    }

    @JavascriptInterface
    fun chatSend(text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return err("empty message — nothing sent")
        ensurePhoneChat()?.let { return err(it) }
        val act = ctx as android.app.Activity
        act.runOnUiThread { NovaChat.sendUser(t) }
        return JSONObject().put("ok", true).put("road", "novaphone").toString()
    }

    @JavascriptInterface
    fun chatNew(): String {
        ensurePhoneChat()?.let { return err(it) }
        val act = ctx as android.app.Activity
        act.runOnUiThread { NovaChat.newChat() }
        return JSONObject().put("ok", true).toString()
    }

    @JavascriptInterface
    fun chatState(): String {
        ensurePhoneChat()?.let { return err(it) }
        val chat = NovaChat.activeChat()
        val msgs = NovaChat.messages()
        val arr = org.json.JSONArray()
        val from = maxOf(0, msgs.length() - 60)
        for (i in from until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            val mo = JSONObject()
                .put("id", m.optString("id"))
                .put("kind", m.optString("kind"))
                .put("text", m.optString("text"))
                .put("ts", m.optLong("ts"))
            // Settled step record on the last message, so the
            // right panel keeps her real finished steps.
            if (i == msgs.length() - 1) {
                val eps = m.optJSONArray("episodes") ?: m.optJSONArray("steps")
                if (eps != null) mo.put("episodes", eps)
            }
            arr.put(mo)
        }
        val model = try { NovaBrains.barLabels(ctx) } catch (e: Exception) { "" to "" }
        return JSONObject()
            .put("ok", true)
            .put("chatId", chat.optString("id"))
            .put("title", chat.optString("title"))
            .put("messages", arr)
            .put("busy", NovaChat.visibleChatBusy())
            .put("streaming", NovaChat.streamingText)
            .put("typing", NovaChat.typingActive)
            .put("steps", NovaChat.liveThinkingEpisodes)
            .put("model", model.second)
            .put("modelProvider", model.first)
            .toString()
    }

    @JavascriptInterface
    fun settingsIndex(): String {
        val act = ctx as? android.app.Activity
        val arr = org.json.JSONArray()
        for (cat in NovaSettings.CATEGORIES) {
            val o = JSONObject()
                .put("key", cat.key).put("label", cat.label)
                .put("sub", cat.sub).put("glyph", cat.glyph)
            val pill = if (act == null) null else try {
                NovaSettings.indexPill(act, cat.key)?.first
            } catch (e: Exception) { null }
            if (pill != null) o.put("pill", pill)
            arr.put(o)
        }
        return JSONObject().put("ok", true).put("categories", arr).toString()
    }

    @JavascriptInterface
    fun openSettings(key: String): String {
        // Combine 165 (owner: old UI out whole): settings live in
        // this face now. No jump into old native screens, ever.
        return err("settings live in this face — open the " + key.trim() + " card")
    }

    // Combine 165: settings in the new UI, wired to her real
    // store/doors. settingsGet reads live values (secrets never
    // leave: key/pin/token fields are excluded, only saved/not
    // saved stands), settingsSet writes whitelisted fields
    // through NovaStore/NovaBrains exactly as her pages do,
    // settingsAction runs the real door (mail, pin, logout,
    // blocker delete). A sub-item with no door here is named
    // plain in the face, never faked.
    @JavascriptInterface
    fun settingsGet(): String {
        return try {
            ensurePhoneChat()?.let { return err(it) }
            val st = NovaStore.settings()
            val out = JSONObject()
            val secret = Regex("(?i)(key|pin|secret|token|pass)")
            val keys = st.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (secret.containsMatchIn(k)) {
                    out.put(k + "Saved", st.optString(k, "").isNotEmpty())
                } else {
                    out.put(k, st.opt(k))
                }
            }
            val pills = JSONObject()
            val act = ctx as? android.app.Activity
            if (act != null) for (cat in NovaSettings.CATEGORIES) {
                try { NovaSettings.indexPill(act, cat.key)?.first?.let { pills.put(cat.key, it) } }
                catch (e: Exception) { }
            }
            val dev = JSONObject()
                .put("maker", android.os.Build.MANUFACTURER ?: "UNREAD")
                .put("model", android.os.Build.MODEL ?: "UNREAD")
                .put("android", android.os.Build.VERSION.RELEASE ?: "UNREAD")
                .put("sdk", android.os.Build.VERSION.SDK_INT)
            val blockers = try { NovaBlockerLog.entries().size } catch (e: Exception) { -1 }
            val appr = JSONObject()
            for ((cap, _) in NovaGate.CAPS) appr.put(cap, NovaGate.mode(cap))
            JSONObject().put("ok", true).put("settings", out).put("pills", pills)
                .put("approvals", appr)
                .put("device", dev).put("blockerCount", blockers)
                .put("accountSession", NovaAccounts.sessionId().isNotEmpty())
                .toString()
        } catch (e: Exception) { err("settings read threw " + e.javaClass.simpleName + ": " + (e.message ?: "")) }
    }

    @JavascriptInterface
    fun settingsSet(field: String, valueJson: String): String {
        return try {
            ensurePhoneChat()?.let { return err(it) }
            val f = field.trim()
            val v = org.json.JSONTokener(valueJson).nextValue()
            val st = NovaStore.settings()
            when {
                f == "orModel" -> NovaBrains.setPick("openrouter", v.toString())
                f == "googleModel" -> NovaBrains.setPick("google", v.toString())
                f == "routerModel" -> NovaBrains.setPick("nova-router", v.toString())
                f.startsWith("approvals.") ->
                    // Same door her Permissions page uses, money
                    // lock and journal included.
                    NovaGate.setMode(f.removePrefix("approvals."), v.toString())
                f in SETTABLE -> {
                    st.put(f, v); NovaStore.saveNow()
                    // Wiring spec 3: voice changes publish to
                    // shared brain sync so the PC row goes live.
                    if (f == "voice" || f == "voiceName" || f == "voiceURI" || f == "voiceSpeed")
                        NovaPcTerminal.publishVoiceState(ctx, st.optString("voiceName", st.optString("voice", "")))
                }
                else -> return err("no real door for setting: $f")
            }
            JSONObject().put("ok", true).put("field", f).toString()
        } catch (e: Exception) { err("settings write threw " + e.javaClass.simpleName + ": " + (e.message ?: "")) }
    }

    @JavascriptInterface
    fun settingsAction(action: String, arg: String): String {
        return try {
            val act = ctx as? android.app.Activity ?: return err("settings door needs the phone face")
            when (action.trim()) {
                "report", "help" -> {
                    val body = if (action.trim() == "help") arg else ""
                    act.runOnUiThread {
                        val i = android.content.Intent(android.content.Intent.ACTION_SENDTO,
                            android.net.Uri.parse("mailto:thompsonairon10@gmail.com"))
                        i.putExtra(android.content.Intent.EXTRA_SUBJECT, "Nova report")
                        i.putExtra(android.content.Intent.EXTRA_TEXT, body)
                        try { act.startActivity(i) } catch (e: Exception) { }
                    }
                    JSONObject().put("ok", true).put("did", "mail app opened — nothing sent until you send it").toString()
                }
                "homescreen" -> {
                    var msg = ""
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        msg = try {
                            val sm = act.getSystemService(android.content.pm.ShortcutManager::class.java)
                            when {
                                sm == null -> "No ShortcutManager on this device"
                                !sm.isRequestPinShortcutSupported -> "This launcher does not support pinned shortcuts"
                                else -> {
                                    val launch = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                                        setClassName(act.packageName, "com.nova.agent.NovaPowersPaneActivity")
                                        addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                                    }
                                    val info = android.content.pm.ShortcutInfo.Builder(act, "nova-main")
                                        .setShortLabel("Nova").setLongLabel("Open Nova").setIntent(launch)
                                        .apply { val r = act.applicationInfo.icon
                                            if (r != 0) setIcon(android.graphics.drawable.Icon.createWithResource(act, r)) }
                                        .build()
                                    if (sm.requestPinShortcut(info, null)) "Pin requested — Android's dialog confirms"
                                    else "The launcher refused the pin request"
                                }
                            }
                        } catch (e: Exception) { "Could not request the shortcut: " + e.message }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    JSONObject().put("ok", true).put("did", msg).toString()
                }
                "blockerDelete" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val idx = arg.trim().toIntOrNull() ?: return err("blocker index missing")
                    val done = try { NovaBlockerLog.deleteAt(idx) } catch (e: Exception) { false }
                    JSONObject().put("ok", done).put("did", if (done) "blocker entry deleted" else "no blocker entry at that index").toString()
                }
                "logout" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    try { NovaReseal.onAccountChanged("", act.filesDir) } catch (e: Exception) { }
                    NovaStore.saveNow()
                    NovaAccounts.signOut()
                    JSONObject().put("ok", true).put("did", "signed out on this phone — data stays sealed under your account").toString()
                }
                else -> err("no real door for action: " + action.trim())
            }
        } catch (e: Exception) { err("settings action threw " + e.javaClass.simpleName + ": " + (e.message ?: "")) }
    }

    @JavascriptInterface
    fun saveAutoLink(on: Boolean): String {
        // Droid paired toggle: ON = this Droid stays paired
        // (baked code, auto re-link); OFF = unpaired/manual.
        ctx.getSharedPreferences("nova_powers", Context.MODE_PRIVATE)
            .edit().putBoolean("auto_link", on).putBoolean("paired", on).apply()
        return JSONObject().put("ok", true).put("autoLink", on).put("paired", on).toString()
    }

    @JavascriptInterface
    fun savePaired(on: Boolean, host: String): String {
        val e = ctx.getSharedPreferences("nova_powers", Context.MODE_PRIVATE).edit()
            .putBoolean("paired", on)
        if (host.trim().isNotEmpty()) e.putString("pc_host", host.trim())
        e.apply()
        return JSONObject().put("ok", true).put("paired", on).toString()
    }

    @JavascriptInterface
    fun autoLinkState(): String {
        val prefs = ctx.getSharedPreferences("nova_powers", Context.MODE_PRIVATE)
        return JSONObject()
            .put("ok", true)
            .put("autoLink", prefs.getBoolean("auto_link", true))
            .put("paired", prefs.getBoolean("paired", prefs.getBoolean("auto_link", true)))
            .put("pcHost", prefs.getString("pc_host", "") ?: "")
            .toString()
    }

    @JavascriptInterface
    fun savePcHost(host: String): String {
        val h = host.trim()
        ctx.getSharedPreferences("nova_powers", Context.MODE_PRIVATE)
            .edit().putString("pc_host", h).apply()
        return JSONObject().put("ok", true).put("pcHost", h).toString()
    }

    // Step 8 brain sync phone leg: /sdcard/Nova/brain/*.json
    @JavascriptInterface
    fun brainRead(name: String): String {
        val safe = name.substringAfterLast('/')
        if (safe != "shared-memory.json" && safe != "memory.json")
            return JSONObject().put("ok", false).put("error", "unknown brain file").toString()
        val file = java.io.File("/sdcard/Nova/brain", safe)
        if (!file.exists())
            return JSONObject().put("ok", false).put("error", "$safe not on phone yet").toString()
        return JSONObject().put("ok", true).put("name", safe)
            .put("content", org.json.JSONTokener(file.readText()).nextValue()).toString()
    }

    @JavascriptInterface
    fun brainWrite(name: String, contentJson: String): String {
        val safe = name.substringAfterLast('/')
        if (safe != "shared-memory.json" && safe != "memory.json")
            return JSONObject().put("ok", false).put("error", "unknown brain file").toString()
        val dir = java.io.File("/sdcard/Nova/brain")
        dir.mkdirs()
        java.io.File(dir, safe).writeText(contentJson)
        return JSONObject().put("ok", true).put("name", safe).toString()
    }

    @JavascriptInterface
    fun state(): String {
        val installed = try { NovaLinux.isInstalled(ctx) } catch (e: Exception) { false }
        val line = try { NovaLinux.setupStateLine(ctx) } catch (e: Exception) { "" }
        val home = try { NovaLinux.homePath(ctx) } catch (e: Exception) { "" }
        val cwd = try { NovaLinux.readTermCwd(ctx) } catch (e: Exception) { null }
        return JSONObject()
            .put("installed", installed)
            .put("setupRunning", setupRunning)
            .put("setupLine", line)
            .put("home", home)
            .put("cwd", cwd ?: home)
            .toString()
    }

    @JavascriptInterface
    fun run(command: String): String {
        val cmd = command.trim()
        if (cmd.isEmpty()) return err("empty command — nothing ran")
        val held = currentJobId
        if (held != null) {
            val st = try { NovaLinux.pollTerm(ctx, held).state } catch (e: Exception) { null }
            if (st == NovaLinuxCore.TermState.RUNNING) {
                return err("still running — commands run one at a time in her Linux terminal")
            }
            currentJobId = null
        }
        val installed = try { NovaLinux.isInstalled(ctx) } catch (e: Exception) { false }
        if (!installed) {
            if (!setupRunning) {
                setupRunning = true
                Thread {
                    try { NovaLinux.ensureInstalled(ctx) } catch (e: Exception) { }
                    setupRunning = false
                }.apply { isDaemon = true }.start()
            }
            val line = try { NovaLinux.setupStateLine(ctx) } catch (e: Exception) { "" }
            return err("her Linux is not set up yet — setup is running now, try again when it stands. $line")
        }
        val cwd = try {
            NovaLinux.readTermCwd(ctx) ?: NovaLinux.homePath(ctx)
        } catch (e: Exception) { "" }
        val jobId = "powers-term-" + seq.incrementAndGet() + "-" + System.currentTimeMillis()
        var sendError: Exception? = null
        val sent = try {
            NovaLinux.submitTermCommand(ctx, cmd, cwd, jobId)
        } catch (e: Exception) {
            sendError = e
            -1
        }
        if (sent <= 0) {
            val reason = sendError?.let { "the submit threw ${it.javaClass.simpleName}: ${it.message ?: "no message given"}" }
                ?: NovaLinux.lastSendRefusal
                ?: "the executor returned no execution id and carried no reason"
            return err("her Linux didn't accept that command — $reason")
        }
        currentJobId = jobId
        return JSONObject().put("ok", true).put("jobId", jobId).put("cwd", cwd).toString()
    }

    @JavascriptInterface
    fun poll(jobId: String): String {
        val outcome = try {
            NovaLinux.pollTerm(ctx, jobId)
        } catch (e: Exception) {
            return err("poll threw ${e.javaClass.simpleName}: ${e.message ?: "no message given"}")
        }
        val tail = try { NovaLinux.readTermLogTail(ctx, jobId) } catch (e: Exception) { "" }
        val cwd = try { NovaLinux.readTermCwd(ctx) } catch (e: Exception) { null }
        if (outcome.state != NovaLinuxCore.TermState.RUNNING && currentJobId == jobId) {
            currentJobId = null
        }
        val o = JSONObject()
            .put("ok", true)
            .put("state", outcome.state.name)
            .put("detail", outcome.detail)
            .put("tail", tail)
            .put("cwd", cwd ?: "")
        if (outcome.exitCode != null) o.put("exitCode", outcome.exitCode)
        return o.toString()
    }

    private fun err(msg: String): String =
        JSONObject().put("ok", false).put("error", msg).toString()
}

// Combine 165: NovaPhoneSettingsActivity is OUT — the old
// layout has no activity entry and no door from this face.
// Settings live in the new UI above, wired to her real store.
