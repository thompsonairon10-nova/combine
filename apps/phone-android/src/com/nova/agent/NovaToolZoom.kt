package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * NovaToolZoom — vc118-B Track C5: the `zoom` connector tool
 * (schema builders + executor) over the Zoom door
 * (NovaSettingsZoom), in the NovaMail / NovaMessenger mould.
 * One operation-enum tool for the whole surface (the
 * platform's per-connector shape): 8 read operations and
 * 5 write operations against https://api.zoom.us/v2, with
 * "me" as the user id wherever a user id rides a path.
 *
 * THE CENSUS (pinned by Vc118BZoomFixture): reads — me,
 * user, users, settings, meetings, meeting, recordings,
 * meeting_recordings. Track E §5.4's ninth read,
 * past_participants, is DROPPED to hold the census at the
 * chartered 8 — it was the table's family-attested entry,
 * and the fixture's header + the track report name the
 * drop. Writes — create_meeting, update_meeting,
 * delete_meeting, update_settings, delete_recording. The
 * delete_recording path (DELETE
 * /meetings/{meetingId}/recordings/{recordingId}) is
 * verified against Zoom's current documentation (the
 * granular-scopes reference names the operation and its
 * scope cloud_recording:delete:recording_file), so the
 * write census stands at the full 5.
 *
 * DISCIPLINE:
 *  - Not CONNECTED → the platform refusal
 *    (NovaConnectorTools.notConnectedRefusal), returned
 *    before ANY network — a disconnected door's tool never
 *    attempts a call.
 *  - Gates: create_meeting, delete_meeting and
 *    delete_recording resolve the "messages" approval
 *    (NovaGate) BEFORE any HTTP — they speak/act as the
 *    user destructively or by creation. The update
 *    operations are ungated (reversible edits).
 *  - A 401 → the door re-verifies ONCE and the result
 *    reports that outcome; the operation is not retried
 *    blind (the platform's refresh discipline).
 *  - Recordings carry their download_url / play_url, and
 *    an empty recording list on a 200 is NOT an error: the
 *    result says what it means, including the paid-plan
 *    truth (free accounts have no cloud recordings).
 *
 * STEPPING (sibling convention): this executor emits NO
 * step itself — stepping belongs to the dispatch branch in
 * NovaChat.executeTool, which emits the step BEFORE calling
 * [runZoomTool] and settles it from the honest failure
 * leads ("Zoom is not connected", "Zoom <op> failed",
 * "Unknown zoom operation").
 *
 * Test seam (null in production): [transportOverride]
 * replaces every API call, in the NovaMail idiom.
 */
object NovaToolZoom {

    const val API_BASE = "https://api.zoom.us/v2"

    /** The read census, in schema order. Exactly 8. */
    val READ_OPERATIONS: List<String> = listOf(
        "me", "user", "users", "settings", "meetings", "meeting", "recordings", "meeting_recordings"
    )

    /** The write census, in schema order. Exactly 5. */
    val WRITE_OPERATIONS: List<String> = listOf(
        "create_meeting", "update_meeting", "delete_meeting", "update_settings", "delete_recording"
    )

    /** Every operation the tool answers to. */
    val ALL_OPERATIONS: List<String> = READ_OPERATIONS + WRITE_OPERATIONS

    /** The writes that gate under "messages" before HTTP. */
    val GATED_OPERATIONS: Set<String> = setOf("create_meeting", "delete_meeting", "delete_recording")

    /** The meeting-list types Zoom accepts. */
    val MEETING_TYPES: List<String> = listOf("scheduled", "live", "upcoming", "previous")

    const val ZOOM_TOOL_DESC =
        "Work the connected Zoom account. operation is one of: me (the signed-in user's profile), user (one user by user_id), users (list users on the account — needs an admin authoriser), settings (a user's settings; user_id optional, default me), meetings (list my meetings; type is scheduled, live, upcoming or previous), meeting (one meeting by meeting_id), recordings (my cloud recordings in a date range: from and to as YYYY-MM-DD, at most 30 days apart), meeting_recordings (one meeting's recording files, with download and play links), create_meeting (topic required; start_time, duration in minutes, timezone and agenda optional — asks first), update_meeting (meeting_id plus patch_json, a JSON object of fields to change), delete_meeting (meeting_id — asks first), update_settings (patch_json of settings fields; user_id optional), delete_recording (meeting_id plus recording_id — asks first). Cloud recordings need a paid Zoom plan; an empty recording list on a free account is expected, not an error."

    /** Replaces every API call in host fixtures:
     *  (method, url, jsonBody) -> (code, body). */
    @Volatile
    var transportOverride: ((method: String, url: String, jsonBody: String?) -> Pair<Int, String>)? = null

    // ================= schema builders =================

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun intOa(desc: String): JSONObject = NovaToolSchema.intOa(desc)
    private fun intG(): JSONObject = NovaToolSchema.intG()

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    private fun operationPropOa(): JSONObject {
        val e = JSONArray()
        for (op in ALL_OPERATIONS) e.put(op)
        return JSONObject().put("type", "string")
            .put("description", "The Zoom operation to run.")
            .put("enum", e)
    }

    private fun operationPropG(): JSONObject {
        val e = JSONArray()
        for (op in ALL_OPERATIONS) e.put(op)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    fun toolOaZoom(): JSONObject = oaTool(
        "zoom", ZOOM_TOOL_DESC,
        JSONObject()
            .put("operation", operationPropOa())
            .put("user_id", strOa("For user, settings and update_settings. Defaults to me."))
            .put("meeting_id", strOa("For meeting, meeting_recordings, update_meeting, delete_meeting and delete_recording."))
            .put("recording_id", strOa("For delete_recording: the recording file id from meeting_recordings."))
            .put("type", strOa("For meetings: scheduled, live, upcoming or previous. Default scheduled."))
            .put("from", strOa("For recordings: start date YYYY-MM-DD."))
            .put("to", strOa("For recordings: end date YYYY-MM-DD, at most 30 days after from."))
            .put("topic", strOa("For create_meeting: the meeting topic."))
            .put("start_time", strOa("For create_meeting: ISO 8601 start, e.g. 2026-11-21T15:00:00Z. Omit for an instant meeting."))
            .put("duration", intOa("For create_meeting: length in minutes."))
            .put("timezone", strOa("For create_meeting: e.g. America/New_York."))
            .put("agenda", strOa("For create_meeting: the agenda text."))
            .put("patch_json", strOa("For update_meeting and update_settings: a JSON object string of the fields to change."))
            .put("page_size", intOa("For users and meetings: page size, max 300.")),
        listOf("operation")
    )

    fun toolGZoom(): JSONObject = gTool(
        "zoom", ZOOM_TOOL_DESC,
        JSONObject()
            .put("operation", operationPropG())
            .put("user_id", strG())
            .put("meeting_id", strG())
            .put("recording_id", strG())
            .put("type", strG())
            .put("from", strG())
            .put("to", strG())
            .put("topic", strG())
            .put("start_time", strG())
            .put("duration", intG())
            .put("timezone", strG())
            .put("agenda", strG())
            .put("patch_json", strG())
            .put("page_size", intG()),
        listOf("operation")
    )

    // ================= pure helpers =================

    /** One URL path segment, percent-encoded (the NovaMail
     *  quote(safe='') shape — a meeting UUID's slashes must
     *  not split the path). Pure. */
    fun encodeSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** Zoom's plain failure wording from a response: the
     *  body's own message when Zoom names one. Pure. */
    fun parseZoomError(code: Int, body: String): String {
        val msg = try {
            JSONObject(body).optString("message", "")
        } catch (e: Exception) {
            ""
        }
        return if (msg.isNotEmpty()) "Zoom answered HTTP $code — $msg" else "Zoom answered HTTP $code"
    }

    /**
     * The recordings date-range rule, pure: both dates must
     * parse as YYYY-MM-DD, from must not be after to, and
     * the span must be at most 30 days (Zoom serves at most
     * a month per call; the door holds the tighter stated
     * bound). Returns the named refusal, or null when the
     * range is servable.
     */
    fun recordingsRangeRefusal(from: String, to: String): String? {
        val f = try {
            LocalDate.parse(from)
        } catch (e: Exception) {
            return "Zoom recordings failed: the from date \"$from\" is not a YYYY-MM-DD date."
        }
        val t = try {
            LocalDate.parse(to)
        } catch (e: Exception) {
            return "Zoom recordings failed: the to date \"$to\" is not a YYYY-MM-DD date."
        }
        if (f.isAfter(t)) return "Zoom recordings failed: the from date $from is after the to date $to."
        val days = ChronoUnit.DAYS.between(f, t)
        if (days > 30) return "Zoom recordings failed: the range $from to $to spans $days days — Zoom serves at most 30 days of recordings per call. Ask for a narrower range."
        return null
    }

    // ---------- recording shapes (pure) ----------

    data class RecFile(
        val id: String, val fileType: String, val status: String,
        val downloadUrl: String, val playUrl: String
    )

    data class RecMeeting(
        val meetingId: String, val uuid: String, val topic: String, val startTime: String,
        val files: List<RecFile>
    )

    data class RecListResult(val ok: Boolean, val meetings: List<RecMeeting>, val reason: String)

    private fun parseRecFiles(arr: JSONArray?): List<RecFile> {
        if (arr == null) return emptyList()
        val out = mutableListOf<RecFile>()
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            out.add(
                RecFile(
                    id = f.optString("id", ""),
                    fileType = f.optString("file_type", ""),
                    status = f.optString("status", ""),
                    downloadUrl = f.optString("download_url", ""),
                    playUrl = f.optString("play_url", "")
                )
            )
        }
        return out
    }

    private fun parseRecMeeting(o: JSONObject): RecMeeting = RecMeeting(
        meetingId = if (o.has("id")) o.opt("id")?.toString() ?: "" else "",
        uuid = o.optString("uuid", ""),
        topic = o.optString("topic", ""),
        startTime = o.optString("start_time", ""),
        files = parseRecFiles(o.optJSONArray("recording_files"))
    )

    /** A user-recordings list body ({"meetings":[…]}). A 2xx
     *  naming no meetings is an EMPTY list, not an error. */
    fun parseRecordingsList(code: Int, body: String): RecListResult {
        if (code !in 200..299) return RecListResult(false, emptyList(), parseZoomError(code, body))
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return RecListResult(false, emptyList(), "Zoom answered, but the recordings list could not be read.")
        }
        val arr = root.optJSONArray("meetings") ?: return RecListResult(true, emptyList(), "")
        val out = mutableListOf<RecMeeting>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(parseRecMeeting(it)) }
        return RecListResult(true, out, "")
    }

    /** One meeting's recordings body (the meeting object
     *  itself, carrying recording_files). */
    fun parseMeetingRecordings(code: Int, body: String): RecListResult {
        if (code !in 200..299) return RecListResult(false, emptyList(), parseZoomError(code, body))
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return RecListResult(false, emptyList(), "Zoom answered, but the meeting recordings could not be read.")
        }
        return RecListResult(true, listOf(parseRecMeeting(root)), "")
    }

    /** The empty-recordings truth, verbatim-pinned: a 200
     *  with no recordings is not an error, and on a free
     *  account it is the expected answer. */
    const val EMPTY_RECORDINGS_TEXT =
        "No cloud recordings found. Cloud recordings need a paid Zoom plan — free accounts have no cloud recordings to read, so an empty list here is expected on a free account, not an error."

    /** Format parsed recordings with their download / play
     *  links. Pure. */
    fun formatRecordings(meetings: List<RecMeeting>): String {
        val withFiles = meetings.filter { it.files.isNotEmpty() }
        if (withFiles.isEmpty()) return EMPTY_RECORDINGS_TEXT
        val sb = StringBuilder("Zoom recordings — ${withFiles.size} meeting(s) with recording files:")
        for (m in withFiles) {
            sb.append("\n• ").append(m.topic.ifEmpty { "(no topic)" })
            if (m.startTime.isNotEmpty()) sb.append(" · ").append(m.startTime)
            if (m.meetingId.isNotEmpty()) sb.append(" · meeting_id: ").append(m.meetingId)
            for (f in m.files) {
                sb.append("\n    - ").append(f.fileType.ifEmpty { "file" })
                if (f.id.isNotEmpty()) sb.append(" · recording_id: ").append(f.id)
                if (f.status.isNotEmpty()) sb.append(" · ").append(f.status)
                if (f.playUrl.isNotEmpty()) sb.append("\n      play: ").append(f.playUrl)
                if (f.downloadUrl.isNotEmpty()) sb.append("\n      download: ").append(f.downloadUrl)
            }
        }
        return sb.toString()
    }

    /** The create-meeting request body from the args
     *  present. Pure: type 2 (scheduled) when a start_time
     *  is given, type 1 (instant) when it is not. */
    fun buildCreateMeetingBody(args: JSONObject): JSONObject {
        val body = JSONObject().put("topic", args.optString("topic", ""))
        val start = args.optString("start_time", "")
        if (start.isNotEmpty()) {
            body.put("type", 2)
            body.put("start_time", start)
        } else {
            body.put("type", 1)
        }
        if (args.has("duration")) body.put("duration", args.optInt("duration", 0))
        val tz = args.optString("timezone", "")
        if (tz.isNotEmpty()) body.put("timezone", tz)
        val agenda = args.optString("agenda", "")
        if (agenda.isNotEmpty()) body.put("agenda", agenda)
        return body
    }

    /** A patch body from the patch_json argument: the parsed
     *  object, or null when the argument is not a JSON
     *  object (a named refusal upstream, never a guess). */
    fun parsePatchBody(raw: String): JSONObject? {
        if (raw.isEmpty()) return null
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            null
        }
    }

    // ================= transport =================

    /** One Zoom API call: the fixture seam first; in
     *  production GET/POST ride the platform transport and
     *  PATCH/DELETE ride the door-idiom Bearer helper below
     *  (the platform transport's named verbs are get /
     *  postJson / postForm). Worker thread only. */
    private fun callApi(method: String, url: String, jsonBody: String?): Pair<Int, String> {
        transportOverride?.let { return it(method, url, jsonBody) }
        val token = NovaSettingsZoom.freshAccessToken()
        return when (method) {
            "GET" -> ConnectorHttp.get(url, token)
            "POST" -> ConnectorHttp.postJson(url, token, jsonBody ?: "{}")
            else -> httpBearer(method, url, token, jsonBody)
        }
    }

    /** The HttpURLConnection Bearer shape (NovaSettingsEmail
     *  .httpBearer's idiom) for the verbs the platform
     *  transport does not name. Worker thread only. */
    private fun httpBearer(method: String, url: String, token: String, jsonBody: String?): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", "application/json")
        if (jsonBody != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        return code to text
    }

    private fun reached(e: Exception): String =
        "Zoom could not be reached: ${e.message ?: e.javaClass.simpleName}"

    /** LD-4: the road back where the contract's own ops hold a
     *  true inverse. */
    fun inverseFor(op: String): String? = when (op) {
        "create_meeting" -> "delete the created meeting (delete_meeting)"
        "update_meeting" -> "re-apply the prior fields from the packet's prior state (update_meeting)"
        "update_settings" -> "re-apply the prior settings from the packet's prior state (update_settings)"
        else -> null
    }

    /** LD-4: the road back where no true inverse exists. */
    fun compensatingFor(op: String): String? = when (op) {
        "delete_meeting" -> "recreate the meeting from the packet's prior state (create_meeting) — under a new id and join link"
        "delete_recording" -> "Zoom moves deleted recordings to its trash, recoverable in Zoom's own web portal for a time — her ops hold no restore; the packet's prior state names what was deleted"
        else -> null
    }

    /** LD-4: mint a write's prior-state packet: the prior read
     *  rides callApi (this tool's own transport) against
     *  [priorUrl]. Returns the guard to settle with the write's
     *  outcome, or a refusal string when the packet road
     *  refuses the write. Unguarded (no store) passes a null
     *  guard and no refusal. */
    private fun beginPacket(op: String, target: String, priorUrl: String): Pair<NovaPackets.Guard?, String?> {
        val prior = try {
            val (code, body) = callApi("GET", priorUrl, null)
            NovaPackets.PriorRead(body, code)
        } catch (e: Exception) {
            null
        }
        val begin = NovaPackets.beginConnectorWrite(
            NovaPackets.loadedStoreDir(), "zoom", op, target, prior, inverseFor(op), compensatingFor(op)
        )
        if (begin is NovaPackets.Begin.Failed) {
            return null to "Zoom $op not taken — the prior state could not be read and filed first, so the change did not land."
        }
        val guard = (begin as? NovaPackets.Begin.Ready)?.guard
        if (guard != null && !NovaPackets.writeAllowed(guard)) {
            NovaPackets.settleConnectorWrite(guard, fired = false, ok = false, resultText = null)
            return null to "Zoom $op not taken — the prior-state packet could not be verified, so the change did not land."
        }
        return guard to null
    }

    /** LD-4: settle a Zoom write's packet from its own result. */
    private fun settlePacket(guard: NovaPackets.Guard?, op: String, out: String) {
        if (guard != null) {
            NovaPackets.settleConnectorWrite(guard, fired = true, ok = !out.startsWith("Zoom $op failed"), resultText = out)
        }
    }

    /** Gate-first helper returning null on ALLOW, or the
     *  exact refusal result on any other verdict (the
     *  NovaMail shape). */
    private fun gateOrRefusal(label: String): String? {
        val verdict = try {
            NovaGate.awaitApproval("messages", label)
        } catch (e: Exception) {
            NovaGate.Verdict.GATE_ERROR
        }
        return if (verdict == NovaGate.Verdict.ALLOW) null
        else "Zoom action not taken — ${NovaGate.refusalText(verdict, "Sending messages & email")}."
    }

    /**
     * Run one API call with the standing disciplines: an
     * exception is a named reach failure; a 401 re-verifies
     * ONCE through the door and the result reports that
     * outcome instead of retrying. [onOk] formats a 2xx.
     */
    private fun runCall(op: String, method: String, url: String, jsonBody: String?, onOk: (String) -> String): String {
        val (code, body) = try {
            callApi(method, url, jsonBody)
        } catch (e: Exception) {
            return "Zoom $op failed — ${reached(e)}."
        }
        if (code == 401) {
            val v = try {
                NovaSettingsZoom.verifyBlocking()
            } catch (e: Exception) {
                NovaSettingsZoom.VerifyResult(false, "", reached(e))
            }
            return if (v.ok) {
                "Zoom $op failed — Zoom refused the saved sign-in (HTTP 401), but re-verifying just now named the account ${v.identity}. The sign-in looks live again; ask me to run it once more."
            } else {
                "Zoom $op failed — Zoom refused the saved sign-in (HTTP 401), and re-verifying did not restore it: ${v.reason} Reconnect from the Zoom door."
            }
        }
        if (code !in 200..299) return "Zoom $op failed — ${parseZoomError(code, body)}."
        // LD-2: the 2xx body is examined at the quarantine
        // seam before the op's formatter believes it; the
        // formatter receives the CLEANED body.
        val clean = try {
            NovaQuarantine.inspectLive(
                "zoom", "zoom/$op", "Zoom $op failed", "Zoom",
                body, specFor(op)
            )
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        return onOk(clean)
    }

    /** LD-2: the quarantine expectation this op's reply is
     *  examined under (NovaQuarantine). */
    private fun specFor(op: String): NovaQuarantine.Spec {
        val subjects = listOf("id", "uuid")
        return when (op) {
            "users" -> NovaQuarantine.Spec(
                NovaQuarantine.Expect.RECORDS, wrapperKeys = listOf("users"), subjectKeys = subjects
            )
            "meetings", "recordings", "meeting_recordings" -> NovaQuarantine.Spec(
                NovaQuarantine.Expect.RECORDS, wrapperKeys = listOf("meetings"), subjectKeys = subjects
            )
            "me", "user", "meeting", "settings" -> NovaQuarantine.Spec(NovaQuarantine.Expect.STATE)
            else -> NovaQuarantine.Spec(NovaQuarantine.Expect.ANY)
        }
    }

    // ================= executor =================

    fun runZoomTool(args: JSONObject): String {
        val op = args.optString("operation", "")
        if (op !in ALL_OPERATIONS) {
            return "Unknown zoom operation — use ${ALL_OPERATIONS.joinToString(", ")}."
        }
        // Not CONNECTED → the platform refusal, zero network.
        if (!NovaSettingsZoom.isConnected()) {
            return NovaConnectorTools.notConnectedRefusal("zoom")
        }
        return when (op) {
            "me" -> opMe()
            "user" -> opUser(args)
            "users" -> opUsers(args)
            "settings" -> opSettings(args)
            "meetings" -> opMeetings(args)
            "meeting" -> opMeeting(args)
            "recordings" -> opRecordings(args)
            "meeting_recordings" -> opMeetingRecordings(args)
            "create_meeting" -> opCreateMeeting(args)
            "update_meeting" -> opUpdateMeeting(args)
            "delete_meeting" -> opDeleteMeeting(args)
            "update_settings" -> opUpdateSettings(args)
            "delete_recording" -> opDeleteRecording(args)
            else -> "Unknown zoom operation — use ${ALL_OPERATIONS.joinToString(", ")}."
        }
    }

    // ---------- reads ----------

    private fun opMe(): String = runCall("me", "GET", "$API_BASE/users/me", null) { body ->
        val r = NovaSettingsZoom.parseVerifyResponse(200, body)
        val root = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
        val sb = StringBuilder("Zoom — signed in as ${r.identity}")
        val name = (root.optString("first_name", "") + " " + root.optString("last_name", "")).trim()
        if (name.isNotEmpty() && name != r.identity) sb.append("\nName: $name")
        val type = root.optInt("type", 0)
        if (type > 0) sb.append("\nPlan type code: $type")
        val pmi = root.opt("pmi")?.toString() ?: ""
        if (pmi.isNotEmpty() && pmi != "0") sb.append("\nPersonal meeting ID: $pmi")
        val tz = root.optString("timezone", "")
        if (tz.isNotEmpty()) sb.append("\nTimezone: $tz")
        sb.toString()
    }

    private fun opUser(args: JSONObject): String {
        val userId = args.optString("user_id", "").trim()
        if (userId.isEmpty()) return "Zoom user failed: no user_id given — take one from a zoom users result."
        return runCall("user", "GET", "$API_BASE/users/${encodeSegment(userId)}", null) { body ->
            val root = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
            val email = root.optString("email", "")
            val name = (root.optString("first_name", "") + " " + root.optString("last_name", "")).trim()
            val sb = StringBuilder("Zoom user ${root.optString("id", userId)}")
            if (name.isNotEmpty()) sb.append("\nName: $name")
            if (email.isNotEmpty()) sb.append("\nEmail: $email")
            val status = root.optString("status", "")
            if (status.isNotEmpty()) sb.append("\nStatus: $status")
            sb.toString()
        }
    }

    private fun opUsers(args: JSONObject): String {
        val pageSize = args.optInt("page_size", 30).coerceIn(1, 300)
        return runCall("users", "GET", "$API_BASE/users?page_size=$pageSize", null) { body ->
            val root = try { JSONObject(body) } catch (e: Exception) { null }
                ?: return@runCall "Zoom users failed — Zoom answered, but the user list could not be read."
            val arr = root.optJSONArray("users") ?: JSONArray()
            if (arr.length() == 0) {
                return@runCall "Zoom users: no users were listed. Listing users needs the person who connected Zoom to be an account admin — a non-admin sign-in gets an empty or refused list here."
            }
            val sb = StringBuilder("Zoom users on the account — ${arr.length()}:")
            for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i) ?: continue
                val name = (u.optString("first_name", "") + " " + u.optString("last_name", "")).trim()
                sb.append("\n${i + 1}. ").append(u.optString("email", "").ifEmpty { u.optString("id", "") })
                if (name.isNotEmpty()) sb.append(" — $name")
                sb.append(" · user_id: ").append(u.optString("id", ""))
            }
            sb.toString()
        }
    }

    private fun opSettings(args: JSONObject): String {
        val userId = args.optString("user_id", "").trim().ifEmpty { "me" }
        return runCall("settings", "GET", "$API_BASE/users/${encodeSegment(userId)}/settings", null) { body ->
            "Zoom settings for $userId:\n${body.take(6_000)}"
        }
    }

    private fun opMeetings(args: JSONObject): String {
        val type = args.optString("type", "").trim().ifEmpty { "scheduled" }
        if (type !in MEETING_TYPES) {
            return "Zoom meetings failed: type \"$type\" is not one of ${MEETING_TYPES.joinToString(", ")}."
        }
        val pageSize = args.optInt("page_size", 30).coerceIn(1, 300)
        val url = "$API_BASE/users/me/meetings?type=${encodeQuery(type)}&page_size=$pageSize"
        return runCall("meetings", "GET", url, null) { body ->
            val root = try { JSONObject(body) } catch (e: Exception) { null }
                ?: return@runCall "Zoom meetings failed — Zoom answered, but the meeting list could not be read."
            val arr = root.optJSONArray("meetings") ?: JSONArray()
            if (arr.length() == 0) return@runCall "Zoom meetings ($type): none."
            val sb = StringBuilder("Zoom meetings ($type) — ${arr.length()}:")
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                sb.append("\n${i + 1}. ").append(m.optString("topic", "").ifEmpty { "(no topic)" })
                val start = m.optString("start_time", "")
                if (start.isNotEmpty()) sb.append(" · ").append(start)
                val dur = m.optInt("duration", 0)
                if (dur > 0) sb.append(" · $dur min")
                sb.append("\n    meeting_id: ").append(m.opt("id")?.toString() ?: "")
                val join = m.optString("join_url", "")
                if (join.isNotEmpty()) sb.append("\n    join: ").append(join)
            }
            sb.toString()
        }
    }

    private fun opMeeting(args: JSONObject): String {
        val meetingId = args.optString("meeting_id", "").trim()
        if (meetingId.isEmpty()) return "Zoom meeting failed: no meeting_id given — take one from a zoom meetings result."
        return runCall("meeting", "GET", "$API_BASE/meetings/${encodeSegment(meetingId)}", null) { body ->
            val root = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
            val sb = StringBuilder("Zoom meeting ").append(root.opt("id")?.toString() ?: meetingId)
            sb.append("\nTopic: ").append(root.optString("topic", "").ifEmpty { "(no topic)" })
            val start = root.optString("start_time", "")
            if (start.isNotEmpty()) sb.append("\nStarts: $start")
            val dur = root.optInt("duration", 0)
            if (dur > 0) sb.append("\nDuration: $dur min")
            val join = root.optString("join_url", "")
            if (join.isNotEmpty()) sb.append("\nJoin: $join")
            val agenda = root.optString("agenda", "")
            if (agenda.isNotEmpty()) sb.append("\nAgenda: $agenda")
            sb.toString()
        }
    }

    private fun opRecordings(args: JSONObject): String {
        val from = args.optString("from", "").trim()
        val to = args.optString("to", "").trim()
        if (from.isEmpty() || to.isEmpty()) {
            return "Zoom recordings failed: both from and to dates are needed (YYYY-MM-DD, at most 30 days apart)."
        }
        recordingsRangeRefusal(from, to)?.let { return it }
        val url = "$API_BASE/users/me/recordings?from=${encodeQuery(from)}&to=${encodeQuery(to)}"
        return runCall("recordings", "GET", url, null) { body ->
            val parsed = parseRecordingsList(200, body)
            if (!parsed.ok) "Zoom recordings failed — ${parsed.reason}."
            else formatRecordings(parsed.meetings)
        }
    }

    private fun opMeetingRecordings(args: JSONObject): String {
        val meetingId = args.optString("meeting_id", "").trim()
        if (meetingId.isEmpty()) return "Zoom meeting_recordings failed: no meeting_id given — take one from a zoom meetings or recordings result."
        return runCall("meeting_recordings", "GET", "$API_BASE/meetings/${encodeSegment(meetingId)}/recordings", null) { body ->
            val parsed = parseMeetingRecordings(200, body)
            if (!parsed.ok) "Zoom meeting_recordings failed — ${parsed.reason}."
            else formatRecordings(parsed.meetings)
        }
    }

    // ---------- writes ----------

    private fun opCreateMeeting(args: JSONObject): String {
        val topic = args.optString("topic", "").trim()
        if (topic.isEmpty()) return "Zoom create_meeting failed: no topic given — a meeting needs at least a topic."
        val start = args.optString("start_time", "")
        val label = if (start.isNotEmpty()) "Create a Zoom meeting \"$topic\" at $start" else "Create an instant Zoom meeting \"$topic\""
        gateOrRefusal(label)?.let { return it }
        val (guard, refusal) = beginPacket("create_meeting", label, "$API_BASE/users/me/meetings?type=scheduled")
        refusal?.let { return it }
        val out = runCall("create_meeting", "POST", "$API_BASE/users/me/meetings", buildCreateMeetingBody(args).toString()) { body ->
            val root = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
            val sb = StringBuilder("Zoom meeting created — \"").append(root.optString("topic", topic)).append("\"")
            sb.append("\nmeeting_id: ").append(root.opt("id")?.toString() ?: "")
            val join = root.optString("join_url", "")
            if (join.isNotEmpty()) sb.append("\nJoin: $join")
            val st = root.optString("start_time", "")
            if (st.isNotEmpty()) sb.append("\nStarts: $st")
            sb.toString()
        }
        settlePacket(guard, "create_meeting", out)
        return out
    }

    private fun opUpdateMeeting(args: JSONObject): String {
        val meetingId = args.optString("meeting_id", "").trim()
        if (meetingId.isEmpty()) return "Zoom update_meeting failed: no meeting_id given."
        val patch = parsePatchBody(args.optString("patch_json", ""))
            ?: return "Zoom update_meeting failed: patch_json is not a JSON object — nothing was changed."
        // Ungated by design (a reversible edit).
        val (guard, refusal) = beginPacket("update_meeting", "Update the Zoom meeting $meetingId", "$API_BASE/meetings/${encodeSegment(meetingId)}")
        refusal?.let { return it }
        val out = runCall("update_meeting", "PATCH", "$API_BASE/meetings/${encodeSegment(meetingId)}", patch.toString()) {
            "Zoom meeting $meetingId updated."
        }
        settlePacket(guard, "update_meeting", out)
        return out
    }

    private fun opDeleteMeeting(args: JSONObject): String {
        val meetingId = args.optString("meeting_id", "").trim()
        if (meetingId.isEmpty()) return "Zoom delete_meeting failed: no meeting_id given."
        gateOrRefusal("Delete the Zoom meeting $meetingId")?.let { return it }
        val (guard, refusal) = beginPacket("delete_meeting", "Delete the Zoom meeting $meetingId", "$API_BASE/meetings/${encodeSegment(meetingId)}")
        refusal?.let { return it }
        val out = runCall("delete_meeting", "DELETE", "$API_BASE/meetings/${encodeSegment(meetingId)}", null) {
            "Zoom meeting $meetingId deleted."
        }
        settlePacket(guard, "delete_meeting", out)
        return out
    }

    private fun opUpdateSettings(args: JSONObject): String {
        val userId = args.optString("user_id", "").trim().ifEmpty { "me" }
        val patch = parsePatchBody(args.optString("patch_json", ""))
            ?: return "Zoom update_settings failed: patch_json is not a JSON object — nothing was changed."
        // Ungated by design (a reversible edit).
        val (guard, refusal) = beginPacket("update_settings", "Update Zoom settings for $userId", "$API_BASE/users/${encodeSegment(userId)}/settings")
        refusal?.let { return it }
        val out = runCall("update_settings", "PATCH", "$API_BASE/users/${encodeSegment(userId)}/settings", patch.toString()) {
            "Zoom settings for $userId updated."
        }
        settlePacket(guard, "update_settings", out)
        return out
    }

    private fun opDeleteRecording(args: JSONObject): String {
        val meetingId = args.optString("meeting_id", "").trim()
        val recordingId = args.optString("recording_id", "").trim()
        if (meetingId.isEmpty()) return "Zoom delete_recording failed: no meeting_id given — take one from a zoom recordings result."
        if (recordingId.isEmpty()) return "Zoom delete_recording failed: no recording_id given — take one from a zoom meeting_recordings result."
        gateOrRefusal("Delete the Zoom recording file $recordingId from meeting $meetingId")?.let { return it }
        val (guard, refusal) = beginPacket("delete_recording", "Delete the Zoom recording file $recordingId from meeting $meetingId", "$API_BASE/meetings/${encodeSegment(meetingId)}/recordings")
        refusal?.let { return it }
        val url = "$API_BASE/meetings/${encodeSegment(meetingId)}/recordings/${encodeSegment(recordingId)}"
        val out = runCall("delete_recording", "DELETE", url, null) {
            "Zoom recording file $recordingId deleted from meeting $meetingId."
        }
        settlePacket(guard, "delete_recording", out)
        return out
    }
}
