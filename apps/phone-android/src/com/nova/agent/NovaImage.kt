package com.nova.agent

import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaImage — vc109: SHE MAKES PICTURES. The `generate_image`
 * tool's executor and declarations, by analogy with NovaWeb /
 * NovaSpeech: the provider call lives inside the tool, the chat
 * model merely decides to call it, and the picker's standing law
 * (an image model creates pictures rather than holding a chat)
 * is untouched — no image model is ever a chat pick.
 *
 * The roads (the six picks, 2026-11-21 — automatic; asking
 * for a picture never opens a picker): a generation walks
 * the IMAGE pick's four slots in order (default fill:
 * Recraft V4.1 Flash, Muse Image, MiniMax M3.1 Flash,
 * ERNIE), falling to the next slot on ANY failure (HTTP
 * error, timeout, unreadable reply, a reply with no picture
 * in it), once each. An edit — a turn-carried picture or a
 * `source` attachments-store id — walks the same pick
 * skipping the Recraft free road, which takes no image
 * inputs by construction (under the default fill an edit
 * starts at Muse Image, exactly where the shipped edit pin
 * put it; the pin's form is superseded by the pick — design
 * §4.2). The switch is never silent: the result names the
 * model that actually made the picture, and an all-slots
 * failure names every slot's error exactly. Nothing fakes a
 * picture: no placeholder, no stock art — bytes exist only
 * when a provider returned them.
 *
 * The wire (EXTERNAL-PIN.md, superseding the design's assumed
 * chat/completions shape): OpenRouter's dedicated Image API,
 * POST [IMAGE_API_URL], the router's one OpenRouter key
 * (NovaVault "nova-router"), request {model, prompt, n:1,
 * output_format:"png"} (+ aspect_ratio when a supported one is
 * asked for, + input_references for an edit), response
 * data[0].b64_json + data[0].media_type. The call rides the
 * shared NovaBrains.httpPost seam with a generous read timeout
 * ([IMAGE_CALL_TIMEOUT_MS]) — picture-making is not a
 * conversational round-trip.
 *
 * The result's life: the bytes are published to MediaStore
 * Images at Pictures/Nova (the camera door's IS_PENDING dance,
 * writing our own bytes) AND receipted into her attachments
 * store (the working copy a later edit reads byte-exact). The
 * thread record is NovaAttach.fileRecord by reference — URI +
 * attachments-store id, never inline base64 — stashed in
 * [pendingPublishedRecord] for the turn's terminal append to
 * consume. If the MediaStore insert fails, the picture still
 * receipts to her files and the result says so honestly (saved
 * to her files only; the record's dl.uri is then the receipt's
 * stored path).
 *
 * Test seams (all null in production): [imageTransportOverride]
 * replaces the HTTP call, [imageKeyOverride] replaces the vault
 * key read, [imagePublisherOverride] replaces the publish.
 */
object NovaImage {

    // ---------- the roads (routing constants of record) ----------

    /** The IMAGE pick's default first road: Recraft V4.1 Flash V2 (free) — generations only; edits skip it. */
    const val IMAGE_ROAD_FIRST: String = "recraft/recraft-v4.1-flash-v2:free"

    /** The IMAGE pick's default second road: Muse Image — the first road an edit walks. */
    const val IMAGE_ROAD_FALLBACK: String = "meta/muse-image"

    /** OpenRouter's dedicated Image API (the router base + /images). */
    const val IMAGE_API_URL: String = "https://openrouter.ai/api/v1/images"

    /** The image call's read timeout: generous, per the pin's latency of record. */
    const val IMAGE_CALL_TIMEOUT_MS: Int = 120_000

    /** The aspect values the tool offers and the wire carries. */
    val SUPPORTED_ASPECTS: Set<String> = setOf("1:1", "3:2", "2:3", "4:3", "3:4", "16:9", "9:16")

