package com.nova.agent

import org.json.JSONObject

/**
 * NovaPendingCapture — build 29, leg 1 §CAMERA-FIX (owner
 * order 2026-12-02): the PURE decisions behind the camera
 * capture record's survival. Android-free — no android.*
 * import, no NovaStore reference — so every decision is
 * fixture-pinnable host-side (CameraFixFixture) exactly like
 * NovaComposerDraft, whose object likewise never touches
 * the store itself.
 *
 * The defect it closes (diagnosed by Nova herself on
 * device, 2026-12-02, and verified against the shipped 28
 * source): startCameraCapture creates a MediaStore pending
 * image and hands its URI to the camera app, but the
 * pending record — the URI and the photo's name — lived
 * ONLY in NovaMainActivity's in-memory fields. If Android
 * closed Nova while the camera was open (a real risk on a
 * ~3.6 GB phone), she returned with both fields empty, the
 * result handler fell to the camera's thumbnail, Samsung's
 * camera sends none, and the photo was lost behind "The
 * camera didn't hand back a photo."
 *
 * Storage shape (of record): in the per-account NovaStore
 * root, ONE object under [STORE_KEY]:
 *   {"uri":…, "name":…, "request":…, "ts":…}
 * One camera, one outstanding capture, one record — there
 * is no map. The record is written at launch, BEFORE the
 * camera intent fires; the result handler consumes it
 * (reads + clears) before any branch, so it is spent
 * exactly once and a stale record can never hijack a
 * later, unrelated result. The (de)serialisation + restore
 * decision below operate on the stored JSONObject VALUE
 * only — pure data in, pure data out. The store-backed
 * wrappers (NovaStore.store() + mutate + saveNow) live on
 * the NovaChat side, beside the composer-draft wrappers —
 * ONE home for the pure decisions (here), ONE home for
 * the store touch (NovaChat).
 */
object NovaPendingCapture {

    /** The NovaStore root key the capture record lives under. */
    const val STORE_KEY = "pendingCameraCapture"

    /**
     * One outstanding capture, as pure data: the MediaStore
     * [uri] the camera app is writing into (string form —
     * the face re-parses it at restore), the photo's [name],
     * the activity [request] code the capture was launched
     * under (the binding that keeps a stale record from
     * being restored into an unrelated result), and the
     * launch time [ts] in epoch milliseconds.
     */
    data class Record(
        val uri: String,
        val name: String,
        val request: Int,
        val ts: Long
    )

    // ---------- (de)serialisation: Record <-> JSONObject ----------

    /** The record as its stored JSON object (uri / name /
     *  request / ts — no other keys). */
    fun recordToJson(r: Record): JSONObject {
        val o = JSONObject()
        o.put("uri", r.uri)
        o.put("name", r.name)
        o.put("request", r.request)
        o.put("ts", r.ts)
        return o
    }

    /** The inverse of [recordToJson]; null for a missing or
     *  malformed object — above all, a record with an empty
     *  uri is NO record (there is nothing restorable in it),
     *  so a corrupt entry reads as no capture outstanding,
     *  never as a half-restored one. */
    fun recordFromJson(o: JSONObject?): Record? {
        if (o == null) return null
        val uri = o.optString("uri", "")
        if (uri.isEmpty()) return null
        return Record(
            uri = uri,
            name = o.optString("name", ""),
            request = o.optInt("request", 0),
            ts = o.optLong("ts", 0L)
        )
    }

    /** The record stored in a "pendingCameraCapture" value,
     *  or null — restore still requires [shouldRestore] at
     *  the call site. */
    fun readRecord(storedObj: JSONObject?): Record? = recordFromJson(storedObj)

    /**
     * The restore gate, and the ONLY restore gate: a record
     * restores only into the result of the very request it
     * was written for. A record bound to any other request —
     * a stale leftover, a foreign write — restores nothing;
     * the handler still clears it (consume law), so it is
     * ignored once and gone, never loaded.
     */
    fun shouldRestore(record: Record?, forRequest: Int): Boolean =
        record != null && record.uri.isNotEmpty() && record.request == forRequest
}
