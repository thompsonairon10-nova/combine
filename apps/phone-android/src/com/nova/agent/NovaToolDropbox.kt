package com.nova.agent

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaToolDropbox — vc118-B Track C4: the dropbox tool, one
 * operation-enum tool over the Dropbox door
 * (NovaSettingsDropbox), in the NovaMessenger / NovaMail
 * mould. Operation census is Track E §4.4 exactly: 10 read /
 * 11 write, pinned by Vc118BDropboxFixture.
 *
 * The wire (Track E §4.1): RPC calls POST JSON to
 * https://api.dropboxapi.com/2/<path>; content calls POST to
 * https://content.dropboxapi.com/2/<path> with the JSON args
 * in the Dropbox-API-Arg header ([apiArgHeader] — non-ASCII
 * escaped as \uXXXX per Dropbox's rule) and the bytes as an
 * application/octet-stream body, through the door's bytes
 * transport (NovaSettingsDropbox.httpContent).
 *
 * DISCIPLINE:
 *  - Not CONNECTED → the platform not-connected refusal,
 *    before any gate and before any network. Zero calls.
 *  - Gates (pure cap table [GATE_TABLE], pinned in the
 *    fixture): download/thumbnail → "downloads" (bytes land
 *    on the phone); upload/create_shared_link/share_folder/
 *    file_request_create → "sharing" (content or an audience
 *    leaves the account's private scope); delete →
 *    "messages" (the destructive-send class — the shipped
 *    cap whose refusal wording and Ask posture fit an
 *    irreversible act); move/copy/create_folder/restore/
 *    modify_shared_link ungated — organising the user's own
 *    files inside their own account exposes nothing new:
 *    no bytes leave, no audience is created, and every one
 *    is reversible or state the user can see and undo.
 *    The gate is awaited BEFORE any HTTP, gate-first as the
 *    mail sends are.
 *  - Upload is single-shot up to Dropbox's 150 MB shape.
 *    A larger device file meets the honest refusal naming
 *    the upload-session road as not built — no silent
 *    truncation, no partial upload dressed as success.
 *  - A 401 → the door re-verifies once; if Dropbox names
 *    the account again the call retries once with the live
 *    token, otherwise the result reports the re-verify's
 *    own reason. Never a blind retry loop.
 *  - Results are capped: listings show at most [LIST_CAP]
 *    entries and name the cut. Binary results are reported
 *    as device paths + byte counts, never base64.
 *
 * Dropbox paths: "" or "/" is the root for list_folder;
 * every other path argument is a Dropbox path as the model
 * gives it (leading slash form, as list results print).
 *
 * STEPPING: this executor emits no step itself — the
 * dispatch branch in NovaChat.executeTool emits the step
 * before calling [runDropboxTool] and settles it from the
 * failure leads ("Dropbox failed", "Unknown dropbox
 * operation", a not-connected refusal).
 */
object NovaToolDropbox {

    // ================= operations (Track E §4.4 census) =================

    enum class Op(val wire: String, val write: Boolean) {
        LIST_FOLDER("list_folder", false),
        METADATA("metadata", false),
        DOWNLOAD("download", false),
        TEMPORARY_LINK("temporary_link", false),
        SEARCH("search", false),
        ACCOUNT("account", false),
        SPACE_USAGE("space_usage", false),
        SHARED_LINKS("shared_links", false),
        SHARED_FOLDERS("shared_folders", false),
        THUMBNAIL("thumbnail", false),
        UPLOAD("upload", true),
        CREATE_FOLDER("create_folder", true),
        MOVE("move", true),
        COPY("copy", true),
        DELETE("delete", true),
        CREATE_SHARED_LINK("create_shared_link", true),
        MODIFY_SHARED_LINK("modify_shared_link", true),
        REVOKE_SHARED_LINK("revoke_shared_link", true),
        SHARE_FOLDER("share_folder", true),
        FILE_REQUEST_CREATE("file_request_create", true),
        RESTORE("restore", true);

        companion object {
            fun fromWire(wire: String): Op? = values().firstOrNull { it.wire == wire }
        }
    }

    val READ_OPS: List<Op> = Op.values().filter { !it.write }
    val WRITE_OPS: List<Op> = Op.values().filter { it.write }
    val ALL_OPS: List<Op> = Op.values().toList()

    /** Listings never show more than this many entries; the
     *  cut is named in the result when it bites. */
    const val LIST_CAP = 50

    /** Dropbox's single-shot upload shape ceiling (150 MB).
     *  Larger files meet the session-road refusal. */
    const val UPLOAD_SINGLE_SHOT_MAX: Long = 150L * 1024 * 1024

    /**
     * The gate cap table, pure — every operation's cap or
     * null (ungated). The defence of the split is in the
     * file header; the fixture pins this table exactly.
     */
    val GATE_TABLE: Map<Op, String?> = mapOf(
        Op.LIST_FOLDER to null,
        Op.METADATA to null,
        Op.DOWNLOAD to "downloads",
        Op.TEMPORARY_LINK to null,
        Op.SEARCH to null,
        Op.ACCOUNT to null,
        Op.SPACE_USAGE to null,
        Op.SHARED_LINKS to null,
        Op.SHARED_FOLDERS to null,
        Op.THUMBNAIL to "downloads",
        Op.UPLOAD to "sharing",
        Op.CREATE_FOLDER to null,
        Op.MOVE to null,
        Op.COPY to null,
        Op.DELETE to "messages",
        Op.CREATE_SHARED_LINK to "sharing",
        Op.MODIFY_SHARED_LINK to null,
        Op.REVOKE_SHARED_LINK to null,
        Op.SHARE_FOLDER to "sharing",
        Op.FILE_REQUEST_CREATE to "sharing",
        Op.RESTORE to null
    )

    fun gateCapFor(op: Op): String? = GATE_TABLE[op]

    // ================= schema builders =================

    const val DROPBOX_DESC =
        "Work the connected Dropbox account. operation is one of: list_folder (path; paged, max 50 shown), metadata (path), download (path → saved on this phone under Downloads/Nova unless device_path names the target), temporary_link (path → a 4-hour direct link), search (query), account, space_usage, shared_links (path optional), shared_folders, thumbnail (path → saved on this phone like download), upload (device_path on this phone → path in Dropbox; single files up to 150 MB), create_folder (path), move (path → to_path), copy (path → to_path), delete (path; asks first), create_shared_link (path; asks first under Sharing), modify_shared_link (url, with expires and/or password), revoke_shared_link (url), share_folder (path; asks first under Sharing), file_request_create (title + destination folder path; asks first under Sharing), restore (path + rev). Dropbox only — not connected means the tool refuses and names the connect path."

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun intOa(desc: String): JSONObject = NovaToolSchema.intOa(desc)
    private fun intG(): JSONObject = NovaToolSchema.intG()

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    private fun opEnumOa(): JSONObject {
        val arr = JSONArray()
        for (op in ALL_OPS) arr.put(op.wire)
        return JSONObject().put("type", "string").put("description", "The Dropbox operation to run.").put("enum", arr)
    }

    private fun opEnumG(): JSONObject {
        val arr = JSONArray()
        for (op in ALL_OPS) arr.put(op.wire)
        return JSONObject().put("type", "STRING").put("enum", arr)
    }

    fun toolOaDropbox(): JSONObject = oaTool(
        "dropbox", DROPBOX_DESC,
        JSONObject()
            .put("operation", opEnumOa())
            .put("path", strOa("Dropbox path — the item most operations act on (list_folder, metadata, download, temporary_link, thumbnail, create_folder, delete, create_shared_link, share_folder, restore; the source for move/copy). Empty or / is the root for list_folder."))
            .put("to_path", strOa("move/copy only: the destination Dropbox path."))
            .put("query", strOa("search only: the words to search file and folder names/content for."))
            .put("device_path", strOa("upload: the file's full path on this phone. download/thumbnail: optional explicit target path on this phone (default Downloads/Nova)."))
            .put("title", strOa("file_request_create only: the request's title."))
            .put("destination", strOa("file_request_create only: the Dropbox folder uploads land in."))
            .put("url", strOa("modify_shared_link / revoke_shared_link only: the shared link's URL, from shared_links or create_shared_link."))
            .put("expires", strOa("modify_shared_link only: optional expiry as an ISO-8601 UTC timestamp."))
            .put("password", strOa("modify_shared_link only: optional password to require for the link."))
            .put("rev", strOa("restore only: the revision to restore, from metadata's rev."))
            .put("limit", intOa("list_folder/shared_folders only: page size hint; results cap at 50 entries regardless.")),
        listOf("operation")
    )

    fun toolGDropbox(): JSONObject = gTool(
        "dropbox", DROPBOX_DESC,
        JSONObject()
            .put("operation", opEnumG())
            .put("path", strG())
            .put("to_path", strG())
            .put("query", strG())
            .put("device_path", strG())
            .put("title", strG())
            .put("destination", strG())
            .put("url", strG())
            .put("expires", strG())
            .put("password", strG())
            .put("rev", strG())
            .put("limit", intG()),
        listOf("operation")
    )

    // ================= pure helpers =================

    /**
     * The Dropbox-API-Arg header value for a content call:
     * the JSON arg with every non-ASCII (and control)
     * character escaped as \uXXXX, per Dropbox's rule for
     * this header — the header itself must be ASCII-safe.
     * Pure; the fixture pins the table.
     */
    fun apiArgHeader(json: JSONObject): String = apiArgHeader(json.toString())

    fun apiArgHeader(jsonText: String): String {
        val sb = StringBuilder(jsonText.length)
        for (c in jsonText) {
            if (c.code < 0x20 || c.code > 0x7E) {
                sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    /** One Dropbox entry, as the parsers extract it. */
    data class Entry(
        val tag: String, val name: String, val pathDisplay: String,
        val id: String, val sizeBytes: Long, val rev: String, val clientModified: String
    )

    private fun parseEntry(o: JSONObject): Entry = Entry(
        tag = o.optString(".tag", ""),
        name = o.optString("name", ""),
        pathDisplay = o.optString("path_display", "").ifEmpty { o.optString("path_lower", "") },
        id = o.optString("id", ""),
        sizeBytes = if (o.has("size")) o.optLong("size", 0) else -1L,
        rev = o.optString("rev", ""),
        clientModified = o.optString("client_modified", "").ifEmpty { o.optString("server_modified", "") }
    )

    data class FolderPage(val ok: Boolean, val entries: List<Entry>, val cursor: String, val hasMore: Boolean, val reason: String)

    /** A list_folder (or list_folder/continue) response:
     *  entries + cursor + has_more, or the plain failure.
     *  Pure; the fixture drives it over fabricated JSON. */
    fun parseListFolder(code: Int, body: String): FolderPage {
        if (code !in 200..299) return FolderPage(false, emptyList(), "", false, parseDropboxError(code, body))
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return FolderPage(false, emptyList(), "", false, "Dropbox answered, but the folder listing could not be read.")
        }
        val arr = root.optJSONArray("entries") ?: JSONArray()
        val out = mutableListOf<Entry>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(parseEntry(it)) }
        }
        return FolderPage(true, out, root.optString("cursor", ""), root.optBoolean("has_more", false), "")
    }

    /** The listing cap, pure: the entries to show and
     *  whether a cut must be named (more pages exist, or the
     *  page itself ran past the cap). */
    fun cappedEntries(entries: List<Entry>, hasMore: Boolean): Pair<List<Entry>, Boolean> {
        val cut = hasMore || entries.size > LIST_CAP
        return entries.take(LIST_CAP) to cut
    }

    /** Whether the executor pages on: more pages exist AND
     *  the cap has not already been reached. Pure. */
    fun shouldContinue(collected: Int, hasMore: Boolean): Boolean = hasMore && collected < LIST_CAP

    /**
     * Dropbox's failure shape, plainly: the error_summary
     * (and the .tag inside the error object) surfaced as
     * Dropbox worded it; a path/not_found reads as what it
     * is — the path is not there. Pure.
     */
    fun parseDropboxError(code: Int, body: String): String {
        var summary = ""
        var tag = ""
        try {
            val root = JSONObject(body)
            summary = root.optString("error_summary", "")
            val err = root.optJSONObject("error")
            if (err != null) {
                tag = err.optString(".tag", "")
                if (tag == "path") {
                    val inner = err.optJSONObject("path")
                    if (inner != null) tag = "path/" + inner.optString(".tag", "")
                }
            }
        } catch (e: Exception) {
            // A non-JSON error body still names its status.
        }
        val notThere = tag == "path/not_found" || summary.startsWith("path/not_found")
        val sb = StringBuilder("Dropbox answered HTTP $code")
        if (notThere) {
            sb.append(" — that path is not there (path/not_found)")
            if (summary.isNotEmpty() && !summary.startsWith("path/not_found")) sb.append(": ").append(summary)
            return sb.toString()
        }
        if (summary.isNotEmpty()) {
            sb.append(" — ").append(summary)
        } else if (body.isNotEmpty()) {
            sb.append(" — ").append(body.take(200))
        }
        if (summary.contains("shared_link_already_exists")) {
            sb.append(" A link already exists for that path — shared_links can list it.")
        }
        return sb.toString()
    }

    /** A byte count as a person reads it. Pure. */
    fun humanBytes(n: Long): String = when {
        n < 0 -> "size unknown"
        n < 1024 -> "$n B"
        n < 1024 * 1024 -> "${n / 1024} KB"
        n < 1024L * 1024 * 1024 -> String.format("%.1f MB", n / (1024.0 * 1024))
        else -> String.format("%.2f GB", n / (1024.0 * 1024 * 1024))
    }

    /** A file name safe to land on the phone: basename only,
     *  no separators, never empty. Pure. */
    fun safeFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        return base.ifEmpty { "dropbox-file" }
    }

    private fun formatEntryLine(e: Entry): String {
        val sb = StringBuilder("• ").append(e.name.ifEmpty { e.pathDisplay })
        when (e.tag) {
            "folder" -> sb.append("/")
            "file" -> {
                if (e.sizeBytes >= 0) sb.append(" (").append(humanBytes(e.sizeBytes)).append(")")
                if (e.rev.isNotEmpty()) sb.append(" · rev ").append(e.rev)
            }
        }
        if (e.pathDisplay.isNotEmpty() && e.pathDisplay != e.name) sb.append(" — ").append(e.pathDisplay)
        return sb.toString()
    }

    /** A folder listing result, with the cut named when the
     *  cap bit. Pure. */
    fun formatFolderListing(path: String, shown: List<Entry>, cut: Boolean): String {
        val where = path.ifEmpty { "/" }
        if (shown.isEmpty()) return "Dropbox folder $where: empty."
        val sb = StringBuilder("Dropbox folder $where — ${shown.size} entr${if (shown.size == 1) "y" else "ies"}:")
        for (e in shown) sb.append("\n").append(formatEntryLine(e))
        if (cut) sb.append("\n… (listing capped at $LIST_CAP entries — there are more here; name a subfolder or search to narrow it)")
        return sb.toString()
    }

    // ================= transport + preconditions =================

    private fun ctxOrNull(): Context? = try {
        NovaChat.appCtx
    } catch (t: Throwable) {
        null
    }

    /** The directories Nova can honestly read/write on this
     *  device — the device_files roots, mirrored. */
    private fun deviceRoots(ctx: Context): List<File> {
        val roots = mutableListOf<File>()
        try {
            Environment.getExternalStorageDirectory()?.let { roots.add(it) }
        } catch (e: Exception) {
        }
        for (dir in listOf(
            Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_PICTURES,
            Environment.DIRECTORY_DCIM, Environment.DIRECTORY_DOCUMENTS
        )) {
            try {
                Environment.getExternalStoragePublicDirectory(dir)?.let { roots.add(it) }
            } catch (e: Exception) {
            }
        }
        try {
            ctx.getExternalFilesDir(null)?.let { roots.add(it) }
        } catch (e: Exception) {
        }
        try {
            roots.add(ctx.filesDir)
        } catch (e: Exception) {
        }
        return roots.distinctBy { it.absolutePath }
    }

    private fun withinRoots(path: String, roots: List<File>): Boolean =
        NovaPhoneTools.pathWithinRoots(path, roots.map { it.absolutePath })

    private fun rpc(token: String, rpcPath: String, body: String): Pair<Int, String> =
        ConnectorHttp.postJson(NovaSettingsDropbox.API_BASE + "/" + rpcPath, body, token)

    /** One call's outcome: HTTP code + the value it produced. */
    private class Outcome<T>(val code: Int, val value: T)

    /**
     * Run [block] with the live token; on a 401 the door
     * re-verifies ONCE — if Dropbox names the account again,
     * retry once with the (possibly refreshed) token; if
     * not, the first answer stands and the caller reports
     * it beside the re-verify's reason via [lastReverify].
     */
    @Volatile
    private var lastReverify: NovaSettingsDropbox.VerifyResult? = null

    private fun <T> withAuth(block: (String) -> Outcome<T>): Outcome<T> {
        lastReverify = null
        val token = NovaSettingsDropbox.accessToken()
        val first = block(token)
        if (first.code != 401) return first
        val re = NovaSettingsDropbox.reverifyBlocking()
        lastReverify = re
        if (!re.ok) return first
        val token2 = NovaSettingsDropbox.accessToken()
        if (token2.isEmpty()) return first
        return block(token2)
    }

    private fun unauthorisedSuffix(): String {
        val re = lastReverify
        return if (re != null && !re.ok) " Dropbox's re-check also failed: ${re.reason} Reconnect Dropbox from its card or its Connectors page."
        else ""
    }

    private fun gateOrRefusal(cap: String, label: String): String? {
        val verdict = try {
            NovaGate.awaitApproval(cap, label)
        } catch (e: Exception) {
            NovaGate.Verdict.GATE_ERROR
        }
        if (verdict == NovaGate.Verdict.ALLOW) return null
        val capLabel = NovaGate.CAPS.firstOrNull { it.first == cap }?.second ?: cap
        return "Dropbox failed — not done: ${NovaGate.refusalText(verdict, capLabel)}."
    }

    /** LD-4: the prior-state read for a write op, over this
     *  tool's own read paths: the item's metadata (for move and
     *  copy, the source's AND the destination's), the shared-
     *  link list for the link ops, the shared-folder list for
     *  share_folder, and the destination folder's metadata for
     *  file_request_create (no file-request read op exists).
     *  Null when the read could not be performed at all — the
     *  write then cannot land. */
    private fun priorReadFor(op: Op, args: JSONObject): NovaPackets.PriorRead? {
        val path = args.optString("path", "").trim()
        fun metadata(p: String): Pair<Int, String> =
            rpcOp(Op.METADATA, "files/get_metadata", JSONObject().put("path", p).toString()).value
        return try {
            when (op) {
                Op.MOVE, Op.COPY -> {
                    val to = args.optString("to_path", "").trim()
                    val (c1, b1) = metadata(path)
                    val (c2, b2) = metadata(to)
                    NovaPackets.PriorRead("SOURCE ($c1): $b1\nDESTINATION ($c2): $b2", c1)
                }
                Op.CREATE_SHARED_LINK, Op.MODIFY_SHARED_LINK, Op.REVOKE_SHARED_LINK -> {
                    val b = JSONObject().put("path", path).put("direct_only", false).toString()
                    val (code, body) = rpcOp(Op.SHARED_LINKS, "sharing/list_shared_links", b).value
                    NovaPackets.PriorRead(body, code)
                }
                Op.SHARE_FOLDER -> {
                    val (code, body) = rpcOp(Op.SHARED_FOLDERS, "sharing/list_folders", JSONObject().put("limit", LIST_CAP).toString()).value
                    NovaPackets.PriorRead(body, code)
                }
                Op.FILE_REQUEST_CREATE -> {
                    val dest = args.optString("destination", "").trim()
                    val (code, body) = metadata(dest)
                    NovaPackets.PriorRead(body, code)
                }
                else -> {
                    val (code, body) = metadata(path)
                    NovaPackets.PriorRead(body, code)
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** LD-4: the road back where the contract's own ops hold a
     *  true inverse. */
    fun inverseFor(wire: String): String? = when (wire) {
        "move" -> "move the item back to its prior path (move)"
        "copy" -> "delete the copy at the destination (delete)"
        "delete" -> "restore the deleted item (restore) — Dropbox keeps deleted files restorable for a time"
        "restore" -> "delete the restored file again (delete)"
        "upload" -> "for a new file, delete it (delete); for an overwrite, restore the prior revision named in the packet's prior state (restore)"
        "create_folder" -> "delete the created folder (delete)"
        "create_shared_link" -> "revoke the created link (revoke_shared_link)"
        "modify_shared_link" -> "modify the link's settings back to the packet's prior state (modify_shared_link)"
        else -> null
    }

    /** LD-4: the road back where no true inverse exists. */
    fun compensatingFor(wire: String): String? = when (wire) {
        "revoke_shared_link" -> "create a fresh shared link (create_shared_link) — the revoked URL itself stays dead"
        "share_folder" -> "no unshare operation exists in her Dropbox ops — the owner can remove members in Dropbox itself"
        "file_request_create" -> "no close-file-request operation exists in her Dropbox ops — the owner can close it in Dropbox itself"
        else -> null
    }

    private fun reached(e: Exception): String =
        "Dropbox failed — Dropbox could not be reached: ${e.message ?: e.javaClass.simpleName}."

    // ================= executor =================

    fun runDropboxTool(args: JSONObject): String {
        val wire = args.optString("operation", "").trim()
        val op = Op.fromWire(wire)
            ?: return "Unknown dropbox operation \"$wire\" — use one of: ${ALL_OPS.joinToString(", ") { it.wire }}."
        // Not connected → the platform refusal, zero network.
        if (NovaSettingsDropbox.doorState() != "CONNECTED") {
            return NovaConnectorTools.notConnectedRefusal(NovaSettingsDropbox.SLOT)
        }
        // Gate-first, before any HTTP, for the capped ops.
        val cap = gateCapFor(op)
        if (cap != null) {
            val label = gateLabel(op, args)
            gateOrRefusal(cap, label)?.let { return it }
        }
        // LD-4: the prior-state packet — every write, gated or
        // not: the target's state is read back over this tool's
        // own transport and filed under the call's packet before
        // the write fires. No prior-state read, no write.
        var packetGuard: NovaPackets.Guard? = null
        if (op.write) {
            val begin = NovaPackets.beginConnectorWrite(
                NovaPackets.loadedStoreDir(), "dropbox", op.wire, gateLabel(op, args),
                priorReadFor(op, args), inverseFor(op.wire), compensatingFor(op.wire)
            )
            if (begin is NovaPackets.Begin.Failed) {
                return "Dropbox failed — the prior state could not be read and filed first, so the change did not land."
            }
            packetGuard = (begin as? NovaPackets.Begin.Ready)?.guard
            if (packetGuard != null && !NovaPackets.writeAllowed(packetGuard)) {
                NovaPackets.settleConnectorWrite(packetGuard, fired = false, ok = false, resultText = null)
                return "Dropbox failed — the prior-state packet could not be verified, so the change did not land."
            }
        }
        val out = try {
            when (op) {
                Op.LIST_FOLDER -> opListFolder(args)
                Op.METADATA -> opMetadata(args)
                Op.DOWNLOAD -> opDownload(args)
                Op.TEMPORARY_LINK -> opTemporaryLink(args)
                Op.SEARCH -> opSearch(args)
                Op.ACCOUNT -> opAccount()
                Op.SPACE_USAGE -> opSpaceUsage()
                Op.SHARED_LINKS -> opSharedLinks(args)
                Op.SHARED_FOLDERS -> opSharedFolders(args)
                Op.THUMBNAIL -> opThumbnail(args)
                Op.UPLOAD -> opUpload(args)
                Op.CREATE_FOLDER -> opCreateFolder(args)
                Op.MOVE -> opMoveCopy(args, move = true)
                Op.COPY -> opMoveCopy(args, move = false)
                Op.DELETE -> opDelete(args)
                Op.CREATE_SHARED_LINK -> opCreateSharedLink(args)
                Op.MODIFY_SHARED_LINK -> opModifySharedLink(args)
                Op.REVOKE_SHARED_LINK -> opRevokeSharedLink(args)
                Op.SHARE_FOLDER -> opShareFolder(args)
                Op.FILE_REQUEST_CREATE -> opFileRequestCreate(args)
                Op.RESTORE -> opRestore(args)
            }
        } catch (r: NovaQuarantine.Refusal) {
            // LD-2: a quarantine refusal from any leg is the
            // call's result, in the tool's own failure lead.
            r.line
        } catch (e: Exception) {
            if (packetGuard != null) {
                NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = false, resultText = null)
                packetGuard = null
            }
            reached(e)
        }
        if (packetGuard != null) {
            NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = !out.startsWith("Dropbox failed"), resultText = out)
        }
        return out
    }

    private fun gateLabel(op: Op, args: JSONObject): String {
        val path = args.optString("path", "")
        return when (op) {
            Op.DOWNLOAD -> "Download $path from Dropbox to this phone"
            Op.THUMBNAIL -> "Download a thumbnail of $path from Dropbox to this phone"
            Op.UPLOAD -> "Upload ${args.optString("device_path", "")} from this phone to Dropbox $path"
            Op.DELETE -> "Delete $path from Dropbox (it can be restored from Dropbox's deleted files for a time)"
            Op.CREATE_SHARED_LINK -> "Create a shared link for $path in Dropbox — anyone with the link can reach it"
            Op.SHARE_FOLDER -> "Share the Dropbox folder $path — invited people gain access to it"
            Op.FILE_REQUEST_CREATE -> "Create a Dropbox file request \"${args.optString("title", "")}\" — anyone with its link can upload into ${args.optString("destination", "")}"
            else -> "Dropbox ${op.wire} $path"
        }
    }

    private fun needPath(args: JSONObject, op: Op): String? {
        val p = args.optString("path", "").trim()
        return if (p.isEmpty()) null else p
    }

    /** LD-2: the quarantine expectation this op's RPC reply
     *  is examined under (NovaQuarantine). */
    private fun specFor(op: Op): NovaQuarantine.Spec = when (op) {
        Op.LIST_FOLDER -> NovaQuarantine.Spec(
            NovaQuarantine.Expect.RECORDS, wrapperKeys = listOf("entries"),
            subjectKeys = listOf("id", "path_lower", "name")
        )
        Op.SEARCH -> NovaQuarantine.Spec(
            NovaQuarantine.Expect.RECORDS, wrapperKeys = listOf("matches"),
            subjectKeys = listOf("metadata", "id")
        )
        Op.SHARED_LINKS -> NovaQuarantine.Spec(
            NovaQuarantine.Expect.RECORDS, wrapperKeys = listOf("links"),
            subjectKeys = listOf("url", "name", "path_lower")
        )
        Op.SHARED_FOLDERS -> NovaQuarantine.Spec(
            NovaQuarantine.Expect.RECORDS, wrapperKeys = listOf("entries"),
            subjectKeys = listOf("name", "path_lower", "shared_folder_id")
        )
        Op.ACCOUNT, Op.METADATA, Op.SPACE_USAGE -> NovaQuarantine.Spec(NovaQuarantine.Expect.STATE)
        else -> NovaQuarantine.Spec(NovaQuarantine.Expect.ANY)
    }

    private fun rpcOp(op: Op, rpcPath: String, body: String): Outcome<Pair<Int, String>> =
        withAuth { token ->
            val r = rpc(token, rpcPath, body)
            if (r.first !in 200..299) {
                Outcome(r.first, r)
            } else {
                // LD-2: the 2xx body is examined at the
                // quarantine seam before any op believes it;
                // downstream receives the CLEANED body. A
                // payload-level refusal throws
                // NovaQuarantine.Refusal, caught in
                // runDropboxTool.
                val clean = NovaQuarantine.inspectLive(
                    "dropbox", "dropbox/$rpcPath", "Dropbox failed", "Dropbox",
                    r.second, specFor(op)
                )
                Outcome(r.first, r.first to clean)
            }
        }

    private fun failFrom(code: Int, body: String, what: String): String =
        "Dropbox failed — $what: ${parseDropboxError(code, body)}." + if (code == 401) unauthorisedSuffix() else ""

    // ---------- reads ----------

    private fun opListFolder(args: JSONObject): String {
        val path = args.optString("path", "").trim().let { if (it == "/") "" else it }
        val collected = mutableListOf<Entry>()
        var hasMore = false
        val firstBody = JSONObject().put("path", path).put("recursive", false).put("include_deleted", false).toString()
        var outcome = rpcOp(Op.LIST_FOLDER, "files/list_folder", firstBody)
        var (code, body) = outcome.value
        var page = parseListFolder(code, body)
        if (!page.ok) return failFrom(code, body, "listing ${path.ifEmpty { "/" }}")
        collected.addAll(page.entries)
        hasMore = page.hasMore
        var cursor = page.cursor
        while (shouldContinue(collected.size, hasMore) && cursor.isNotEmpty()) {
            outcome = rpcOp(Op.LIST_FOLDER, "files/list_folder/continue", JSONObject().put("cursor", cursor).toString())
            val (c2, b2) = outcome.value
            page = parseListFolder(c2, b2)
            if (!page.ok) return failFrom(c2, b2, "listing ${path.ifEmpty { "/" }} (continuing)")
            collected.addAll(page.entries)
            hasMore = page.hasMore
            cursor = page.cursor
        }
        val (shown, cut) = cappedEntries(collected, hasMore)
        return formatFolderListing(path, shown, cut)
    }

    private fun opMetadata(args: JSONObject): String {
        val path = needPath(args, Op.METADATA) ?: return "Dropbox failed — metadata needs a path."
        val (code, body) = rpcOp(Op.METADATA, "files/get_metadata", JSONObject().put("path", path).toString()).value
        if (code !in 200..299) return failFrom(code, body, "reading metadata for $path")
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return "Dropbox failed — the metadata for $path could not be read."
        }
        val e = parseEntry(root)
        val sb = StringBuilder("Dropbox — ").append(formatEntryLine(e))
        if (root.has("sharing_info")) sb.append("\n(shared)")
        if (e.clientModified.isNotEmpty()) sb.append("\nmodified: ").append(e.clientModified)
        if (e.id.isNotEmpty()) sb.append("\nid: ").append(e.id)
        return sb.toString()
    }

    /** Resolve where a download/thumbnail lands: the explicit
     *  device_path when given (inside the readable roots —
     *  his explicit direction, the hand-off class), else her
     *  own downloads folder (BUILD 69: her working downloads
     *  default to her side, never his shared Downloads).
     *  Null + reason in [err]. */
    private fun downloadTarget(args: JSONObject, fallbackName: String, err: (String) -> String): Pair<File?, String> {
        val ctx = ctxOrNull() ?: return null to err("no phone context is available to save the file")
        val explicit = args.optString("device_path", "").trim()
        if (explicit.isNotEmpty()) {
            if (!withinRoots(explicit, deviceRoots(ctx))) {
                return null to err("$explicit is outside the storage Nova can write (her own app storage plus the shared roots)")
            }
            return File(explicit) to ""
        }
        val dir = NovaLinux.downloadsDir(ctx)
        return File(dir, safeFileName(fallbackName)) to ""
    }

    private fun opDownload(args: JSONObject): String {
        val path = needPath(args, Op.DOWNLOAD) ?: return "Dropbox failed — download needs a path."
        val argJson = JSONObject().put("path", path)
        val outcome = withAuth { token ->
            val r = NovaSettingsDropbox.httpContent(
                NovaSettingsDropbox.CONTENT_BASE + "/files/download",
                apiArgHeader(argJson), token, null
            )
            Outcome(r.code, r)
        }
        val r = outcome.value
        if (r.code !in 200..299) return failFrom(r.code, r.errorText, "downloading $path")
        val metaName = try {
            if (r.apiResult.isNotEmpty()) JSONObject(r.apiResult).optString("name", "") else ""
        } catch (e: Exception) {
            ""
        }
        val name = metaName.ifEmpty { path.substringAfterLast('/') }
        val (target, errText) = downloadTarget(args, name) { why -> "Dropbox failed — the download of $path could not be saved: $why." }
        if (target == null) return errText
        return try {
            target.parentFile?.mkdirs()
            target.writeBytes(r.bytes)
            "Dropbox — downloaded $name (${humanBytes(r.bytes.size.toLong())}) to ${target.absolutePath}."
        } catch (e: Exception) {
            "Dropbox failed — saving the download of $path failed on this phone: ${e.message ?: e.javaClass.simpleName}."
        }
    }

    private fun opTemporaryLink(args: JSONObject): String {
        val path = needPath(args, Op.TEMPORARY_LINK) ?: return "Dropbox failed — temporary_link needs a path."
        val (code, body) = rpcOp(Op.TEMPORARY_LINK, "files/get_temporary_link", JSONObject().put("path", path).toString()).value
        if (code !in 200..299) return failFrom(code, body, "getting a temporary link for $path")
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return "Dropbox failed — the temporary-link answer for $path could not be read."
        }
        val link = root.optString("link", "")
        if (link.isEmpty()) return "Dropbox failed — Dropbox's answer for $path named no link."
        val name = root.optJSONObject("metadata")?.optString("name", "") ?: ""
        return "Dropbox — temporary link for ${name.ifEmpty { path }} (good for about 4 hours): $link"
    }

    private fun opSearch(args: JSONObject): String {
        val query = args.optString("query", "").trim()
        if (query.isEmpty()) return "Dropbox failed — search needs a query."
        val body = JSONObject().put("query", query)
            .put("options", JSONObject().put("max_results", LIST_CAP)).toString()
        val (code, resp) = rpcOp(Op.SEARCH, "files/search_v2", body).value
        if (code !in 200..299) return failFrom(code, resp, "searching for \"$query\"")
        val root = try {
            JSONObject(resp)
        } catch (e: Exception) {
            return "Dropbox failed — the search answer could not be read."
        }
        val matches = root.optJSONArray("matches") ?: JSONArray()
        val entries = mutableListOf<Entry>()
        for (i in 0 until matches.length()) {
            val meta = matches.optJSONObject(i)?.optJSONObject("metadata")?.optJSONObject("metadata") ?: continue
            entries.add(parseEntry(meta))
        }
        val (shown, cut) = cappedEntries(entries, root.optBoolean("has_more", false))
        if (shown.isEmpty()) return "Dropbox search for \"$query\": no matches."
        val sb = StringBuilder("Dropbox search for \"$query\" — ${shown.size} match(es):")
        for (e in shown) sb.append("\n").append(formatEntryLine(e))
        if (cut) sb.append("\n… (more matches exist — narrow the query to see the rest)")
        return sb.toString()
    }

    private fun opAccount(): String {
        val (code, body) = rpcOp(Op.ACCOUNT, "users/get_current_account", "null").value
        if (code !in 200..299) return failFrom(code, body, "reading the account")
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return "Dropbox failed — the account answer could not be read."
        }
        val name = root.optJSONObject("name")?.optString("display_name", "") ?: ""
        val email = root.optString("email", "")
        val accountId = root.optString("account_id", "")
        val type = root.optJSONObject("account_type")?.optString(".tag", "") ?: ""
        val sb = StringBuilder("Dropbox account")
        if (name.isNotEmpty()) sb.append(" — ").append(name)
        if (email.isNotEmpty()) sb.append("\nemail: ").append(email)
        if (type.isNotEmpty()) sb.append("\ntype: ").append(type)
        if (accountId.isNotEmpty()) sb.append("\naccount_id: ").append(accountId)
        if (root.optBoolean("disabled", false)) sb.append("\nThis account is marked disabled by Dropbox.")
        return sb.toString()
    }

    private fun opSpaceUsage(): String {
        val (code, body) = rpcOp(Op.SPACE_USAGE, "users/get_space_usage", "null").value
        if (code !in 200..299) return failFrom(code, body, "reading space usage")
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return "Dropbox failed — the space-usage answer could not be read."
        }
        val used = root.optLong("used", 0)
        val alloc = root.optJSONObject("allocation")
        val allocTag = alloc?.optString(".tag", "") ?: ""
        val allocated = alloc?.optLong("allocated", 0) ?: 0
        val sb = StringBuilder("Dropbox space — used ").append(humanBytes(used))
        if (allocated > 0) {
            sb.append(" of ").append(humanBytes(allocated))
            val pct = if (allocated > 0) (used * 100 / allocated) else 0
            sb.append(" ($pct%)")
        }
        if (allocTag.isNotEmpty()) sb.append(" · allocation: ").append(allocTag)
        return sb.toString()
    }

    private fun opSharedLinks(args: JSONObject): String {
        val path = args.optString("path", "").trim()
        val body = if (path.isNotEmpty()) JSONObject().put("path", path).toString() else "{}"
        val (code, resp) = rpcOp(Op.SHARED_LINKS, "sharing/list_shared_links", body).value
        if (code !in 200..299) return failFrom(code, resp, "listing shared links")
        val root = try {
            JSONObject(resp)
        } catch (e: Exception) {
            return "Dropbox failed — the shared-links answer could not be read."
        }
        val links = root.optJSONArray("links") ?: JSONArray()
        if (links.length() == 0) return "Dropbox — no shared links${if (path.isNotEmpty()) " for $path" else ""}."
        val sb = StringBuilder("Dropbox shared links — ${links.length()}:")
        val shown = minOf(links.length(), LIST_CAP)
        for (i in 0 until shown) {
            val l = links.optJSONObject(i) ?: continue
            sb.append("\n• ").append(l.optString("name", "").ifEmpty { l.optString("path_lower", "") })
            sb.append("\n    ").append(l.optString("url", ""))
            val vis = l.optJSONObject("link_permissions")?.optJSONObject("resolved_visibility")?.optString(".tag", "") ?: ""
            if (vis.isNotEmpty()) sb.append(" · visibility: ").append(vis)
            val exp = l.optString("expires", "")
            if (exp.isNotEmpty()) sb.append(" · expires ").append(exp)
        }
        if (links.length() > shown) sb.append("\n… (capped at $LIST_CAP links)")
        return sb.toString()
    }

    private fun opSharedFolders(args: JSONObject): String {
        val (code, resp) = rpcOp(Op.SHARED_FOLDERS, "sharing/list_folders", JSONObject().put("limit", LIST_CAP).toString()).value
        if (code !in 200..299) return failFrom(code, resp, "listing shared folders")
        val root = try {
            JSONObject(resp)
        } catch (e: Exception) {
            return "Dropbox failed — the shared-folders answer could not be read."
        }
        val arr = root.optJSONArray("entries") ?: JSONArray()
        if (arr.length() == 0) return "Dropbox — no shared folders."
        val sb = StringBuilder("Dropbox shared folders — ${arr.length()}:")
        val shown = minOf(arr.length(), LIST_CAP)
        for (i in 0 until shown) {
            val f = arr.optJSONObject(i) ?: continue
            sb.append("\n• ").append(f.optString("name", ""))
            val p = f.optString("path_lower", "")
            if (p.isNotEmpty()) sb.append(" — ").append(p)
            val access = f.optJSONObject("access_type")?.optString(".tag", "") ?: ""
            if (access.isNotEmpty()) sb.append(" · your access: ").append(access)
        }
        if (arr.length() > shown || root.optString("cursor", "").isNotEmpty()) {
            sb.append("\n… (capped at $LIST_CAP folders)")
        }
        return sb.toString()
    }

    private fun opThumbnail(args: JSONObject): String {
        val path = needPath(args, Op.THUMBNAIL) ?: return "Dropbox failed — thumbnail needs a path."
        val argJson = JSONObject()
            .put("resource", JSONObject().put(".tag", "path").put("path", path))
            .put("format", JSONObject().put(".tag", "jpeg"))
            .put("size", JSONObject().put(".tag", "w640h480"))
        val outcome = withAuth { token ->
            val r = NovaSettingsDropbox.httpContent(
                NovaSettingsDropbox.CONTENT_BASE + "/files/get_thumbnail_v2",
                apiArgHeader(argJson), token, null
            )
            Outcome(r.code, r)
        }
        val r = outcome.value
        if (r.code !in 200..299) return failFrom(r.code, r.errorText, "getting a thumbnail for $path")
        val base = safeFileName(path.substringAfterLast('/'))
        val thumbName = base.substringBeforeLast('.').ifEmpty { base } + "-thumb.jpg"
        val (target, errText) = downloadTarget(args, thumbName) { why -> "Dropbox failed — the thumbnail of $path could not be saved: $why." }
        if (target == null) return errText
        return try {
            target.parentFile?.mkdirs()
            target.writeBytes(r.bytes)
            "Dropbox — thumbnail of $path (${humanBytes(r.bytes.size.toLong())}) saved to ${target.absolutePath}."
        } catch (e: Exception) {
            "Dropbox failed — saving the thumbnail of $path failed on this phone: ${e.message ?: e.javaClass.simpleName}."
        }
    }

    // ---------- writes ----------

    private fun opUpload(args: JSONObject): String {
        val devicePath = args.optString("device_path", "").trim()
        if (devicePath.isEmpty()) return "Dropbox failed — upload needs device_path, the file's path on this phone."
        val ctx = ctxOrNull() ?: return "Dropbox failed — no phone context is available to read the file."
        if (!withinRoots(devicePath, deviceRoots(ctx))) {
            return "Dropbox failed — $devicePath is outside the storage Nova can read (her own app storage plus the shared roots). Other apps' private storage is sealed by Android."
        }
        val f = File(devicePath)
        if (!f.isFile) return "Dropbox failed — $devicePath is not a file Nova can read on this phone."
        if (f.length() > UPLOAD_SINGLE_SHOT_MAX) {
            return "Dropbox failed — ${f.name} is ${humanBytes(f.length())}, over the 150 MB single-shot upload limit. The upload-session road (start/append/finish in chunks) is not built in this version, so this file was not uploaded — nothing was sent, and it was not truncated to fit."
        }
        val bytes = try {
            f.readBytes()
        } catch (e: Exception) {
            return "Dropbox failed — reading $devicePath failed on this phone: ${e.message ?: e.javaClass.simpleName}."
        }
        val targetPath = args.optString("path", "").trim().ifEmpty { "/" + f.name }
        val argJson = JSONObject()
            .put("path", targetPath)
            .put("mode", "add")
            .put("autorename", true)
            .put("mute", false)
        val outcome = withAuth { token ->
            val r = NovaSettingsDropbox.httpContent(
                NovaSettingsDropbox.CONTENT_BASE + "/files/upload",
                apiArgHeader(argJson), token, bytes
            )
            Outcome(r.code, r)
        }
        val r = outcome.value
        if (r.code !in 200..299) return failFrom(r.code, r.errorText, "uploading ${f.name}")
        // LD-2: the upload's JSON answer is examined at the
        // quarantine seam like every RPC reply (the uploaded
        // BYTES are a file, not a payload — the answer is).
        val answerText = String(r.bytes, Charsets.UTF_8)
        val cleanAnswer = NovaQuarantine.inspectLive(
            "dropbox", "dropbox/files/upload", "Dropbox failed", "Dropbox",
            answerText, NovaQuarantine.Spec(NovaQuarantine.Expect.ANY)
        )
        val meta = try {
            JSONObject(cleanAnswer)
        } catch (e: Exception) {
            null
        }
        val landed = meta?.optString("path_display", "")?.ifEmpty { targetPath } ?: targetPath
        val size = meta?.optLong("size", bytes.size.toLong()) ?: bytes.size.toLong()
        return "Dropbox — uploaded ${f.name} (${humanBytes(size)}) to $landed."
    }

    private fun opCreateFolder(args: JSONObject): String {
        val path = needPath(args, Op.CREATE_FOLDER) ?: return "Dropbox failed — create_folder needs a path."
        val body = JSONObject().put("path", path).put("autorename", false).toString()
        val (code, resp) = rpcOp(Op.CREATE_FOLDER, "files/create_folder_v2", body).value
        if (code !in 200..299) return failFrom(code, resp, "creating the folder $path")
        val name = try {
            JSONObject(resp).optJSONObject("metadata")?.optString("path_display", "") ?: ""
        } catch (e: Exception) {
            ""
        }
        return "Dropbox — folder created: ${name.ifEmpty { path }}."
    }

    private fun opMoveCopy(args: JSONObject, move: Boolean): String {
        val from = needPath(args, if (move) Op.MOVE else Op.COPY)
            ?: return "Dropbox failed — ${if (move) "move" else "copy"} needs a path (the source)."
        val to = args.optString("to_path", "").trim()
        if (to.isEmpty()) return "Dropbox failed — ${if (move) "move" else "copy"} needs to_path (the destination)."
        val body = JSONObject().put("from_path", from).put("to_path", to).put("autorename", false).toString()
        val (code, resp) = rpcOp(if (move) Op.MOVE else Op.COPY, if (move) "files/move_v2" else "files/copy_v2", body).value
        if (code !in 200..299) return failFrom(code, resp, "${if (move) "moving" else "copying"} $from")
        val landed = try {
            JSONObject(resp).optJSONObject("metadata")?.optString("path_display", "") ?: ""
        } catch (e: Exception) {
            ""
        }
        return "Dropbox — ${if (move) "moved" else "copied"} $from to ${landed.ifEmpty { to }}."
    }

    private fun opDelete(args: JSONObject): String {
        val path = needPath(args, Op.DELETE) ?: return "Dropbox failed — delete needs a path."
        val (code, resp) = rpcOp(Op.DELETE, "files/delete_v2", JSONObject().put("path", path).toString()).value
        if (code !in 200..299) return failFrom(code, resp, "deleting $path")
        return "Dropbox — deleted $path. (Dropbox keeps deleted files restorable for a time — restore can bring it back while that lasts.)"
    }

    private fun opCreateSharedLink(args: JSONObject): String {
        val path = needPath(args, Op.CREATE_SHARED_LINK) ?: return "Dropbox failed — create_shared_link needs a path."
        val body = JSONObject().put("path", path).put("settings", JSONObject()).toString()
        val (code, resp) = rpcOp(Op.CREATE_SHARED_LINK, "sharing/create_shared_link_with_settings", body).value
        if (code !in 200..299) return failFrom(code, resp, "creating a shared link for $path")
        val root = try {
            JSONObject(resp)
        } catch (e: Exception) {
            return "Dropbox failed — the shared-link answer for $path could not be read."
        }
        val url = root.optString("url", "")
        if (url.isEmpty()) return "Dropbox failed — Dropbox's answer for $path named no link URL."
        return "Dropbox — shared link created for $path: $url (anyone with this link can reach it, under the link's settings)."
    }

    private fun opModifySharedLink(args: JSONObject): String {
        val url = args.optString("url", "").trim()
        if (url.isEmpty()) return "Dropbox failed — modify_shared_link needs the link's url."
        val settings = JSONObject()
        val expires = args.optString("expires", "").trim()
        if (expires.isNotEmpty()) settings.put("expires", expires)
        val password = args.optString("password", "")
        if (password.isNotEmpty()) settings.put("link_password", password)
        if (settings.length() == 0) {
            return "Dropbox failed — modify_shared_link needs something to change: an expires timestamp and/or a password."
        }
        val body = JSONObject().put("url", url).put("settings", settings).toString()
        val (code, resp) = rpcOp(Op.MODIFY_SHARED_LINK, "sharing/modify_shared_link_settings", body).value
        if (code !in 200..299) return failFrom(code, resp, "modifying the shared link")
        return "Dropbox — shared link updated: $url."
    }

    private fun opRevokeSharedLink(args: JSONObject): String {
        val url = args.optString("url", "").trim()
        if (url.isEmpty()) return "Dropbox failed — revoke_shared_link needs the link's url."
        val (code, resp) = rpcOp(Op.REVOKE_SHARED_LINK, "sharing/revoke_shared_link", JSONObject().put("url", url).toString()).value
        if (code !in 200..299) return failFrom(code, resp, "revoking the shared link")
        return "Dropbox — shared link revoked: $url (it no longer opens for anyone)."
    }

    private fun opShareFolder(args: JSONObject): String {
        val path = needPath(args, Op.SHARE_FOLDER) ?: return "Dropbox failed — share_folder needs a path."
        val (code, resp) = rpcOp(Op.SHARE_FOLDER, "sharing/share_folder", JSONObject().put("path", path).toString()).value
        if (code !in 200..299) return failFrom(code, resp, "sharing the folder $path")
        val root = try {
            JSONObject(resp)
        } catch (e: Exception) {
            return "Dropbox failed — the share-folder answer for $path could not be read."
        }
        val jobId = root.optString("async_job_id", "")
        if (jobId.isNotEmpty() && root.optString(".tag", "") == "async_job_id") {
            return "Dropbox — sharing $path is under way at Dropbox (job $jobId); Dropbox finishes it on its side. Check shared_folders shortly to see it land."
        }
        val folderId = root.optString("shared_folder_id", "")
        return "Dropbox — folder shared: $path${if (folderId.isNotEmpty()) " (shared_folder_id $folderId)" else ""}. Add members from the Dropbox app or site — this build shares the folder itself."
    }

    private fun opFileRequestCreate(args: JSONObject): String {
        val title = args.optString("title", "").trim()
        if (title.isEmpty()) return "Dropbox failed — file_request_create needs a title."
        val destination = args.optString("destination", "").trim()
        if (destination.isEmpty()) return "Dropbox failed — file_request_create needs a destination folder path in Dropbox."
        val body = JSONObject().put("title", title).put("destination", destination).toString()
        val (code, resp) = rpcOp(Op.FILE_REQUEST_CREATE, "file_requests/create", body).value
        if (code !in 200..299) return failFrom(code, resp, "creating the file request \"$title\"")
        val root = try {
            JSONObject(resp)
        } catch (e: Exception) {
            return "Dropbox failed — the file-request answer could not be read."
        }
        val url = root.optString("url", "")
        if (url.isEmpty()) return "Dropbox failed — Dropbox's answer named no file-request URL."
        return "Dropbox — file request \"$title\" created: $url (anyone with this link can upload into $destination)."
    }

    private fun opRestore(args: JSONObject): String {
        val path = needPath(args, Op.RESTORE) ?: return "Dropbox failed — restore needs a path."
        val rev = args.optString("rev", "").trim()
        if (rev.isEmpty()) return "Dropbox failed — restore needs a rev (the revision to restore, from metadata)."
        val body = JSONObject().put("path", path).put("rev", rev).toString()
        val (code, resp) = rpcOp(Op.RESTORE, "files/restore", body).value
        if (code !in 200..299) return failFrom(code, resp, "restoring $path")
        return "Dropbox — restored $path to revision $rev."
    }
}
