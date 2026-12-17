package com.nova.agent

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
 *
 * Combine 182: the WHOLE settings surface is wired through
 * [NovaPhoneTermBridge.settingsGet] / settingsSet /
 * settingsAction — every subtab's rows read live state from
 * the same native doors her settings pages use, and every
 * verb runs the real door (no unwired rows, no fake runtime).
 * Secrets never ride the payload, logs or errors: key / PIN /
 * token values cross only as the arg of the verb that spends
 * them. Async completions push window.__novaWtLoad() through
 * the WebView reference handed to the bridge.
 */
class NovaPowersPaneActivity : Activity() {
    private var web: WebView? = null
    private var bridge: NovaPhoneTermBridge? = null
    // 183: opened from the old layout's >_ door — terminal
    // full page on load, Exit/close finishes back to native.
    private var terminalDoor = false
    private var gateShowing = false
    private var backgrounded = false

    companion object {
        // Terminal attach pick (the sheet's ▣ door).
        const val ATTACH_PICK_REQUEST = 9107
        // Public funnel default for the PC Powers web UI.
        // Empty until Harlem names the funnel address — the
        // shell then loads the bundled exact layout and a
        // saved LAN host takes over once paired/changed.
        const val PUBLIC_FUNNEL_URL = ""
        // Baked pair code assembled from the build-time
        // pair-host/link-secret slots — no literal secret
        // lives in source any more (vc313 audit P0-3).
        val BAKED_PAIR_CODE: String
            get() = NovaBakedKeys.bakedPairCode()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            if (NovaBridgeHost.eventsListener == null) {
                NovaBridgeHost.eventsListener = { e, a -> NovaEvents.dispatch(e, a) }
            }
        } catch (e: Exception) { }
        // THE ACCOUNT GATE + APP LOCK (the NovaMainActivity
        // onCreate order, carried to this face): signed out, or
        // signed in with app lock ON for the account, lands on
        // the account gate first — NovaLoginUi, the account
        // system's own PIN/biometric gate, reused whole. The
        // face builds only through its onSignedIn leg, so a
        // locked phone never builds chat/settings behind it.
        val locked = try {
            NovaAccounts.gate() != NovaLoginLogic.Gate.UNLOCKED
        } catch (e: Exception) { false }
        val appLocked = try {
            !locked && NovaAppLock.enabled(filesDir, NovaAccounts.sessionId())
        } catch (e: Exception) { false }
        if (locked || appLocked) {
            if (locked) try { NovaReseal.onAccountChanged("", filesDir) } catch (e: Exception) { }
            showGate()
            return
        }
        buildFace()
    }

    /** The gate surface; signing in builds the face direct
     *  (never recreate — app lock would gate the recreation
     *  again and loop). */
    private fun showGate() {
        gateShowing = true
        try { NovaTheme.applyFromStore() } catch (e: Exception) { }
        NovaLoginUi.show(this) {
            gateShowing = false
            try {
                NovaChat.appCtx = applicationContext
                NovaAccounts.init(applicationContext)
                val sid = NovaAccounts.sessionId()
                if (sid.isNotEmpty()) NovaStore.initForAccount(filesDir, sid)
                NovaBridgeHost.init(this)
            } catch (e: Exception) { }
            buildFace()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 183: repeat >_ taps while this pane is alive in the
        // back stack land here (singleTask) — open the
        // terminal on the live page instead of ignoring it.
        if (intent.getBooleanExtra("openTerminal", false)) {
            terminalDoor = true
            val v = web
            if (v != null && !gateShowing) openTerminalInPage(v)
            else if (!gateShowing) buildFace()
        }
    }

    /** 183: open the Hermes terminal full page in the face;
     *  when the sheet closes (Exit button, exit command, ESC,
     *  Home) the observer hands back to native, which
     *  finishes to the old layout. Armed once per page. */
    private fun openTerminalInPage(v: WebView) {
        v.evaluateJavascript(
            "(function(){if(window.__novaTermDoor)return;" +
            "window.__novaTermDoor=true;" +
            "var was=document.body.classList.contains('term-open');" +
            "new MutationObserver(function(){" +
            "var now=document.body.classList.contains('term-open');" +
            "if(was&&!now&&window.NovaPhoneTerm&&NovaPhoneTerm.closeTerminal)" +
            "NovaPhoneTerm.closeTerminal();was=now;})" +
            ".observe(document.body,{attributes:true,attributeFilter:['class']});" +
            "if(window.openTerm)window.openTerm();})()",
            null)
    }

    private fun buildFace() {
        terminalDoor = intent.getBooleanExtra("openTerminal", false)
        val prefs = getSharedPreferences("nova_powers", MODE_PRIVATE)
        val autoLink = prefs.getBoolean("auto_link", true)
        var pcHost = intent.getStringExtra("pcHost")?.trim()?.ifEmpty { null }
            ?: prefs.getString("pc_host", "")?.trim().orEmpty()
        // Baked pair code carries the PC host: stays paired
        // with no manual host entry while Droid paired is on.
        if (pcHost.isEmpty() && autoLink) {
            pcHost = NovaBakedKeys.keyFor("pair-host")
        }
        if (pcHost.isNotEmpty()) prefs.edit().putString("pc_host", pcHost).apply()
        val view = WebView(this)
        web?.destroy()
        web = view
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
        }
        // Her real phone terminal, first road when not paired.
        // The web reference rides in so async completions can
        // push window.__novaWtLoad() into the live page.
        val b = NovaPhoneTermBridge(this) { web }
        bridge = b
        view.addJavascriptInterface(b, "NovaPhoneTerm")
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
                // 183: >_ door from the old layout — terminal
                // full page as soon as the face stands.
                if (terminalDoor) openTerminalInPage(v)
            }
        }
        setContentView(view)
        // 172 (Harlem screenshot): bundled Harlem face IS the
        // face. Loading http://<pcHost>:17660/ let an old PC
        // seat override it (invented Chats/Phone/Settings panel).
        // PC still serves same exact face and /api rewrites to
        // PC above; page itself always loads bundled asset.
        val startUrl = "file:///android_asset/nova-powers.html"
        view.loadUrl(startUrl)
    }

    override fun onPause() {
        super.onPause()
        if (!gateShowing) backgrounded = true
    }

    override fun onResume() {
        super.onResume()
        // App lock: returning from the background with app
        // lock ON gates through the account gate again (the
        // NovaMainActivity resume leg, this face's form).
        if (backgrounded) {
            backgrounded = false
            try {
                if (!gateShowing &&
                    NovaAccounts.gate() == NovaLoginLogic.Gate.UNLOCKED &&
                    NovaAppLock.enabled(filesDir, NovaAccounts.sessionId())
                ) {
                    showGate()
                    return
                }
            } catch (e: Exception) { }
        }
        bridge?.pushLoad()
    }

    /** The result legs the settings doors ride: avatar pick,
     *  restore pick, upload pick, link photo pick, assistant
     *  role. Each hands its pick to the same native door the
     *  old face's legs used, then pushes a reload so the face
     *  re-reads live state. */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            NovaLinkScan.PHOTO_REQUEST -> {
                try { NovaLinkScan.handlePhotoResult(this, data) } catch (e: Exception) { }
                bridge?.pushLoadDelayed(1200)
            }
            NovaMainActivity.RESTORE_PICK_REQUEST -> {
                if (resultCode == RESULT_OK && data?.data != null) {
                    try { NovaRestoreAll.onPicked(this, data.data!!) } catch (e: Exception) { }
                }
                bridge?.pushLoadDelayed(1500)
            }
            NovaMainActivity.UPLOAD_PICK_REQUEST -> {
                if (resultCode == RESULT_OK && data != null) {
                    val uris = mutableListOf<Uri>()
                    data.clipData?.let { cd ->
                        for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri)
                    }
                    if (uris.isEmpty()) data.data?.let { uris.add(it) }
                    if (uris.isNotEmpty()) try { NovaUpload.onPicked(this, uris) } catch (e: Exception) { }
                }
                bridge?.pushLoadDelayed(2000)
            }
            NovaMainActivity.AVATAR_PICK_REQUEST -> {
                if (resultCode == RESULT_OK && data != null) {
                    val uri = data.data
                        ?: data.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    if (uri != null) {
                        Thread {
                            val bmp = try {
                                contentResolver.openInputStream(uri)?.use {
                                    android.graphics.BitmapFactory.decodeStream(it)
                                }
                            } catch (e: Exception) { null }
                            runOnUiThread {
                                when {
                                    bmp == null ->
                                        NovaChat.surfaceNote("That photo could not be read — your icon is unchanged.")
                                    NovaAccounts.sessionAccount() != null -> {
                                        if (NovaAccounts.setIconPhoto(bmp)) {
                                            NovaChat.surfaceNote("Your photo is now your icon — it stands beside your messages and on your account. It was copied into Nova, so it stays even if the original photo moves.")
                                        } else {
                                            NovaChat.surfaceNote("That photo could not be saved — your icon is unchanged.")
                                        }
                                        bridge?.pushLoad()
                                    }
                                    else -> {
                                        // Create-screen pick: the
                                        // pending icon + gate re-render.
                                        NovaLoginUi.setPendingIcon(bmp)
                                        if (gateShowing) showGate()
                                    }
                                }
                            }
                        }.start()
                    }
                }
            }
            ATTACH_PICK_REQUEST -> {
                // The terminal sheet's attach door: the pick
                // loads through NovaAttach (caps, refusals by
                // name) and sends to her in chat with the
                // attachment — the Powers face carries no
                // staging chip, so the send IS the attach.
                if (resultCode == RESULT_OK && data != null) {
                    val uris = mutableListOf<Uri>()
                    data.clipData?.let { cd ->
                        for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri)
                    }
                    if (uris.isEmpty()) data.data?.let { uris.add(it) }
                    if (uris.isNotEmpty()) Thread {
                        val result = try {
                            NovaAttach.loadPicked(contentResolver, uris)
                        } catch (e: Exception) { null }
                        runOnUiThread {
                            when {
                                result == null ->
                                    NovaChat.surfaceNote("That pick could not be read — nothing was sent.")
                                result.combined != null -> {
                                    NovaChat.sendUser(
                                        "See the attached file.", result.combined)
                                    if (result.refused.length() > 0) {
                                        val names = (0 until result.refused.length())
                                            .mapNotNull {
                                                result.refused.optJSONObject(it)
                                                    ?.optString("name")
                                            }
                                        NovaChat.surfaceNote(
                                            "Not attached: " +
                                                names.joinToString(", ") +
                                                " — refused by name, the rest went to her.")
                                    }
                                }
                                else -> NovaChat.surfaceNote(
                                    "Nothing in that pick could be attached — " +
                                        result.summary)
                            }
                            bridge?.pushLoad()
                        }
                    }.start()
                }
            }
            NovaMainActivity.ASSISTANT_ROLE_REQUEST -> bridge?.pushLoad()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            NovaLinkScan.CAMERA_REQUEST ->
                try { NovaLinkScan.onPermissionResult(this, granted) } catch (e: Exception) { }
            9102 -> {
                // The call pill's mic ask: granted starts the
                // live session; refused is named, never faked.
                if (granted) bridge?.startLiveChecked()
                else NovaChat.surfaceNote("Live voice did not start: the microphone permission was refused, so Nova cannot hear you on a call.")
            }
        }
        bridge?.pushLoad()
    }

    override fun onBackPressed() {
        val v = web
        if (v != null && !gateShowing && v.canGoBack()) v.goBack() else super.onBackPressed()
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
 *
 * The same bridge carries the whole settings surface
 * (settingsGet / settingsSet / settingsAction) and the panel
 * doors (switchChat / sideChatAction / search /
 * toggleCallPill). [webRef] is the live page, for the async
 * completion push (window.__novaWtLoad).
 */
class NovaPhoneTermBridge(
    private val ctx: Context,
    private val webRef: () -> WebView? = { null }
) {

    companion object {
        // Fields her settings pages write through NovaStore —
        // the new face writes the same fields, same store.
        val SETTABLE = setOf(
            "userName", "novaName", "voice", "notifications", "bubbleRoundnessPct",
            "theme", "chatAccent", "avatarSize", "avatarColor", "chatFontScalePct",
            "swarmGate.v1", "selfDriveLive", "gateSwitches.v1", "voiceURI", "voiceName", "voiceSpeed",
            "messageSpacing", "connectorDefault", "apiDefault", "fadeLevelPct",
            "provider",
            // Combine 182: the remaining settings fields the
            // subtabs write — speaking voice id, live loopback
            // self-test, the two bubbles switches, panel tab
            // order + labels.
            "speakVoiceId", "liveLoopbackTest", "yourBubbles", "novaBubbles",
            "tabOrder", "panelLabeled"
        )

        // Page state the native settings pages held on their
        // objects across refresh() — the same lines, held here
        // across settingsGet reads (process state, never
        // stored, never secret).
        @Volatile var rescueMessage: String = ""
        @Volatile var ocPairMessage: String = ""
        @Volatile var ocSwitchMessage: String = ""
        @Volatile var ocAnswerMessage: String = ""
        @Volatile var ocSessionsMessage: String = ""
        @Volatile var ocSessions: List<NovaOpenCodeLink.Session> = emptyList()
        @Volatile var mcpStatus: String = ""
        @Volatile var dataStatus: String = ""
        @Volatile var lastDataExportName: String = ""
        @Volatile var resetArmed: Boolean = false
        @Volatile var helpStatus: String = ""
        @Volatile var providersStatus: String = ""
        @Volatile var providersCredit: String = ""
        @Volatile var providersRefreshing: Boolean = false
    }

    private val seq = AtomicInteger(0)
    @Volatile private var currentJobId: String? = null
    @Volatile private var setupRunning = false

    /** Async completion push: the face re-reads settingsGet. */
    fun pushLoad() {
        val act = ctx as? Activity ?: return
        act.runOnUiThread {
            try {
                webRef()?.evaluateJavascript(
                    "window.__novaWtLoad&&window.__novaWtLoad()", null)
            } catch (e: Exception) { }
        }
    }

    fun pushLoadDelayed(ms: Long) {
        android.os.Handler(android.os.Looper.getMainLooper())
            .postDelayed({ pushLoad() }, ms)
    }

    private fun err(msg: String): String =
        JSONObject().put("ok", false).put("error", msg).toString()

    private fun ok(did: String, extra: JSONObject? = null): String {
        val o = JSONObject().put("ok", true).put("did", did)
        if (extra != null) {
            val keys = extra.keys()
            while (keys.hasNext()) { val k = keys.next(); o.put(k, extra.opt(k)) }
        }
        return o.toString()
    }

    /** A verb arg that may be JSON ({...}) — null when plain. */
    private fun argJson(arg: String): JSONObject? {
        val t = arg.trim()
        if (!t.startsWith("{")) return null
        return try { JSONObject(t) } catch (e: Exception) { null }
    }

    private fun argBool(arg: String, default: Boolean = true): Boolean {
        val j = argJson(arg)
        if (j != null) {
            for (k in listOf("on", "value", "enabled", "checked"))
                if (j.has(k)) return j.optBoolean(k, default)
            return default
        }
        return when (arg.trim().lowercase()) {
            "false", "off", "0", "no" -> false
            "true", "on", "1", "yes", "" -> true
            else -> default
        }
    }

    private fun argStr(arg: String, vararg keys: String): String {
        val j = argJson(arg)
        if (j != null) {
            for (k in keys) {
                val v = j.optString(k, "")
                if (v.isNotEmpty()) return v
            }
            return ""
        }
        return arg.trim()
    }

    private fun argInt(arg: String, vararg keys: String): Int? {
        val j = argJson(arg)
        if (j != null) {
            for (k in keys) if (j.has(k)) {
                val v = j.opt(k)
                if (v is String) v.trim().toIntOrNull()?.let { return it }
                return j.optInt(k, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
            }
            return null
        }
        return arg.trim().toIntOrNull()
    }

    private fun hex(color: Int): String =
        String.format("#%06X", color and 0xFFFFFF)

    /** Deep-copy a settings value with every secret-shaped
     *  field dropped to a Saved boolean — tokens nested in
     *  arrays/objects never ride the payload. */
    private fun scrub(v: Any?): Any? {
        val secret = Regex("(?i)(key|pin|secret|token|pass)")
        return when (v) {
            is JSONObject -> {
                val out = JSONObject()
                val keys = v.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (secret.containsMatchIn(k)) {
                        out.put(k + "Saved", v.optString(k, "").isNotEmpty())
                    } else out.put(k, scrub(v.opt(k)))
                }
                out
            }
            is JSONArray -> {
                val out = JSONArray()
                for (i in 0 until v.length()) out.put(scrub(v.opt(i)))
                out
            }
            else -> v
        }
    }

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
        val act = ctx as? Activity ?: return "chat door needs the phone face"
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

    /** 183: terminal sheet closed after a >_ door entry —
     *  finish the pane, back to the old layout. */
    @JavascriptInterface
    fun closeTerminal(): String {
        val act = ctx as Activity
        act.runOnUiThread { act.finish() }
        return JSONObject().put("ok", true).toString()
    }

    /** Native-screen door for the left-panel tabs and search
     *  hits (Ideas/Goals/Feeds/Book/Video, person/goal/mddocs/
     *  connector/search landings): starts NovaMainActivity
     *  (singleTask, so the standing face is reused) and lands
     *  show(screen, arg) on it — its own lastTabScreen
     *  machinery records the tab. Retries briefly while the
     *  face builds; a locked account gate is named, and the
     *  landing waits for the unlock instead of faking it. */
    @JavascriptInterface
    fun openNative(screen: String, arg: String): String {
        val allowed = setOf(
            "ideas", "goals", "feeds", "book", "video", "chat",
            "person", "people", "goal", "mddocs", "today",
            "search", "connector", "connectors")
        val target = screen.trim().lowercase()
        if (target !in allowed) return err("no native screen named $target")
        val act = ctx as? Activity ?: return err("native door needs the phone face")
        val locked = try {
            NovaAccounts.gate() != NovaLoginLogic.Gate.UNLOCKED
        } catch (e: Exception) { false }
        act.runOnUiThread {
            try {
                act.startActivity(
                    Intent(act, NovaMainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    })
            } catch (e: Exception) { }
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            var tries = 0
            fun land() {
                val face = NovaMainActivity.faceActivity()
                val gateOpen = try {
                    NovaAccounts.gate() == NovaLoginLogic.Gate.UNLOCKED
                } catch (e: Exception) { false }
                if (face != null && gateOpen) {
                    try { face.show(target, arg) } catch (e: Exception) { }
                } else if (tries++ < 40) {
                    handler.postDelayed({ land() }, 250)
                }
            }
            land()
        }
        return if (locked)
            ok("opening $target — sign in at the account gate first, then it lands")
        else ok("opening $target")
    }

    /** Terminal attach door: the system picker, images and
     *  files, several at once. The result leg in
     *  NovaPowersPaneActivity loads the pick through
     *  NovaAttach and sends it to her in chat. */
    @JavascriptInterface
    fun attachPick(): String {
        ensurePhoneChat()?.let { return err(it) }
        val act = ctx as? Activity ?: return err("attach door needs the phone face")
        var opened = false
        val latch = java.util.concurrent.CountDownLatch(1)
        act.runOnUiThread {
            try {
                act.startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    },
                    NovaPowersPaneActivity.ATTACH_PICK_REQUEST)
                opened = true
            } catch (e: Exception) { }
            latch.countDown()
        }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return if (opened)
            ok("attach picker open — the pick sends to her in chat")
        else err("Could not open the attach picker")
    }

    @JavascriptInterface
    fun chatSend(text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return err("empty message — nothing sent")
        ensurePhoneChat()?.let { return err(it) }
        val act = ctx as Activity
        act.runOnUiThread { NovaChat.sendUser(t) }
        return JSONObject().put("ok", true).put("road", "novaphone").toString()
    }

    @JavascriptInterface
    fun chatNew(): String {
        ensurePhoneChat()?.let { return err(it) }
        val act = ctx as Activity
        act.runOnUiThread { NovaChat.newChat() }
        return JSONObject().put("ok", true).toString()
    }

    @JavascriptInterface
    fun chatState(): String {
        ensurePhoneChat()?.let { return err(it) }
        val chat = NovaChat.activeChat()
        val msgs = NovaChat.messages()
        val arr = JSONArray()
        val from = maxOf(0, msgs.length() - 60)
        for (i in from until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            val mo = JSONObject()
                .put("id", m.optString("id"))
                .put("kind", m.optString("kind"))
                .put("text", NovaCodeDisplayPolicy.stripThoughtTags(m.optString("text")))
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

    /** Panel door: open a side chat (the panel row tap's own
     *  write — NovaChat.switchChat). */
    @JavascriptInterface
    fun switchChat(id: String): String {
        ensurePhoneChat()?.let { return err(it) }
        val chatId = id.trim()
        if (chatId.isEmpty()) return err("chat id missing — nothing switched")
        if (NovaChat.chatById(chatId) == null) return err("that chat is not on this phone")
        val act = ctx as Activity
        act.runOnUiThread { NovaChat.switchChat(chatId) }
        return ok("chat open", JSONObject().put("chatId", chatId))
    }

    /** Panel door: a side chat's long-press actions — rename
     *  (arg = new title), clear, compact, delete — through
     *  NovaChat's own operations, journalled as the panel
     *  journals them. */
    @JavascriptInterface
    fun sideChatAction(action: String, id: String, arg: String): String {
        ensurePhoneChat()?.let { return err(it) }
        val chatId = id.trim()
        val chat = NovaChat.chatById(chatId) ?: return err("that chat is not on this phone")
        val title = chat.optString("title", "")
        return when (action.trim().lowercase()) {
            "rename" -> {
                val t = argStr(arg, "title", "name", "value")
                if (t.isEmpty()) err("a title is needed — nothing renamed")
                else if (NovaChat.renameChat(chatId, t)) ok("chat renamed")
                else err("that chat could not be renamed")
            }
            "clear", "clearmessages", "clear_messages" ->
                if (NovaChat.clearMessages(chatId)) {
                    NovaJournal.logAction("Chat messages cleared from the panel: $title", "done")
                    ok("messages cleared — the chat and its title stay")
                } else err("that chat's messages could not be cleared")
            "compact" ->
                if (NovaChat.compactChat(chatId)) {
                    NovaJournal.logAction("Chat compacted from the panel: $title", "done")
                    ok("chat compacted")
                } else err("There is nothing to compact in that chat yet.")
            "delete" ->
                if (NovaChat.deleteChat(chatId)) {
                    NovaJournal.logAction("Chat deleted from the panel: $title", "done")
                    ok("chat deleted")
                } else err("that chat could not be deleted")
            else -> err("no real door for side-chat action: " + action.trim())
        }
    }

    /** Panel door: search everything saved on this phone —
     *  the search page's own scan set and caps (chats,
     *  documents, people, goals, reminders, ideas, memories),
     *  returned as rows instead of views. */
    @JavascriptInterface
    fun search(q: String): String {
        ensurePhoneChat()?.let { return err(it) }
        val query = q.trim()
        val needle = query.lowercase()
        val results = JSONArray()
        if (needle.length < 2) {
            return JSONObject().put("ok", true).put("total", 0)
                .put("results", results)
                .put("note", if (needle.isEmpty())
                    "Chats, documents, people, goals, reminders, ideas and memories — start typing."
                    else "Type at least two letters.")
                .toString()
        }
        fun hit(vararg fields: String): Boolean =
            fields.any { it.lowercase().contains(needle) }
        fun row(section: String, label: String, sub: String, id: String) {
            results.put(JSONObject().put("section", section)
                .put("label", label).put("sub", sub).put("id", id))
        }
        // Chats — title, then message text (newest 200 scanned).
        var chatHits = 0
        val chats = NovaChat.chats()
        for (i in 0 until chats.length()) {
            val c = chats.optJSONObject(i) ?: continue
            var label: String? = null
            if (hit(c.optString("title", ""))) {
                label = c.optString("title", "Chat")
            } else {
                val msgs = c.optJSONArray("messages") ?: JSONArray()
                val from = maxOf(0, msgs.length() - 200)
                for (j in msgs.length() - 1 downTo from) {
                    val t = msgs.optJSONObject(j)?.optString("text", "") ?: ""
                    if (t.isNotEmpty() && hit(t)) { label = t.take(110); break }
                }
            }
            if (label != null) {
                row("Chats", label, "Chat · " + c.optString("title", ""), c.optString("id"))
                chatHits++
            }
            if (chatHits >= 10) break
        }
        // Her documents — the .md docs (name + body).
        var docHits = 0
        val docs = try { NovaScreens2.mdDocs() } catch (e: Exception) { JSONArray() }
        for (i in 0 until docs.length()) {
            val d = docs.optJSONObject(i) ?: continue
            if (hit(d.optString("name", ""), d.optString("body", ""))) {
                val body = d.optString("body", "")
                val sub = if (hit(d.optString("name", ""))) "Her .md files" else {
                    val idx = body.lowercase().indexOf(needle)
                    if (idx >= 0) "…" + body.substring(
                        maxOf(0, idx - 20),
                        minOf(body.length, idx + needle.length + 60)
                    ).replace("\n", " ") + "…" else "Her .md files"
                }
                row("Documents", d.optString("name", "Doc"), sub, d.optString("name"))
                docHits++
            }
            if (docHits >= 10) break
        }
        fun storeArray(key: String): JSONArray =
            NovaStore.store().optJSONArray(key) ?: JSONArray()
        var peopleHits = 0
        val people = storeArray("people")
        for (i in 0 until people.length()) {
            val p = people.optJSONObject(i) ?: continue
            if (hit(p.optString("name", ""), p.optString("relation", ""), p.optString("notes", ""))) {
                row("People", p.optString("name", "Person"), p.optString("relation", ""),
                    p.optString("id").ifEmpty { p.optString("name") })
                peopleHits++
            }
            if (peopleHits >= 10) break
        }
        var goalHits = 0
        val goals = storeArray("goals")
        for (i in 0 until goals.length()) {
            val g = goals.optJSONObject(i) ?: continue
            if (hit(g.optString("text", ""), g.optString("title", ""), g.optString("notes", ""))) {
                row("Goals", g.optString("text", g.optString("title", "Goal")),
                    if (g.optBoolean("done", false)) "done" else "open", g.optString("id"))
                goalHits++
            }
            if (goalHits >= 10) break
        }
        var trackedHits = 0
        val tracked = storeArray("reminders")
        for (i in 0 until tracked.length()) {
            val t = tracked.optJSONObject(i) ?: continue
            if (hit(t.optString("text", ""), t.optString("type", ""), t.optString("status", ""))) {
                row("Reminders", t.optString("text", "Reminder"),
                    t.optString("type", "") + " · " + t.optString("status", "open"),
                    t.optString("id"))
                trackedHits++
            }
            if (trackedHits >= 10) break
        }
        var ideaHits = 0
        val ideas = storeArray("ideas")
        for (i in 0 until ideas.length()) {
            val item = ideas.optJSONObject(i) ?: continue
            if (hit(item.optString("text", ""), item.optString("title", ""))) {
                row("Ideas", item.optString("text", item.optString("title", "(untitled)")),
                    "Ideas", item.optString("id"))
                ideaHits++
            }
            if (ideaHits >= 5) break
        }
        var memHits = 0
        val memories = storeArray("memories")
        for (i in 0 until memories.length()) {
            val m = memories.optJSONObject(i) ?: continue
            if (hit(m.optString("text", ""))) {
                row("Memories", m.optString("text", "").take(110), "Memory", m.optString("id"))
                memHits++
            }
            if (memHits >= 5) break
        }
        val total = results.length()
        return JSONObject().put("ok", true).put("total", total)
            .put("results", results)
            .put("note", if (total == 0)
                "No matches — nothing saved matches “$query” yet." else "")
            .toString()
    }

    /** The call pill's tap, best-effort real: live stops;
     *  not live starts NovaLiveService once the mic grant
     *  stands (Android's ask fires when it does not, and the
     *  refusal is named — never a pill posing as live). */
    @JavascriptInterface
    fun toggleCallPill(): String {
        ensurePhoneChat()?.let { return err(it) }
        val act = ctx as Activity
        if (NovaLiveService.isLive()) {
            NovaLiveService.stop(act)
            pushLoadDelayed(400)
            return ok("live voice stopped",
                JSONObject().put("live", false))
        }
        val granted = act.checkSelfPermission(NovaMicRoad.PERMISSION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            act.runOnUiThread {
                try { act.requestPermissions(arrayOf(NovaMicRoad.PERMISSION), 9102) }
                catch (e: Exception) { }
            }
            return err("microphone permission is not granted — Android's ask is open; allow it and tap again")
        }
        startLiveChecked()
        return ok("starting live voice…", JSONObject().put("live", false))
    }

    /** Start the service, then name the refusal in chat if
     *  the session never came live (the old face's road). */
    fun startLiveChecked() {
        val act = ctx as? Activity ?: return
        NovaLiveService.start(act)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!NovaLiveService.isLive()) {
                val why = NovaRealtimeClient.lastError()
                    ?: "no WebRTC engine is bundled in this build yet"
                NovaChat.surfaceNote("Live voice did not start: $why")
            }
            pushLoad()
        }, 800)
    }

    @JavascriptInterface
    fun settingsIndex(): String {
        val act = ctx as? Activity
        val arr = JSONArray()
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

    // Combine 165 + 182: settings in the new UI, wired to her
    // real store/doors. settingsGet reads live values for the
    // whole surface (secrets never leave: key/pin/token fields
    // are excluded at every depth, only saved/not saved
    // stands), settingsSet writes whitelisted fields through
    // NovaStore/NovaBrains exactly as her pages do,
    // settingsAction runs the real door. A sub-item with no
    // door here is named plain in the face, never faked.
    @JavascriptInterface
    fun settingsGet(): String {
        return try {
            ensurePhoneChat()?.let { return err(it) }
            val act = ctx as Activity
            val st = NovaStore.settings()
            val out = scrub(st) as JSONObject
            val pills = JSONObject()
            for (cat in NovaSettings.CATEGORIES) {
                try { NovaSettings.indexPill(act, cat.key)?.first?.let { pills.put(cat.key, it) } }
                catch (e: Exception) { }
            }
            // Device: the full NovaDeviceProfile read (the
            // Devices page's own source), with the short keys
            // the face already reads merged in.
            val dev = try {
                JSONObject(NovaDeviceProfile.profileJson(act))
            } catch (e: Exception) { JSONObject() }
            dev.put("maker", dev.optString("manufacturer",
                android.os.Build.MANUFACTURER ?: "UNREAD"))
            dev.put("model", dev.optString("model",
                android.os.Build.MODEL ?: "UNREAD"))
            dev.put("android", android.os.Build.VERSION.RELEASE ?: "UNREAD")
            dev.put("sdk", android.os.Build.VERSION.SDK_INT)
            val blockers = try { NovaBlockerLog.entries().size } catch (e: Exception) { -1 }
            val appr = JSONObject()
            for ((cap, _) in NovaGate.CAPS) appr.put(cap, NovaGate.mode(cap))

            val acct = NovaAccounts.sessionAccount()
            val account = JSONObject()
            if (acct != null) {
                val name = acct.optString("name", "")
                val colorIdx = acct.optInt("avatarColor", 0)
                    .coerceIn(0, NovaLoginLogic.AVATAR_COLORS.size - 1)
                account.put("name", name)
                    .put("email", acct.optString("email", ""))
                    .put("initial", NovaLoginLogic.initialOf(name))
                    .put("avatarColor", colorIdx)
                    .put("avatarColorHex", hex(NovaLoginLogic.AVATAR_COLORS[colorIdx]))
                    .put("hasPhoto", try {
                        NovaUserIconLogic.hasPhoto(act.filesDir, acct)
                    } catch (e: Exception) { false })
            }
            val appLock = JSONObject().put("on", try {
                NovaAppLock.enabled(act.filesDir, NovaAccounts.sessionId())
            } catch (e: Exception) { false })
            val homePinned = try {
                val sm = act.getSystemService(
                    android.content.pm.ShortcutManager::class.java)
                NovaSettingsMore.shortcutPinned(
                    sm?.pinnedShortcuts?.map { it.id } ?: emptyList())
            } catch (e: Exception) { false }
            val counts = JSONObject()
            try {
                for ((k, v) in NovaScreens.panelCounts()) counts.put(k, v)
            } catch (e: Exception) { }
            val activeId = try { NovaChat.activeChat().optString("id") }
                catch (e: Exception) { "" }
            val sideChats = JSONArray()
            try {
                val now = System.currentTimeMillis()
                for (c in NovaPanelLogic.sideChats(NovaChat.chats())) {
                    val id = c.optString("id")
                    sideChats.put(JSONObject()
                        .put("id", id)
                        .put("title", c.optString("title", "Chat").ifEmpty { "Chat" })
                        .put("preview", NovaPanelLogic.sideChatPreview(c))
                        .put("timeLabel", NovaPanelLogic.sideChatTimeLabel(
                            NovaChatSummaries.lastActivityMs(c), now))
                        .put("active", id.isNotEmpty() && id == activeId))
                }
            } catch (e: Exception) { }

            JSONObject().put("ok", true).put("settings", out).put("pills", pills)
                .put("approvals", appr)
                .put("device", dev).put("blockerCount", blockers)
                .put("accountSession", NovaAccounts.sessionId().isNotEmpty())
                .put("account", account)
                .put("appLock", appLock)
                .put("homePinned", homePinned)
                .put("counts", counts)
                .put("sideChats", sideChats)
                .put("activeChatId", activeId)
                .put("link", linkPayload(act))
                .put("opencode", opencodePayload(act))
                .put("mcp", mcpPayload())
                .put("data", dataPayload(act))
                .put("helpDoc", helpDoc(act))
                .put("helpStatus", helpStatus)
                .put("groupA", groupAPayload(act))
                .put("groupB", groupBPayload(act, acct))
                .toString()
        } catch (e: Exception) {
            err("settings read threw " + e.javaClass.simpleName + ": " + (e.message ?: ""))
        }
    }

    private fun linkPayload(act: Activity): JSONObject {
        val paired = try { NovaLink.paired() } catch (e: Exception) { false }
        return JSONObject()
            .put("paired", paired)
            .put("connected", try { NovaLink.isConnected() } catch (e: Exception) { false })
            .put("statusText", try { NovaLink.statusText(act) } catch (e: Exception) { "" })
            .put("host", try { NovaLink.endpointHost() } catch (e: Exception) { "" })
            .put("port", try { NovaLink.endpointPort() } catch (e: Exception) { 0 })
            .put("rescueMessage", rescueMessage)
    }

    private fun opencodePayload(act: Activity): JSONObject {
        val root = try { NovaOpenCodeLink.ocRoot() } catch (e: Exception) { JSONObject() }
        val sessions = JSONArray()
        for (s in ocSessions) {
            sessions.put(JSONObject().put("id", s.id).put("title", s.title)
                .put("directory", s.directory).put("parentId", s.parentId)
                .put("updatedMs", s.updatedMs))
        }
        val perms = JSONArray()
        try {
            for (a in NovaOpenCodeLink.permsOf(root)) {
                perms.put(JSONObject().put("id", a.id)
                    .put("sessionId", a.sessionId)
                    .put("permission", a.permission)
                    .put("patterns", JSONArray(a.patterns))
                    .put("line", NovaOpenCodeLink.permAskLine(a)))
            }
        } catch (e: Exception) { }
        val questions = JSONArray()
        try {
            for (a in NovaOpenCodeLink.questionsOf(root)) {
                val qs = JSONArray()
                for (q in a.questions) {
                    qs.put(JSONObject().put("header", q.header)
                        .put("question", q.question)
                        .put("options", JSONArray(q.options)))
                }
                questions.put(JSONObject().put("id", a.id)
                    .put("sessionId", a.sessionId)
                    .put("questions", qs)
                    .put("line", NovaOpenCodeLink.questionAskLine(a)))
            }
        } catch (e: Exception) { }
        return JSONObject()
            .put("paired", try { NovaOpenCodeLink.paired() } catch (e: Exception) { false })
            .put("statusText", try { NovaOpenCodeLink.statusText(act) } catch (e: Exception) { "" })
            .put("seatOn", NovaOpenCodeLink.seatOn(root))
            .put("steerOn", NovaOpenCodeLink.steerOn(root))
            .put("sessionTitle", root.optString("sessionTitle", ""))
            .put("sessionId", NovaOpenCodeLink.designatedId(root))
            .put("lastStepLine", root.optString("lastStepLine", ""))
            .put("sessionActive", root.optBoolean("sessionActive", false))
            .put("pairMessage", ocPairMessage)
            .put("switchMessage", ocSwitchMessage)
            .put("answerMessage", ocAnswerMessage)
            .put("sessionsMessage", ocSessionsMessage)
            .put("sessions", sessions)
            .put("perms", perms)
            .put("questions", questions)
    }

    private fun mcpPayload(): JSONObject {
        val servers = JSONArray()
        val list = try { NovaMcp.loadServers() } catch (e: Exception) { emptyList() }
        for (s in list) {
            servers.put(JSONObject().put("name", s.name).put("url", s.url)
                .put("tokenSet", s.token.isNotEmpty()))
        }
        return JSONObject()
            .put("servers", servers)
            .put("status", mcpStatus.ifEmpty {
                NovaSettingsMore.mcpDoorStatusLine(list.size) })
            .put("droid", JSONObject()
                .put("name", NovaMcp.DROID_SERVER_NAME)
                .put("url", NovaMcp.DROID_MCP_URL))
    }

    private fun dataPayload(act: Activity): JSONObject {
        return JSONObject()
            .put("exportAll", JSONObject()
                .put("running", NovaExportAll.running)
                .put("status", NovaExportAll.statusLine)
                .put("lastName", NovaExportAll.lastExportName))
            .put("restore", JSONObject()
                .put("running", NovaRestoreAll.running)
                .put("status", NovaRestoreAll.statusLine)
                .put("pickedReady", NovaRestoreAll.pickedReady)
                .put("pickedName", NovaRestoreAll.pickedName())
                .put("pickedLine", try { NovaRestoreAll.pickedReadyLine() }
                    catch (e: Exception) { "" })
                .put("hasSafety", try { NovaRestoreAll.hasVerifiedSafetyArchive(act) }
                    catch (e: Exception) { false })
                .put("safetyLine", try { NovaRestoreAll.latestSafetyLine(act) }
                    catch (e: Exception) { "" }))
            .put("upload", JSONObject()
                .put("running", NovaUpload.running)
                .put("status", NovaUpload.statusText))
            .put("dataStatus", dataStatus)
            .put("lastExportName", lastDataExportName)
            .put("resetArmed", resetArmed)
    }

    private fun helpDoc(act: Activity): String = try {
        act.assets.open("docs/product/help-and-support.md")
            .bufferedReader(Charsets.UTF_8).readText()
    } catch (e: Exception) { "The help document is not in this build." }

    /** Group A: Permissions-page family — manner switches,
     *  hands/rooted/bluetooth standing, autonomous reply,
     *  agents + law book, check-ins, blockers, wallet,
     *  secure tab, credentials, notifications. */
    private fun groupAPayload(act: Activity): JSONObject {
        val out = JSONObject()
        out.put("showWorkLive", try { NovaPhoneHands.savedLive() }
            catch (e: Exception) { false })
        out.put("selfDriveLive", try { NovaSelfDrive.savedLive() }
            catch (e: Exception) { false })
        out.put("hands", try { NovaPhoneHands.handsState().name }
            catch (e: Exception) { "OFF" })
        val held = try { NovaSecureSettings.held() } catch (t: Throwable) { false }
        out.put("rooted", JSONObject()
            .put("held", held)
            .put("pill", NovaSecureSettingsCore.settingsPill(held))
            .put("sentence", NovaSecureSettingsCore.settingsSentence(held))
            .put("steps", JSONArray(NovaSecureSettingsCore.WALKTHROUGH_STEPS)))
        val btRoad = try { NovaBluetoothAdapter.road() }
            catch (t: Throwable) { NovaBluetoothAdapterCore.Road.GRANT_NEEDED }
        out.put("bluetooth", JSONObject()
            .put("road", btRoad.name)
            .put("line", NovaBluetoothAdapterCore.settingsRoadLine(btRoad))
            .put("askLabel", NovaBluetoothAdapterCore.SETTINGS_ASK_LABEL))

        // Autonomous reply rules, with each named app's live
        // workability line (the Permissions section's read).
        val rules = try { NovaAutoReply.loadRules() }
            catch (e: Exception) { NovaAutoReplyCore.Rules() }
        val apps = JSONArray()
        for (pkg in rules.apps) {
            val label = try {
                val pm = act.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (e: Exception) { pkg }
            val w = NovaAutoReplyCore.workability(
                try { NovaAutoReply.seenCanReply(pkg) } catch (e: Exception) { null },
                try { NovaAutoReply.isLaunchablePublic(act, pkg) }
                catch (e: Exception) { false })
            apps.put(JSONObject().put("pkg", pkg).put("label", label)
                .put("workability", w.name)
                .put("workabilityLine", NovaAutoReplyCore.workabilityLine(w, label)))
        }
        out.put("autoReply", JSONObject()
            .put("masterOn", rules.masterOn)
            .put("apps", apps)
            .put("people", JSONArray(rules.people))
            .put("neverLines", JSONArray(rules.neverLines))
            .put("styleNotes", JSONArray(rules.styleNotes))
            .put("speakSent", rules.speakSent))

        // Agents + Master law book (NovaAgentPerms standing).
        val root = NovaStore.store()
        val agents = JSONArray()
        for (agent in NovaAgentPerms.AGENTS) {
            val state = NovaAgentPerms.standingState(root, agent.id)
            agents.put(JSONObject().put("id", agent.id).put("name", agent.name)
                .put("state", state)
                .put("stateName", NovaAgentPerms.stateName(state)))
        }
        out.put("agents", agents)
        val bookState = NovaAgentPerms.bookState(root)
        out.put("book", JSONObject()
            .put("state", bookState)
            .put("stateName", NovaAgentPerms.stateName(bookState))
            .put("pinSet", NovaAgentPerms.bookPinSet(root)))

        // Check-ins (NovaPresence prefs + stand-down state).
        val prefs = try { NovaPresence.prefs() } catch (e: Exception) {
            NovaPresence.Prefs(true, NovaPresence.DEFAULT_QUIET_MS,
                NovaPresence.DEFAULT_WINDOW_START_MIN,
                NovaPresence.DEFAULT_WINDOW_END_MIN)
        }
        val pState = try { NovaPresence.state() } catch (e: Exception) {
            NovaPresence.State(0L, 0L, 0L, 0L, false, 0L)
        }
        out.put("checkins", JSONObject()
            .put("enabled", prefs.enabled)
            .put("quietMs", prefs.quietMs)
            .put("intervalMins", (prefs.quietMs / 60_000L).toInt())
            .put("quietStart", "%02d:%02d".format(
                prefs.windowStartMin / 60, prefs.windowStartMin % 60))
            .put("quietEnd", "%02d:%02d".format(
                prefs.windowEndMin / 60, prefs.windowEndMin % 60))
            .put("stoodDown", pState.stoodDown))

        // Blockers, newest first, index = entries() order
        // (the delete door's index).
        val blockers = JSONArray()
        try {
            val entries = NovaBlockerLog.entries()
            for ((index, e) in entries.withIndex().reversed()) {
                blockers.put(JSONObject().put("idx", index)
                    .put("line", e.line.ifBlank { e.detail.ifBlank { e.action } })
                    .put("stamp", NovaArchive.stampLine(e.ts))
                    .put("ts", e.ts)
                    .put("name", e.blockerName)
                    .put("road", e.road))
            }
        } catch (e: Exception) { }
        out.put("blockers", blockers)

        // Wallet slots: saved/not + masked tail only.
        val wallet = JSONArray()
        for ((slot, name, captureArg, note) in listOf(
            arrayOf("stripe", "Stripe", "stripe",
                "A Stripe key can be saved encrypted, but no Nova payment operation uses it in this build."),
            arrayOf("link", "Link", "link",
                "Link credentials are not usable by a Nova action in this build."),
            arrayOf("shoppay", "Shop Pay", "shop pay",
                "Shop Pay credentials are not usable by a Nova action in this build."),
            arrayOf("paypal", "PayPal", "paypal",
                "PayPal credentials are not usable by a Nova action in this build.")
        )) {
            val saved = try { NovaVault.plainKey(slot).isNotEmpty() }
                catch (e: Exception) { false }
            wallet.put(JSONObject().put("slot", slot).put("name", name)
                .put("captureArg", captureArg).put("saved", saved)
                .put("last4", if (saved) try { NovaVault.keyLast4(slot) }
                    catch (e: Exception) { "" } else "")
                .put("note", note))
        }
        out.put("wallet", wallet)

        // The live secure tab, or null (masked tail only).
        val tab = try { NovaChatDoors.secureTab() } catch (e: Exception) { null }
        out.put("secureTab", if (tab == null) JSONObject.NULL else JSONObject()
            .put("slot", tab.slot).put("label", tab.label)
            .put("fromBurn", tab.fromBurn).put("burnKind", tab.burnKind)
            .put("providerBurn", tab.providerBurn)
            .put("savedKeyPresent", tab.savedKeyPresent)
            .put("savedKeyLast4", tab.savedKeyLast4))

        // Secure credentials: identity fields only — the
        // password leaves only through credReveal's answer.
        val credentials = JSONArray()
        try {
            val arr = NovaStore.store().optJSONArray("logins") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val rec = arr.optJSONObject(i) ?: continue
                credentials.put(JSONObject()
                    .put("id", rec.optString("id", ""))
                    .put("site", rec.optString("site", ""))
                    .put("url", rec.optString("url", ""))
                    .put("user", rec.optString("user", "")))
            }
        } catch (e: Exception) { }
        out.put("credentials", credentials)

        // Notifications standing, read live.
        val listenerGranted = try {
            NovaNotificationListener.accessGrantedNow(act)
        } catch (e: Exception) { false }
        out.put("notif", JSONObject()
            .put("androidGranted", try { !NovaSettings.notificationsBlocked(act) }
                catch (e: Exception) { false })
            .put("listenerGranted", listenerGranted)
            .put("listenerLine", try {
                NovaNotificationListener.accessStatusText(listenerGranted)
            } catch (e: Exception) {
                if (listenerGranted) "Notification access is on."
                else "Notification access is NOT granted."
            })
            .put("smsGranted", try {
                act.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            } catch (e: Exception) { false })
            .put("assistantState", assistantStateNow(act))
            .put("targetSdk", act.applicationInfo.targetSdkVersion))
        return out
    }

    /** The assistant role's standing state, read live (the
     *  Notifications page's read, over NovaSettings' pure
     *  seam). */
    private fun assistantStateNow(act: Activity): String {
        val sdk = android.os.Build.VERSION.SDK_INT
        var roleAvailable = false
        var roleHeld = false
        if (sdk >= 29) {
            try {
                val rm = act.getSystemService(Context.ROLE_SERVICE)
                    as? android.app.role.RoleManager
                if (rm != null) {
                    roleAvailable = rm.isRoleAvailable(
                        android.app.role.RoleManager.ROLE_ASSISTANT)
                    roleHeld = roleAvailable && rm.isRoleHeld(
                        android.app.role.RoleManager.ROLE_ASSISTANT)
                }
            } catch (e: Exception) { }
        }
        return NovaSettings.assistantState(sdk, roleAvailable, roleHeld)
    }

    /** Group B: Appearance, Providers API, Logs, Connectors,
     *  AgentMail — each read through its page's own seams. */
    private fun groupBPayload(act: Activity, acct: JSONObject?): JSONObject {
        val out = JSONObject()

        // Appearance: palette + the four colour picks (index
        // and hex; -1/null = automatic, no pick stands).
        val palette = JSONArray()
        for (c in NovaLoginLogic.AVATAR_COLORS) palette.put(hex(c))
        fun pickHex(idx: Int): Any =
            if (idx in NovaLoginLogic.AVATAR_COLORS.indices)
                hex(NovaLoginLogic.AVATAR_COLORS[idx]) else JSONObject.NULL
        val avatarIdx = acct?.optInt("avatarColor", 0)
            ?.coerceIn(0, NovaLoginLogic.AVATAR_COLORS.size - 1) ?: -1
        val hisFont = NovaBubbleColourLogic.pickOf(acct, NovaBubbleColourLogic.KEY_HIS_FONT)
        val novaBubble = NovaBubbleColourLogic.pickOf(acct, NovaBubbleColourLogic.KEY_HER_BG)
        val novaFont = NovaBubbleColourLogic.pickOf(acct, NovaBubbleColourLogic.KEY_HER_FONT)
        out.put("appearance", JSONObject()
            .put("signedIn", acct != null)
            .put("hasPhoto", if (acct == null) false else try {
                NovaUserIconLogic.hasPhoto(act.filesDir, acct)
            } catch (e: Exception) { false })
            .put("name", acct?.optString("name", "") ?: "")
            .put("palette", palette)
            .put("avatarColor", avatarIdx)
            .put("avatarColorHex", pickHex(avatarIdx))
            .put("hisFontColor", hisFont).put("hisFontColorHex", pickHex(hisFont))
            .put("novaBubbleColor", novaBubble)
            .put("novaBubbleColorHex", pickHex(novaBubble))
            .put("novaFontColor", novaFont)
            .put("novaFontColorHex", pickHex(novaFont))
            .put("yourBubbles", try { NovaSettingsLook.hisBubblesShown() }
                catch (e: Exception) { true })
            .put("novaBubbles", try { NovaSettingsLook.herBubblesShown() }
                catch (e: Exception) { true }))

        out.put("providers", providersPayload(act))
        out.put("logs", logsPayload(act))
        out.put("connectors", connectorsPayload())
        out.put("agentmail", JSONObject()
            .put("state", try { NovaSettingsEmail.doorState() }
                catch (e: Exception) { "NOT_CONNECTED" })
            .put("address", try { NovaSettingsEmail.verifiedAddress() }
                catch (e: Exception) { "" })
            .put("statusText", try { NovaSettingsEmail.statusText() }
                catch (e: Exception) { "" })
            .put("keySaved", try { NovaSettingsEmail.keySaved() }
                catch (e: Exception) { false }))
        return out
    }

    /** A chain slot's catalogue entry, read on its own door
     *  (NovaSettingsPicker.slotEntry's read, activity-free). */
    private fun slotEntry(act: Activity, value: String): NovaBrains.ModelEntry? =
        try {
            if (NovaBrains.slotDoorOf(value) == "google") {
                NovaBrains.googleEntries(act)
                    .firstOrNull { it.id == NovaBrains.slotModelOf(value) }
            } else {
                NovaBrains.orEntries(act).firstOrNull { it.id == value }
            }
        } catch (e: Exception) { null }

    private fun slotDisplay(act: Activity, value: String): String {
        val bare = NovaBrains.slotModelOf(value)
        val fills = NovaBrains.Pick.values()
            .flatMap { NovaBrains.pickDefaultChain(it) }
        if (bare in fills) return NovaBrains.pickSlotFriendly(value)
        val entry = slotEntry(act, value)
        if (entry != null && entry.name.isNotEmpty()) return entry.name
        return NovaBrains.pickSlotFriendly(value)
    }

    private fun providersPayload(act: Activity): JSONObject {
        val chains = JSONObject()
        for (pick in NovaBrains.Pick.values()) {
            val rows = JSONArray()
            val chain = try { NovaBrains.pickChain(pick) }
                catch (e: Exception) { emptyList() }
            for ((index, value) in chain.withIndex()) {
                val entry = slotEntry(act, value)
                rows.put(JSONObject()
                    .put("id", value)
                    .put("label", NovaSettingsPicker.slotLabel(index))
                    .put("display", slotDisplay(act, value))
                    .put("price", NovaSettingsPicker.slotPriceLineFor(entry, pick))
                    .put("marks", JSONArray(NovaSettingsPicker.slotMarks(entry)))
                    .put("on", pick == NovaBrains.Pick.MAIN && index == 0))
            }
            chains.put(pick.name, rows)
        }
        val baked = try { NovaBakedKeys.bakedSlots() }
            catch (e: Exception) { emptySet() }
        val keyUsable = JSONObject()
        for (slot in baked) {
            keyUsable.put(slot, try { NovaVault.keyUsable(slot) }
                catch (e: Exception) { false })
        }
        val voiceId = try { NovaElevenLabs.voiceId() } catch (e: Exception) { "" }
        val speakingLine = try {
            val linuxSetUp = try {
                NovaVoiceStack.record(act.applicationContext).installed
            } catch (e: Exception) { false }
            NovaElevenLabs.servingLine(NovaElevenLabs.keyBaked(), linuxSetUp, voiceId)
        } catch (e: Exception) { "" }
        val voices = JSONArray()
        try {
            for (v in NovaElevenLabs.FREE_VOICES) {
                voices.put(JSONObject().put("name", v.name).put("id", v.id)
                    .put("picked", v.id == voiceId))
            }
        } catch (e: Exception) { }
        return JSONObject()
            .put("chains", chains)
            .put("keyUsable", keyUsable)
            .put("routerCanRun", try { NovaBrains.routerCanRun() }
                catch (e: Exception) { false })
            .put("roles", try { NovaBrains.rolesText(act) }
                catch (e: Exception) { "" })
            .put("activeSystem", try { NovaBrains.activeSystem() }
                catch (e: Exception) { "" })
            .put("status", providersStatus)
            .put("creditLine", providersCredit)
            .put("refreshing", providersRefreshing)
            .put("speaking", JSONObject()
                .put("line", speakingLine)
                .put("voiceId", voiceId)
                .put("voices", voices)
                .put("sampleStatus", NovaSettingsVoices.sampleStatus))
    }

    /** One JSON-backed log as rows, newest first (the Logs
     *  page's renderJsonLogSection read). */
    private fun logRows(
        entries: List<JSONObject>, lineFor: (JSONObject) -> String
    ): JSONArray {
        val out = JSONArray()
        for (e in entries.sortedByDescending { it.optLong("ts", 0L) }) {
            out.put(JSONObject()
                .put("line", lineFor(e).ifBlank { "Recorded event" })
                .put("stamp", NovaArchive.stampLine(e.optLong("ts", 0L)))
                .put("ts", e.optLong("ts", 0L)))
        }
        return out
    }

    private fun logsPayload(act: Activity): JSONObject {
        val out = JSONObject()
        val storeDir = try { NovaStore.currentFile()?.parentFile }
            catch (e: Exception) { null }
        val root = try { NovaStore.store() } catch (e: Exception) { null }
        if (storeDir == null) {
            out.put("summary", "Her store is not loaded yet, so there is nothing to show here. Open the chat once and come back.")
            out.put("usageLine", "")
            out.put("snapshots", JSONArray())
            out.put("gateLine", "").put("ledgerLine", "")
            out.put("cases", JSONArray()).put("proofs", JSONArray())
            out.put("journal", JSONArray()).put("activity", JSONArray())
            out.put("errorJournal", JSONArray())
            out.put("actions", JSONArray()).put("watchdog", JSONArray())
            out.put("blockers", JSONArray()).put("agentPerms", JSONArray())
            out.put("lawChanges", JSONArray()).put("audit", JSONArray())
            out.put("memory", JSONObject().put("count", 0).put("rows", JSONArray()))
            out.put("vault", JSONObject().put("count", 0)
                .put("rows", JSONArray()).put("exported", JSONArray()))
            return out
        }
        val usage = NovaArchive.usage(storeDir)
        val summary = try { NovaErrorJournal.summaryLine(storeDir) }
            catch (e: Exception) { "" }
        out.put("summary", summary.ifEmpty { "No failures logged yet." })
        out.put("usageLine",
            "${usage.journal.count} distinct failures kept as summaries " +
            "(cap ${usage.journal.capCount}) · " +
            "${NovaArchive.sizeLine(usage.journal.bytes)} of " +
            "${NovaArchive.sizeLine(usage.journal.capBytes)} · " +
            "${usage.snapshots.count} of ${usage.snapshots.capCount} snapshots · " +
            "${NovaArchive.sizeLine(usage.snapshots.bytes)} of " +
            NovaArchive.sizeLine(usage.snapshots.capBytes))
        val snaps = JSONArray()
        try {
            for (entry in NovaArchive.snapshotEntries(storeDir, newestFirst = true)) {
                val id = entry.optString("id", "")
                if (id.isEmpty()) continue
                snaps.put(JSONObject().put("id", id)
                    .put("name", entry.optString("name", "").ifEmpty { id })
                    .put("stamp", if (entry.optLong("ts", 0) > 0)
                        NovaArchive.stampLine(entry.optLong("ts", 0)) else "")
                    .put("ts", entry.optLong("ts", 0))
                    .put("size", NovaArchive.sizeLine(entry.optLong("bytes", 0)))
                    .put("bytes", entry.optLong("bytes", 0))
                    .put("reason", entry.optString("reason", "")))
            }
        } catch (e: Exception) { }
        out.put("snapshots", snaps)

        // Device proofs: gate state + ledger + cases (read and
        // export only, exactly as the archive page stands).
        out.put("gateLine", try {
            "Promotion gate tool: ${NovaLinux.gateToolState(act)} " +
                "(tool version ${NovaLinuxCore.GATE_TOOL_VERSION})"
        } catch (e: Exception) { "" })
        val chain = try { NovaDeviceProofs.readLedger(storeDir) }
            catch (e: Exception) { null }
        out.put("ledgerLine", if (chain == null) "" else
            "Promotion ledger: ${chain.entries.size} entries" +
                if (chain.problems.isEmpty()) " · chain verified"
                else " · CHAIN PROBLEM: ${chain.problems.joinToString(", ")} — affected legs derive HOLD")
        val cases = JSONArray()
        try {
            for (caseDir in NovaDeviceProofs.caseDirs(storeDir)) {
                val buildName = caseDir.parentFile?.name ?: ""
                val reportId = caseDir.name
                val report = NovaPromotionGate.readCaseReport(caseDir)
                val gateResult = report?.optJSONObject("gate_result")
                val reportLine = when {
                    report == null -> "no report yet — the case stays HOLD"
                    gateResult == null ->
                        "report exists; audit checker did not run — the case stays HOLD"
                    gateResult.optBoolean("promotable", false) ->
                        "audit record passed; report decision remains " +
                            report.optString("decision", "HOLD_DO_NOT_PROMOTE")
                    else -> "audit checker HOLD (" +
                        (gateResult.optJSONArray("violations")?.length() ?: 0) +
                        " violation(s))"
                }
                val index = NovaDeviceProofs.derivedIndex(
                    storeDir, NovaDeviceProofs.caseManifest(caseDir))
                cases.put(JSONObject().put("id", reportId)
                    .put("build", buildName)
                    .put("state", index.optString("build_state", "PENDING"))
                    .put("line", "Build $buildName · derived state " +
                        index.optString("build_state", "PENDING") +
                        " · $reportLine"))
            }
        } catch (e: Exception) { }
        out.put("cases", cases)
        out.put("proofs", cases)

        val activity = try {
            val arr = NovaJournal.entries()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } catch (e: Exception) { emptyList() }
        val activityRows = logRows(activity) { e ->
            listOf(e.optString("text"), e.optString("kind"), e.optString("stage"))
                .filter { it.isNotBlank() }.distinct().joinToString(" · ")
        }
        out.put("journal", activityRows)
        out.put("activity", activityRows)
        // Error journal rows: the collapsed failures themselves,
        // newest seen first (summary/usageLine above are its head).
        val errorRows = JSONArray()
        try {
            for (e in NovaErrorJournal.summary(storeDir)
                .sortedByDescending { it.lastSeen }) {
                val line = listOf(e.where, e.newest.ifBlank { e.sample })
                    .filter { it.isNotBlank() }.joinToString(" · ") +
                    if (e.count > 1) " ×" + e.count else ""
                errorRows.put(JSONObject()
                    .put("line", line.ifBlank { "Recorded failure" })
                    .put("stamp", NovaArchive.stampLine(e.lastSeen))
                    .put("ts", e.lastSeen)
                    .put("where", e.where)
                    .put("count", e.count))
            }
        } catch (e: Exception) { }
        out.put("errorJournal", errorRows)
        val actions = try {
            val arr = NovaJournal.actions()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } catch (e: Exception) { emptyList() }
        out.put("actions", logRows(actions) { e ->
            listOf(e.optString("text"), e.optString("status"))
                .filter { it.isNotBlank() }.joinToString(" · ")
        })

        val watchdog = JSONArray()
        try {
            val entries = NovaWatchdogLog.entries()
            for ((index, e) in entries.withIndex().reversed()) {
                watchdog.put(JSONObject().put("index", index)
                    .put("line", e.line)
                    .put("stamp", NovaArchive.stampLine(e.ts) + " · " + e.kind)
                    .put("ts", e.ts).put("kind", e.kind))
            }
        } catch (e: Exception) { }
        out.put("watchdog", watchdog)

        val blockers = JSONArray()
        try {
            val entries = NovaBlockerLog.entries()
            for ((index, e) in entries.withIndex().reversed()) {
                blockers.put(JSONObject().put("idx", index)
                    .put("line", e.line.ifBlank { e.detail.ifBlank { e.action } })
                    .put("stamp", NovaArchive.stampLine(e.ts))
                    .put("ts", e.ts).put("name", e.blockerName)
                    .put("road", e.road))
            }
        } catch (e: Exception) { }
        out.put("blockers", blockers)

        out.put("agentPerms", logRows(
            try { root?.let { NovaAgentPerms.logEntries(it) } ?: emptyList() }
            catch (e: Exception) { emptyList() }
        ) { e -> NovaAgentPerms.logLine(e) })
        out.put("lawChanges", logRows(
            try { root?.let { NovaLawsRegistry.logEntries(it) } ?: emptyList() }
            catch (e: Exception) { emptyList() }
        ) { e ->
            listOf(e.optString("action"), e.optString("lawId"), e.optString("by"))
                .filter { it.isNotBlank() }.joinToString(" · ")
        })

        val audit = JSONArray()
        try {
            val files = NovaArchive.auditDir(storeDir)
                .listFiles { f -> f.isFile && f.name.matches(Regex("audit-\\d{4}\\.jsonl")) }
                ?.sortedByDescending { it.name } ?: emptyList()
            for (file in files) {
                audit.put(JSONObject().put("name", file.name)
                    .put("stamp", NovaArchive.stampLine(file.lastModified()))
                    .put("size", NovaArchive.sizeLine(file.length())))
            }
        } catch (e: Exception) { }
        out.put("audit", audit)

        // Memory + knowledge index rows (Cabinet index), and
        // the vault Markdown index + exported index.
        val cabinetIndex = try {
            NovaCabinetHome.buildIndex(storeDir, root ?: NovaStore.store())
        } catch (e: Exception) { null }
        val nodes = cabinetIndex?.let { NovaCabinetHome.nodesOf(it) }
            ?: emptyList()
        val memories = NovaCabinetHome.newestFirst(
            nodes.filter { it.section == "memory" })
        val memRows = JSONArray()
        for (node in memories) {
            memRows.put(JSONObject().put("line", node.l0)
                .put("sub", listOfNotNull(
                    node.l2.takeIf { it.startsWith("vault:") }
                        ?.removePrefix("vault:"),
                    NovaCabinetHome.stampLine(node.created)
                        .takeIf { it.isNotEmpty() }
                ).joinToString(" · ")))
        }
        out.put("memory", JSONObject().put("count", memories.size)
            .put("rows", memRows))
        val knowledge = NovaCabinetHome.newestFirst(
            nodes.filter { it.section == "knowledge" })
        val knowRows = JSONArray()
        for (node in knowledge) {
            knowRows.put(JSONObject().put("line", node.l0)
                .put("sub", node.l2.removePrefix("vault:") + " · " +
                    NovaCabinetHome.stampLine(node.created)))
        }
        out.put("knowledge", JSONObject().put("count", knowledge.size)
            .put("rows", knowRows))

        val vaultRows = JSONArray()
        try {
            for (file in indexedVaultMarkdown(storeDir)) {
                val relative = try {
                    file.relativeTo(NovaMemoryVault.rootDir(storeDir)).path
                        .replace(File.separatorChar, '/')
                } catch (e: Exception) { file.name }
                vaultRows.put(JSONObject().put("path", relative)
                    .put("stamp", NovaArchive.stampLine(file.lastModified()))
                    .put("size", NovaArchive.sizeLine(file.length())))
            }
        } catch (e: Exception) { }
        val exported = JSONArray()
        try {
            for (e in NovaArchive.exports(storeDir)) {
                val ts = e.optLong("ts", 0)
                exported.put(JSONObject()
                    .put("displayName", e.optString("displayName", ""))
                    .put("holds", e.optString("holds", ""))
                    .put("stamp", if (ts > 0) NovaArchive.stampLine(ts) else ""))
            }
        } catch (e: Exception) { }
        out.put("vault", JSONObject().put("count", vaultRows.length())
            .put("rows", vaultRows).put("exported", exported))
        return out
    }

    /** Vault Markdown enumeration with canonical containment
     *  (the Logs page's indexedVaultMarkdown, same rule). */
    private fun indexedVaultMarkdown(storeDir: File): List<File> {
        val vault = NovaMemoryVault.rootDir(storeDir)
        if (!vault.isDirectory) return emptyList()
        val base = vault.canonicalFile
        val prefix = base.path + File.separator
        val out = mutableListOf<File>()
        fun visit(dir: File, depth: Int) {
            if (depth > 20) return
            val canonical = try { dir.canonicalFile } catch (e: Exception) { return }
            if (canonical != base && !canonical.path.startsWith(prefix)) return
            val children = try { dir.listFiles() } catch (e: Exception) { null }
                ?: return
            for (child in children) {
                if (child.isDirectory) visit(child, depth + 1)
                else if (child.isFile &&
                    child.extension.equals("md", ignoreCase = true)) out.add(child)
            }
        }
        visit(base, 0)
        return out.sortedWith(
            compareByDescending<File> { it.lastModified() }
                .thenBy { it.name.lowercase() })
    }

    /** Connectors catalogue: tile census + descriptions from
     *  NovaConnectors; connected/status read from each door's
     *  own seam (the tile lambdas' targets, activity-free). */
    private fun connectorsPayload(): JSONArray {
        val out = JSONArray()
        for (t in NovaConnectors.TILES) {
            out.put(JSONObject().put("id", t.id).put("name", t.name)
                .put("group", t.group)
                .put("desc", NovaConnectors.DESCRIPTIONS[t.id] ?: "")
                .put("connected", connectorDoorState(t.id) == "CONNECTED")
                .put("state", connectorDoorState(t.id))
                .put("status", connectorStatus(t.id))
                .put("revocable", t.disconnect != null))
        }
        return out
    }

    private fun connectorDoorState(id: String): String = try {
        when (id) {
            "agentmail" -> NovaSettingsEmail.doorState()
            "github" -> NovaSettingsGithub.doorState()
            "plaid" -> NovaSettingsPlaid.doorState()
            "spotify" -> NovaSettingsSpotify.doorState()
            "dropbox" -> NovaSettingsDropbox.doorState()
            "zoom" -> NovaSettingsZoom.doorState()
            "instagram" -> NovaSettingsInstagram.doorState()
            "facebook" -> NovaSettingsFacebook.doorState()
            "messenger" -> NovaSettingsMessenger.doorState()
            "youtube" -> NovaSettingsYouTube.doorState()
            "x" -> NovaSettingsX.doorState()
            "tiktok" -> NovaSettingsTikTok.doorState()
            "whatsapp" -> NovaSettingsWhatsApp.doorState()
            "linkedin" -> NovaSettingsLinkedIn.doorState()
            "slack" -> NovaSettingsSlack.doorState()
            "notion" -> NovaSettingsNotion.doorState()
            else -> "NOT_CONNECTED"
        }
    } catch (e: Exception) { "NOT_CONNECTED" }

    private fun connectorStatus(id: String): String = try {
        when (id) {
            "agentmail" -> NovaSettingsEmail.statusText()
            "github" -> NovaSettingsGithub.statusText()
            "plaid" -> NovaSettingsPlaid.statusText()
            "spotify" -> NovaSettingsSpotify.statusText()
            "dropbox" -> NovaSettingsDropbox.statusText()
            "zoom" -> NovaSettingsZoom.statusText()
            "instagram" -> NovaSettingsInstagram.statusText()
            "facebook" -> NovaSettingsFacebook.statusText()
            "messenger" -> NovaSettingsMessenger.statusText()
            "youtube" -> NovaSettingsYouTube.statusText()
            "x" -> NovaSettingsX.statusText()
            "tiktok" -> NovaSettingsTikTok.statusText()
            "whatsapp" -> NovaSettingsWhatsApp.statusText()
            "linkedin" -> NovaSettingsLinkedIn.statusText()
            "slack" -> NovaSettingsSlack.statusText()
            "notion" -> NovaSettingsNotion.statusText()
            else -> ""
        }
    } catch (e: Exception) { "" }

    private fun connectorDisconnect(id: String): Boolean = try {
        when (id) {
            "agentmail" -> NovaSettingsEmail.disconnect()
            "github" -> NovaSettingsGithub.disconnect()
            "plaid" -> NovaSettingsPlaid.disconnect()
            "spotify" -> NovaSettingsSpotify.disconnect()
            "dropbox" -> NovaSettingsDropbox.disconnect()
            "zoom" -> NovaSettingsZoom.disconnect()
            "youtube" -> NovaSettingsYouTube.disconnect()
            "x" -> NovaSettingsX.disconnect()
            "linkedin" -> NovaSettingsLinkedIn.disconnect()
            "slack" -> NovaSettingsSlack.disconnect()
            "notion" -> NovaSettingsNotion.disconnect()
            else -> return false
        }
        true
    } catch (e: Exception) { false }

    @JavascriptInterface
    fun settingsSet(field: String, valueJson: String): String {
        return try {
            ensurePhoneChat()?.let { return err(it) }
            val act = ctx as Activity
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
                    // Normalise the split-bubbles / panel fields
                    // to the shapes their native readers hold:
                    // yourBubbles/novaBubbles are "on"/"off"
                    // strings, tabOrder an array of tab ids
                    // (NovaPanelLogic's persisted shape),
                    // panelLabeled a boolean.
                    val value: Any? = when (f) {
                        "yourBubbles", "novaBubbles" -> when (v) {
                            is Boolean -> if (v) "on" else "off"
                            else -> if (v.toString().lowercase() in
                                listOf("off", "false", "0")) "off" else "on"
                        }
                        "tabOrder" -> when (v) {
                            is JSONArray -> NovaPanelLogic.tabOrderArray(
                                NovaPanelLogic.tabOrder(v))
                            else -> return err("tabOrder needs an array of tab ids")
                        }
                        "panelLabeled", "liveLoopbackTest", "notifications" ->
                            when (v) {
                                is Boolean -> v
                                else -> v.toString().lowercase() in
                                    listOf("true", "on", "1", "yes")
                            }
                        else -> v
                    }
                    st.put(f, value); NovaStore.saveNow()
                    // Wiring spec 3: voice changes publish to
                    // shared brain sync so the PC row goes live.
                    if (f == "voice" || f == "voiceName" || f == "voiceURI" || f == "voiceSpeed")
                        NovaPcTerminal.publishVoiceState(ctx, st.optString("voiceName", st.optString("voice", "")))
                    // The pages' own side effects: theme applies
                    // live + journals (setTheme's leg, minus the
                    // native recreate — the face re-reads), the
                    // speaking-voice pick journals, notifications
                    // journals, picture size journals.
                    when (f) {
                        "theme" -> {
                            try { NovaTheme.applyFromStore() } catch (e: Exception) { }
                            NovaJournal.logAction(when (value.toString()) {
                                "light" -> "Appearance: Light theme"
                                "system" -> "Appearance: System theme"
                                else -> "Appearance: Dark theme"
                            }, "done")
                        }
                        "speakVoiceId" -> NovaJournal.logAction(
                            "ElevenLabs voice id set in Settings (Providers, Voice)", "done")
                        "notifications" -> NovaJournal.logAction(
                            if (value == true) "Notifications turned on"
                            else "Notifications turned off", "done")
                        "avatarSize" -> NovaJournal.logAction(
                            "Her picture size: $value", "done")
                    }
                    if (f == "theme") act.runOnUiThread { pushLoad() }
                }
                else -> return err("no real door for setting: $f")
            }
            JSONObject().put("ok", true).put("field", f).toString()
        } catch (e: Exception) {
            err("settings write threw " + e.javaClass.simpleName + ": " + (e.message ?: ""))
        }
    }

    /** Every settings verb, running the real native door.
     *  Arg shapes: plain string, or JSON where the verb names
     *  fields. Secret args (PIN/key/token/password) transit
     *  only into the door that spends them — never stored in
     *  bridge state, never echoed in a reply or journal. */
    @JavascriptInterface
    fun settingsAction(action: String, arg: String): String {
        return try {
            val act = ctx as? Activity ?: return err("settings door needs the phone face")
            when (action.trim()) {
                // ---------- report / help (native doors) ----------
                "report" -> {
                    // The Report page's compose door: mailto with
                    // NO address, subject + version/device body
                    // (NovaSettingsMore.reportBody) — nothing
                    // sent until he sends it in the mail app.
                    val prof = try {
                        JSONObject(NovaDeviceProfile.profileJson(act))
                    } catch (e: Exception) { JSONObject() }
                    val version = try {
                        act.packageManager.getPackageInfo(act.packageName, 0)
                            .versionName ?: ""
                    } catch (e: Exception) { "" }
                    var opened = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            val i = Intent(Intent.ACTION_SENDTO).apply {
                                data = Uri.parse("mailto:")
                                putExtra(Intent.EXTRA_SUBJECT,
                                    "Nova issue report — $version")
                                val words = argStr(arg, "message", "text", "words")
                                val body = NovaSettingsMore.reportBody(version, prof)
                                putExtra(Intent.EXTRA_TEXT,
                                    if (words.isEmpty()) body
                                    else body.replaceFirst(
                                        "What happened:",
                                        "What happened:\n" + words))
                            }
                            act.startActivity(i); opened = true
                        } catch (e: Exception) { }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (opened) ok("mail app opened — nothing sent until you send it")
                    else err("Could not open a mail app for the report")
                }
                "help" -> {
                    // The Help page's send door: her mail road
                    // (NovaSupportMail.sendSupport), outcome
                    // named in helpStatus + pushed on completion.
                    val words = argStr(arg, "text", "words", "message")
                    if (words.isEmpty())
                        return err("Write what's wrong first — the words are the report.")
                    helpStatus = "Sending…"
                    NovaSupportMail.sendSupport(act, words) { sent, word ->
                        helpStatus = if (sent)
                            "Sent — your words are on their way to Airon by email."
                        else
                            "That email did not go — $word You can still reach him through the door below: write from your own email."
                        pushLoad()
                    }
                    ok("sending by email…")
                }
                "helpOwnEmail" -> {
                    var opened = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            val i = Intent(Intent.ACTION_SENDTO).apply {
                                data = Uri.parse(
                                    "mailto:" + NovaSupportMail.SUPPORT_ADDRESS)
                                putExtra(Intent.EXTRA_SUBJECT, "Nova support")
                            }
                            act.startActivity(i); opened = true
                        } catch (e: Exception) { }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (opened) ok("mail app opened — nothing filled in or sent until you send it")
                    else err("Could not open a mail app")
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
                                    val launch = Intent(Intent.ACTION_MAIN).apply {
                                        setClassName(act.packageName, "com.nova.agent.NovaPowersPaneActivity")
                                        addCategory(Intent.CATEGORY_LAUNCHER)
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
                    ok(msg)
                }
                "blockerDelete" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val idx = argInt(arg, "idx", "index")
                        ?: return err("blocker index missing")
                    val done = try { NovaBlockerLog.deleteAt(idx) }
                        catch (e: Exception) { false }
                    if (done) ok("blocker entry deleted")
                    else err("no blocker entry at that index")
                }
                "logout" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    // The real sign-out door (returnToAccountGate's
                    // order): reseal, save, sign out, recreate —
                    // the recreation lands on the account gate.
                    try { NovaReseal.onAccountChanged("", act.filesDir) }
                    catch (e: Exception) { }
                    NovaStore.saveNow()
                    NovaAccounts.signOut()
                    act.runOnUiThread { act.recreate() }
                    ok("signed out on this phone — data stays sealed under your account")
                }

                // ---------- app lock / avatar / colour picks ----------
                "applockOn" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val id = NovaAccounts.sessionId()
                    NovaAppLock.setEnabled(act.filesDir, id, true)
                    if (NovaAppLock.enabled(act.filesDir, id))
                        ok("App lock is on — the next cold start or return from background will ask for your PIN first.")
                    else err("That did not save — app lock is still off.")
                }
                "applockOff" -> {
                    // Disarming is gated by the account PIN
                    // (attemptPin, backoff included) — arg is
                    // the PIN, spent here and nowhere else.
                    ensurePhoneChat()?.let { return err(it) }
                    val id = NovaAccounts.sessionId()
                    val pin = argStr(arg, "pin")
                    if (pin.isEmpty())
                        return err("Enter your account PIN to turn app lock off.")
                    val r = NovaAccounts.attemptPin(id, pin)
                    if (!r.ok) return err(r.reason)
                    NovaAppLock.setEnabled(act.filesDir, id, false)
                    if (!NovaAppLock.enabled(act.filesDir, id))
                        ok("App lock is off.")
                    else err("That did not save — app lock is still on.")
                }
                "avatarPick" -> {
                    act.runOnUiThread {
                        try {
                            act.startActivityForResult(
                                Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("image/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                                NovaMainActivity.AVATAR_PICK_REQUEST)
                        } catch (e: Exception) {
                            NovaChat.surfaceNote("Could not open your photos just now — your icon is unchanged.")
                        }
                    }
                    ok("photo picker open")
                }
                "avatarRemove" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (NovaAccounts.removeIconPhoto())
                        ok("photo removed — your letter on your colour stands everywhere")
                    else err("no photo icon to remove, or it could not be removed")
                }
                "acctPick" -> {
                    // JSON {field, idx}: the four colour picks on
                    // the account record (idx -1 = automatic for
                    // the three bubble/font picks).
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg) ?: return err("acctPick needs {field, idx}")
                    val field = j.optString("field", "")
                    val idx = j.optInt("idx", Int.MIN_VALUE)
                    if (idx == Int.MIN_VALUE) return err("pick index missing")
                    val id = NovaAccounts.sessionId()
                    val done = when (field) {
                        "avatarColor" -> NovaAccounts.setAvatarColor(id, idx)
                        "hisFontColor" -> NovaAccounts.setHisFontColor(id, idx)
                        "novaBubbleColor" -> NovaAccounts.setNovaBubbleColor(id, idx)
                        "novaFontColor" -> NovaAccounts.setNovaFontColor(id, idx)
                        else -> return err("no real door for colour pick: $field")
                    }
                    if (done) ok("colour pick saved")
                    else err("that colour pick did not save")
                }

                // ---------- providers ----------
                "pickSlot" -> {
                    // JSON {pick, index, id}: set (or append, when
                    // index stands past the chain's end) a chain
                    // slot — the picker row tap's write.
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg) ?: return err("pickSlot needs {pick, index, id}")
                    val pick = try {
                        NovaBrains.Pick.valueOf(
                            j.optString("pick", "MAIN").uppercase())
                    } catch (e: Exception) {
                        return err("unknown pick: " + j.optString("pick", ""))
                    }
                    val index = j.optInt("index", 0)
                    val id = j.optString("id", "").trim()
                    if (id.isEmpty()) return err("model id missing — nothing changed")
                    if (index >= NovaBrains.pickChain(pick).size)
                        NovaBrains.addPickSlot(pick, id)
                    else NovaBrains.setPickSlot(pick, index, id)
                    ok("model set", JSONObject().put("pick", pick.name)
                        .put("index", index).put("id", id))
                }
                "pickDelete" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg) ?: return err("pickDelete needs {pick, index}")
                    val pick = try {
                        NovaBrains.Pick.valueOf(
                            j.optString("pick", "MAIN").uppercase())
                    } catch (e: Exception) {
                        return err("unknown pick: " + j.optString("pick", ""))
                    }
                    val index = j.optInt("index", -1)
                    if (NovaBrains.pickChain(pick).size <= 1)
                        return err("a chain's last row cannot be deleted — the chain never empties")
                    NovaBrains.removePickSlot(pick, index)
                    ok("fallback removed")
                }
                "modelSearch" -> {
                    // The armed picker's list: visibleEntries over
                    // the OpenRouter catalogue, grouped rows with
                    // price, marks, capability line and note.
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg)
                    val query = j?.optString("q", "")?.ifEmpty {
                        j.optString("query", "") } ?: arg.trim()
                    val entries = try { NovaBrains.orEntries(act) }
                        catch (e: Exception) { emptyList() }
                    val vis = NovaSettingsPicker.visibleEntries(
                        "openrouter", entries, query)
                    val mainHead = try {
                        NovaBrains.pickSlot(NovaBrains.Pick.MAIN, 0)
                    } catch (e: Exception) { "" }
                    val rows = JSONArray()
                    var capped = 0
                    for (e in vis) {
                        if (rows.length() >= NovaSettingsPicker.MAX_ROWS) {
                            capped++; continue
                        }
                        val isOn = NovaBrains.slotDoorOf(mainHead) == "openrouter" &&
                            NovaBrains.slotModelOf(mainHead) == e.id
                        rows.put(JSONObject().put("id", e.id)
                            .put("name", e.name)
                            .put("section", NovaSettingsPicker.modelSection(e))
                            .put("price", NovaSettingsPicker.slotPriceLineFor(e))
                            .put("marks", JSONArray(
                                NovaSettingsPicker.capabilityMarks(e)))
                            .put("capabilityLine",
                                NovaSettingsPicker.capabilityLine(e))
                            .put("note", NovaSettingsPicker.fiveWordNote(e))
                            .put("on", isOn))
                    }
                    ok(if (rows.length() == 0) "No models match — try a shorter search."
                       else rows.length().toString() + " models",
                        JSONObject().put("results", rows).put("capped", capped)
                            .put("keyMissing", !try { NovaBrains.routerCanRun() }
                                catch (e: Exception) { false }))
                }
                "providersRefresh" -> {
                    // The picker Refresh button's legs, on a
                    // thread; status/credit land in the payload
                    // and the completion pushes a reload.
                    ensurePhoneChat()?.let { return err(it) }
                    if (providersRefreshing) return ok("Refreshing…")
                    providersRefreshing = true
                    providersStatus = "Refreshing…"
                    Thread {
                        val notes = mutableListOf<String>()
                        val baked = try { NovaBakedKeys.bakedSlots() }
                            catch (e: Exception) { emptySet() }
                        val offeredNow = NovaSettingsPicker.offeredProviders(baked)
                        try {
                            val r = NovaBrains.refreshCatalogs(act)
                            notes.addAll(
                                if ("google" in offeredNow) r.notes
                                else r.notes.filter {
                                    !it.startsWith("Gemini list is the bundled snapshot") })
                        } catch (e: Exception) {
                            notes.add("Catalogue refresh failed (${e.message}) — keeping the previous lists.")
                        }
                        providersStatus = notes.joinToString(" ")
                        pushLoad()
                        val credit = try { NovaBrains.fetchOpenRouterCredit() }
                            catch (e: Exception) { null }
                        if (credit != null) providersCredit = credit.line
                        providersRefreshing = false
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Refreshing…")
                }
                "voiceSample" -> {
                    // A shelf voice's sample (arg = voice id; the
                    // standing pick when empty), through the one
                    // speak road. A sample never writes the pick.
                    ensurePhoneChat()?.let { return err(it) }
                    val wanted = argStr(arg, "voiceId", "id")
                        .ifEmpty { NovaElevenLabs.voiceId() }
                    val voice = NovaElevenLabs.FREE_VOICES
                        .firstOrNull { it.id == wanted }
                    val name = voice?.name ?: "her voice"
                    NovaSettingsVoices.sampleStatus = "Playing $name's sample…"
                    val appCtx = act.applicationContext
                    Thread {
                        val line = if (voice != null)
                            NovaElevenLabs.sampleLine(voice)
                        else NovaElevenLabs.sampleLine(
                            NovaElevenLabs.FreeVoice(name, wanted))
                        val engine = try {
                            NovaVoiceStack.speakInVoice(appCtx, line, wanted)
                        } catch (e: Exception) { null }
                        NovaSettingsVoices.sampleStatus = if (engine != null)
                            "That was $name."
                        else
                            "$name's sample could not play — " +
                                (NovaElevenLabs.lastError
                                    ?: "her ElevenLabs voice could not serve") +
                                ". No other voice was used."
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Playing $name's sample…")
                }

                // ---------- logs / snapshots / proofs ----------
                "logExportJournal" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val storeDir = NovaStore.currentFile()?.parentFile
                        ?: return err("Her store is not loaded yet — nothing to export.")
                    val result = NovaArchive.exportJournal(
                        storeDir, NovaArchive.MediaStorePublisher(act))
                    if (result.ok) ok("Exported the error journal as " +
                        result.displayName +
                        " — it's in your Download/Nova-Exports folder.")
                    else err("Exporting the error journal hit a problem: " +
                        result.error + " — nothing was published.")
                }
                "snapshotDetails" -> {
                    // The full-details form (NovaSaveDetails'
                    // eight fields) for one snapshot id.
                    ensurePhoneChat()?.let { return err(it) }
                    val storeDir = NovaStore.currentFile()?.parentFile
                        ?: return err("Her store is not loaded yet.")
                    val id = argStr(arg, "id")
                    val snaps = NovaArchive.snapshotEntries(storeDir, newestFirst = true)
                    val entry = snaps.firstOrNull { it.optString("id", "") == id }
                        ?: return err("That snapshot could not be found.")
                    val name = entry.optString("name", "").ifEmpty { id }
                    val reason = entry.optString("reason", "")
                    val ts = entry.optLong("ts", 0)
                    val storedBody = NovaSnapshots.snapshotDir(storeDir, id)
                        ?.let { File(it, "store.json") }
                        ?.let { try { it.readText(Charsets.UTF_8) }
                            catch (e: Exception) { null } }
                    val fields = NovaSaveDetails.archiveFields(
                        why = reason.ifEmpty { null },
                        belongs = NovaSaveDetails.archiveBelongs(name, reason),
                        lastDone = NovaSaveDetails.lastDoneFromBody(storedBody),
                        savedLine = if (ts > 0) NovaArchive.stampLine(ts)
                            else NovaSaveDetails.NOT_RECORDED,
                        sizeLine = NovaArchive.sizeLine(entry.optLong("bytes", 0)),
                        totalLine = NovaArchive.sizeLine(
                            snaps.sumOf { it.optLong("bytes", 0) }),
                        count = snaps.size
                    )
                    val lines = JSONArray()
                    for ((label, value) in NovaSaveDetails.lines(fields)) {
                        lines.put(JSONObject().put("label", label)
                            .put("value", value)
                            .put("line", "$label — $value"))
                    }
                    ok(name, JSONObject().put("details", lines).put("id", id))
                }
                "snapshotExport" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val storeDir = NovaStore.currentFile()?.parentFile
                        ?: return err("Her store is not loaded yet — nothing to export.")
                    val id = argStr(arg, "id")
                    val result = NovaArchive.exportSnapshot(
                        storeDir, id, NovaArchive.MediaStorePublisher(act))
                    if (result.ok) ok("Exported as " + result.displayName +
                        " — it's in your Download/Nova-Exports folder.")
                    else err("Exporting hit a problem: " + result.error)
                }
                "snapshotRestore" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val storeDir = NovaStore.currentFile()?.parentFile
                        ?: return err("Her store is not loaded yet — nothing restored.")
                    val id = argStr(arg, "id")
                    val outcome = try {
                        NovaSnapshots.restore(storeDir, id, ownerRequested = true)
                    } catch (e: Exception) { null }
                    when (outcome) {
                        NovaSnapshots.Outcome.RESTORED -> {
                            pushLoadDelayed(300)
                            ok("Restored. Where she was just now was snapshotted first, so you can come back from this same list.")
                        }
                        NovaSnapshots.Outcome.REFUSED_HEALTHY ->
                            err("That restore was refused: her current state is healthy and settled, and nothing was changed.")
                        NovaSnapshots.Outcome.DEFERRED_MOVING ->
                            err("That restore is held for a moment: her state is mid-write right now. Nothing was changed — try again in a few seconds.")
                        NovaSnapshots.Outcome.NOT_FOUND ->
                            err("That snapshot could not be found, so nothing was restored.")
                        else ->
                            err("That restore could not be carried out, so nothing was changed.")
                    }
                }
                "proofExport" -> {
                    // Arg: the case id (build read off its case
                    // dir), or JSON {versionCode, versionName, id}.
                    ensurePhoneChat()?.let { return err(it) }
                    val storeDir = NovaStore.currentFile()?.parentFile
                        ?: return err("Her store is not loaded yet — nothing to export.")
                    val j = argJson(arg)
                    var vc = j?.optInt("versionCode", 0) ?: 0
                    var vn = j?.optString("versionName", "") ?: ""
                    val reportId = argStr(arg, "id", "reportId")
                    if (vc == 0 || vn.isEmpty()) {
                        val caseDir = NovaDeviceProofs.caseDirs(storeDir)
                            .firstOrNull { it.name == reportId }
                            ?: return err("That verification case is not stored.")
                        val parts = (caseDir.parentFile?.name ?: "")
                            .split("-", limit = 2)
                        vc = parts.getOrNull(0)?.toIntOrNull() ?: 0
                        vn = parts.getOrNull(1) ?: ""
                    }
                    val result = NovaArchive.exportDeviceProofCase(
                        storeDir, vc, vn, reportId,
                        NovaArchive.MediaStorePublisher(act))
                    if (result.ok) ok("Exported the device-proof case as " +
                        result.displayName +
                        " — it's in your Download/Nova-Exports folder.")
                    else err("Exporting the case hit a problem: " +
                        result.error + " — nothing was published.")
                }
                "watchdogDelete" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val idx = argInt(arg, "index", "idx")
                        ?: return err("watchdog index missing")
                    val done = try { NovaWatchdogLog.deleteAt(idx) }
                        catch (e: Exception) { false }
                    if (done) ok("watchdog entry deleted — only the record")
                    else err("no watchdog entry at that index")
                }

                // ---------- connectors / AgentMail ----------
                "connectorOpen" -> {
                    // A disconnected connector's Connect door:
                    // its native detail page is where connecting
                    // lives (no generic connect verb stands).
                    ensurePhoneChat()?.let { return err(it) }
                    val id = argStr(arg, "id")
                    val tile = NovaConnectors.tile(id)
                        ?: return err("unknown connector: $id")
                    openNative("connector", id)
                    ok("opening " + tile.name + " — connect it on its page")
                }
                "connectorRevoke" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val id = argStr(arg, "id")
                    val tile = NovaConnectors.tile(id)
                        ?: return err("unknown connector: $id")
                    if (tile.disconnect == null)
                        return err(tile.name +
                            " holds no credential on this phone to revoke — nothing was changed.")
                    if (connectorDisconnect(id))
                        ok(tile.name + " disconnected — the saved credential was removed")
                    else err(tile.name + " could not be disconnected")
                }
                "agentmailConnect" -> {
                    // With a key in arg: connectWithKey (verifies
                    // live; the key transits only into the vault
                    // door). Without: the chat connect card, as
                    // the Email page's Connect tap fires it.
                    ensurePhoneChat()?.let { return err(it) }
                    val key = argStr(arg, "key")
                    if (key.isEmpty()) {
                        NovaAgentMailDoor.postCard()
                        ok("AgentMail setup card is in chat — enter the key on its masked field")
                    } else {
                        NovaSettingsEmail.connectWithKey(key) { result ->
                            if (!result.ok) NovaChat.surfaceNote(
                                "AgentMail did not connect: " + result.reason)
                            pushLoad()
                        }
                        ok("checking the key with AgentMail…")
                    }
                }
                "agentmailVerify" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaSettingsEmail.verify { result ->
                        if (!result.ok) NovaChat.surfaceNote(
                            "AgentMail verification failed: " + result.reason)
                        pushLoad()
                    }
                    ok("Checking with AgentMail…")
                }
                "agentmailDisconnect" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaSettingsEmail.disconnect()
                    ok("AgentMail disconnected — the saved key was removed from the vault.")
                }

                // ---------- MCP servers ----------
                "mcpAdd" -> {
                    // JSON {name, url, token} — the editor's Add
                    // leg, same validation lines. The token
                    // transits into the server list only.
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg) ?: return err("mcpAdd needs {name, url, token}")
                    val name = j.optString("name", "").trim()
                    val url = j.optString("url", "").trim()
                    val token = j.optString("token", "").trim()
                    when {
                        name.isEmpty() -> {
                            mcpStatus = "Not added — the server needs a name."
                            err(mcpStatus)
                        }
                        !url.startsWith("http://") && !url.startsWith("https://") -> {
                            mcpStatus = "Not added — the address must start with http:// or https://."
                            err(mcpStatus)
                        }
                        else -> {
                            NovaMcp.saveServers(NovaMcp.upsertServer(
                                NovaMcp.loadServers(),
                                NovaMcp.Server(name, url, token)))
                            mcpStatus = "Added $name. She can use it from her next MCP call on."
                            ok(mcpStatus)
                        }
                    }
                }
                "mcpRemove" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val name = argStr(arg, "name")
                    if (name.isEmpty()) return err("server name missing")
                    NovaMcp.saveServers(NovaMcp.removeServer(
                        NovaMcp.loadServers(), name))
                    mcpStatus = "Removed $name."
                    ok(mcpStatus)
                }
                "mcpPrepare" -> {
                    // The Droid prepare leg: name/address filled
                    // for the face's form; the key is his paste.
                    mcpStatus = "Droid address filled in. Paste the MCP key from Droid, then add the server."
                    ok(mcpStatus, JSONObject()
                        .put("name", NovaMcp.DROID_SERVER_NAME)
                        .put("url", NovaMcp.DROID_MCP_URL))
                }

                // ---------- OpenCode link ----------
                "ocCheck" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaOpenCodeLink.checkNow(act) { _, _ -> pushLoad() }
                    ok("Checking the connection…")
                }
                "ocPair" -> {
                    // The redemption road: pairFromLink on a
                    // thread, report in ocPairMessage, first
                    // check on success. The link/code in arg
                    // transits only into the pairing door.
                    ensurePhoneChat()?.let { return err(it) }
                    val raw = argStr(arg, "link", "code", "raw")
                    if (raw.isEmpty())
                        return err("Paste the pairing link first — nothing paired.")
                    ocPairMessage = "Pairing…"
                    Thread {
                        val (paired, report) = try {
                            NovaOpenCodeLink.pairFromLink(act, raw)
                        } catch (e: Exception) {
                            false to "The pairing itself failed: " +
                                (e.message ?: "unknown") + "."
                        }
                        ocPairMessage = if (paired) "" else report
                        if (paired) NovaOpenCodeLink.checkNow(act, null)
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Pairing…")
                }
                "ocSeat" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val on = argBool(arg)
                    val refusal = NovaOpenCodeLink.setSeat(
                        NovaOpenCodeLink.ocRoot(), on)
                    if (refusal == null) {
                        NovaOpenCodeLink.saveOc()
                        NovaOpenCodeLink.journalOc("switch",
                            NovaOpenCodeLink.switchJournalLine("group seat", on))
                        NovaJournal.logAction(
                            "OpenCode group seat switch " +
                                if (on) "ON" else "OFF", "done")
                        ocSwitchMessage = ""
                        ok("OpenCode in the group " + if (on) "on" else "off")
                    } else {
                        ocSwitchMessage = refusal
                        err(refusal)
                    }
                }
                "ocSteer" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val on = argBool(arg)
                    val refusal = NovaOpenCodeLink.setSteer(
                        NovaOpenCodeLink.ocRoot(), on)
                    if (refusal == null) {
                        NovaOpenCodeLink.saveOc()
                        NovaOpenCodeLink.journalOc("switch",
                            NovaOpenCodeLink.switchJournalLine("steering", on))
                        NovaJournal.logAction(
                            "OpenCode steering switch " +
                                if (on) "ON" else "OFF", "done")
                        ocSwitchMessage = ""
                        ok("Steering from the room " + if (on) "on" else "off")
                    } else {
                        ocSwitchMessage = refusal
                        err(refusal)
                    }
                }
                "ocReadSession" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    Thread {
                        try { NovaOpenCodeSeat.pollNow(act, force = true) }
                        catch (e: Exception) { }
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Reading the session…")
                }
                "ocReadSessions" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    ocSessionsMessage = "Reading the sessions…"
                    Thread {
                        val sessions = try {
                            NovaOpenCodeLink.fetchSessions(
                                NovaOpenCodeLink.HttpOpenCodeTransport())
                        } catch (e: Exception) { null }
                        if (sessions == null) {
                            ocSessionsMessage =
                                "The sessions did not answer — check the connection first."
                            ocSessions = emptyList()
                        } else {
                            ocSessionsMessage = "Tap a session to designate it:"
                            ocSessions = sessions
                        }
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Reading the sessions…")
                }
                "ocDesignate" -> {
                    // JSON {id, title} or plain session id (title
                    // read off the last sessions read).
                    ensurePhoneChat()?.let { return err(it) }
                    val id = argStr(arg, "id", "sessionId")
                    if (id.isEmpty()) return err("session id missing")
                    val title = argJson(arg)?.optString("title", "")
                        ?.ifEmpty { null }
                        ?: ocSessions.firstOrNull { it.id == id }?.title
                        ?: ""
                    NovaOpenCodeLink.setDesignated(
                        NovaOpenCodeLink.ocRoot(), id, title)
                    NovaOpenCodeLink.saveOc()
                    NovaOpenCodeLink.journalOc("designated",
                        NovaOpenCodeLink.crossingLine("door",
                            "Harlem designated the session \"$title\" for the OpenCode seat."))
                    ocSessions = emptyList()
                    ocSessionsMessage = ""
                    ok("The seat fronts the session \"$title\".")
                }
                "ocPerm" -> {
                    // JSON {id, reply} — reply once/always/reject,
                    // his tap's exact value crosses.
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg) ?: return err("ocPerm needs {id, reply}")
                    val id = j.optString("id", "")
                    val reply = j.optString("reply", "")
                    if (id.isEmpty() || reply.isEmpty())
                        return err("permission id and reply are both needed")
                    Thread {
                        val (done, report) = try {
                            NovaOpenCodeSeat.answerPermission(act, id, reply)
                        } catch (e: Exception) {
                            false to "The answer itself failed: " +
                                (e.message ?: "unknown") + "."
                        }
                        ocAnswerMessage = if (done) "" else report
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Answering…")
                }
                "ocAnswer" -> {
                    // JSON {id, answers:[...]} in his words.
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg) ?: return err("ocAnswer needs {id, answers}")
                    val id = j.optString("id", "")
                    val arr = j.optJSONArray("answers") ?: JSONArray()
                    val answers = (0 until arr.length()).map { arr.optString(it, "") }
                    if (id.isEmpty()) return err("question id missing")
                    Thread {
                        val (done, report) = try {
                            NovaOpenCodeSeat.answerQuestion(act, id, answers)
                        } catch (e: Exception) {
                            false to "The answer itself failed: " +
                                (e.message ?: "unknown") + "."
                        }
                        ocAnswerMessage = if (done) "" else report
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Sending my answer…")
                }
                "ocRefuse" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val id = argStr(arg, "id")
                    if (id.isEmpty()) return err("question id missing")
                    Thread {
                        val (done, report) = try {
                            NovaOpenCodeSeat.rejectQuestion(act, id)
                        } catch (e: Exception) {
                            false to "The refusal itself failed: " +
                                (e.message ?: "unknown") + "."
                        }
                        ocAnswerMessage = if (done) "" else report
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Refusing the question…")
                }
                "ocInterrupt" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    Thread {
                        try { NovaOpenCodeSeat.interrupt() }
                        catch (e: Exception) { }
                        pushLoad()
                    }.apply { isDaemon = true }.start()
                    ok("Interrupting…")
                }
                "ocUnpair" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaOpenCodeLink.unpair()
                    ocPairMessage = ""; ocSwitchMessage = ""
                    ocAnswerMessage = ""; ocSessionsMessage = ""
                    ocSessions = emptyList()
                    ok("Unpaired — the computer's address, the designated session and the session token are forgotten on this phone.")
                }

                // ---------- Tailscale link ----------
                "linkCheck" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaLink.checkNow(act) { _, _ -> pushLoad() }
                    ok("Checking the connection…")
                }
                "linkDisconnect" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaLink.disconnect()
                    ok("Disconnected — the pairing stands")
                }
                "linkUnpair" -> {
                    // Forget the pairing entire (the door's
                    // unpair leg): disconnect, clear the link
                    // fields, the secret leaves the vault.
                    ensurePhoneChat()?.let { return err(it) }
                    try { NovaLink.disconnect() } catch (e: Exception) { }
                    try {
                        val s = NovaStore.settings()
                        s.put("linkPaired", false)
                        s.put("linkHost", "")
                        s.put("linkPort", 0)
                        s.put("linkVerified", false)
                    } catch (e: Exception) { }
                    NovaVault.removeKey("pc-link")
                    try { NovaStore.saveNow() } catch (e: Exception) { }
                    rescueMessage = ""
                    ok("Unpaired — the pairing and its secret are forgotten on this phone")
                }
                "linkScan" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    act.runOnUiThread {
                        try { NovaLinkScan.start(act) } catch (e: Exception) { }
                    }
                    ok("scanner open — point the camera at the pairing code")
                }
                "linkPair" -> {
                    // The rescue paste: pairFromCode, its reason
                    // verbatim in rescueMessage on refusal.
                    ensurePhoneChat()?.let { return err(it) }
                    val raw = argStr(arg, "code", "raw")
                    if (raw.isEmpty())
                        return err("Paste the NOVA1- code first — nothing paired.")
                    val result = NovaLink.pairFromCode(act, raw)
                    if (result.ok) {
                        rescueMessage = ""
                        NovaLink.checkNow(act, null)
                        pushLoadDelayed(1500)
                        ok("Paired with your computer — checking the connection now")
                    } else {
                        rescueMessage = result.reason
                        err(result.reason)
                    }
                }
                "linkPhoto" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    act.runOnUiThread {
                        try { NovaLinkScan.startPhotoPick(act) }
                        catch (e: Exception) { }
                    }
                    ok("photo picker open — pick a photo of the pairing code")
                }
                "linkViewScreen" -> {
                    // View computer screen (the door's leg): the
                    // PC display URL carries only the secret's
                    // hash, on a tailnet address.
                    ensurePhoneChat()?.let { return err(it) }
                    val host = NovaStore.settings()
                        .optString("linkHost", "").trim()
                    val secret = try { NovaVault.plainKey(NovaLink.VAULT_SLOT) }
                        catch (e: Exception) { "" }
                    val tailnetHost = host.endsWith(".ts.net", ignoreCase = true) &&
                        Regex("[A-Za-z0-9.-]+").matches(host)
                    val tailnetIp = Regex(
                        "^100\\.(?:6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\\.(?:[0-9]{1,3}\\.)[0-9]{1,3}$"
                    ).matches(host)
                    if (secret.isEmpty() || !(tailnetHost || tailnetIp)) {
                        return err("The paired computer does not have a usable Tailscale address.")
                    }
                    val url = "http://$host:17659/?k=" +
                        NovaLink.secretHashHex(secret)
                    var opened = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            opened = true
                        } catch (e: Exception) { }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (opened) ok("computer screen open in your browser")
                    else err("Could not open the computer display in your browser.")
                }

                // ---------- data controls ----------
                "dataExportAll" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (NovaExportAll.running)
                        return ok("Working — the zip is being built; this page updates as it goes.")
                    NovaExportAll.runExport(act) { pushLoad() }
                    pushLoadDelayed(1000)
                    ok("Exporting everything — gathering what she holds…")
                }
                "dataShareAll" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val zipName = NovaExportAll.lastExportName
                    if (zipName.isEmpty() || NovaExportAll.running)
                        return err("No finished everything-export stands yet — export first.")
                    shareExport(act, zipName, "application/zip",
                        "Share the everything-export")
                }
                "dataRestorePick" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    act.runOnUiThread {
                        try {
                            act.startActivityForResult(
                                Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("*/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                                NovaMainActivity.RESTORE_PICK_REQUEST)
                        } catch (e: Exception) {
                            NovaChat.surfaceNote("Could not open the file picker — nothing was changed.")
                        }
                    }
                    ok("file picker open — choose an Everything export to review")
                }
                "dataRestoreRun" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (!NovaRestoreAll.pickedReady)
                        return err("No validated backup stands ready — choose an Everything export first.")
                    NovaRestoreAll.runRestore(act) { pushLoad() }
                    pushLoadDelayed(1500)
                    ok("Restoring — a verified safety archive is saved first")
                }
                "dataRestoreCancel" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaRestoreAll.cancelPick()
                    ok("Restore cancelled — nothing was changed.")
                }
                "dataRestoreUndo" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (NovaRestoreAll.armUndoLastRestore(act))
                        ok("Undo armed — review it, then replace to go back")
                    else err(NovaRestoreAll.statusLine.ifEmpty {
                        "Undo unavailable: no safety archive exists." })
                }
                "dataUploadPick" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (NovaUpload.running)
                        return ok("Working — your picks are being filed; this page updates as it goes.")
                    act.runOnUiThread {
                        try {
                            act.startActivityForResult(
                                Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("*/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                                NovaMainActivity.UPLOAD_PICK_REQUEST)
                        } catch (e: Exception) {
                            NovaChat.surfaceNote("Could not open the file picker — nothing was changed.")
                        }
                    }
                    ok("file picker open — pick files and she files each piece to its home")
                }
                "dataExport" -> {
                    // The recovery export (the Data page's leg):
                    // whole store JSON into her exports folder.
                    ensurePhoneChat()?.let { return err(it) }
                    try {
                        val dir = File(act.filesDir, "exports")
                        dir.mkdirs()
                        val f = File(dir,
                            "nova-export-${System.currentTimeMillis()}.json")
                        f.writeText(NovaSettingsMore.exportBody(), Charsets.UTF_8)
                        NovaJournal.logAction(
                            "Data export written to exports/${f.name} (${f.length()} bytes)",
                            "done")
                        dataStatus = "Export written: exports/${f.name} " +
                            "(${f.length()} bytes). It sits in Nova's private " +
                            "exports folder, the folder her file provider serves from."
                        lastDataExportName = f.name
                        ok(dataStatus)
                    } catch (e: Exception) {
                        dataStatus = "Export failed: ${e.message} — nothing was written."
                        err(dataStatus)
                    }
                }
                "dataShareExport" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (lastDataExportName.isEmpty())
                        return err("No recovery export stands yet — export first.")
                    shareExport(act, lastDataExportName,
                        "application/json", "Share the export file")
                }
                "dataResetArm" -> {
                    resetArmed = true
                    ok("Reset the system? Settings, picks, jobs and sessions go back to first-install. Documents and rules stay untouched.")
                }
                "dataResetYes" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (!resetArmed)
                        return err("Reset is not armed — arm it first, nothing was reset.")
                    val done = NovaSystemReset.runReset()
                    resetArmed = false
                    if (done) {
                        pushLoadDelayed(300)
                        ok("System reset — settings, picks, jobs and sessions are back to first-install. Documents and rules untouched.")
                    } else err("The system reset could not run, so nothing was reset.")
                }
                "dataResetCancel" -> {
                    resetArmed = false
                    ok("Reset cancelled — nothing was changed.")
                }

                // ---------- permissions family ----------
                "showWorkLive" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val on = argBool(arg)
                    NovaPhoneHands.setSavedLive(on)
                    ok("Show her work live " + if (on) "on" else "off")
                }
                "openAccessibility" -> {
                    var opened = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            act.startActivity(Intent(
                                android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            opened = true
                        } catch (e: Exception) { }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (opened) ok("Accessibility Settings open — the switch there is yours to tap")
                    else err("Could not open Accessibility Settings")
                }
                "bluetoothAsk" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    var fired = try { NovaBluetoothAdapter.askGrant() }
                        catch (e: Exception) { false }
                    if (!fired) {
                        // The ask door rides the old activity;
                        // in this face the same ask fires here
                        // (same permission, same request code).
                        val latch = java.util.concurrent.CountDownLatch(1)
                        act.runOnUiThread {
                            try {
                                act.requestPermissions(
                                    arrayOf(NovaBluetoothAdapterCore.PERMISSION),
                                    7792)
                                fired = true
                            } catch (e: Exception) { }
                            latch.countDown()
                        }
                        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    }
                    pushLoadDelayed(800)
                    if (fired) ok("Android's Bluetooth permission ask is open — your tap grants it")
                    else err("The Bluetooth permission ask did not fire on this phone.")
                }
                "autoReplyMaster" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val on = argBool(arg)
                    NovaAutoReply.saveRules(
                        NovaAutoReply.loadRules().copy(masterOn = on))
                    ok("Autonomous reply " + if (on) "on" else "off")
                }
                "autoReplyAddApp" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val pkg = argStr(arg, "pkg", "package", "app")
                    if (pkg.isEmpty()) return err("an app package is needed — nothing added")
                    val cur = NovaAutoReply.loadRules()
                    NovaAutoReply.saveRules(
                        cur.copy(apps = (cur.apps + pkg).distinct()))
                    ok("app added — she may answer in it under your rules")
                }
                "autoReplyRemoveApp" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val pkg = argStr(arg, "pkg", "package", "app")
                    val cur = NovaAutoReply.loadRules()
                    NovaAutoReply.saveRules(cur.copy(apps = cur.apps - pkg))
                    ok("app removed")
                }
                "autoReplyAddPerson" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val p = argStr(arg, "person", "name")
                    if (p.isEmpty()) return err("a person's name is needed — nothing added")
                    val cur = NovaAutoReply.loadRules()
                    NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(
                        cur, NovaAutoReplyCore.ChatCommand.AddPerson(p)))
                    ok("person added")
                }
                "autoReplyRemovePerson" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val p = argStr(arg, "person", "name")
                    val cur = NovaAutoReply.loadRules()
                    NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(
                        cur, NovaAutoReplyCore.ChatCommand.RemovePerson(p)))
                    ok("person removed")
                }
                "autoReplyAddNever" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val p = argStr(arg, "line", "never", "text")
                    if (p.isEmpty()) return err("a never line is needed — nothing added")
                    val cur = NovaAutoReply.loadRules()
                    NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(
                        cur, NovaAutoReplyCore.ChatCommand.AddNever(p)))
                    ok("never line added — it always waits for your word")
                }
                "autoReplyRemoveNever" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val p = argStr(arg, "line", "never", "text")
                    val cur = NovaAutoReply.loadRules()
                    NovaAutoReply.saveRules(
                        cur.copy(neverLines = cur.neverLines - p))
                    ok("never line removed")
                }
                "autoReplyAddStyle" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val p = argStr(arg, "note", "style", "text")
                    if (p.isEmpty()) return err("a correction is needed — nothing added")
                    val cur = NovaAutoReply.loadRules()
                    NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(
                        cur, NovaAutoReplyCore.ChatCommand.AddStyleNote(p)))
                    ok("correction added — it wins over anything she infers")
                }
                "autoReplyRemoveStyle" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val p = argStr(arg, "note", "style", "text")
                    val cur = NovaAutoReply.loadRules()
                    NovaAutoReply.saveRules(
                        cur.copy(styleNotes = cur.styleNotes - p))
                    ok("correction removed")
                }
                "autoReplySpeak" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val on = argBool(arg)
                    NovaAutoReply.saveRules(
                        NovaAutoReply.loadRules().copy(speakSent = on))
                    ok("Speak sent replies in her voice " +
                        if (on) "on" else "off")
                }
                "autoReplyPickers" -> {
                    // The section's one-tap pickers: installed
                    // apps (first 40) + contacts when the
                    // permission stands; the typed line names
                    // the same app/person either way.
                    ensurePhoneChat()?.let { return err(it) }
                    val rules = NovaAutoReply.loadRules()
                    val apps = JSONArray()
                    try {
                        for ((label, pkg) in
                            NovaAutoReply.installedApps(act).take(40)) {
                            if (pkg in rules.apps) continue
                            apps.put(JSONObject().put("label", label)
                                .put("pkg", pkg))
                        }
                    } catch (e: Exception) { }
                    val contactsGranted = try {
                        act.checkSelfPermission(
                            android.Manifest.permission.READ_CONTACTS) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                    } catch (e: Exception) { false }
                    val contacts = JSONArray()
                    var contactsNote = ""
                    if (contactsGranted) {
                        try {
                            val cur = act.contentResolver.query(
                                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                                arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
                                null, null,
                                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")
                            val names = mutableListOf<String>()
                            cur?.use {
                                val idx = it.getColumnIndex(
                                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                                while (it.moveToNext() && names.size < 40) {
                                    val nm = if (idx >= 0)
                                        it.getString(idx)?.trim() ?: "" else ""
                                    if (nm.isNotEmpty() && nm !in names &&
                                        nm !in rules.people) names.add(nm)
                                }
                            }
                            for (nm in names) contacts.put(nm)
                        } catch (e: Exception) {
                            contactsNote = "Contacts could not be read here — the typed line names the same person."
                        }
                    } else {
                        contactsNote = "Contacts permission is not granted, so the picker can't list your contacts — the typed line names the same person a contact would."
                    }
                    ok("pickers read", JSONObject().put("apps", apps)
                        .put("contacts", contacts)
                        .put("contactsGranted", contactsGranted)
                        .put("contactsNote", contactsNote))
                }
                "agentState" -> {
                    // JSON {id, state} — his hand flipping an
                    // agent's standing state, logged by the door.
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg) ?: return err("agentState needs {id, state}")
                    val id = j.optString("id", "")
                    val state = j.optString("state", "")
                    val root = NovaStore.store()
                    if (!NovaAgentPerms.setStateByOwner(
                            root, id, state, System.currentTimeMillis()))
                        return err("unknown agent: $id")
                    NovaStore.saveSoon()
                    ok("agent state saved")
                }
                "bookClose" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaAgentPerms.closeBookByOwner(
                        NovaStore.store(), System.currentTimeMillis())
                    NovaStore.saveSoon()
                    ok("Master law book is Read-only. Money stays locked.")
                }
                "bookSetPin" -> {
                    // JSON {pin, pin2} — set the book PIN (typed
                    // twice) and open the book, the card's leg.
                    // PINs transit only into NovaAgentPerms.
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg) ?: return err("bookSetPin needs {pin, pin2}")
                    val p1 = j.optString("pin", "")
                    val p2 = j.optString("pin2", "")
                    when {
                        p1.length < 4 ->
                            err("The PIN needs at least 4 numbers.")
                        p1 != p2 ->
                            err("The two PINs did not match — the book stays at Read-only.")
                        else -> {
                            val root = NovaStore.store()
                            NovaAgentPerms.setBookPin(
                                root, p1, System.currentTimeMillis())
                            val opened = NovaAgentPerms.openBookWithPin(
                                root, p1, System.currentTimeMillis())
                            NovaStore.saveSoon()
                            if (opened) ok("PIN set — the book is open at Edit. Money stays locked.")
                            else err("The book did not open.")
                        }
                    }
                }
                "bookOpen" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val pin = argStr(arg, "pin")
                    if (pin.isEmpty())
                        return err("Type your PIN to open the book.")
                    val root = NovaStore.store()
                    val opened = NovaAgentPerms.openBookWithPin(
                        root, pin, System.currentTimeMillis())
                    NovaStore.saveSoon()
                    if (opened) ok("The book is open at Edit. Money stays locked.")
                    else err("That PIN did not open the book — it stays at Read-only.")
                }
                "checkinsEnabled" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val on = argBool(arg)
                    val p = NovaPresence.prefs()
                    NovaPresence.savePrefs(p.copy(enabled = on))
                    if (on) try { NovaPresence.armNext(act) }
                        catch (e: Exception) { }
                    ok("Check-ins are " + if (on) "ON." else "OFF.")
                }
                "checkinsQuiet" -> {
                    // Two real arms on one verb: the interval
                    // pick ({minutes} / door {value}) sets
                    // quietMs; the quiet-hours form
                    // ({quietStart, quietEnd} HH:MM) sets the
                    // presence window. Both re-arm.
                    ensurePhoneChat()?.let { return err(it) }
                    val p = NovaPresence.prefs()
                    val start = argStr(arg, "quietStart")
                    val end = argStr(arg, "quietEnd")
                    fun hhmm(t: String): Int? {
                        val parts = t.trim().split(":")
                        if (parts.size != 2) return null
                        val h = parts[0].toIntOrNull() ?: return null
                        val m = parts[1].toIntOrNull() ?: return null
                        if (h !in 0..23 || m !in 0..59) return null
                        return h * 60 + m
                    }
                    if (start.isNotEmpty() || end.isNotEmpty()) {
                        val sMin = if (start.isEmpty())
                            p.windowStartMin else hhmm(start)
                            ?: return err("quiet-from time unreadable (HH:MM)")
                        val eMin = if (end.isEmpty())
                            p.windowEndMin else hhmm(end)
                            ?: return err("quiet-until time unreadable (HH:MM)")
                        NovaPresence.savePrefs(p.copy(
                            windowStartMin = sMin, windowEndMin = eMin))
                        try { NovaPresence.armNext(act) }
                        catch (e: Exception) { }
                        ok("Quiet hours set — she checks on you " +
                            "between $start and $end")
                    } else {
                        val ms = argInt(arg, "quietMs", "ms")?.toLong()
                            ?: argInt(arg, "minutes", "value")
                                ?.let { it * 60_000L }
                            ?: return err("quiet interval missing (quietMs or minutes)")
                        if (ms <= 0) return err("quiet interval must be positive")
                        NovaPresence.savePrefs(p.copy(quietMs = ms))
                        try { NovaPresence.armNext(act) }
                        catch (e: Exception) { }
                        ok("She taps you every ${ms / 60_000} minutes while you're quiet")
                    }
                }
                "checkinsLift" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaPresence.liftStandDown(act)
                    ok("Check on me again — stand-down lifted")
                }

                // ---------- wallet / secure tab / credentials ----------
                "walletCapture" -> {
                    // The secure capture door (arg = captureArg):
                    // the masked secure tab opens in chat and the
                    // value lands in the encrypted vault.
                    ensurePhoneChat()?.let { return err(it) }
                    val captureArg = argStr(arg, "captureArg", "slot", "arg")
                    if (captureArg.isEmpty())
                        return err("which key? name the slot — nothing opened")
                    NovaChatDoors.beginKeyCapture(captureArg)
                    ok("Secure entry is open — enter the key on the secure tab in chat; it goes straight to the encrypted vault")
                }
                "secureTabSave" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (!NovaChatDoors.secureTabHasPending())
                        return err("No secure entry stands open — nothing was saved.")
                    // The value transits only into the capture
                    // door; its outcome note posts in chat.
                    NovaChatDoors.secureTabSave(argStr(arg, "value", "key"))
                    ok("secure entry handed to the vault door — the outcome stands in chat")
                }
                "secureTabDismiss" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    if (!NovaChatDoors.secureTabHasPending())
                        return err("No secure entry stands open.")
                    NovaChatDoors.secureTabDismiss()
                    ok("Secure entry closed — nothing was saved.")
                }
                "walletRemove" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val slot = argStr(arg, "slot")
                    val name = when (slot) {
                        "stripe" -> "Stripe"; "link" -> "Link"
                        "shoppay" -> "Shop Pay"; "paypal" -> "PayPal"
                        else -> return err("unknown wallet slot: $slot")
                    }
                    NovaVault.removeKey(slot)
                    NovaJournal.logAction(
                        "Wallet key removed ($name) — the saved credential was removed",
                        "done")
                    ok("saved $name key removed")
                }
                "credAdd" -> {
                    // JSON {site, url, user, pass}: password
                    // stored ONLY as an enc1: token (fail closed
                    // when it cannot be encrypted).
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg)
                        ?: return err("credAdd needs {site, url, user, pass}")
                    val site = j.optString("site", "").trim()
                    val pass = j.optString("pass", "")
                    if (site.isEmpty() || pass.isEmpty())
                        return err("A site name and a password are both needed — nothing was saved.")
                    val enc = NovaVault.encryptValue(pass)
                        ?: return err("That password could not be encrypted, so it was NOT saved. Nothing was written.")
                    val arr = loginsArray()
                    arr.put(JSONObject()
                        .put("id", novaNewId())
                        .put("site", site)
                        .put("url", j.optString("url", "").trim())
                        .put("user", j.optString("user", "").trim())
                        .put("pass", enc)
                        .put("ts", System.currentTimeMillis()))
                    NovaStore.saveNow()
                    NovaJournal.logAction("Saved a login ($site)", "done")
                    ok("Saved — the login for $site is in the encrypted store.")
                }
                "credReveal" -> {
                    // His Show tap: the one road a saved password
                    // leaves the vault, into this answer only.
                    ensurePhoneChat()?.let { return err(it) }
                    val id = argStr(arg, "id")
                    val rec = findLogin(id)
                        ?: return err("that login is not saved here")
                    val plain = NovaVault.decryptValue(rec.optString("pass", ""))
                    ok(if (plain.isNotEmpty()) "password shown"
                       else "saved encrypted — it cannot be read back right now",
                        JSONObject().put("id", id).put("password", plain))
                }
                "credEdit" -> {
                    // JSON {id, site, url, user, pass?}: blank
                    // pass keeps the saved one; a new pass that
                    // cannot encrypt changes NOTHING.
                    ensurePhoneChat()?.let { return err(it) }
                    val j = argJson(arg)
                        ?: return err("credEdit needs {id, site, url, user, pass}")
                    val id = j.optString("id", "")
                    val newSite = j.optString("site", "").trim()
                    if (newSite.isEmpty())
                        return err("A site name is needed — nothing was changed.")
                    val target = findLogin(id)
                        ?: return err("that login is not saved here")
                    val newPass = j.optString("pass", "")
                    if (newPass.isNotEmpty()) {
                        val enc = NovaVault.encryptValue(newPass)
                            ?: return err("That password could not be encrypted, so NOTHING was changed — the saved login is exactly as it was.")
                        target.put("pass", enc)
                    }
                    target.put("site", newSite)
                    target.put("url", j.optString("url", "").trim())
                    target.put("user", j.optString("user", "").trim())
                    NovaStore.saveNow()
                    NovaJournal.logAction("Edited a saved login ($newSite)", "done")
                    ok("Saved — the login for $newSite was updated.")
                }
                "credDelete" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    val id = argStr(arg, "id")
                    val arr = loginsArray()
                    var idx = -1
                    var site = ""
                    for (i in 0 until arr.length()) {
                        val rec = arr.optJSONObject(i) ?: continue
                        if (rec.optString("id", "") == id) {
                            idx = i; site = rec.optString("site", ""); break
                        }
                    }
                    if (idx < 0) return err("that login is not saved here")
                    arr.remove(idx)
                    NovaStore.saveNow()
                    NovaJournal.logAction("Deleted a saved login ($site)", "done")
                    ok("Deleted — the login for $site was removed.")
                }

                // ---------- notifications ----------
                "notifAllow" -> {
                    // Android's POST_NOTIFICATIONS ask (the
                    // Notifications page's button, code 1002).
                    var fired = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            act.requestPermissions(
                                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                                1002)
                            fired = true
                        } catch (e: Exception) { }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (fired) ok("Android's notification permission ask is open")
                    else err("Could not ask Android for the notification permission")
                }
                "notifSystemSettings" -> {
                    var opened = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            val i = Intent(
                                android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            i.putExtra(
                                android.provider.Settings.EXTRA_APP_PACKAGE,
                                act.packageName)
                            act.startActivity(i); opened = true
                        } catch (e: Exception) {
                            try {
                                val i = Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                i.data = Uri.parse("package:" + act.packageName)
                                act.startActivity(i); opened = true
                            } catch (e2: Exception) { }
                        }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (opened) ok("system notification settings open")
                    else err("Could not open system notification settings")
                }
                "notifAccessSettings" -> {
                    var opened = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            act.startActivity(Intent(
                                android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            opened = true
                        } catch (e: Exception) { }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (opened) ok("notification access settings open — the grant there is your tap")
                    else err("Could not open notification access settings")
                }
                "notifInbox" -> {
                    // The captured record, newest first (the
                    // inbox page's read, cap 50 shown).
                    ensurePhoneChat()?.let { return err(it) }
                    val inbox = NovaStore.store()
                        .optJSONArray(NovaNotificationListener.INBOX_KEY)
                        ?: JSONArray()
                    val rows = JSONArray()
                    var shown = 0
                    for (i in inbox.length() - 1 downTo 0) {
                        if (shown >= 50) break
                        val e = inbox.optJSONObject(i) ?: continue
                        shown++
                        val whenTs = if (e.optLong("when", 0) > 0)
                            e.optLong("when", 0) else e.optLong("capturedAt", 0)
                        rows.put(JSONObject()
                            .put("app", e.optString("app", "")
                                .ifEmpty { e.optString("pkg", "") })
                            .put("title", e.optString("title", ""))
                            .put("text", e.optString("text", "").take(200))
                            .put("when", whenTs)
                            .put("stamp", if (whenTs > 0)
                                NovaArchive.stampLine(whenTs) else "")
                            .put("gone", e.optBoolean("gone", false))
                            .put("key", e.optString("key", ""))
                            .put("canDismiss",
                                e.optString("key", "").isNotEmpty() &&
                                !e.optBoolean("gone", false) &&
                                e.optBoolean("canDismiss", false)))
                    }
                    ok(inbox.length().toString() + " captured",
                        JSONObject().put("inbox", rows)
                            .put("total", inbox.length()))
                }
                "notifDismiss" -> {
                    // The inbox page's dismiss leg: the
                    // listener's own dismiss surface, stepped
                    // and journalled as there.
                    ensurePhoneChat()?.let { return err(it) }
                    val key = argStr(arg, "key")
                    if (key.isEmpty()) return err("notification key missing")
                    val inbox = NovaStore.store()
                        .optJSONArray(NovaNotificationListener.INBOX_KEY)
                        ?: JSONArray()
                    var rec: JSONObject? = null
                    for (i in 0 until inbox.length()) {
                        val e = inbox.optJSONObject(i) ?: continue
                        if (e.optString("key", "") == key) { rec = e; break }
                    }
                    val app = rec?.optString("app", "") ?: ""
                    val step = NovaSteps.emit("tool", "mail",
                        "Dismiss notification", "",
                        tell = "I'm dismissing that notification" +
                            (if (app.isNotEmpty()) " from $app" else "") +
                            " for you now, so it is off your shade.",
                        doing = "Dismissing that notification")
                    val r = NovaNotificationListener.dismiss(key)
                    if (r.startsWith("OK")) {
                        step.done(r)
                        rec?.put("gone", true)
                        NovaStore.saveSoon()
                    } else step.fail(r)
                    NovaJournal.logAction(
                        "Dismissed a captured notification from the Notifications view",
                        if (r.startsWith("OK")) "done" else "failed")
                    NovaChat.noteWithIdleSteps("Dismiss: $r")
                    if (r.startsWith("OK")) ok(r) else err(r)
                }
                "notifClear" -> {
                    ensurePhoneChat()?.let { return err(it) }
                    NovaStore.store().put(
                        NovaNotificationListener.INBOX_KEY, JSONArray())
                    NovaStore.saveNow()
                    NovaJournal.logAction(
                        "Captured-notification record cleared from the Notifications view",
                        "done")
                    ok("captured record cleared — notifications already in the shade are untouched")
                }
                "smsAllow" -> {
                    var fired = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            act.requestPermissions(
                                arrayOf(android.Manifest.permission.RECEIVE_SMS),
                                1003)
                            fired = true
                        } catch (e: Exception) { }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (fired) ok("Android's SMS permission ask is open")
                    else err("Could not ask Android for SMS receive permission")
                }
                "appPermissions" -> {
                    var opened = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        try {
                            act.startActivity(Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + act.packageName)))
                            opened = true
                        } catch (e: Exception) { }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (opened) ok("Nova's app permissions open")
                    else err("Could not open Nova's app permissions")
                }
                "assistantDoor" -> {
                    // The default-assistant door: RoleManager's
                    // picker when the role can be requested,
                    // Android's default-apps settings otherwise
                    // (fireAssistantDoor's road).
                    val state = assistantStateNow(act)
                    var opened = false
                    val latch = java.util.concurrent.CountDownLatch(1)
                    act.runOnUiThread {
                        if (NovaSettings.assistantTapRoute(state) == "role-intent") {
                            try {
                                val rm = act.getSystemService(Context.ROLE_SERVICE)
                                    as? android.app.role.RoleManager
                                val i = rm?.createRequestRoleIntent(
                                    android.app.role.RoleManager.ROLE_ASSISTANT)
                                if (i != null) {
                                    act.startActivityForResult(i,
                                        NovaMainActivity.ASSISTANT_ROLE_REQUEST)
                                    opened = true
                                }
                            } catch (e: Exception) { }
                        }
                        if (!opened) {
                            try {
                                act.startActivity(Intent(
                                    android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                                opened = true
                            } catch (e: Exception) { }
                        }
                        latch.countDown()
                    }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    if (opened) ok("Android's default-assistant picker is open — the pick there is yours")
                    else err("The default-assistant door did not open: Android refused the role request and the default-apps settings would not open either. Nothing was changed.")
                }
                else -> err("no real door for action: " + action.trim())
            }
        } catch (e: Exception) {
            err("settings action threw " + e.javaClass.simpleName +
                ": " + (e.message ?: ""))
        }
    }

    /** The Share door for an exports-folder file (the Data
     *  page's share legs): content://com.nova.agent.files/. */
    private fun shareExport(
        act: Activity, name: String, mime: String, title: String
    ): String {
        var opened = false
        val latch = java.util.concurrent.CountDownLatch(1)
        act.runOnUiThread {
            try {
                val uri = Uri.parse("content://com.nova.agent.files/" + name)
                val send = Intent(Intent.ACTION_SEND)
                send.type = mime
                send.putExtra(Intent.EXTRA_STREAM, uri)
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                act.startActivity(Intent.createChooser(send, title))
                opened = true
            } catch (e: Exception) { }
            latch.countDown()
        }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return if (opened) ok("share sheet open for $name")
            else err("Share failed for $name")
    }

    /** The logins array, ids backfilled (the credentials
     *  page's logins() read). */
    private fun loginsArray(): JSONArray {
        val arr = NovaStore.store().optJSONArray("logins")
            ?: JSONArray().also { NovaStore.store().put("logins", it) }
        var changed = false
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            if (rec.optString("id", "").isEmpty()) {
                rec.put("id", novaNewId()); changed = true
            }
        }
        if (changed) NovaStore.saveNow()
        return arr
    }

    private fun findLogin(id: String): JSONObject? {
        val arr = loginsArray()
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            if (rec.optString("id", "") == id) return rec
        }
        return null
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
        val file = File("/sdcard/Nova/brain", safe)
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
        val dir = File("/sdcard/Nova/brain")
        dir.mkdirs()
        File(dir, safe).writeText(contentJson)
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
}

// Combine 165: NovaPhoneSettingsActivity is OUT — the old
// layout has no activity entry and no door from this face.
// Settings live in the new UI above, wired to her real store.
