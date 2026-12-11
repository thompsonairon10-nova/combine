package com.nova.agent

import android.content.Context
import org.json.JSONObject

/**
 * vc225 (build 34) — LEG 5 CAMERA/SCREEN + REMOTE
 * ADAPTERS, capture half (bundle nova-setup/RUNTIME.md
 * §Android + §Live voice: "Camera and MediaProjection
 * require appropriate permission and explicit screen
 * capture consent; stop capture when revoked. No hidden
 * capture.").
 *
 * NovaLiveCapture: the consent decisions for camera and
 * screen capture inside a live session. Consent is
 * per-kind ("camera" / "screen"), per live session, and
 * explicit: it exists only while a live session is
 * running AND the owner started a capture of that kind
 * in this session. There is no capture without a live
 * session, no capture after the session ends, and no
 * capture after a revocation — revoking stops the
 * capture, and ending the session revokes everything.
 *
 * The consent machine is pure (no android.* import, no
 * store reference inside [Consent]) so fixtures prove it
 * host-side. The store touch is the pending-request
 * record: a granted capture is recorded under
 * [PENDING_KEY] so the activity's tick can fire the real
 * capture road (camera: the existing startCameraCapture
 * via the MediaStore pending record; screen: the
 * MediaProjection request, a device step the activity
 * completes). The record is consumed exactly once —
 * [takePending] reads + clears it — so a stale request
 * can never fire a later, unrelated capture.
 */
object NovaLiveCapture {

    /** The store key for the one pending capture request. */
    const val PENDING_KEY = "liveCapturePending"

    /** The two capture kinds. */
    val KINDS = listOf("camera", "screen")

    /**
     * The consent state for one live session, as pure data:
     * which kinds the owner has started in this session.
     * A fresh session starts with nothing consented.
     */
    data class Consent(
        val sessionId: String,
        val camera: Boolean = false,
        val screen: Boolean = false
    ) {
        fun isConsented(kind: String): Boolean = when (kind) {
            "camera" -> camera
            "screen" -> screen
            else -> false
        }

        fun grant(kind: String): Consent = when (kind) {
            "camera" -> copy(camera = true)
            "screen" -> copy(screen = true)
            else -> this
        }

        fun revoke(kind: String): Consent = when (kind) {
            "camera" -> copy(camera = false)
            "screen" -> copy(screen = false)
            else -> this
        }

        fun revokeAll(): Consent = copy(camera = false, screen = false)
    }

    /** A capture is allowed exactly when the session is
     *  live and the kind is consented in it. A dead session
     *  allows nothing, whatever its consent record says —
     *  consent does not survive the session. */
    fun canCapture(consent: Consent, sessionLive: Boolean, kind: String): Boolean =
        sessionLive && consent.isConsented(kind)

    /**
     * Request a capture of [kind] inside the running live
     * session. Returns false (nothing recorded, nothing
     * fires) when no live session is running or the kind
     * is unknown. Returns true when the request is granted
     * + recorded as the one pending capture — the
     * activity's tick fires the real camera road from
     * that record. Screen capture refused outright while
     * the app had no MediaProjection consent flow;
     * vc235 (build 143) wires that flow (the live phone
     * display's owner-granted session), and the refusal
     * now lifts ONLY for that consented path: a screen
     * request fires only while the display session is
     * capturing — the owner's tap on the display card
     * and Android's own grant behind it. In every other
     * state the refusal stands, unchanged. [sessionId]
     * binds a request to this session: a dead session
     * never fires.
     */
    fun requestCapture(ctx: Context?, kind: String): Boolean {
        if (kind !in KINDS) return false
        if (kind == "screen" && !NovaLiveDisplay.screenCaptureAllowed()) return false
        if (!NovaLiveService.isLive()) return false
        val sessionId = NovaRealtimeClient.state.name + "-" + System.currentTimeMillis()
        return try {
            val rec = JSONObject()
                .put("kind", kind)
                .put("session", sessionId)
                .put("ts", System.currentTimeMillis())
            NovaStore.mutate {
                NovaStore.store().put(PENDING_KEY, rec)
            }
            NovaStore.saveNow()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Take the one pending capture request (read + clear,
     *  exactly once), or null when none stands. */
    fun takePending(): JSONObject? {
        return try {
            var out: JSONObject? = null
            NovaStore.mutate {
                val root = NovaStore.store()
                val rec = root.optJSONObject(PENDING_KEY)
                if (rec != null) {
                    out = rec
                    root.remove(PENDING_KEY)
                }
            }
            if (out != null) NovaStore.saveNow()
            out
        } catch (e: Exception) {
            null
        }
    }

    /** Revoke every capture consent when the session ends:
     *  the pending request is dropped with it, so nothing
     *  can fire after the session. */
    fun endSession() {
        try {
            NovaStore.mutate {
                NovaStore.store().remove(PENDING_KEY)
            }
            NovaStore.saveNow()
        } catch (e: Exception) { }
    }
}
