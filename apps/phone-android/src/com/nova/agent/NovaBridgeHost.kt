package com.nova.agent

import android.app.Activity
import android.webkit.WebView
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * NovaBridgeHost — owns the carried NovaBridge instance for the
 * native face. The WebView handed to the bridge is DETACHED: never
 * attached to a window, never loads the page, never draws. It
 * exists only because the carried bridge's constructor requires
 * one; all of its js() deliveries no-op through the bridge's own
 * try/catch, and the face consumes the typed NativeEvents (fence
 * F-7) instead. The face itself contains no WebView anywhere.
 */
object NovaBridgeHost {
    @Volatile
    var bridge: NovaBridge? = null
        private set

    /** Face-level sink for typed native events (dictation, health,
     *  OAuth, Gmail, assistant role, shell-priv). */
    @Volatile
    var eventsListener: ((String, Array<out Any?>) -> Unit)? = null

    private val shotLock = Object()
    private var shotLatch: CountDownLatch? = null
    private var shotBase64: String? = null
    private var shotError: String? = null

    fun init(activity: Activity) {
        if (bridge != null) return
        val wv = WebView(activity.applicationContext)
        val b = NovaBridge(activity, wv)
        bridge = b
        NovaBridge.nativeEvents = NovaBridge.NativeEvents { event, args ->
            dispatch(event, args)
        }
    }

    private fun dispatch(event: String, args: Array<out Any?>) {
        when (event) {
            "screenshot" -> {
                synchronized(shotLock) {
                    shotBase64 = args.getOrNull(0) as? String
                    shotLatch?.countDown()
                }
            }
            "native.message" -> {
                synchronized(shotLock) {
                    if (shotLatch != null) {
                        shotError = args.getOrNull(0) as? String
                        shotLatch?.countDown()
                    }
                }
            }
        }
        eventsListener?.invoke(event, args)
    }

    /** Take a screenshot through the carried bridge and wait for
     *  the typed result. Returns {ok:true, base64} or an error. */
    fun requestScreenshot(timeoutMs: Long = 15_000): JSONObject {        val b = bridge ?: return JSONObject().put("ok", false).put("error", "bridge not ready")
        val latch = CountDownLatch(1)
        synchronized(shotLock) {
            shotLatch = latch
            shotBase64 = null
            shotError = null
        }
        b.takeScreenshot()
        val done = try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            false
        }
        synchronized(shotLock) {
            shotLatch = null
            if (!done) return JSONObject().put("ok", false).put("error", "screenshot timed out")
            val b64 = shotBase64
            if (b64 != null) return JSONObject().put("ok", true).put("base64", b64)
            return JSONObject().put("ok", false)
                .put("error", shotError ?: "screenshot failed")
        }
    }

    // ---------- OAuth redirect postbox (panel seat-3 B1 fix) ----------
    // A browser OAuth redirect lands on the legacy .MainActivity
    // (its manifest filter owns the scheme). That activity no
    // longer builds any surface: it hands the parsed result here.
    // If the face's bridge is live, delivery is immediate; if the
    // redirect cold-started the process before the face existed,
    // the result is stashed and drained by NovaMainActivity at
    // the end of buildFace() — the flows' pending state lives in
    // the vault, so a drained result still meets its consumer,
    // and a stale result meets none (state-discriminated
    // consumers, per-account pending keys).
    @Volatile
    private var pendingOAuth: OAuthRedirect.Result? = null

    fun deliverOAuth(r: OAuthRedirect.Result) {
        val b = bridge
        if (b == null) {
            pendingOAuth = r
            return
        }
        if (r.isSuccess) {
            b.deliverOAuthResult(r.code, r.state, null)
        } else {
            b.deliverOAuthResult(null, r.state, r.error ?: "access_denied")
        }
    }

    fun drainPendingOAuth() {
        val r = pendingOAuth ?: return
        pendingOAuth = null
        deliverOAuth(r)
    }
}