    /**
     * The no-key result, verbatim the router's own no-key line
     * (NovaBrains' sync router leg): NovaTurnWall.kindFor matches
     * on this text to raise the IMAGE_NO_ROUTE pivot, so it must
     * never drift from the router's sentence.
     */
    const val NO_KEY_RESULT: String =
        "Nova router — the router needs its OpenRouter key first; mine is built in, and it isn't available in this build, so nothing was dispatched. There is no key for you to add — the fix is a new build carrying a working key."

    /* vc212: LOCAL_BRAIN_REFUSAL CUT with the local brain —
       its only caller was the image door's local-brain arm in
       NovaChat.executeTool, removed with the seat; the image
       door always runs its provider road now. */

    // ---------- test seams (null in production) ----------

    /** Replaces the HTTP call: request body in, (code, response body) out. */
    @Volatile
    var imageTransportOverride: ((body: String) -> Pair<Int, String>)? = null

    /** Replaces the vault key read. */
    @Volatile
    var imageKeyOverride: String? = null

    /** Replaces the publish: picture bytes + media type in, the thread record out. */
    @Volatile
    var imagePublisherOverride: ((bytes: ByteArray, mediaType: String) -> JSONObject)? = null

    // ---------- the pending thread record ----------

    /**
     * The generated picture's thread record, stashed by the
     * executor on success for the turn's terminal append
     * (appendNovaWithSteps) to consume into its extra as
     * "attachment" — a synchronous mid-turn result precedes its
     * own reply, so attachToLastNova at executor time would land
     * on the PREVIOUS turn's message. Consumed via
     * [consumePublishedRecord].
     */
    @Volatile
    var pendingPublishedRecord: JSONObject? = null

    /** Take the pending record, clearing the slot (null when none is stashed). */
    fun consumePublishedRecord(): JSONObject? {
        val r = pendingPublishedRecord
        pendingPublishedRecord = null
        return r
    }

    // ---------- routing ----------

    /**
     * The roads an ask walks, in order (the six picks,
     * design §4.3): a generation walks the IMAGE pick's
     * resolvable slots in walk order; an edit walks the same
     * pick skipping the Recraft free road (it takes no image
     * inputs by construction). The roads are the owner's,
     * read from the IMAGE pick (the Providers API tab's
     * Image card writes them; the constants above head the
     * pick's default fill).
     */
    fun routeFor(edit: Boolean): List<String> {
        // The Image section's walk (the one system, the tab
        // build's freeze): a generation walks the section's
        // chain, an edit walks the same chain skipping the
        // Recraft free road (it takes no image inputs by
        // construction). A slot whose wire cannot run fails
        // honestly in the walk and the next road is tried —
        // the standing image-wire form.
        val walk = NovaBrains.pickWalkSlots(NovaBrains.Pick.IMAGE).map { it.second }
        return if (edit) walk.filter { it != IMAGE_ROAD_FIRST } else walk
    }

    // ---------- the wire ----------

    /**
     * One Image API request body (the pin's recorded shape):
     * {model, prompt, n:1, output_format:"png"}, plus
     * aspect_ratio ONLY when [aspect] is a supported value, plus
     * input_references carrying [sourceDataUrl] ONLY when a
     * source picture rides (an edit). Pure.
     */
    fun buildImageRequestBody(model: String, prompt: String, aspect: String?, sourceDataUrl: String?): JSONObject {
        val body = JSONObject()
            .put("model", model)
            .put("prompt", prompt)
            .put("n", 1)
            .put("output_format", "png")
        val a = aspect?.trim()
        if (a != null && a in SUPPORTED_ASPECTS) body.put("aspect_ratio", a)
        if (sourceDataUrl != null) {
            body.put(
                "input_references", JSONArray().put(
                    JSONObject()
                        .put("type", "image_url")
                        .put("image_url", JSONObject().put("url", sourceDataUrl))
                )
            )
        }
        return body
    }

