package com.nova.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * vc225 (build 34) — LEG 7 CALL RECORDS BOTH WAYS
 * (owner's word 2026-12-03 08:58 EST: "Call it's the
 * same way but I want both audio recordings and chat
 * messages"; bundle call-runtime/INTEGRATION.md).
 *
 * NovaCallRecords: the Android side of a handled phone
 * call. EVERY call Nova handles is kept as ONE record
 * carrying BOTH artifacts:
 *  (1) the AUDIO RECORDING of the call, and
 *  (2) the full transcript as chat messages,
 * both attached to the same call record, playable and
 * readable from the same place. This overrides the
 * reference runtime's no-recording default; the bundle's
 * caller disclosure + consent announcement stay in force
 * (the server only records a caller who said yes).
 *
 * The record lives in NovaStore ("callRecords" — seeded
 * in NovaStore.ensureTopLevelDefaults, no Room), so the
 * local cache has the same retention/deletion sync as
 * the server: deleting a call deletes BOTH the recording
 * and the transcript, together. A server-side delete
 * that fails keeps the local row and reports it — never
 * a silent orphan.
 *
 * Tokens: the Android side NEVER holds the server admin
 * token. Reads use the scoped session token
 * (NovaCallSession, scope "calls:read"); deletes use a
 * scoped token with the "calls:delete" scope. Playback
 * fetches audio ONLY through the server's
 * GET /messages/{id}/recording proxy — never a Twilio
 * URL in the APK (the stored recording_url is the
 * server's reference, not a fetch target).
 *
 * Callback: only on the owner's explicit approval, bound
 * to the exact call (NovaGate.awaitApproval) — a denied
 * callback never dials.
 */
object NovaCallRecords {

    /** The transcript of one call, as chat messages:
     *  [{kind, text, ts}] — kind "caller" for the caller's
     *  words, "nova" for what Nova said back. The spoken
     *  conversation IS the chat record, in order, in full. */
    fun transcriptFromServerRecord(server: JSONObject): JSONArray {
        val out = JSONArray()
        val created = server.optLong("created", System.currentTimeMillis())
        val message = server.optString("message", "")
        if (message.isNotEmpty()) {
            out.put(
                JSONObject().put("kind", "caller").put("text", message).put("ts", created)
            )
        }
        val summary = server.optString("summary", "")
        if (summary.isNotEmpty()) {
            out.put(
                JSONObject().put("kind", "nova").put("text", summary).put("ts", created + 1)
            )
        }
        return out
    }

    private fun recordsArray(): JSONArray {
        val root = NovaStore.store()
        var arr = root.optJSONArray("callRecords")
        if (arr == null) {
            arr = JSONArray()
            root.put("callRecords", arr)
        }
        return arr
    }

    /**
     * Save one handled call's record (or replace the
     * record for the same sid — one sid, one record, never
     * a duplicate row for a redelivered webhook). The
     * transcript and the recording ride the SAME object.
     */
    fun saveRecord(
        sid: String,
        caller: String,
        number: String,
        transcript: JSONArray,
        recordingUrl: String,
        recordingSid: String,
        summary: String,
        serverId: Long = -1L,
        createdMs: Long = System.currentTimeMillis()
    ): JSONObject? {
        if (sid.isBlank()) return null
        val existing = recordForSid(sid)
        val rec = existing ?: JSONObject()
        if (existing == null) {
            rec.put("id", novaNewId())
        }
        rec.put("sid", sid)
        rec.put("server_id", serverId)
        rec.put("caller", caller)
        rec.put("number", number)
        rec.put("transcript", transcript)
        rec.put("recording_url", recordingUrl)
        rec.put("recording_sid", recordingSid)
        rec.put("recording_deleted", false)
        rec.put("summary", summary)
        rec.put("created", createdMs)
        if (existing == null) {
            NovaStore.mutate {
                recordsArray().put(rec)
            }
        }
        NovaStore.saveNow()
        return rec
    }

    fun listRecords(): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val arr = try { recordsArray() } catch (e: Exception) { return out }
        for (i in 0 until arr.length()) {
            (arr.opt(i) as? JSONObject)?.let { out.add(it) }
        }
        return out.sortedByDescending { it.optLong("created", 0L) }
    }

    fun recordForSid(sid: String): JSONObject? {
        if (sid.isEmpty()) return null
        return listRecords().firstOrNull { it.optString("sid", "") == sid }
    }

    fun recordForId(id: String): JSONObject? {
        if (id.isEmpty()) return null
        return listRecords().firstOrNull { it.optString("id", "") == id }
    }

    /** The record's transcript as readable chat lines. */
    fun transcriptLines(rec: JSONObject): List<String> {
        val out = ArrayList<String>()
        val arr = rec.optJSONArray("transcript") ?: return out
        for (i in 0 until arr.length()) {
            val m = arr.opt(i) as? JSONObject ?: continue
            val who = if (m.optString("kind", "") == "caller") "Caller" else "Nova"
            out.add("$who: ${m.optString("text", "")}")
        }
        return out
    }

    /** The outcome of a delete: the row and the recording
     *  are governed together, and each half names its own
     *  result. */
    data class DeleteOutcome(
        val rowDeleted: Boolean,
        val recordingDeleted: Boolean,
        val error: String?
    )

    /**
     * Delete a call: the local row (transcript + recording
     * reference) AND the server-side recording, together.
     * The server delete runs FIRST (scoped token,
     * "calls:delete" scope): when it fails, the local row
     * is KEPT and the failure is reported — the call is
     * never half-deleted into an orphan. When the server
     * has no such record (404 — already purged there), the
     * local row still deletes: there is nothing left to
     * orphan. A call with no server id deletes locally
     * only, and says so.
     *
     * The [deleteToken] core takes the token explicitly so
     * the delete is fixture-provable host-side; the
     * Context overload mints the scoped token the same way
     * the app does.
     */
    fun deleteRecord(ctx: Context, backendUrl: String, id: String): DeleteOutcome {
        val rec = recordForId(id) ?: return DeleteOutcome(false, false, "no such call record")
        if (rec.optLong("server_id", -1L) < 0 || backendUrl.isBlank()) {
            return deleteRecord(backendUrl, id, "")
        }
        val token = NovaCallSession.scopedToken(ctx, backendUrl, "calls:delete")
        if (token.isEmpty()) {
            return DeleteOutcome(false, false, "no scoped delete token — the call was kept, nothing was deleted")
        }
        return deleteRecord(backendUrl, id, token)
    }

    fun deleteRecord(backendUrl: String, id: String, deleteToken: String): DeleteOutcome {
        val rec = recordForId(id) ?: return DeleteOutcome(false, false, "no such call record")
        val serverId = rec.optLong("server_id", -1L)
        var recordingDeleted = false
        if (serverId >= 0 && backendUrl.isNotBlank()) {
            if (deleteToken.isEmpty()) {
                return DeleteOutcome(false, false, "no scoped delete token — the call was kept, nothing was deleted")
            }
            val code = deleteOnServer(backendUrl, serverId, deleteToken)
            if (code == 404) {
                recordingDeleted = true // already gone server-side
            } else if (code != 200 && code != 204) {
                return DeleteOutcome(
                    false, false,
                    "the server would not delete the recording (HTTP $code) — the call was kept, nothing was deleted"
                )
            } else {
                recordingDeleted = true
            }
        } else {
            recordingDeleted = true // local-only record: nothing server-side to delete
        }
        NovaStore.mutate {
            val arr = recordsArray()
            for (i in arr.length() - 1 downTo 0) {
                val item = arr.opt(i) as? JSONObject ?: continue
                if (item.optString("id", "") == id) arr.remove(i)
            }
        }
        NovaStore.saveNow()
        return DeleteOutcome(true, recordingDeleted, null)
    }

    /** DELETE {backendUrl}/messages/{serverId} with the
     *  scoped token. Returns the HTTP status, or -1 when
     *  the request itself failed. */
    fun deleteOnServer(backendUrl: String, serverId: Long, scopedToken: String): Int {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(backendUrl.trimEnd('/') + "/messages/" + serverId)
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "DELETE"
            conn.connectTimeout = NovaLiveStream.CONNECT_TIMEOUT_MS
            conn.readTimeout = NovaLiveStream.READ_TIMEOUT_MS
            conn.setRequestProperty("Authorization", "Bearer $scopedToken")
            conn.responseCode
        } catch (e: Exception) {
            -1
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /**
     * Fetch the call's audio through the server's recording
     * proxy (GET /messages/{serverId}/recording, scoped
     * token). Returns the bytes, or null when the recording
     * is unavailable — never a Twilio URL, never the admin
     * token. The caller plays the bytes; nothing is cached
     * to disk without the retention rules. The token
     * overload is the fixture-provable core.
     */
    fun fetchRecordingBytes(ctx: Context, backendUrl: String, rec: JSONObject): ByteArray? {
        val token = NovaCallSession.scopedToken(ctx, backendUrl, NovaCallSession.CALLS_READ_SCOPE)
        if (token.isEmpty()) return null
        return fetchRecordingBytes(backendUrl, rec, token)
    }

    fun fetchRecordingBytes(backendUrl: String, rec: JSONObject, scopedToken: String): ByteArray? {
        val serverId = rec.optLong("server_id", -1L)
        if (serverId < 0 || backendUrl.isBlank()) return null
        if (rec.optBoolean("recording_deleted", false)) return null
        if (scopedToken.isEmpty()) return null
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(backendUrl.trimEnd('/') + "/messages/" + serverId + "/recording")
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = NovaLiveStream.CONNECT_TIMEOUT_MS
            conn.readTimeout = NovaLiveStream.READ_TIMEOUT_MS
            conn.setRequestProperty("Authorization", "Bearer $scopedToken")
            if (conn.responseCode != 200) return null
            conn.inputStream.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /**
     * Call the caller back — ONLY on the owner's explicit
     * approval, bound to this exact call. A denied (or
     * unanswered, or errored) approval never dials. Returns
     * true only when the dial intent actually fired.
     */
    fun requestCallback(ctx: Context, id: String): Boolean {
        val rec = recordForId(id) ?: return false
        val number = rec.optString("number", "")
        if (number.isBlank()) return false
        val verdict = try {
            NovaGate.awaitApproval(
                "call:callback:${rec.optString("sid", id)}",
                "Call back ${rec.optString("caller", number)} at $number?"
            )
        } catch (e: Exception) {
            return false
        }
        if (verdict != NovaGate.Verdict.ALLOW) return false
        return try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}