    /** A parsed Image API reply: the picture's bytes + its real media type, or the exact failure text. */
    sealed class ImageResult {
        class Success(val bytes: ByteArray, val mediaType: String) : ImageResult()
        class Failure(val errorText: String) : ImageResult()
    }

    /**
     * An Image API response body -> [ImageResult]. Success is
     * data[0].b64_json (a leading data: prefix is stripped when
     * the value carries one), media_type defaulting to
     * "image/png". Failure is the body's error.message when it
     * carries one, else the plain no-picture text; invalid JSON
     * and undecodable picture data are failures too. Pure apart
     * from the Base64 decode.
     */
    fun parseImageResponse(body: String): ImageResult {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return ImageResult.Failure("the reply wasn't readable")
        }
        root.optJSONObject("error")?.let { err ->
            val msg = err.optString("message", "").trim()
            if (msg.isNotEmpty()) return ImageResult.Failure(msg)
        }
        val data = root.optJSONArray("data")
        if (data == null || data.length() == 0) return ImageResult.Failure("the reply carried no picture")
        val first = data.optJSONObject(0) ?: return ImageResult.Failure("the reply carried no picture")
        var b64 = first.optString("b64_json", "").trim()
        if (b64.isEmpty()) return ImageResult.Failure("the reply carried no picture")
        if (b64.startsWith("data:")) {
            val comma = b64.indexOf(',')
            if (comma >= 0) b64 = b64.substring(comma + 1)
        }
        val mediaType = first.optString("media_type", "").trim().ifEmpty { "image/png" }
        val bytes = try {
            Base64.decode(b64, Base64.DEFAULT)
        } catch (e: Exception) {
            return ImageResult.Failure("the picture data wasn't readable")
        }
        if (bytes == null || bytes.isEmpty()) return ImageResult.Failure("the picture data wasn't readable")
        return ImageResult.Success(bytes, mediaType)
    }

    /** A non-200 body's error.message, or null when it carries none parseable. */
    private fun errorMessageOf(body: String): String? = try {
        val msg = JSONObject(body).optJSONObject("error")?.optString("message", "")?.trim()
        if (msg.isNullOrEmpty()) null else msg
    } catch (e: Exception) {
        null
    }

    /** An error text as it rides a result line: the house clip, at 160 chars. */
    private fun clipErr(text: String): String = NovaFailureTell.clip(text, 160)

    // ---------- the source picture (edits) ----------

    /**
     * An image's real MIME from its own magic bytes — the
     * attachments store keeps extensionless id-named files with
     * no sidecar record, so a stored copy's type is read from
     * the bytes themselves. Null when the head matches no known
     * image signature (the caller then defaults to image/png).
     */
    fun sniffImageMime(head: ByteArray): String? {
        if (head.size >= 8 &&
            head[0] == 0x89.toByte() && head[1] == 0x50.toByte() && head[2] == 0x4E.toByte() &&
            head[3] == 0x47.toByte() && head[4] == 0x0D.toByte() && head[5] == 0x0A.toByte()
        ) return "image/png"
        if (head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) {
            return "image/jpeg"
        }
        if (head.size >= 4 && head[0] == 0x47.toByte() && head[1] == 0x49.toByte() &&
            head[2] == 0x46.toByte() && head[3] == 0x38.toByte()
        ) return "image/gif"
        if (head.size >= 12 && head[0] == 0x52.toByte() && head[1] == 0x49.toByte() &&
            head[2] == 0x46.toByte() && head[3] == 0x46.toByte() && head[8] == 0x57.toByte() &&
            head[9] == 0x45.toByte() && head[10] == 0x42.toByte() && head[11] == 0x50.toByte()
        ) return "image/webp"
        val asText = try {
            String(head, Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
        if (asText.trimStart().startsWith("<svg") || asText.contains("<svg")) return "image/svg+xml"
        return null
    }

    /** The saved file's extension for a media type (unknown types save as .png). */
    fun extensionFor(mediaType: String): String = when (mediaType.lowercase().substringBefore(';').trim()) {
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/svg+xml" -> "svg"
        else -> "png"
    }

    // ---------- publishing ----------

    /**
     * The production publish: the camera door's MediaStore dance
     * (NovaMainActivity's capture insert) writing OUR bytes —
     * insert into MediaStore Images with DISPLAY_NAME
     * "Nova-<millis>.<ext>", the real MIME_TYPE, RELATIVE_PATH
     * "Pictures/Nova" + IS_PENDING 1 on API 29+, write the bytes,
     * then IS_PENDING 0 — plus the attachments-store receipt (the
     * working copy). The record is NovaAttach.fileRecord with
     * dl.uri = the MediaStore URI and the receipt's id riding as
     * attachId. When the MediaStore leg fails at any point, the
     * pending entry is deleted, the receipt still stands, and
     * the record's dl.uri is the receipt's stored path instead —
     * the caller reads that as the honest files-only save.
     */
    fun publishPicture(bytes: ByteArray, mediaType: String): JSONObject {
        val name = "Nova-" + System.currentTimeMillis() + "." + extensionFor(mediaType)
        var mediaUri: String? = null
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            null
        }
        if (ctx != null) {
            mediaUri = try {
                val cr = ctx.contentResolver
                val cv = ContentValues()
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name)
                cv.put(MediaStore.Images.Media.MIME_TYPE, mediaType)
                if (Build.VERSION.SDK_INT >= 29) {
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Nova")
                    cv.put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                if (uri == null) {
                    null
                } else {
                    var written = false
                    try {
                        val out = cr.openOutputStream(uri)
                        if (out != null) {
                            out.use { o ->
                                o.write(bytes)
                                o.flush()
                            }
                            written = true
                        }
                    } catch (e: Exception) {
                        written = false
                    }
                    if (written) {
                        if (Build.VERSION.SDK_INT >= 29) {
                            try {
                                val done = ContentValues()
                                done.put(MediaStore.Images.Media.IS_PENDING, 0)
                                cr.update(uri, done, null, null)
                            } catch (e: Exception) {
                                // The bytes are in; an un-pending failure leaves
                                // the entry pending, not lost — the URI stands.
                            }
                        }
                        uri.toString()
                    } else {
                        try {
                            cr.delete(uri, null, null)
                        } catch (e: Exception) {
                            // Best-effort cleanup of the empty pending entry.
                        }
                        null
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
        val receipt = NovaAttach.receiptFromBytes(name, mediaType, bytes, NovaAttach.attachmentsDir())
        val publishedTo = mediaUri ?: receipt.optString("storedPath", "")
        val record = NovaAttach.fileRecord(
            name, mediaType, bytes.size.toLong(), "", publishedTo, receipt.optString("sha256", "")
        )
        record.put("attachId", receipt.optString("id", ""))
        return record
    }

    /** True when [record]'s saved locator is a MediaStore (gallery) URI — the line between the gallery texts and the honest files-only texts. */
    private fun savedToGallery(record: JSONObject): Boolean =
        record.optJSONObject("dl")?.optString("uri", "")?.startsWith("content://") == true

    // ---------- the executor ----------

    /** vc111: the result text when a stop halts the picture
     *  call — failure-shaped, names the stop, and carries no
     *  published record with it. */
    const val STOPPED_RESULT: String =
        "Stopped — the picture call was halted before it finished."

    /**
     * The generate_image tool's executor (NovaChat dispatch).
     * [turnImageDataUrl] is the turn-carried picture as a data
     * URL when the turn carries one — its presence alone makes
     * the ask an edit, so the routing never depends on the model
     * remembering the `source` argument. Blocking (the provider
     * call) — call from the tool executor's worker thread.
     * vc111: [stopRequested], when given, rides every HTTP leg
     * (both generation roads and the edit road — all of them
     * pass through the one httpPost call inside the route loop)
     * instead of the null it carried before. A leg that comes
     * back stopped publishes nothing and does not fall through
     * to the next road: [STOPPED_RESULT] returns at once. Null
     * (the default) is the shipped behaviour, unchanged.
     */
    fun runGenerateImageTool(args: JSONObject, turnImageDataUrl: String?, stopRequested: (() -> Boolean)? = null): String {
        val prompt = args.optString("prompt", "").trim()
        if (prompt.isEmpty()) {
            return "I need the words for the picture first — tell me what it should show and I'll make it."
        }
        val key = imageKeyOverride ?: NovaVault.plainKey("nova-router")
        if (key.isEmpty()) return NO_KEY_RESULT
        // vc137 (fallback audit #7b): the picture dispatch
        // gains the same routerCanRun() check the chat legs
        // carry — when the router cannot run (its built-in
        // key recorded dead), no leg of the picture route is
        // dispatched and the refusal names the state, instead
        // of the route walking legs that cannot answer.
        if (imageKeyOverride == null && !NovaBrains.routerCanRun()) {
            return "Nova router — the router can't run right now (its built-in key is recorded dead), so no picture was dispatched. There is no key for you to add — the fix is a new build carrying a working key."
        }

        // Resolve the source picture: the turn's own image first,
        // else the `source` argument's stored copy.
        var sourceDataUrl: String? = turnImageDataUrl?.takeIf { it.isNotBlank() }
        if (sourceDataUrl == null) {
            val source = args.optString("source", "").trim()
            if (source.isNotEmpty()) {
                val b64 = NovaAttach.readStoredBase64(source)
                    ?: return "I couldn't find that picture to edit — the saved copy named \"$source\" isn't readable in my files, so nothing was sent. Attach the picture to the turn, or ask me to make a new one instead."
                val head = NovaAttach.readStoredRange(source, 0, 32)
                val mime = (head?.let { sniffImageMime(it) }) ?: "image/png"
                sourceDataUrl = "data:$mime;base64,$b64"
            }
        }
        val edit = sourceDataUrl != null
        val aspect = args.optString("aspect", "").trim().ifEmpty { null }

        val roads = routeFor(edit)
        val errs = mutableListOf<Pair<String, String>>()
        for ((index, model) in roads.withIndex()) {
            // vc111: a stop already asked for starts no leg.
            if (stopRequested?.invoke() == true) return STOPPED_RESULT
            val body = buildImageRequestBody(model, prompt, aspect, sourceDataUrl)
            var roadErr: String? = null
            try {
                val (code, respBody) = imageTransportOverride?.invoke(body.toString())
                    ?: NovaBrains.httpPost(
                        IMAGE_API_URL, mapOf("Authorization" to "Bearer $key"),
                        body.toString(), stopRequested, IMAGE_CALL_TIMEOUT_MS
                    )
                // vc111: a stopped leg (the HTTP seam returns
                // its stopped code, -2, with an empty body when
                // the predicate fires mid-read) publishes
                // nothing and falls through to no other road.
                if (code == -2 || stopRequested?.invoke() == true) return STOPPED_RESULT
                if (code == 200) {
                    when (val parsed = parseImageResponse(respBody)) {
                        is ImageResult.Success -> {
                            val record = imagePublisherOverride?.invoke(parsed.bytes, parsed.mediaType)
                                ?: publishPicture(parsed.bytes, parsed.mediaType)
                            pendingPublishedRecord = record
                            val gallery = savedToGallery(record)
                            val who = NovaBrains.pickSlotFriendly(model)
                            val failed = errs.joinToString("; ") { (n, e) -> "$n didn't answer (${clipErr(e)})" }
                            return when {
                                edit && gallery ->
                                    "Edited that picture with $who and saved the new one to your pictures (Pictures/Nova)."
                                edit ->
                                    "Edited that picture with $who and saved the new one to my files only — the save to your pictures (Pictures/Nova) didn't go through."
                                index == 0 && gallery ->
                                    "Made that picture with $who and saved it to your pictures (Pictures/Nova)."
                                index == 0 ->
                                    "Made that picture with $who and saved it to my files only — the save to your pictures (Pictures/Nova) didn't go through."
                                gallery ->
                                    "$failed — $who made that picture instead, and I saved it to your pictures (Pictures/Nova)."
                                else ->
                                    "$failed — $who made that picture instead, and I saved it to my files only — the save to your pictures (Pictures/Nova) didn't go through."
                            }
                        }
                        is ImageResult.Failure -> roadErr = parsed.errorText
                    }
                } else {
                    roadErr = errorMessageOf(respBody) ?: "HTTP $code"
                }
            } catch (e: Exception) {
                roadErr = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            }
            // vc111: after every leg, a set stop flag returns
            // promptly — the leg's failure is not treated as an
            // ordinary failure and no next road is tried.
            if (stopRequested?.invoke() == true) return STOPPED_RESULT
            errs.add(NovaBrains.pickSlotFriendly(model) to (roadErr ?: ""))
            if (index == roads.lastIndex) {
                val named = errs.joinToString(". ") { (n, e) -> "$n didn't answer: ${clipErr(e)}" }
                // BUILD 95: every picture road failed — the
                // failure records its hit on the picture
                // generation's own blocker, here at the one
                // exit where the whole walk has failed. (The
                // no-key wall keeps its own standing blocker,
                // image-no-route, on its own road above.)
                NovaBlockerLog.programHit(
                    "image-gen-failed", "image · generate", named,
                    if (edit) "edit the picture" else "make the picture", "no picture was made"
                )
                return if (edit) "I couldn't edit that picture. $named."
                else "I couldn't make that picture. $named."
            }
        }
        // routeFor never returns an empty list; this is unreachable
        // and exists only to satisfy the compiler honestly.
        return "I couldn't make that picture."
    }

    // ---------- tool declarations (NovaBrains arrays) ----------

    const val IMAGE_DESC: String =
        "Make a picture from words, or edit one. prompt (required) says what the picture shows; to edit, pass source (the attachments-store id of a saved picture) or attach the picture to the turn — edits walk the image pick's editing models directly. aspect (optional) picks the shape: 1:1, 3:2, 2:3, 4:3, 3:4, 16:9, 9:16. The finished picture is saved to Pictures/Nova and shown in the chat, and the result names the model that made it. Generation walks the image pick in order (the free model first by default); a failure names each road exactly."

    fun toolOaGenerateImage(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "generate_image")
                .put("description", IMAGE_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("prompt", JSONObject().put("type", "string").put("description", "What the picture should show."))
                                .put("source", JSONObject().put("type", "string").put("description", "Optional: the attachments-store id of a picture to edit. Given (or a picture attached to the turn), the ask is an edit."))
                                .put(
                                    "aspect", JSONObject().put("type", "string")
                                        .put("description", "Optional shape for the picture.")
                                        .put("enum", JSONArray().put("1:1").put("3:2").put("2:3").put("4:3").put("3:4").put("16:9").put("9:16"))
                                )
                        )
                        .put("required", JSONArray().put("prompt"))
                )
        )

    fun toolGGenerateImage(): JSONObject = JSONObject()
        .put("name", "generate_image")
        .put("description", IMAGE_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("prompt", JSONObject().put("type", "STRING"))
                        .put("source", JSONObject().put("type", "STRING"))
                        .put(
                            "aspect", JSONObject().put("type", "STRING")
                                .put("enum", JSONArray().put("1:1").put("3:2").put("2:3").put("4:3").put("3:4").put("16:9").put("9:16"))
                        )
                )
                .put("required", JSONArray().put("prompt"))
        )
}
