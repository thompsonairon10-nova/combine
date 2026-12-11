package com.nova.agent

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.Inflater

/**
 * NovaAttach — attachments + big downloads for the native face.
 *
 * This is the native port of the v14 page's uploads pipeline
 * (FIX-U1–U7 in project-base-v14/assets/index.html: novaAtt*) and
 * its two download doors (INV-491 NovaDownloads.attachFile,
 * INV-492 NovaBigDownloads.save), rebuilt behind plain Kotlin APIs
 * so NovaMainActivity never has to know how a file is read:
 *
 *  - PICKER: [loadPicked] takes the picker's URI list (one or
 *    many), loads each file under honest caps, and returns ONE
 *    combined attachment object in exactly the shape the chat
 *    layer already consumes (name / mime / text / base64 — see
 *    NovaChat.userContent and NovaLinkOne.buildAttachmentPart),
 *    plus a per-file `files` array carrying what was actually
 *    read for each file. A single picked file returns that file's
 *    own object (today's shape, plus the extra fields), so the
 *    existing single-file path is unchanged by construction.
 *  - RECEIPT (F-AC, 2026-11-16; streaming under F-AH /
 *    F-AF §3, 2026-11-16): NO type filter — every file the
 *    picker hands over is received. The production receipt is
 *    [receiptFromStream]: the picked URI's stream is copied
 *    into the attachments store (nova_store/attachments/<id> —
 *    the same store NovaBridge.saveAttachment writes and
 *    NovaAutoRun.inspectApk / NovaBridge.installApk resolve ids
 *    against) in bounded [STREAM_BUFFER_BYTES] buffers with a
 *    streaming SHA-256, verified by a streaming length +
 *    SHA-256 read-back before the record may claim `stored` —
 *    no whole file is ever held in memory at any size, so the
 *    ceiling is the owner's 900 MB ([MAX_FILE_BYTES] — his
 *    word of 2026-11-26, superseding the 2 GB of F-AF §3),
 *    not a memory limit. [receiptFromBytes] remains as the in-memory
 *    core for callers that already hold small bytes (and the
 *    host fixture); both build the same record: the picker's
 *    reported MIME verbatim (a MIME filled in from the extension
 *    is flagged `mimeGuessed`) and the display name. Read-back
 *    per kind: text decoded as text (strict UTF-8, then BOM /
 *    Latin-1 fallbacks named in `textEncoding` — never a forced
 *    lossy decode), PDF text extracted, zip-shaped bytes
 *    (zip / APK / any PK-magic file) listed from the central
 *    directory, images and other binaries carried as base64 up
 *    to the inline cap and ALWAYS readable back byte-exact from
 *    the stored copy via the stored-file doors ([storedFile] /
 *    [storedSha256] / [copyStoredTo] / [readStoredRange], plus
 *    [readStoredBytes] / [readStoredBase64] / [readStoredText]
 *    under their named in-memory limit). An APK record also
 *    carries its contents listing as `text`, and on-device
 *    [loadOne] merges NovaAutoRun.inspectApk's facts (package /
 *    version / permissions) read from the STORED file — the
 *    picked APK reaches the inspect and install doors by its
 *    attachment id, exactly like a bridge-saved one. Receipt
 *    progress (bytes copied / total where knowable) is
 *    published through [ReceiptProgress] — see
 *    [receiptProgressListener], the live-pill display seam.
 *  - PDF: [extractPdfText] is a bounded pure-Kotlin/JVM extractor
 *    (no Android types, no new dependencies) for uncompressed and
 *    FlateDecode content streams — the behavioural port of
 *    novaAttPdfText / novaAttPdfContentText. Anything it cannot
 *    decode yields an honest error string, never invented text.
 *  - ZIP: [listZip] reads the central directory only (names +
 *    sizes), the port of novaAttZipList. Nothing is extracted.
 *  - DOWNLOADS: [startDownload] / [startDownloadFromChat] drive
 *    NovaBigDownload through its Registry (the engine the bridge's
 *    bigDownloadStart/status already use), polling the status and
 *    mirroring every transition into a NovaSteps step of type
 *    "download" — the native shape of novaBigSave's step + card
 *    updates. [handles] / [saveFromChat] / [fileRecord] are the
 *    INV-491/492 doors: an attachment card's Save action for a
 *    URL-sourced or over-ceiling file goes through the big
 *    engine, never through the 15 MB bridge save.
 *
 * Bounds everywhere: at most [MAX_FILES] files per pick; a
 * picked file over [MAX_FILE_BYTES] (900 MB — the owner's
 * word of 2026-11-26, superseding the 2 GB of F-AF §3) is
 * refused BY NAME, never silently truncated, and a file that cannot
 * fit the device's free storage is refused with that reason
 * named — free space is checked before the copy (declared
 * size) and against the space free at receipt start while it
 * runs, and a mid-stream failure deletes its partial copy so
 * nothing partial is ever presented as received. (History:
 * the ceiling was 15 MB when receipt rode the bridge's base64
 * save and 64 MB for the phase-1 in-memory native receipt;
 * F-AH superseded both with a streaming 2 GB ceiling, and the
 * owner's word of 2026-11-26 set it at 900 MB.) The
 * caps below it are VIEW caps, not receipt caps: extracted text
 * is shown to the model up to [TEXT_STORE_CAP] chars per file
 * (the full bytes stay in the store, readable back whole), PDF
 * work is bounded by [PDF_MAX_STREAMS] streams and
 * [PDF_MAX_INFLATED] inflated bytes per stream, zip listings
 * stop at [ZIP_MAX_ENTRIES] entries and say so. Image bytes
 * ride as base64 only up to [MAX_IMAGE_BASE64] chars in the
 * combined object (the first image wins, exactly one image part
 * reaches the model today — NovaChat's contract); further
 * images are recorded as stored with the reason named. The
 * stored read-back doors are memory-bounded the same way:
 * whole-file materialisation ([readStoredBytes] and friends)
 * stops at [IN_MEMORY_READ_LIMIT]; larger stored files are
 * read through the streaming / ranged doors.
 *
 * Threading: the load* functions do stream I/O — call them OFF
 * the UI thread (the MainActivity hooks in work/impl-attach.md
 * do). The download functions are safe from any thread: the
 * engine runs on its own worker and the poller on its own.
 *
 * Switch seal (W-SEAL3, close-seal.md §11.2): every async
 * completion in this file captures NovaChat.accountGeneration()
 * + the loaded NovaStore.accountScope when the operation
 * STARTS and drops its callback dropped-by-switch if either
 * has moved by completion — a file read or downloaded under
 * one account is never delivered into another account's
 * session, store or attachments. Boundary, stated plainly:
 * the big-download ENGINE (NovaBigDownload, not this file)
 * publishes a verified file to the device's shared Downloads
 * folder / MediaStore, which is device-level storage outside
 * every account partition; a switch mid-download does not
 * un-publish it. What the seal closes is the in-session
 * delivery — the completion note, the attachment record, the
 * `dl` stamp — which is where one account would otherwise see
 * another's file.
 */
object NovaAttach {

    // ---------- caps (v14 values, kept) ----------

    /** Files accepted from one picker result; the rest are refused by name. */
    const val MAX_FILES = 10

    /** Per-file picker ceiling for the native receipt: a file
     *  over this is refused by name, never truncated.
     *  943_718_400 bytes = 900 MB — the owner's ceiling by his
     *  word of 2026-11-26 ("Change the upload storage 900mb"),
     *  superseding the 2 GB of F-AF §3 (2026-11-16 05:28 EST),
     *  made honest by the streaming receipt (F-AH): the copy,
     *  the hash and the verification all run in
     *  [STREAM_BUFFER_BYTES] buffers, so the ceiling is a
     *  policy number, not a memory limit. History: 15 MB when
     *  receipt rode the bridge's base64 save; 64 MB for the
     *  phase-1 in-memory receipt (F-AC); 2 GB under F-AH —
     *  each superseded by the entry after it. */
    const val MAX_FILE_BYTES: Long = 943_718_400L

    /** The streaming receipt's copy/verify buffer. Nothing in
     *  the receipt or stored read-back paths allocates per-file
     *  storage beyond this buffer plus the named head sample
     *  and view caps — memory is bounded by construction at
     *  any file size up to [MAX_FILE_BYTES]. */
    const val STREAM_BUFFER_BYTES = 64 * 1024

    /** Head sample captured during the streaming copy for
     *  classification (magic + the [looksTextual] sniff, which
     *  itself samples exactly this many bytes — classification
     *  from the head sample is byte-for-byte the phase-1
     *  classification from the whole file). */
    const val HEAD_SAMPLE_BYTES = 8192

    /** Stored files at or under this size may still be read
     *  back whole by the in-memory doors ([readStoredBytes] /
     *  [readStoredBase64] / [readStoredText]); above it those
     *  doors return null and the streaming / ranged doors
     *  ([storedSha256] / [copyStoredTo] / [readStoredRange] /
     *  [readStoredTextPrefix]) are the way in. 64 MB = the
     *  largest file the phase-1 receipt could store at all, so
     *  every phase-1 behaviour is preserved exactly. */
    const val IN_MEMORY_READ_LIMIT: Long = 64L * 1024 * 1024

    /** In the streaming receipt's read-back, a stored file at
     *  or under this size is materialised once to run the exact
     *  phase-1 extraction; above it, extraction runs streaming
     *  (text), from the file (zip listing) or not at all with
     *  the limit named (PDF — see [populateFromFile]). */
    const val SMALL_READBACK_BYTES: Long = 16L * 1024 * 1024

    /** PDF text extraction from a stored file reads the file
     *  whole (the extractor's Latin-1 scan), so in the
     *  streaming path it runs up to this size and names the
     *  limit above it; the stored bytes are exact either way. */
    const val PDF_FILE_READBACK_LIMIT: Long = 32L * 1024 * 1024

    /** Receipt progress is published at most once per this
     *  many copied bytes (plus the terminal event) — frequent
     *  enough for a live display, never per-buffer spam. */
    const val PROGRESS_STEP_BYTES: Long = 256L * 1024

    /** The bridge saveAttachment ceiling (15 MB), kept as the
     *  [handles] threshold for the big-download door (v14
     *  novaBigHandles semantics, unchanged). */
    const val BRIDGE_SAVE_BYTES = 15 * 1024 * 1024

    /** Extracted-text chars kept per file (v14 NOVA_ATT_TEXT_CAP). */
    const val TEXT_STORE_CAP = 200_000

    /** Base64 chars of image data the combined object may carry (~3 MB of bytes). */
    const val MAX_IMAGE_BASE64 = 4 * 1024 * 1024

    /** PDF: content streams examined per file. */
    const val PDF_MAX_STREAMS = 64

    /** PDF: inflated bytes accepted per stream. */
    const val PDF_MAX_INFLATED = 2 * 1024 * 1024

    /** PDF: dict look-back window before a stream (v14 used 600 chars). */
    const val PDF_DICT_WINDOW = 600

    /** Zip: entries listed before the listing says it was cut. */
    const val ZIP_MAX_ENTRIES = 500

    /** Zip: EOCD search window from the end of file (v14 used 66,000). */
    const val ZIP_EOCD_WINDOW = 66_000

    /** Download poll cadence (v14 novaBigSave polled every 500 ms). */
    const val DOWNLOAD_POLL_MS = 500L

    /** Download STALL bound (W-SEAMS-B, replacing the old
     *  30-minute TOTAL poll bound): the poller gives up only
     *  when a download makes NO progress — no byte movement and
     *  no engine state change — for this long. A transfer that
     *  keeps progressing is never killed for its age, however
     *  long a lawful slow 2 GB transfer takes (F-AF §3 in
     *  effect). 10 minutes is 5× the engine transport's 120 s
     *  read timeout, so a merely dead socket is normally settled
     *  by the engine itself (INTERRUPTED) long before this
     *  backstop fires; this catches a wedged engine only. */
    const val DOWNLOAD_STALL_MS = 10 * 60 * 1000L

    // ---------- picker: type gates (ports of novaAtt*) ----------

    fun extOf(name: String?): String {
        val m = Regex("""\.([a-z0-9]{1,8})$""").find((name ?: "").lowercase())
        return m?.groupValues?.get(1) ?: ""
    }

    /** Extensions whose contents are text by convention — code,
     *  config, data and prose alike. A file outside this list can
     *  still classify as text by MIME or by content sniffing
     *  ([looksTextual]); this list is a read hint, never a gate. */
    private val TEXT_EXTS = setOf(
        "txt", "text", "md", "markdown", "csv", "tsv", "json", "jsonl",
        "xml", "html", "htm", "css", "js", "mjs", "ts", "tsx", "jsx",
        "kt", "kts", "java", "py", "rb", "go", "rs", "c", "h", "cpp",
        "hpp", "cs", "sh", "bash", "zsh", "yaml", "yml", "toml", "ini",
        "cfg", "conf", "properties", "log", "diff", "patch", "sql",
        "swift", "php", "pl", "r", "scala", "gradle", "srt", "vtt"
    )

    fun isTextFile(name: String?, mime: String?): Boolean {
        val m = mime ?: ""
        return extOf(name) in TEXT_EXTS ||
            m.startsWith("text/") || m == "application/json" ||
            m == "application/xml" || m == "application/javascript" ||
            m == "application/x-yaml" || m.endsWith("+xml") || m.endsWith("+json")
    }

    /** PK zip magic — zips, APKs, docx/jar and every other
     *  zip-shaped container start with these bytes, whatever the
     *  name or reported MIME claims. */
    fun hasZipMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte())

    /** PDF magic — a real PDF starts with %PDF-, whatever it is named. */
    fun hasPdfMagic(bytes: ByteArray): Boolean =
        bytes.size >= 5 && String(bytes, 0, 5, Charsets.ISO_8859_1) == "%PDF-"

    /**
     * Conservative content sniff for text the name/MIME did not
     * claim (a .py the picker reported as application/octet-stream,
     * a log with no extension): a NUL byte, invalid UTF-8 beyond a
     * trace, or a heavy control-char load all say binary. This
     * only ever UPGRADES an unknown file to readable text — a
     * binary is never force-decoded through it.
     */
    fun looksTextual(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val sample = if (bytes.size <= 8192) bytes else bytes.copyOfRange(0, 8192)
        if (sample.any { it == 0.toByte() }) return false
        val s = String(sample, Charsets.UTF_8)
        val replacements = s.count { it == '�' }
        if (replacements > maxOf(2, sample.size / 100)) return false
        val controls = s.count { it < ' ' && it != '\n' && it != '\r' && it != '\t' }
        return controls <= s.length / 20
    }

    /**
     * Decode text bytes honestly: UTF-16/UTF-8 BOMs honoured,
     * strict UTF-8 next, Latin-1 (byte-preserving) as the named
     * fallback. Returns the text and the encoding actually used —
     * a non-UTF-8 file is never silently mangled by replacement
     * chars and passed off as read.
     */
    fun decodeText(bytes: ByteArray): Pair<String, String> {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, Charsets.UTF_16LE) to "utf-16le (BOM)"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, Charsets.UTF_16BE) to "utf-16be (BOM)"
        }
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to "utf-8 (BOM)"
        }
        return try {
            val dec = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString() to "utf-8"
        } catch (e: Exception) {
            String(bytes, Charsets.ISO_8859_1) to "iso-8859-1 (fallback — the bytes are not valid UTF-8)"
        }
    }

    /** Kind with the bytes consulted: magic and the text sniff
     *  correct a name/MIME that lied, so a PDF named .bin and a
     *  script reported as octet-stream still read as what they are. */
    fun classify(name: String?, mime: String?, bytes: ByteArray): String {
        val base = kindOf(name, mime)
        if (base != "file") return base
        if (hasPdfMagic(bytes)) return "pdf"
        if (looksTextual(bytes)) return "text"
        return "file"
    }

    fun isPdf(name: String?, mime: String?): Boolean =
        extOf(name) == "pdf" || mime == "application/pdf"

    fun isZip(name: String?, mime: String?): Boolean {
        val m = mime ?: ""
        return extOf(name) == "zip" || m == "application/zip" || m == "application/x-zip-compressed"
    }

    fun isApk(name: String?, mime: String?): Boolean =
        extOf(name) == "apk" || mime == "application/vnd.android.package-archive"

    /**
     * The old v14 pick-time gate (novaAttSupported) — RETIRED as
     * a gate by F-AC (2026-11-16): there is no type whitelist any
     * more, every picked file is received and stored, and what
     * differs per kind is only how it is READ BACK (see
     * [receiptFromBytes]). Kept as a function so no caller can
     * quietly re-grow a whitelist around it: it answers true for
     * everything, and the only refusal left in the receipt is
     * the named [MAX_FILE_BYTES] ceiling.
     */
    fun isSupported(name: String?, mime: String?): Boolean = true

    /** Appearance build (per-message picture, owner order
     *  2026-11-24 13:47 EST): the image records an attachment
     *  object carries, in display order. A multi-file pick's
     *  per-file `files` records are the carriers (the combined
     *  object itself is a summary); a single-file pick's own
     *  object is the record. Empty when the message carries
     *  no picture — the caller renders nothing extra, exactly
     *  as before. Pure: the host fixture drives it. */
    fun imageRecordsOf(att: JSONObject): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val files = att.optJSONArray("files")
        if (files != null && files.length() > 0) {
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                if (f.optString("mime").startsWith("image/")) out.add(f)
            }
            return out
        }
        if (att.optString("mime").startsWith("image/")) out.add(att)
        return out
    }

    /** v14 attKindOf, by mime then extension. */
    fun kindOf(name: String?, mime: String?): String {
        val m = mime ?: ""
        return when {
            m.startsWith("image/") -> "image"
            m.startsWith("audio/") -> "audio"
            m.startsWith("video/") -> "video"
            isPdf(name, mime) -> "pdf"
            isZip(name, mime) -> "zip"
            isApk(name, mime) -> "apk"
            isTextFile(name, mime) -> "text"
            else -> "file"
        }
    }

    /** v14 fmtSize (+ a GB step, F-AH: GB-sized files must name
     *  their size as GB, not as thousands of MB). */
    fun fmtSize(n: Long): String = when {
        n < 1024 -> "$n B"
        n < 1024 * 1024 -> "${Math.round(n / 102.4) / 10.0} KB"
        n < 1024L * 1024 * 1024 -> "${Math.round(n / 104857.6) / 10.0} MB"
        else -> "${Math.round(n / 107374182.4) / 10.0} GB"
    }

    /** A ceiling's name in the owner's whole-MB form when the
     *  value is a whole number of MB ("900 MB"), else [fmtSize].
     *  Refusal texts and the attach menu name ceilings through
     *  this so the named limit can never drift from the number
     *  enforced. */
    fun limitLabel(bytes: Long): String =
        if (bytes % (1024L * 1024) == 0L) "${bytes / (1024L * 1024)} MB" else fmtSize(bytes)

    /** The picker ceiling's name: "900 MB" (the owner's word
     *  of 2026-11-26 — see [MAX_FILE_BYTES]). */
    fun maxFileLabel(): String = limitLabel(MAX_FILE_BYTES)

    // ---------- picker: loading ----------

    /** One picker's outcome: the combined attachment (null when nothing was kept),
     *  the per-file records, the refused names with reasons, and a chip-ready summary. */
    class PickResult(
        val combined: JSONObject?,
        val files: JSONArray,
        val refused: JSONArray,
        val summary: String
    )

    /**
     * Load EVERY uri the picker returned. Each file is read under
     * the caps and classified; readable content (text files, PDF
     * text, zip listings) lands in the record's `text` so it
     * reaches the model exactly as the single-file path's does.
     * Files that cannot be taken are refused BY NAME in the
     * result — never dropped silently, never half-read.
     */
    fun loadPicked(
        cr: ContentResolver, uris: List<Uri>,
        onProgress: ((ReceiptProgress) -> Unit)? = null
    ): PickResult {
        // Switch seal (W-SEAL3): a pick is an async read when
        // its caller drives it off-thread (the face's
        // loadAttachments does). Capture the account generation
        // + scope at entry; if either has moved by the time the
        // read completes, the result is dropped whole at the
        // return below, before the caller can stage or deliver
        // it under the incoming account.
        val genAtStart = NovaChat.accountGeneration()
        val scopeAtStart = try { NovaStore.accountScope } catch (e: Exception) { "" }
        val kept = mutableListOf<JSONObject>()
        val refused = JSONArray()
        val take = uris.take(MAX_FILES)
        for ((i, uri) in uris.withIndex()) {
            val name = queryName(cr, uri) ?: "attachment"
            if (i >= MAX_FILES) {
                val overStep = NovaSteps.emit("tool", "folder", "Read $name", "", tell = "I'm flagging $name for you — it is past the file limit for one pick, so I am not reading that one.", doing = "Flagging $name")
                overStep.addDoc(name)
                overStep.fail("over the $MAX_FILES-file limit for one pick — it was not read")
                refused.put(JSONObject().put("name", name)
                    .put("reason", "over the $MAX_FILES-file limit for one pick — it was not read"))
                continue
            }
            // Universal trigger + named documents: the step is
            // emitted BEFORE the read (so it is seen running)
            // and NAMES the document it reads.
            val step = NovaSteps.emit("tool", "folder", "Read $name", "", tell = "I'm reading $name now, so I can work with what is in it.", doing = "Reading $name")
            step.addDoc(name)
            try {
                val rec = loadOne(cr, uri, name) { p ->
                    // Receipt progress is live work: mirror it
                    // into the file's step (throttled by the
                    // publisher's cadence) and forward it to the
                    // caller's hook / the pill seam.
                    if (!p.done && !p.failed) {
                        val txt = if (p.totalBytes > 0) {
                            "Receiving… ${fmtSize(p.bytesCopied)} of ${fmtSize(p.totalBytes)}"
                        } else {
                            "Receiving… ${fmtSize(p.bytesCopied)}"
                        }
                        if (txt != step.detail) {
                            step.detail = txt
                            NovaSteps.onLiveChanged?.invoke()
                        }
                    }
                    onProgress?.invoke(p)
                }
                kept.add(rec)
                if (rec.has("readError")) {
                    step.fail(rec.optString("readError"))
                } else {
                    step.done(
                        when {
                            rec.has("modelNote") -> rec.optString("modelNote")
                            rec.has("text") -> "${rec.optInt("textTotal", rec.optString("text").length)} characters read"
                            rec.has("listing") -> "${rec.optInt("entryCount")} entries listed"
                            rec.optString("mime", "").startsWith("image/") -> "image attached"
                            rec.has("id") -> "stored exactly as attachment ${rec.optString("id")}"
                            else -> "stored"
                        }
                    )
                }
            } catch (e: Exception) {
                step.fail("could not be read: ${e.message}")
                refused.put(JSONObject().put("name", name)
                    .put("reason", "could not be read: ${e.message}"))
            }
        }
        val files = JSONArray()
        kept.forEach { files.put(it) }
        val combined = when {
            kept.isEmpty() -> null
            kept.size == 1 -> kept[0]
            else -> combine(kept)
        }
        if (isStaleForAccount(genAtStart, scopeAtStart)) {
            // Dropped-by-switch: the pick was read under the
            // outgoing account; nothing of it — no combined
            // attachment, no per-file record, no summary — is
            // handed to the caller to stage or deliver under
            // the incoming account. The per-file steps emitted
            // during the read already landed on NovaSteps.live,
            // which the reseal cleared at the switch. The
            // receipt's stored copies go too: the attachments
            // store is device-level (the bridge's store), so a
            // dropped pick deletes its files rather than leave
            // one account's uploads sitting in another's reach.
            for (rec in kept) {
                if (rec.has("id")) deleteStored(rec.optString("id"))
            }
            recordAttachDrop("a picked-file read (${kept.size} file(s) kept)", scopeAtStart)
            return PickResult(null, JSONArray(), JSONArray(), "")
        }
        // vc211 §B (owner order, 2026-11-30): every stored
        // receipt is registered as a HELD file in the
        // cabinet's in-hand registry (registerReceipts —
        // the one registration door, shared with the camera
        // fallback in NovaMainActivity since vc212 §VERIFY).
        registerReceipts(kept)
        val summary = buildString {
            if (kept.size == 1) {
                append("📎 ${kept[0].optString("name")} (tap Send to include)")
            } else if (kept.isNotEmpty()) {
                append("📎 ${kept.size} files (tap Send to include)")
            }
            if (refused.length() > 0) {
                if (isNotEmpty()) append(" · ")
                append("${refused.length()} not taken — see the note after you send")
            }
            if (kept.isEmpty() && refused.length() == 0) append("Couldn't read those files")
        }
        return PickResult(combined, files, refused, summary)
    }

    /**
     * vc212 §VERIFY: THE ONE IN-HAND REGISTRATION DOOR.
     * vc211 §B wired this registration inside loadPicked
     * only, wrapped in a catch that swallowed EVERYTHING —
     * so on the owner's phone an upload could register
     * nothing and leave no trace anywhere (his report,
     * 2026-12-01: "No cloning nothing no folder I upload"),
     * and the camera thumbnail fallback (NovaMainActivity's
     * receiptFromBytes road) never passed through it at all.
     * Now: every intake receipt funnels through here; the
     * outcome is JOURNALLED either way (registered count /
     * unregistrable count / the failure's own words), so
     * the device evidence exists; and a failure still never
     * takes the pick down — the files stand in the
     * attachments store regardless.
     */
    fun registerReceipts(receipts: List<JSONObject>) {
        var registered = 0
        var unregistrable = 0
        var failure: String? = null
        try {
            val root = NovaStore.store()
            val chatId = try { NovaChat.activeChat().optString("id", "") } catch (e: Exception) { "" }
            for (rec in receipts) {
                val now = System.currentTimeMillis()
                val fp = NovaInHandFiles.fingerprintOf(rec, now)
                if (fp == null) {
                    unregistrable++
                    continue
                }
                NovaInHandCabinet.registerPull(
                    root, rec.optString("name", "attachment"),
                    NovaInHandFiles.registryPath(rec.optString("id", "")),
                    fp, chatId, now
                )
                registered++
            }
            if (registered > 0) NovaStore.saveSoon()
        } catch (e: Exception) {
            failure = e.message ?: "unknown error"
        }
        try {
            NovaJournal.write(
                "attach", "in-hand",
                when {
                    failure != null ->
                        "In-hand registration failed for ${receipts.size} received file(s): $failure — the files stand in the attachments store; the cabinet registry did not take them."
                    registered > 0 ->
                        "Registered $registered received file(s) in the cabinet's in-hand registry (store:inHandFiles)" +
                            if (unregistrable > 0) "; $unregistrable receipt(s) carried no stored record to register." else "."
                    unregistrable > 0 ->
                        "No in-hand registration: $unregistrable received file(s) carried no stored receipt — nothing was stored to register."
                    else ->
                        "No in-hand registration: the pick held no files."
                }
            )
        } catch (e: Exception) {
        }
    }

    // ---------- receipt: the attachments store + read-back ----------
    //
    // The store is nova_store/attachments/<id> under filesDir —
    // the EXACT directory NovaBridge.attachmentsDir() writes and
    // NovaAutoRun.resolveApkFile / NovaBridge.installApk resolve
    // ids against, so a picked file is a first-class attachment
    // for every existing door with no door needing to change.

    /** The on-device attachments directory, or null when Nova's
     *  context is not up yet (host harness, early boot). */
    fun attachmentsDir(): File? = try {
        File(File(NovaChat.appCtx.filesDir, "nova_store"), "attachments")
    } catch (e: Exception) {
        null
    }

    private val idCounter = java.util.concurrent.atomic.AtomicLong(0)

    /** Attachment ids in the bridge's own shape (a<millis>-<n>,
     *  [A-Za-z0-9_-] only) so safeAttId() in the bridge and in
     *  NovaAutoRun passes them through unchanged. */
    fun newAttachmentId(): String =
        "a" + System.currentTimeMillis() + "-" + (idCounter.incrementAndGet() % 100000)

    fun sha256Hex(bytes: ByteArray): String = NovaSkills.sha256Hex(bytes)

    /** Streaming SHA-256 of a file's exact bytes, or null when
     *  it cannot be read. Bounded: one [STREAM_BUFFER_BYTES]
     *  buffer, any file size. */
    fun sha256Hex(file: File): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(STREAM_BUFFER_BYTES)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    } catch (e: Exception) {
        null
    }

    // ---------- receipt progress (the live-pill seam, F-AH) ----------

    /**
     * One receipt-progress event: [bytesCopied] of [totalBytes]
     * (-1 when the picker did not declare a size) for [name];
     * [done] on the terminal success event, [failed] + [reason]
     * on the terminal failure event. Published by the streaming
     * receipt at [PROGRESS_STEP_BYTES] cadence plus terminally.
     *
     * PROGRESS SEAM: a caller may observe receipts through
     * [receiptProgressListener] and/or a per-call callback to
     * [loadPicked] / [loadOne] / [receiptFromStream].
     * [lastReceiptProgress] always holds the newest event for
     * any poller. (vc69 T2: the former live-activity display
     * hook on this seam was removed with the island; the
     * receipt machinery itself is unchanged.)
     */
    class ReceiptProgress(
        val name: String,
        val bytesCopied: Long,
        val totalBytes: Long,
        val done: Boolean = false,
        val failed: Boolean = false,
        val reason: String = ""
    ) {
        /** 0..100 when the total is knowable, else -1. */
        val percent: Int
            get() = if (totalBytes > 0) {
                (bytesCopied * 100 / totalBytes).toInt().coerceIn(0, 100)
            } else {
                -1
            }
    }

    /** The pill-seam listener (see [ReceiptProgress]). Volatile:
     *  set once by the coordinator's wiring, read per event. */
    @Volatile
    var receiptProgressListener: ((ReceiptProgress) -> Unit)? = null

    /** The newest receipt-progress event, for pollers. */
    @Volatile
    var lastReceiptProgress: ReceiptProgress? = null
        private set

    private fun publishProgress(p: ReceiptProgress, caller: ((ReceiptProgress) -> Unit)?) {
        lastReceiptProgress = p
        try { receiptProgressListener?.invoke(p) } catch (e: Exception) { /* a display hook never breaks a receipt */ }
        try { caller?.invoke(p) } catch (e: Exception) { /* same */ }
    }

    /** A receipt refusal with its honest reason (over the
     *  ceiling, out of storage, stream failure). The streaming
     *  core throws it internally; [receiptFromStream] turns it
     *  into the record's `readError` — never a fake success. */
    private class ReceiptRefused(val reason: String, val bytesSoFar: Long = 0) : Exception(reason)

    /** What a verified streaming store produced. */
    private class StreamStoreResult(
        val id: String,
        val size: Long,
        val sha256: String,
        val head: ByteArray
    )

    /**
     * THE STREAMING STORE (F-AH core): copy [input] into [dir]
     * under a fresh attachment id, in [STREAM_BUFFER_BYTES]
     * buffers, hashing as it goes. Honest limits, in order:
     *  - declared size over [maxBytes] → refused before a byte
     *    is read;
     *  - declared size over the free space ([freeSpaceBytes],
     *    the store dir's usable space in production) → refused
     *    before a byte is read, both sizes named;
     *  - the copy runs past [maxBytes] (undeclared / lying
     *    size) → aborted at the ceiling, refused by name;
     *  - the copy runs past the space that was free at start →
     *    aborted, refused as out of storage;
     *  - any stream / write failure (incl. ENOSPC) → refused
     *    with the failure named.
     * The copy lands in `<id>.part` and is renamed to `<id>`
     * only after fsync + a streaming read-back verification
     * (length + SHA-256 — the bridge saveAttachment durability
     * discipline, E-4, in streaming form). EVERY failure path
     * deletes the partial: no partial file is ever presented
     * as received. The first [HEAD_SAMPLE_BYTES] are captured
     * for classification. Progress is published through
     * [publishProgress] at [PROGRESS_STEP_BYTES] cadence.
     */
    private fun storeStream(
        name: String,
        input: InputStream,
        dir: File,
        declaredSize: Long,
        maxBytes: Long,
        freeSpaceBytes: () -> Long,
        onProgress: ((ReceiptProgress) -> Unit)?
    ): StreamStoreResult {
        if (declaredSize > maxBytes) {
            throw ReceiptRefused(
                "it is ${fmtSize(declaredSize)} — bigger than Nova's ${limitLabel(maxBytes)} " +
                    "attachment limit, so it was not received"
            )
        }
        if (!dir.exists()) dir.mkdirs()
        val freeAtStart = try { freeSpaceBytes() } catch (e: Exception) { -1L }
        if (declaredSize >= 0 && freeAtStart >= 0 && declaredSize > freeAtStart) {
            throw ReceiptRefused(
                "it is ${fmtSize(declaredSize)} but this phone has only ${fmtSize(freeAtStart)} " +
                    "free — there is not room to receive it, so it was not received"
            )
        }
        val id = newAttachmentId()
        val part = File(dir, "$id.part")
        val target = File(dir, id)
        val md = MessageDigest.getInstance("SHA-256")
        val head = ByteArrayOutputStream(HEAD_SAMPLE_BYTES)
        var total = 0L
        var lastPublished = 0L
        try {
            FileOutputStream(part).use { out ->
                val buf = ByteArray(STREAM_BUFFER_BYTES)
                while (true) {
                    val n = try {
                        input.read(buf)
                    } catch (e: IOException) {
                        throw ReceiptRefused("reading it failed partway (${e.message}) — the partial copy was removed, nothing was kept")
                    }
                    if (n < 0) break
                    if (n == 0) continue
                    total += n
                    if (total > maxBytes) {
                        throw ReceiptRefused(
                            "it is bigger than Nova's ${fmtSize(maxBytes)} attachment limit, " +
                                "so receipt stopped and the partial copy was removed"
                        )
                    }
                    if (freeAtStart >= 0 && total > freeAtStart) {
                        throw ReceiptRefused(
                            "this phone ran out of room while receiving it (only ${fmtSize(freeAtStart)} " +
                                "was free) — the partial copy was removed, nothing was kept"
                        )
                    }
                    md.update(buf, 0, n)
                    if (head.size() < HEAD_SAMPLE_BYTES) {
                        head.write(buf, 0, minOf(n, HEAD_SAMPLE_BYTES - head.size()))
                    }
                    try {
                        out.write(buf, 0, n)
                    } catch (e: IOException) {
                        throw ReceiptRefused("saving it failed partway (${e.message}) — the partial copy was removed, nothing was kept")
                    }
                    if (total - lastPublished >= PROGRESS_STEP_BYTES) {
                        lastPublished = total
                        publishProgress(ReceiptProgress(name, total, declaredSize), onProgress)
                    }
                }
                out.flush()
                try { out.fd.sync() } catch (e: Exception) { /* read-back below is the proof */ }
            }
        } catch (e: ReceiptRefused) {
            try { part.delete() } catch (ignored: Exception) {}
            throw e
        } catch (e: Exception) {
            try { part.delete() } catch (ignored: Exception) {}
            throw ReceiptRefused("receiving it failed (${e.message}) — the partial copy was removed, nothing was kept", total)
        }
        // The declared size, when there was one, must match the
        // stream's real length — a stream that ends early is a
        // failed receipt, not a smaller file presented as whole.
        if (declaredSize >= 0 && total != declaredSize) {
            try { part.delete() } catch (ignored: Exception) {}
            throw ReceiptRefused(
                "the picker said ${fmtSize(declaredSize)} but the stream ended at ${fmtSize(total)} — " +
                    "the incomplete copy was removed, nothing was kept", total
            )
        }
        val sha = md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        // Rename into place, then verify by streaming read-back:
        // length + SHA-256 of the stored file must equal the
        // copy's, or the copy is deleted and the receipt fails.
        if (!part.renameTo(target)) {
            try { part.delete() } catch (ignored: Exception) {}
            throw ReceiptRefused("the received copy could not be moved into Nova's storage — nothing was kept", total)
        }
        val backSha = sha256Hex(target)
        if (target.length() != total || backSha != sha) {
            try { target.delete() } catch (ignored: Exception) {}
            throw ReceiptRefused(
                "the file was received but its copy in Nova's storage failed verification and was " +
                    "removed rather than reported as saved — nothing of it was kept", total
            )
        }
        return StreamStoreResult(id, total, sha, head.toByteArray())
    }

    /**
     * Store [bytes] EXACTLY under a fresh attachment id in [dir]:
     * write, fsync, then verify the copy by STREAMING read-back
     * (length + SHA-256) before the id is handed out. A copy
     * that fails verification is deleted and null returned — a
     * receipt never claims a store it did not prove (the bridge
     * saveAttachment durability discipline, E-4). Kept for
     * callers that already hold the bytes; the picker receipt
     * itself streams via [storeStream] and never holds a whole
     * file to call this.
     */
    fun storeBytes(bytes: ByteArray, dir: File): String? {
        return try {
            if (!dir.exists()) dir.mkdirs()
            val id = newAttachmentId()
            val f = File(dir, id)
            FileOutputStream(f).use { out ->
                out.write(bytes)
                out.flush()
                try { out.fd.sync() } catch (e: Exception) { /* read-back below is the proof */ }
            }
            if (f.length() != bytes.size.toLong() || sha256Hex(f) != sha256Hex(bytes)) {
                try { f.delete() } catch (ignored: Exception) {}
                null
            } else {
                id
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Sanitise an attachment id exactly as the bridge does. */
    fun safeId(id: String): String = id.replace(Regex("[^A-Za-z0-9_-]"), "")

    /** The stored file for [id], or null when there is none.
     *  The zero-copy door: path-based consumers (inspectApk,
     *  installApk, players, shares) resolve through this. */
    fun storedFile(id: String, dir: File? = attachmentsDir()): File? {
        val safe = safeId(id)
        if (safe.isEmpty() || dir == null) return null
        val f = File(dir, safe)
        return if (f.exists() && f.isFile) f else null
    }

    /** A stored attachment's exact size in bytes, -1 when there
     *  is no such stored file. Never reads content. */
    fun storedSize(id: String, dir: File? = attachmentsDir()): Long =
        storedFile(id, dir)?.length() ?: -1L

    /** A stored attachment's SHA-256, computed streaming —
     *  byte-exactness proof for a file of ANY size (the 900 MB
     *  door: hash equality without materialising the file). */
    fun storedSha256(id: String, dir: File? = attachmentsDir()): String? {
        val f = storedFile(id, dir) ?: return null
        return sha256Hex(f)
    }

    /** Stream a stored attachment's bytes into [out]; returns
     *  the byte count, or -1 when there is no such file or the
     *  copy failed. Bounded buffers at any file size. */
    fun copyStoredTo(id: String, out: OutputStream, dir: File? = attachmentsDir()): Long {
        val f = storedFile(id, dir) ?: return -1L
        return try {
            var total = 0L
            FileInputStream(f).use { input ->
                val buf = ByteArray(STREAM_BUFFER_BYTES)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) {
                        out.write(buf, 0, n)
                        total += n
                    }
                }
            }
            out.flush()
            total
        } catch (e: Exception) {
            -1L
        }
    }

    /** Read at most [maxBytes] of a stored attachment starting
     *  at [offset] — the ranged door for previews / probes of
     *  files too large to materialise. [maxBytes] is capped at
     *  [IN_MEMORY_READ_LIMIT]; null when there is no such file
     *  or the range starts past its end. */
    fun readStoredRange(id: String, offset: Long, maxBytes: Int, dir: File? = attachmentsDir()): ByteArray? {
        val f = storedFile(id, dir) ?: return null
        if (offset < 0 || offset >= f.length() && f.length() > 0) return null
        val want = minOf(maxBytes.toLong(), IN_MEMORY_READ_LIMIT, f.length() - offset).toInt()
        if (want <= 0) return ByteArray(0)
        return try {
            RandomAccessFile(f, "r").use { raf ->
                raf.seek(offset)
                val bytes = ByteArray(want)
                raf.readFully(bytes)
                bytes
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Read a stored attachment's bytes back, byte-exact, or null
     *  when there is no such stored file — OR when the file is
     *  over [IN_MEMORY_READ_LIMIT]: a whole-file ByteArray of a
     *  900 MB attachment is exactly the materialisation the
     *  streaming receipt exists to avoid, so big files answer
     *  through [storedSha256] / [copyStoredTo] /
     *  [readStoredRange] instead. [dir] defaults to the
     *  on-device attachments store. */
    fun readStoredBytes(id: String, dir: File? = attachmentsDir()): ByteArray? {
        val f = storedFile(id, dir) ?: return null
        if (f.length() > IN_MEMORY_READ_LIMIT) return null
        return try { f.readBytes() } catch (e: Exception) { null }
    }

    /** A stored attachment's bytes as base64 — the form the
     *  doors that move bytes (link parts, install carriers) use.
     *  The size is checked BEFORE anything is read or encoded:
     *  a file whose base64 could not fit the inline cap is
     *  never materialised just to be refused — it answers null
     *  and travels by its stored path / id instead. */
    fun readStoredBase64(id: String, dir: File? = attachmentsDir()): String? {
        val f = storedFile(id, dir) ?: return null
        // Base64 is 4 chars per 3 bytes; refuse by length first.
        if (f.length() > MAX_IMAGE_BASE64.toLong() * 3 / 4) return null
        val bytes = readStoredBytes(id, dir) ?: return null
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    /** A stored attachment's full text, decoded by [decodeText] —
     *  the WHOLE file, not the model's capped view: the
     *  [TEXT_STORE_CAP] clip never costs the owner the rest of
     *  his file, because the bytes are in the store. Bounded
     *  like [readStoredBytes]: over [IN_MEMORY_READ_LIMIT] it
     *  answers null and [readStoredTextPrefix] / the ranged
     *  doors carry the read. */
    fun readStoredText(id: String, dir: File? = attachmentsDir()): String? {
        val bytes = readStoredBytes(id, dir) ?: return null
        return decodeText(bytes).first
    }

    /** The first [maxChars] chars of a stored text file, decoded
     *  by the streaming decoder ([extractTextFromFile]) — the
     *  bounded text door for files over [IN_MEMORY_READ_LIMIT].
     *  Returns (prefix, totalChars, encoding) or null when there
     *  is no such stored file. */
    fun readStoredTextPrefix(id: String, maxChars: Int, dir: File? = attachmentsDir()): Triple<String, Long, String>? {
        val f = storedFile(id, dir) ?: return null
        val r = extractTextFromFile(f, maxChars) ?: return null
        return Triple(r.prefix, r.totalChars, r.encoding)
    }

    /** Delete a stored attachment (the account-switch drop in
     *  [loadPicked] uses this so a dropped pick leaves nothing
     *  behind in the shared store). */
    fun deleteStored(id: String, dir: File? = attachmentsDir()): Boolean {
        val safe = safeId(id)
        if (safe.isEmpty() || dir == null) return false
        return try { File(dir, safe).delete() } catch (e: Exception) { false }
    }

    /**
     * THE IN-MEMORY RECEIPT (pure core — no Android types,
     * host-testable). Takes the picked file's display [name],
     * the picker's reported MIME ([reportedMime], "" when it
     * reported none) and its exact [bytes] — bytes the CALLER
     * already holds; stores them in [storeDir] when one is
     * given and builds the attachment record (see
     * [receiptFromStream] for the record shape — both receipts
     * build the same one). The picker path does NOT use this:
     * it streams via [receiptFromStream] so no file size ever
     * needs the bytes in memory. This core remains for callers
     * holding small bytes and for the host fixture.
     */
    fun receiptFromBytes(name: String, reportedMime: String, bytes: ByteArray, storeDir: File?): JSONObject {
        val mimeGuessed = reportedMime.isEmpty()
        val mime = if (!mimeGuessed) reportedMime
            else mimeByExt(name).ifEmpty { "application/octet-stream" }
        val kind = classify(name, mime, bytes)
        val rec = JSONObject()
            .put("name", name)
            .put("mime", mime)
            .put("kind", kind)
            .put("size", bytes.size)
            .put("sha256", sha256Hex(bytes))
        if (mimeGuessed) rec.put("mimeGuessed", true)
        if (storeDir != null) {
            val id = storeBytes(bytes, storeDir)
            if (id == null) {
                rec.put("stored", false)
                rec.put("readError", "the file was received but its copy in Nova's storage failed " +
                    "verification and was removed rather than reported as saved — nothing of it was kept")
                return rec
            }
            rec.put("id", id)
            rec.put("stored", true)
            rec.put("storedPath", File(storeDir, id).absolutePath)
        } else {
            rec.put("stored", false)
        }
        populateFromBytes(rec, kind, mime, bytes)
        return rec
    }

    /**
     * Read-back population from held bytes (the phase-1
     * read-back, shared by [receiptFromBytes] and by the
     * streaming receipt's small-file path): text → `text` via
     * [decodeText]; pdf → extracted `text`; zip, APK and any
     * zip-magic file → contents `listing` (+ entryCount) carried
     * as `text`; image → `base64` when it fits the inline cap;
     * any other binary → `base64` when it fits the same cap.
     * Base64 fitness is decided from the byte count BEFORE
     * encoding — a big binary is never encoded just to be
     * refused. A limit that bites is a named field (`modelNote`
     * for view limits, `readError` only when a kind genuinely
     * could not be read) — never a silent cut.
     */
    private fun populateFromBytes(rec: JSONObject, kind: String, mime: String, bytes: ByteArray) {
        when {
            mime.startsWith("image/") -> {
                // Size first (4 base64 chars per 3 bytes): an
                // over-cap photo is never encoded just to be
                // refused — the limit is a view limit, named.
                if (bytes.size.toLong() * 4 / 3 <= MAX_IMAGE_BASE64) {
                    val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    if (b64.length <= MAX_IMAGE_BASE64) rec.put("base64", b64)
                }
                if (!rec.has("base64")) {
                    rec.put("modelNote", "the photo is ${fmtSize(bytes.size.toLong())} — too large to " +
                        "send to the model from this phone; it is stored exactly on this phone")
                }
            }
            kind == "pdf" -> {
                val out = extractPdfText(bytes)
                if (out.text != null) {
                    rec.put("pdf", true)
                    storeText(rec, out.text)
                } else {
                    rec.put("readError", (out.error ?: "no extractable text") +
                        " — the file itself is stored exactly as received")
                }
            }
            kind == "zip" || kind == "apk" || hasZipMagic(bytes) -> {
                val out = listZip(bytes)
                if (out.text != null) {
                    rec.put("listing", true)
                    rec.put("entryCount", out.entryCount)
                    if (out.truncated) rec.put("listingTruncated", true)
                    val listing = if (kind == "apk") {
                        // The listZip header speaks of zips; for an
                        // APK the same listing is the package's
                        // contents, and its facts come from the
                        // inspect door — say exactly that.
                        out.text.replaceFirst(
                            "Zip contents (names and sizes only — Nova cannot open the files inside a zip in this build):",
                            "APK contents (names and sizes — the package facts are read by the inspect door from the stored file):"
                        )
                    } else {
                        out.text
                    }
                    storeText(rec, listing)
                } else if (kind == "apk") {
                    rec.put("modelNote", "the APK is stored exactly; its contents could not be listed " +
                        "(${out.error ?: "unknown reason"}), but the inspect door reads the stored file directly")
                } else {
                    rec.put("readError", out.error ?: "the zip could not be listed")
                }
            }
            kind == "text" -> {
                val (text, encoding) = decodeText(bytes)
                if (encoding != "utf-8") rec.put("textEncoding", encoding)
                storeText(rec, text)
            }
            else -> {
                // audio / video / any other binary: no fake
                // reading — the bytes are the content, stored
                // exactly and carried inline when they fit
                // (fitness decided from the size BEFORE encoding).
                if (bytes.size.toLong() * 4 / 3 <= MAX_IMAGE_BASE64) {
                    val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    if (b64.length <= MAX_IMAGE_BASE64) rec.put("base64", b64)
                }
                rec.put("storedNote", "stored exactly on this phone" +
                    (if (rec.has("id")) " as attachment ${rec.optString("id")}" else "") +
                    " (${fmtSize(bytes.size.toLong())}, SHA-256 ${rec.optString("sha256").take(16)}…); " +
                    "its bytes are kept whole and can be read back, saved or sent on — no text was extracted from it")
            }
        }
    }

    /**
     * THE STREAMING RECEIPT (F-AH — the production receipt).
     * Streams [input] into [storeDir] via [storeStream]
     * (bounded buffers, streaming SHA-256, verified read-back,
     * honest ceiling / free-space refusals, partial copies
     * always removed) and builds the SAME record
     * [receiptFromBytes] builds: name / mime (reported verbatim;
     * `mimeGuessed` when filled from the extension) / kind
     * (corrected by the head sample — magic + the text sniff,
     * which sample exactly the head, so the classification is
     * the phase-1 classification) / size (Long) / sha256 / id +
     * stored + storedPath when the store verified. Read-back is
     * populated from the STORED file by [populateFromFile],
     * memory-bounded at any size. A refusal (over [maxBytes],
     * not enough free space, a stream that fails or ends early)
     * returns a record whose `readError` names the real reason
     * and which claims NO store — never a silent truncation,
     * never a fake success. [freeSpaceBytes] is the test seam
     * for the space check; production passes null (the store
     * dir's real usable space). Progress flows to [onProgress]
     * and the [receiptProgressListener] pill seam.
     */
    fun receiptFromStream(
        name: String,
        reportedMime: String,
        input: InputStream,
        declaredSize: Long = -1L,
        storeDir: File?,
        maxBytes: Long = MAX_FILE_BYTES,
        freeSpaceBytes: (() -> Long)? = null,
        onProgress: ((ReceiptProgress) -> Unit)? = null
    ): JSONObject {
        val mimeGuessed = reportedMime.isEmpty()
        val mime = if (!mimeGuessed) reportedMime
            else mimeByExt(name).ifEmpty { "application/octet-stream" }
        if (storeDir == null) {
            // No store (context not up): a receipt without a
            // store cannot be honest for a streamed file — the
            // bytes would have nowhere verified to land. Drain
            // nothing, claim nothing.
            val rec = JSONObject()
                .put("name", name)
                .put("mime", mime)
                .put("kind", kindOf(name, mime))
                .put("stored", false)
                .put("readError", "Nova's storage is not ready, so the file could not be received or kept")
            if (mimeGuessed) rec.put("mimeGuessed", true)
            if (declaredSize >= 0) rec.put("size", declaredSize)
            publishProgress(ReceiptProgress(name, 0, declaredSize, failed = true, reason = rec.optString("readError")), onProgress)
            return rec
        }
        val freeFn: () -> Long = freeSpaceBytes ?: { storeDir.usableSpace }
        val stored = try {
            storeStream(name, input, storeDir, declaredSize, maxBytes, freeFn, onProgress)
        } catch (e: ReceiptRefused) {
            val rec = JSONObject()
                .put("name", name)
                .put("mime", mime)
                .put("kind", kindOf(name, mime))
                .put("stored", false)
                .put("readError", e.reason)
            if (mimeGuessed) rec.put("mimeGuessed", true)
            if (declaredSize >= 0) rec.put("size", declaredSize)
            else if (e.bytesSoFar > 0) rec.put("size", e.bytesSoFar)
            publishProgress(
                ReceiptProgress(name, e.bytesSoFar, declaredSize, failed = true, reason = e.reason),
                onProgress
            )
            return rec
        }
        val kind = classify(name, mime, stored.head)
        val rec = JSONObject()
            .put("name", name)
            .put("mime", mime)
            .put("kind", kind)
            .put("size", stored.size)
            .put("sha256", stored.sha256)
            .put("id", stored.id)
            .put("stored", true)
            .put("storedPath", File(storeDir, stored.id).absolutePath)
        if (mimeGuessed) rec.put("mimeGuessed", true)
        populateFromFile(rec, kind, mime, File(storeDir, stored.id), stored.size, stored.head)
        publishProgress(ReceiptProgress(name, stored.size, stored.size, done = true), onProgress)
        return rec
    }

    /**
     * Read-back population from the STORED file (the streaming
     * receipt's read-back). Memory-bounded at any size:
     *  - at or under [SMALL_READBACK_BYTES] the file is read
     *    once and the exact phase-1 [populateFromBytes] runs;
     *  - text above that decodes STREAMING ([extractTextFromFile]:
     *    the model's [TEXT_STORE_CAP] view + the true total);
     *  - zip / APK / zip-magic above that lists from the file
     *    ([listZipFile]: tail window + central-directory walk,
     *    bounded per entry);
     *  - PDF above [PDF_FILE_READBACK_LIMIT] names the limit in
     *    a `modelNote` (the extractor's whole-file Latin-1 scan
     *    is the bound) — stored exactly, never half-read;
     *  - images / binaries above the inline cap are decided by
     *    SIZE, never encoded: the same named view limits as
     *    phase 1, with the stored copy behind the streaming
     *    doors.
     */
    private fun populateFromFile(rec: JSONObject, kind: String, mime: String, file: File, size: Long, head: ByteArray) {
        if (size <= SMALL_READBACK_BYTES) {
            val bytes = try { file.readBytes() } catch (e: Exception) { null }
            if (bytes != null) {
                populateFromBytes(rec, kind, mime, bytes)
                return
            }
        }
        when {
            mime.startsWith("image/") -> {
                rec.put("modelNote", "the photo is ${fmtSize(size)} — too large to " +
                    "send to the model from this phone; it is stored exactly on this phone")
            }
            kind == "pdf" -> {
                if (size <= PDF_FILE_READBACK_LIMIT) {
                    val bytes = try { file.readBytes() } catch (e: Exception) { null }
                    val out = if (bytes != null) extractPdfText(bytes)
                        else PdfResult(null, "the stored copy could not be re-read for extraction")
                    if (out.text != null) {
                        rec.put("pdf", true)
                        storeText(rec, out.text)
                    } else {
                        rec.put("readError", (out.error ?: "no extractable text") +
                            " — the file itself is stored exactly as received")
                    }
                } else {
                    rec.put("modelNote", "the PDF is ${fmtSize(size)} — too large to extract text from " +
                        "on this phone in this build; it is stored exactly on this phone" +
                        (if (rec.has("id")) " as attachment ${rec.optString("id")}" else "") +
                        " and its bytes can be read back or sent on whole")
                    rec.put("storedNote", "stored exactly on this phone" +
                        (if (rec.has("id")) " as attachment ${rec.optString("id")}" else "") +
                        " (${fmtSize(size)}, SHA-256 ${rec.optString("sha256").take(16)}…); " +
                        "its bytes are kept whole — no text was extracted from it at this size")
                }
            }
            kind == "zip" || kind == "apk" || hasZipMagic(head) -> {
                val out = listZipFile(file)
                if (out.text != null) {
                    rec.put("listing", true)
                    rec.put("entryCount", out.entryCount)
                    if (out.truncated) rec.put("listingTruncated", true)
                    val listing = if (kind == "apk") {
                        out.text.replaceFirst(
                            "Zip contents (names and sizes only — Nova cannot open the files inside a zip in this build):",
                            "APK contents (names and sizes — the package facts are read by the inspect door from the stored file):"
                        )
                    } else {
                        out.text
                    }
                    storeText(rec, listing)
                } else if (kind == "apk") {
                    rec.put("modelNote", "the APK is stored exactly; its contents could not be listed " +
                        "(${out.error ?: "unknown reason"}), but the inspect door reads the stored file directly")
                } else {
                    rec.put("readError", out.error ?: "the zip could not be listed")
                }
            }
            kind == "text" -> {
                val r = extractTextFromFile(file, TEXT_STORE_CAP)
                if (r == null) {
                    rec.put("readError", "the stored copy could not be re-read as text — " +
                        "the file itself is stored exactly as received")
                } else {
                    if (r.encoding != "utf-8") rec.put("textEncoding", r.encoding)
                    rec.put("textTotal", r.totalChars)
                    rec.put("text", r.prefix)
                    if (r.totalChars > r.prefix.length) rec.put("textClipped", true)
                }
            }
            else -> {
                rec.put("storedNote", "stored exactly on this phone" +
                    (if (rec.has("id")) " as attachment ${rec.optString("id")}" else "") +
                    " (${fmtSize(size)}, SHA-256 ${rec.optString("sha256").take(16)}…); " +
                    "its bytes are kept whole and can be read back, saved or sent on — no text was extracted from it")
            }
        }
    }

    /** A streaming text decode's outcome: the captured prefix
     *  (≤ the requested cap), the file's TRUE total char count,
     *  and the encoding actually used — [decodeText]'s names. */
    class TextExtract(val prefix: String, val totalChars: Long, val encoding: String)

    /**
     * Decode a stored text file STREAMING: BOMs honoured, strict
     * UTF-8 next, Latin-1 as the named fallback — [decodeText]'s
     * exact decisions, made without holding the file: the
     * decoder walks the file in bounded chunks counting every
     * char and keeping only the first [maxChars]. A strict-UTF-8
     * failure anywhere re-runs the walk as Latin-1, exactly as
     * the in-memory decoder falls back on the whole input.
     * Returns null only when the file cannot be read at all.
     */
    fun extractTextFromFile(file: File, maxChars: Int): TextExtract? {
        val head = readStoredRangeHead(file)
        fun walk(charset: java.nio.charset.Charset, skipBytes: Long, strict: Boolean): TextExtract? {
            return try {
                val decoder = charset.newDecoder()
                if (strict) {
                    decoder.onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                } else {
                    decoder.onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
                }
                var total = 0L
                val prefix = StringBuilder(minOf(maxChars, 64 * 1024))
                FileInputStream(file).use { fis ->
                    if (skipBytes > 0) fis.skip(skipBytes)
                    BufferedReader(InputStreamReader(fis, decoder), STREAM_BUFFER_BYTES).use { reader ->
                        val cbuf = CharArray(32 * 1024)
                        while (true) {
                            val n = reader.read(cbuf)
                            if (n < 0) break
                            total += n
                            if (prefix.length < maxChars) {
                                prefix.append(cbuf, 0, minOf(n, maxChars - prefix.length))
                            }
                        }
                    }
                }
                TextExtract(prefix.toString(), total, "")
            } catch (e: Exception) {
                null
            }
        }
        return try {
            when {
                head.size >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte() ->
                    walk(Charsets.UTF_16LE, 2, strict = false)?.let { TextExtract(it.prefix, it.totalChars, "utf-16le (BOM)") }
                head.size >= 2 && head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte() ->
                    walk(Charsets.UTF_16BE, 2, strict = false)?.let { TextExtract(it.prefix, it.totalChars, "utf-16be (BOM)") }
                head.size >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte() ->
                    walk(Charsets.UTF_8, 3, strict = false)?.let { TextExtract(it.prefix, it.totalChars, "utf-8 (BOM)") }
                else -> {
                    val utf8 = walk(Charsets.UTF_8, 0, strict = true)
                    if (utf8 != null) {
                        TextExtract(utf8.prefix, utf8.totalChars, "utf-8")
                    } else {
                        walk(Charsets.ISO_8859_1, 0, strict = false)
                            ?.let { TextExtract(it.prefix, it.totalChars, "iso-8859-1 (fallback — the bytes are not valid UTF-8)") }
                    }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** The first bytes of a file (≤ [HEAD_SAMPLE_BYTES]),
     *  bounded — the BOM probe for [extractTextFromFile]. */
    private fun readStoredRangeHead(file: File): ByteArray = try {
        FileInputStream(file).use { input ->
            val buf = ByteArray(HEAD_SAMPLE_BYTES)
            var off = 0
            while (off < buf.size) {
                val n = input.read(buf, off, buf.size - off)
                if (n < 0) break
                off += n
            }
            if (off == buf.size) buf else buf.copyOf(off)
        }
    } catch (e: Exception) {
        ByteArray(0)
    }

    /**
     * Load one picked file into an attachment record: the
     * picker's stream is received STREAMING ([receiptFromStream])
     * against the on-device attachments store — no whole file
     * ever enters memory, at any size up to [MAX_FILE_BYTES].
     * The record always carries name/mime/size/kind; an APK
     * record additionally carries the inspect door's facts
     * (`apk`: package / version / permissions) read from the
     * STORED file before the record is handed out, so a picked
     * APK is inspectable in the same turn it arrives. Refusals
     * are the streaming receipt's named ones (over the 900 MB
     * ceiling, not enough free storage, a stream that fails or
     * ends early) — never a truncation, never a fake success.
     */
    fun loadOne(
        cr: ContentResolver, uri: Uri, knownName: String? = null,
        onProgress: ((ReceiptProgress) -> Unit)? = null
    ): JSONObject {
        val name = knownName ?: queryName(cr, uri) ?: "attachment"
        val reportedMime = cr.getType(uri) ?: ""
        val declaredSize = querySize(cr, uri)
        if (declaredSize > MAX_FILE_BYTES) {
            return JSONObject()
                .put("name", name)
                .put("mime", if (reportedMime.isNotEmpty()) reportedMime else mimeByExt(name))
                .put("kind", kindOf(name, reportedMime))
                .put("size", declaredSize)
                .put("readError", "it is ${fmtSize(declaredSize)} — bigger than Nova's " +
                    "${maxFileLabel()} on-device attachment limit, so it was not received")
        }
        val stream = cr.openInputStream(uri)
            ?: throw IllegalStateException("the picker gave no readable stream for it")
        val rec = stream.use {
            receiptFromStream(name, reportedMime, it, declaredSize, attachmentsDir(), onProgress = onProgress)
        }
        if (rec.optString("kind") == "apk" && rec.has("id")) {
            // The APK door, run on the stored copy at receipt:
            // the same inspectApk the chat door and the install
            // path use, addressed by the new attachment id.
            try {
                val insp = NovaAutoRun.inspectApk(rec.getString("id"))
                if (insp.optBoolean("ok") && insp.optBoolean("isApk")) {
                    rec.put("apk", insp)
                    val summary = "📦 ${insp.optString("appLabel")} (${insp.optString("package")}) — " +
                        "version ${insp.optString("versionName")} (code ${insp.optLong("versionCode")}), " +
                        "${insp.optInt("permissionCount")} permissions, ${insp.optInt("activityCount")} activities, " +
                        "${insp.optInt("serviceCount")} services, ${insp.optInt("receiverCount")} receivers."
                    val listing = rec.optString("text", "")
                    val merged = if (listing.isNotEmpty()) "$summary\n\n$listing" else summary
                    rec.put("textTotal", merged.length)
                    if (merged.length > TEXT_STORE_CAP) {
                        rec.put("text", merged.substring(0, TEXT_STORE_CAP))
                        rec.put("textClipped", true)
                    } else {
                        rec.put("text", merged)
                    }
                } else if (!rec.has("readError")) {
                    rec.put("modelNote", "the stored file could not be read back as an APK by the " +
                        "inspect door (${insp.optString("answer", "PackageManager could not parse it")})")
                }
            } catch (e: Exception) {
                // Inspect is a read-back bonus on top of a stored,
                // listed APK — its failure never unmakes the receipt.
                if (!rec.has("readError")) {
                    rec.put("modelNote", "the APK is stored and listed; the inspect door could not " +
                        "run at receipt (${e.message}) — it can still be run on the stored file")
                }
            }
        }
        return rec
    }

    /** v14 novaAttStoreText: keep at most TEXT_STORE_CAP chars, and say when clipped. */
    private fun storeText(rec: JSONObject, full: String) {
        rec.put("textTotal", full.length)
        if (full.length > TEXT_STORE_CAP) {
            rec.put("text", full.substring(0, TEXT_STORE_CAP))
            rec.put("textClipped", true)
        } else {
            rec.put("text", full)
        }
    }

    /**
     * Merge several per-file records into the ONE attachment
     * object NovaChat consumes today. Readable texts are joined
     * with the v14 context delimiters (--- attached file: … ---),
     * capped again at TEXT_STORE_CAP chars total with the cut
     * named in the text itself. The first image that fits rides
     * as base64/mime (the model's one image part); every file
     * stays individually visible in `files`, and stored-only /
     * failed files are named in a trailing note inside the text
     * so the model never claims it read what it did not.
     */
    fun combine(kept: List<JSONObject>): JSONObject {
        val first = kept[0]
        val combined = JSONObject()
            .put("name", "${first.optString("name")} + ${kept.size - 1} more")
            .put("mime", "")
            .put("kind", "multi")
        val files = JSONArray()
        kept.forEach { files.put(it) }
        combined.put("files", files)
        combined.put("count", kept.size)

        val sb = StringBuilder()
        var imageTaken = false
        for (rec in kept) {
            val rName = rec.optString("name", "attachment")
            val text = rec.optString("text", "")
            if (text.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("\n")
                sb.append("--- attached file: ").append(rName)
                if (rec.optBoolean("listing")) sb.append(" (zip listing — names and sizes only)")
                else sb.append(" (extracted text)")
                sb.append(" ---\n").append(text).append("\n--- end attached file ---")
            } else if (rec.optString("readError", "").isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("\n")
                sb.append("--- attached file: ").append(rName)
                    .append(" — stored exactly on this phone")
                    .append(if (rec.has("id")) " as attachment ${rec.optString("id")}" else "")
                    .append("; its contents were not read (")
                    .append(rec.optString("readError")).append(") ---")
            } else if (rec.optString("kind") == "image" && rec.optString("base64", "").isNotEmpty()) {
                if (!imageTaken) {
                    combined.put("base64", rec.getString("base64"))
                    combined.put("mime", rec.optString("mime", "image/jpeg"))
                    imageTaken = true
                } else {
                    if (sb.isNotEmpty()) sb.append("\n")
                    sb.append("--- attached file: ").append(rName)
                        .append(" — a photo, stored on this phone; only the first photo in a pick is shown to the model ---")
                }
            } else {
                if (sb.isNotEmpty()) sb.append("\n")
                sb.append("--- attached file: ").append(rName).append(" — ")
                    .append(rec.optString("storedNote",
                        "stored exactly on this phone" +
                            if (rec.has("id")) " as attachment ${rec.optString("id")}" else ""))
                    .append(" ---")
            }
        }
        var joined = sb.toString()
        if (joined.length > TEXT_STORE_CAP) {
            joined = joined.substring(0, TEXT_STORE_CAP) +
                "\n[The attached files' readable text was cut at $TEXT_STORE_CAP characters in total — the rest was not sent.]"
            combined.put("textClipped", true)
        }
        if (joined.isNotEmpty()) combined.put("text", joined)
        return combined
    }

    // ---------- content-resolver helpers ----------

    fun queryName(cr: ContentResolver, uri: Uri): String? = try {
        cr.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    } catch (e: Exception) {
        null
    }

    private fun querySize(cr: ContentResolver, uri: Uri): Long = try {
        cr.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.SIZE)
            if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) c.getLong(idx) else -1L
        } ?: -1L
    } catch (e: Exception) {
        -1L
    }

    /** Extension → MIME, used ONLY when the picker reported no
     *  MIME at all; the record flags that case `mimeGuessed` so a
     *  guess is never passed off as the picker's word. */
    private fun mimeByExt(name: String): String = when (extOf(name)) {
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "txt", "md", "csv", "log" -> "text/plain"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "html", "htm" -> "text/html"
        "apk" -> "application/vnd.android.package-archive"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        else -> if (extOf(name) in TEXT_EXTS) "text/plain" else ""
    }

    // ---------- PDF text extraction (pure Kotlin/JVM) ----------
    //
    // Behavioural port of the v14 page's novaAttPdfText /
    // novaAttPdfContentText (FIX-U2). Scans content streams —
    // uncompressed directly, FlateDecode via java.util.zip — and
    // reads the literal/hex strings shown by Tj / TJ / ' / ",
    // breaking lines on Td / TD / T*. Image XObject streams and
    // image-only filters (DCT/JPX/CCITT/JBIG2) are skipped.
    // Encrypted PDFs and CID/custom font encodings without
    // extractable strings yield NO text and the honest error —
    // text is never faked. No Android types in this section: it
    // compiles and runs on a plain JVM (the fixture harness can
    // drive it off-device).

    class PdfResult(val text: String?, val error: String?)

    fun extractPdfText(bytes: ByteArray): PdfResult {
        return try {
            if (bytes.size < 5 || String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1).indexOf("%PDF-") < 0) {
                return PdfResult(null, "it does not start with a PDF header, so it was not read as a PDF")
            }
            // Latin-1 view: byte i == char i, so offsets stay exact.
            val s = String(bytes, Charsets.ISO_8859_1)
            if (s.contains("/Encrypt")) {
                return PdfResult(null, "the PDF is encrypted, so its text could not be extracted")
            }
            data class Stream(val dict: String, val start: Int, val end: Int, val declaredLen: Int)
            val streams = mutableListOf<Stream>()
            var idx = 0
            while (streams.size < PDF_MAX_STREAMS) {
                val si = s.indexOf("stream", idx)
                if (si < 0) break
                if (si >= 3 && s.substring(si - 3, si) == "end") {
                    idx = si + 6
                    continue
                }
                var eol = si + 6
                if (eol < s.length && s[eol] == '\r') eol++
                if (eol < s.length && s[eol] == '\n') eol++
                val ei = s.indexOf("endstream", eol)
                if (ei < 0) break
                val dict = s.substring(maxOf(0, si - PDF_DICT_WINDOW), si)
                var len = 0
                val lenRe = Regex("""/Length\s+(\d+)""")
                for (m in lenRe.findAll(dict)) len = m.groupValues[1].toIntOrNull() ?: 0
                streams.add(Stream(dict, eol, ei, len))
                idx = ei + 9
            }
            var flateFailed = false
            var skippedImageOnly = false
            val parts = mutableListOf<String>()
            for (st in streams) {
                if (Regex("""/Subtype\s*/Image""").containsMatchIn(st.dict)) continue
                val rawEnd = if (st.declaredLen > 0 && st.start + st.declaredLen <= bytes.size) {
                    st.start + st.declaredLen
                } else {
                    st.end
                }
                val raw = bytes.copyOfRange(st.start, rawEnd)
                when {
                    st.dict.contains("FlateDecode") -> {
                        val inflated = inflateBounded(raw) ?: inflateBounded(trimTrailingEol(raw))
                        if (inflated == null) {
                            flateFailed = true
                        } else {
                            parts.add(pdfContentText(inflated))
                        }
                    }
                    Regex("""/(DCTDecode|JPXDecode|CCITTFaxDecode|JBIG2Decode)""").containsMatchIn(st.dict) -> {
                        skippedImageOnly = true
                    }
                    else -> parts.add(pdfContentText(raw))
                }
            }
            val text = parts.filter { it.isNotEmpty() }.joinToString("\n")
                .replace(Regex("""[ \t]+\n"""), "\n")
                .replace(Regex("""\n{3,}"""), "\n\n")
                .trim()
            when {
                text.isNotEmpty() -> PdfResult(text, null)
                flateFailed -> PdfResult(null, "its compressed text streams could not be inflated — " +
                    "the FlateDecode data was refused or damaged")
                skippedImageOnly -> PdfResult(null, "no extractable text — the PDF appears to hold " +
                    "scanned images rather than text")
                else -> PdfResult(null, "no extractable text — the PDF may be scanned images, " +
                    "encrypted, or use a font encoding this build cannot decode")
            }
        } catch (e: Exception) {
            PdfResult(null, "extraction failed: ${e.message}")
        }
    }

    /** Inflate one FlateDecode stream, capped at PDF_MAX_INFLATED bytes.
     *  Tries the zlib wrapper first, then raw deflate (some writers
     *  emit it); returns null when neither decodes. */
    private fun inflateBounded(raw: ByteArray): ByteArray? {
        for (nowrap in booleanArrayOf(false, true)) {
            try {
                val inf = Inflater(nowrap)
                inf.setInput(raw)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (!inf.finished()) {
                    val n = inf.inflate(buf)
                    if (n == 0) {
                        if (inf.needsInput() || inf.needsDictionary()) break
                    } else {
                        out.write(buf, 0, n)
                        if (out.size() > PDF_MAX_INFLATED) {
                            inf.end()
                            return null // over the bound: refuse, never truncate silently
                        }
                    }
                }
                inf.end()
                if (out.size() > 0) return out.toByteArray()
            } catch (e: Exception) {
                // try the other wrapping, then give up honestly
            }
        }
        return null
    }

    private fun trimTrailingEol(raw: ByteArray): ByteArray {
        var end = raw.size
        while (end > 0 && (raw[end - 1] == 10.toByte() || raw[end - 1] == 13.toByte() || raw[end - 1] == 32.toByte())) end--
        return if (end < raw.size) raw.copyOfRange(0, end) else raw
    }

    /** Extract the shown strings from one decoded content stream. */
    fun pdfContentText(bytes: ByteArray): String {
        val s = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var lastStr: String? = null
        var arrStrs: MutableList<String>? = null
        var p = 0
        while (p < s.length) {
            val c = s[p]
            when {
                c == '(' -> {
                    val (v, next) = pdfLit(s, p)
                    if (arrStrs != null) arrStrs.add(v) else lastStr = v
                    p = next
                }
                c == '<' && (p + 1 >= s.length || s[p + 1] != '<') -> {
                    val (v, next) = pdfHex(s, p)
                    if (arrStrs != null) arrStrs.add(v) else lastStr = v
                    p = next
                }
                c == '[' -> {
                    arrStrs = mutableListOf()
                    p++
                }
                c == ']' -> p++
                c.isLetter() || c == '\'' || c == '"' || c == '*' -> {
                    var q = p
                    while (q < s.length && (s[q].isLetter() || s[q] == '\'' || s[q] == '"' || s[q] == '*')) q++
                    val op = s.substring(p, q)
                    p = q
                    when (op) {
                        "Tj" -> {
                            if (lastStr != null) {
                                out.append(lastStr).append('\n')
                            }
                            lastStr = null
                        }
                        "TJ" -> {
                            val arr = arrStrs
                            if (arr != null && arr.isNotEmpty()) {
                                out.append(arr.joinToString("")).append('\n')
                            }
                            arrStrs = null
                        }
                        "'", "\"" -> {
                            out.append('\n')
                            if (lastStr != null) {
                                out.append(lastStr).append('\n')
                            }
                            lastStr = null
                        }
                        "Td", "TD", "T*" -> out.append('\n')
                    }
                }
                c == '-' || c == '.' || c.isDigit() -> {
                    var q = p
                    if (q < s.length && s[q] == '-') q++
                    while (q < s.length && (s[q].isDigit() || s[q] == '.')) q++
                    if (q > p) {
                        val num = s.substring(p, q).toDoubleOrNull()
                        val arr = arrStrs
                        if (arr != null && num != null && num < -250) arr.add(" ")
                        p = q
                    } else {
                        p++
                    }
                }
                else -> p++
            }
        }
        return out.toString()
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
    }

    /** Parse a PDF literal string starting at s[i]=='(' — escapes, octal, nesting. */
    private fun pdfLit(s: String, start: Int): Pair<String, Int> {
        val out = StringBuilder()
        var depth = 1
        var i = start + 1
        while (i < s.length && depth > 0) {
            val c = s[i]
            if (c == '\\') {
                if (i + 1 >= s.length) {
                    i++
                    break
                }
                val n = s[i + 1]
                when {
                    n == 'n' -> { out.append('\n'); i += 2 }
                    n == 'r' -> { out.append('\r'); i += 2 }
                    n == 't' -> { out.append('\t'); i += 2 }
                    n == '(' || n == ')' || n == '\\' -> { out.append(n); i += 2 }
                    n in '0'..'7' -> {
                        var oct = n.toString()
                        var k = i + 2
                        while (k < s.length && k < i + 4 && s[k] in '0'..'7') {
                            oct += s[k]
                            k++
                        }
                        out.append((oct.toIntOrNull(8) ?: 0).and(0xFF).toChar())
                        i = k
                    }
                    n == '\n' -> i += 2
                    n == '\r' -> {
                        i += 2
                        if (i < s.length && s[i] == '\n') i++
                    }
                    else -> { out.append(n); i += 2 }
                }
                continue
            }
            if (c == '(') {
                depth++
                out.append(c)
                i++
                continue
            }
            if (c == ')') {
                depth--
                if (depth > 0) out.append(c)
                i++
                continue
            }
            out.append(c)
            i++
        }
        return decodePdfDocString(out.toString()) to i
    }

    /** Parse a PDF hex string starting at s[i]=='<'. */
    private fun pdfHex(s: String, start: Int): Pair<String, Int> {
        val end = s.indexOf('>', start)
        if (end < 0) return "" to s.length
        val hex = s.substring(start + 1, end).filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val padded = if (hex.length % 2 == 1) hex + "0" else hex
        val raw = StringBuilder()
        var k = 0
        while (k + 1 < padded.length) {
            raw.append(padded.substring(k, k + 2).toIntOrNull(16)?.and(0xFF)?.toChar() ?: ' ')
            k += 2
        }
        return decodePdfDocString(raw.toString()) to (end + 1)
    }

    /** A string beginning with the UTF-16BE BOM is decoded as UTF-16BE;
     *  anything else passes through as PDFDocEncoding/Latin-1 chars. */
    private fun decodePdfDocString(raw: String): String {
        if (raw.length >= 2 && raw[0] == 'þ' && raw[1] == 'ÿ') {
            val bytes = ByteArray(raw.length) { raw[it].code.and(0xFF).toByte() }
            return try {
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            } catch (e: Exception) {
                raw
            }
        }
        return raw
    }

    // ---------- Zip central-directory listing (no extraction) ----------
    //
    // Port of novaAttZipList: find the End Of Central Directory,
    // walk the central headers, report names + uncompressed sizes.
    // Entry bytes are never read, let alone extracted.

    class ZipResult(val text: String?, val error: String?, val entryCount: Int, val truncated: Boolean)

    private fun u16le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32le(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or ((b[off + 3].toLong() and 0xFF) shl 24)

    fun listZip(bytes: ByteArray): ZipResult {
        return try {
            if (bytes.size < 22) {
                return ZipResult(null, "no zip central directory was found, so I could not list what is inside", 0, false)
            }
            var eocd = -1
            var i = bytes.size - 22
            val floor = maxOf(0, bytes.size - ZIP_EOCD_WINDOW)
            while (i >= floor) {
                if (u32le(bytes, i) == 0x06054b50L) {
                    eocd = i
                    break
                }
                i--
            }
            if (eocd < 0) {
                return ZipResult(null, "no zip central directory was found, so I could not list what is inside", 0, false)
            }
            val total = u16le(bytes, eocd + 10)
            var p = u32le(bytes, eocd + 16).toInt()
            val entries = mutableListOf<Pair<String, Long>>()
            var truncated = false
            var n = 0
            while (n < total && p + 46 <= bytes.size) {
                if (u32le(bytes, p) != 0x02014b50L) break
                var size = u32le(bytes, p + 24)
                val nl = u16le(bytes, p + 28)
                val xl = u16le(bytes, p + 30)
                val cl = u16le(bytes, p + 32)
                val nameBytes = bytes.copyOfRange(p + 46, minOf(bytes.size, p + 46 + nl))
                val name = try {
                    String(nameBytes, Charsets.UTF_8)
                } catch (e: Exception) {
                    String(nameBytes, Charsets.ISO_8859_1)
                }
                // ZIP64: a 0xFFFFFFFF size means the real size is in
                // the extra field — report it as unknown-large rather
                // than invent a number.
                if (size == 0xFFFFFFFFL) size = -1
                if (entries.size < ZIP_MAX_ENTRIES) {
                    entries.add(name to size)
                } else {
                    truncated = true
                }
                p += 46 + nl + xl + cl
                n++
            }
            if (entries.isEmpty()) {
                return ZipResult(null, "the zip central directory listed no files", 0, false)
            }
            formatZipListing(entries, total, truncated)
        } catch (e: Exception) {
            ZipResult(null, "the zip listing failed: ${e.message}", 0, false)
        }
    }

    /** The listing text both zip walkers share — one wording,
     *  so the bytes walker and the file walker can never drift. */
    private fun formatZipListing(entries: List<Pair<String, Long>>, total: Int, truncated: Boolean): ZipResult {
        val lines = entries.joinToString("\n") { (name, size) ->
            if (size >= 0) "$name — ${fmtSize(size)}" else "$name — size not listed (ZIP64)"
        }
        val tail = if (truncated) {
            "\n… and ${total - entries.size} more entries — the listing was cut at $ZIP_MAX_ENTRIES."
        } else {
            ""
        }
        return ZipResult(
            "Zip contents (names and sizes only — Nova cannot open the files inside a zip in this build):\n$lines$tail",
            null, total, truncated
        )
    }

    /**
     * [listZip] from the stored FILE (the streaming receipt's
     * walker): the EOCD is found in a bounded tail window and
     * the central directory is walked header-by-header through
     * a RandomAccessFile — memory per step is one header + one
     * name, at any archive size. Same results, same wording,
     * same errors as the bytes walker.
     */
    fun listZipFile(file: File): ZipResult {
        return try {
            val len = file.length()
            if (len < 22) {
                return ZipResult(null, "no zip central directory was found, so I could not list what is inside", 0, false)
            }
            RandomAccessFile(file, "r").use { raf ->
                val tailLen = minOf(len, (ZIP_EOCD_WINDOW + 22).toLong()).toInt()
                val tail = ByteArray(tailLen)
                raf.seek(len - tailLen)
                raf.readFully(tail)
                var eocd = -1
                var i = tailLen - 22
                while (i >= 0) {
                    if (u32le(tail, i) == 0x06054b50L) {
                        eocd = i
                        break
                    }
                    i--
                }
                if (eocd < 0) {
                    return ZipResult(null, "no zip central directory was found, so I could not list what is inside", 0, false)
                }
                val total = u16le(tail, eocd + 10)
                var p = u32le(tail, eocd + 16)
                val entries = mutableListOf<Pair<String, Long>>()
                var truncated = false
                var n = 0
                val header = ByteArray(46)
                while (n < total && p + 46 <= len) {
                    raf.seek(p)
                    raf.readFully(header)
                    if (u32le(header, 0) != 0x02014b50L) break
                    var size = u32le(header, 24)
                    val nl = u16le(header, 28)
                    val xl = u16le(header, 30)
                    val cl = u16le(header, 32)
                    val nameBytes = ByteArray(nl)
                    if (nl > 0) raf.readFully(nameBytes)
                    val name = try {
                        String(nameBytes, Charsets.UTF_8)
                    } catch (e: Exception) {
                        String(nameBytes, Charsets.ISO_8859_1)
                    }
                    if (size == 0xFFFFFFFFL) size = -1
                    if (entries.size < ZIP_MAX_ENTRIES) {
                        entries.add(name to size)
                    } else {
                        truncated = true
                    }
                    p += 46L + nl + xl + cl
                    n++
                }
                if (entries.isEmpty()) {
                    return ZipResult(null, "the zip central directory listed no files", 0, false)
                }
                formatZipListing(entries, total, truncated)
            }
        } catch (e: Exception) {
            ZipResult(null, "the zip listing failed: ${e.message}", 0, false)
        }
    }

    // ---------- Big downloads from chat (INV-056, INV-491/492) ----------
    //
    // The native shape of the v14 page's NovaBigDownloads.save
    // (novaBigSave): hand the engine a URL + name (+ expected
    // SHA-256 when known), then poll bigDownloadStatus every
    // 500 ms and paint progress. Here the "paint" is a NovaSteps
    // step (type "download", icon "download" — the existing
    // verbs) plus the pill's download activity. The step is
    // settled ONLY on the engine's DONE (after its byte-count +
    // SHA-256 verification AND the publisher's read-back
    // verification) — never earlier, never on a guess.

    /** Final outcome of a download, delivered to the caller's callback. */
    class DownloadOutcome(
        val id: String,
        val ok: Boolean,
        val state: String,
        val status: JSONObject,
        val message: String
    )

    private class Tracked(
        val id: String,
        val name: String,
        val step: NovaSteps.Step,
        val onDone: ((DownloadOutcome) -> Unit)?,
        /** Account generation captured when the operation
         *  STARTED (W-SEAL3 switch seal — see [settle]). */
        val generationAtStart: Int = NovaChat.accountGeneration(),
        /** The account scope the operation started under —
         *  the journal-ownership half of the drop rule. */
        val scopeAtStart: String = try { NovaStore.accountScope } catch (e: Exception) { "" },
        @Volatile var lastDetail: String = "",
        @Volatile var lastPercent: Int = -1,
        @Volatile var settled: Boolean = false
    )

    private val tracked = java.util.concurrent.ConcurrentHashMap<String, Tracked>()

    /** How many async completions the switch seal has dropped
     *  in this process (evidence / status surface — NovaChat's
     *  droppedBySwitchCount shape). */
    @Volatile private var droppedBySwitch = 0

    fun droppedBySwitchCount(): Int = droppedBySwitch

    /**
     * The switch-seal test every NovaAttach async completion
     * funnels through (W-SEAL3): an operation belongs to the
     * account generation + store scope captured when it
     * STARTED; if either has moved by completion time, the
     * completion is stale — its callback is dropped (never
     * delivered into the incoming account's session, never
     * written into its store / attachments), counted
     * in-process as dropped-by-switch, and journalled ONLY
     * into the operation's OWN account partition (when that
     * partition is still the loaded one — the signed-out
     * window, or a switch back to the same account). A journal
     * line is never written into another account's store
     * (the NovaLinkOne / NovaChat dropped-result rule).
     */
    private fun isStaleForAccount(genAtStart: Int, scopeAtStart: String): Boolean =
        genAtStart != NovaChat.accountGeneration() ||
            scopeAtStart != (try { NovaStore.accountScope } catch (e: Exception) { "" })

    private fun recordAttachDrop(what: String, scopeAtStart: String) {
        droppedBySwitch++
        if (scopeAtStart.isNotEmpty() &&
            scopeAtStart == (try { NovaStore.accountScope } catch (e: Exception) { "" })
        ) {
            NovaJournal.write(
                "attach", "account-switch",
                "Attachment completion dropped by account switch (dropped-by-switch): $what was discarded, not delivered into another account."
            )
        }
    }

    /** BUILD 69 (downloads to her side, owner order
     *  2026-11-24 02:01 EST): the download_file road's
     *  publisher — her working downloads land in HER
     *  downloads folder (her Linux home/downloads), through
     *  the engine's directory publisher with its full
     *  byte/sha read-back verification, on every Android
     *  version: her own files need no storage permission and
     *  never touch his shared storage. (Pre-69 this
     *  published into his public Downloads via MediaStore —
     *  that road stands down here; publishViaMediaStore
     *  itself is untouched and still serves the hand-off
     *  roads that publish files FOR him.) */
    private fun downloadsPublisher(ctx: Context): NovaBigDownload.Publisher =
        object : NovaBigDownload.Publisher {
            override fun publish(
                src: File, name: String, mime: String?,
                expectedBytes: Long, expectedSha256: String?
            ): String {
                val dir = NovaLinux.downloadsDir(ctx)
                return NovaBigDownload.DirectoryPublisher(dir)
                    .publish(src, name, mime, expectedBytes, expectedSha256)
            }
        }

    /** MediaStore Downloads publish with full read-back verification
     *  (the same contract as the bridge's MediaStoreDownloadsPublisher). */
    private fun publishViaMediaStore(
        ctx: Context, src: File, name: String, mime: String?,
        expectedBytes: Long, expectedSha256: String?
    ): String {
        val cr = ctx.contentResolver
        val cv = ContentValues()
        cv.put(MediaStore.Downloads.DISPLAY_NAME, name)
        cv.put(MediaStore.Downloads.MIME_TYPE, if (mime.isNullOrEmpty()) "application/octet-stream" else mime)
        cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        cv.put(MediaStore.Downloads.IS_PENDING, 1)
        val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            ?: throw java.io.IOException("Android's Downloads store refused the file")
        try {
            val md = MessageDigest.getInstance("SHA-256")
            var n = 0L
            val out = cr.openOutputStream(uri) ?: throw java.io.IOException("no output stream for the Downloads entry")
            out.use { o ->
                FileInputStream(src).use { input ->
                    val buf = ByteArray(NovaBigDownload.BUFFER_BYTES)
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        o.write(buf, 0, r)
                        md.update(buf, 0, r)
                        n += r
                    }
                }
                o.flush()
            }
            if (n != expectedBytes) {
                throw java.io.IOException("Downloads copy has $n bytes, expected $expectedBytes")
            }
            val md2 = MessageDigest.getInstance("SHA-256")
            var back = 0L
            val rin = cr.openInputStream(uri) ?: throw java.io.IOException("read-back stream missing")
            rin.use { input ->
                val buf = ByteArray(NovaBigDownload.BUFFER_BYTES)
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    md2.update(buf, 0, r)
                    back += r
                }
            }
            val backHash = NovaBigDownload.toHex(md2.digest())
            val srcHash = NovaBigDownload.toHex(md.digest())
            if (back != expectedBytes ||
                (!expectedSha256.isNullOrEmpty() && !expectedSha256.equals(backHash, ignoreCase = true)) ||
                backHash != srcHash
            ) {
                throw java.io.IOException("Downloads copy failed read-back verification")
            }
            val done = ContentValues()
            done.put(MediaStore.Downloads.IS_PENDING, 0)
            cr.update(uri, done, null, null)
            return uri.toString()
        } catch (e: Exception) {
            try {
                cr.delete(uri, null, null)
            } catch (ignored: Exception) {
            }
            throw java.io.IOException(e.message)
        }
    }

    private fun bigDownloadDir(ctx: Context): File {
        // Colocated with the bridge's store so both surfaces share
        // one private downloads area (NovaBridge.storeDir shape).
        val d = File(File(ctx.filesDir, "nova_store"), "bigdownloads")
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** Engine status as the bridge's bigDownloadStatus JSON shape. */
    fun downloadStatus(id: String): JSONObject {
        val s = NovaBigDownload.Registry.status(id)
            ?: return JSONObject().put("ok", false).put("error", "No such download.")
        return try {
            JSONObject(NovaBigDownload.statusJson(s)).put("ok", true).put("id", id)
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", "Reading the download status failed: ${e.message}")
        }
    }

    /**
     * Start a big download from chat (no gate — the caller gates;
     * chat turns use [startDownloadFromChat]). Emits the download
     * step immediately (steps are emitted when work STARTS, never
     * after) and starts the poller that mirrors progress into it.
     * Returns the download id, or "" with the reason in
     * [lastStartError] when the engine would not start.
     */
    @Volatile
    var lastStartError: String = ""
        private set

    fun startDownload(
        ctx: Context,
        url: String,
        name: String,
        mime: String = "",
        expectedSha256: String = "",
        resumeId: String? = null,
        generationAtStart: Int = NovaChat.accountGeneration(),
        scopeAtStart: String = try { NovaStore.accountScope } catch (e: Exception) { "" },
        onDone: ((DownloadOutcome) -> Unit)? = null
    ): String {
        lastStartError = ""
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            lastStartError = "A big download needs an http(s) address."
            return ""
        }
        val safeName = name.ifEmpty { "nova-download" }
        val step = NovaSteps.emit("download", "download", "Downloading $safeName", url, tell = "I'm downloading $safeName for you now, straight to this phone.", doing = "Downloading $safeName")
        val id = NovaBigDownload.Registry.start(
            bigDownloadDir(ctx), resumeId, url, safeName,
            mime.ifEmpty { "application/octet-stream" }, expectedSha256,
            NovaBigDownload.HttpTransport(), downloadsPublisher(ctx)
        )
        if (id.isEmpty()) {
            lastStartError = "the download engine would not start"
            step.fail(lastStartError)
            return ""
        }
        val t = Tracked(id, safeName, step, onDone, generationAtStart, scopeAtStart)
        tracked[id] = t
        Thread({ pollLoop(t) }, "nova-big-download-poll-$id").start()
        return id
    }

    /**
     * The chat-turn entry point: the downloads approvals gate runs
     * FIRST (synchronously, like the approvals gates — call
     * this on the turn/worker thread, never the UI thread). A
     * refusal produces a failed download step and a blocked
     * outcome; nothing is started. On ALLOW it is [startDownload].
     */
    fun startDownloadFromChat(
        ctx: Context,
        url: String,
        name: String,
        mime: String = "",
        expectedSha256: String = "",
        generationAtStart: Int = NovaChat.accountGeneration(),
        scopeAtStart: String = try { NovaStore.accountScope } catch (e: Exception) { "" },
        onDone: ((DownloadOutcome) -> Unit)? = null
    ): String {
        // Switch seal (W-SEAL3): the account generation + scope
        // are captured BEFORE the gate wait (callers that already
        // captured at their own door — saveFromChat — forward
        // theirs) — a switch landing while the ask is parked
        // (the reseal withdraws it, so the verdict comes back
        // DENY_OWNER) must stale even this synchronous refusal
        // callback, not just the download.
        val verdict = NovaGate.awaitApproval("downloads", "Download “$name” from $url to this phone")
        if (verdict != NovaGate.Verdict.ALLOW) {
            val reason = "Not downloaded — ${NovaGate.refusalText(verdict, "Downloads")}"
            val step = NovaSteps.emit("download", "download", "Downloading $name", url, tell = "I'm holding the download of $name right there, since it was not approved to come down.", doing = "Holding the download of $name")
            step.fail(reason)
            if (isStaleForAccount(generationAtStart, scopeAtStart)) {
                recordAttachDrop("a blocked download callback for “$name”", scopeAtStart)
            } else {
                onDone?.invoke(DownloadOutcome("", false, "BLOCKED", JSONObject(), reason))
            }
            return ""
        }
        return startDownload(
            ctx, url, name, mime, expectedSha256,
            onDone = onDone, generationAtStart = generationAtStart, scopeAtStart = scopeAtStart
        )
    }


    /**
     * The poller's progress/stall tracker (W-SEAMS-B): pure
     * JVM, clock injected, so the host fixture can prove the
     * bound's shape. An observation IS progress when the byte
     * count moved (either way — an engine restart-from-zero
     * moves it backwards and is still activity) or the engine
     * state changed (RUNNING → VERIFYING is progress with no
     * byte movement). Progress resets the stall clock; there
     * is deliberately NO total-age limit in this tracker.
     */
    class DownloadStallTracker(val stallLimitMs: Long = DOWNLOAD_STALL_MS) {
        /** When progress was last observed (injected clock). */
        var lastProgressAtMs: Long = -1L
            private set
        private var lastBytes: Long = Long.MIN_VALUE
        private var lastState: String = ""

        /** Arm the clock at poller start, before any status. */
        fun start(nowMs: Long) {
            if (lastProgressAtMs < 0L) lastProgressAtMs = nowMs
        }

        /** Record one status observation; true when it was progress. */
        fun observe(bytesDone: Long, state: String, nowMs: Long): Boolean {
            if (lastProgressAtMs < 0L) {
                lastProgressAtMs = nowMs
                lastBytes = bytesDone
                lastState = state
                return false
            }
            if (bytesDone != lastBytes || state != lastState) {
                lastBytes = bytesDone
                lastState = state
                lastProgressAtMs = nowMs
                return true
            }
            return false
        }

        /** True when no progress has been seen for [stallLimitMs]. */
        fun isStalled(nowMs: Long): Boolean =
            lastProgressAtMs >= 0L && nowMs - lastProgressAtMs >= stallLimitMs
    }

    private fun pollLoop(t: Tracked) {
        // Progress/stall bound (W-SEAMS-B): NO total-time bound —
        // a download that keeps making progress is never killed
        // for its age. The only time failure is a genuine stall
        // (see DownloadStallTracker / DOWNLOAD_STALL_MS), which
        // fails honestly with the stall named (nothing saved is
        // claimed for a file that never verified).
        val stallTracker = DownloadStallTracker()
        stallTracker.start(System.currentTimeMillis())
        while (!t.settled) {
            try {
                Thread.sleep(DOWNLOAD_POLL_MS)
            } catch (e: InterruptedException) {
                return
            }
            val s = NovaBigDownload.Registry.status(t.id)
            if (s == null) {
                settle(t, false, "FAILED", JSONObject(), "the download status stopped answering — nothing was saved")
                return
            }
            // Observe BEFORE the stall check: a terminal state
            // arriving on this poll is itself a state change
            // (progress), so DONE / FAILED / INTERRUPTED below
            // always settle with their own message, never the
            // stall one.
            val nowMs = System.currentTimeMillis()
            stallTracker.observe(s.bytesDone, s.state.name, nowMs)
            if (stallTracker.isStalled(nowMs)) {
                settle(
                    t, false, "FAILED", downloadStatus(t.id),
                    "the download stalled — no progress for " +
                        "${DOWNLOAD_STALL_MS / 60_000} minutes (stuck at ${fmtSize(s.bytesDone)}" +
                        (if (s.totalBytes > 0) " of ${fmtSize(s.totalBytes)}" else "") +
                        ") — and was given up; nothing was saved"
                )
                return
            }
            val statusJson = downloadStatus(t.id)
            when (s.state) {
                NovaBigDownload.State.RUNNING -> {
                    var txt = "Downloading… ${fmtSize(s.bytesDone)}"
                    if (s.totalBytes > 0) txt += " of ${fmtSize(s.totalBytes)} (${(100 * s.bytesDone / s.totalBytes)}%)"
                    if (s.resumedFrom > 0) txt += " — resumed from ${fmtSize(s.resumedFrom)}"
                    if (s.restarted && s.restartReason.isNotEmpty()) txt += " — restarted from zero: ${s.restartReason}"
                    if (txt != t.lastDetail) {
                        t.lastDetail = txt
                        t.step.detail = txt
                        NovaSteps.onLiveChanged?.invoke()
                    }
                    val pct = if (s.totalBytes > 0) (100 * s.bytesDone / s.totalBytes).toInt() else 0
                    if (pct != t.lastPercent) {
                        t.lastPercent = pct
                    }
                }
                NovaBigDownload.State.VERIFYING -> {
                    val txt = "Downloaded — checking the file (size + SHA-256)…"
                    if (txt != t.lastDetail) {
                        t.lastDetail = txt
                        t.step.detail = txt
                        NovaSteps.onLiveChanged?.invoke()
                    }
                }
                NovaBigDownload.State.PUBLISHING -> {
                    val txt = "Checked ✓ — saving to Downloads…"
                    if (txt != t.lastDetail) {
                        t.lastDetail = txt
                        t.step.detail = txt
                        NovaSteps.onLiveChanged?.invoke()
                    }
                }
                NovaBigDownload.State.INTERRUPTED -> {
                    val msg = "Download interrupted at ${fmtSize(s.bytesDone)} — ${s.error} " +
                        "Call resume with this download's id to continue it."
                    t.step.fail(msg)
                    settle(t, false, "INTERRUPTED", statusJson, msg)
                    return
                }
                NovaBigDownload.State.DONE -> {
                    val msg = "Saved to Downloads ✓ — ${t.name} • ${fmtSize(s.bytesDone)} verified"
                    t.step.done(msg)
                    settle(t, true, "DONE", statusJson, msg)
                    return
                }
                NovaBigDownload.State.FAILED -> {
                    val msg = (s.error.ifEmpty { "the download failed" }) +
                        (if (s.partialDisposition.isNotEmpty()) " (${s.partialDisposition})" else "")
                    t.step.fail(msg)
                    settle(t, false, "FAILED", statusJson, msg)
                    return
                }
                else -> Unit // IDLE: keep polling briefly; the engine thread sets RUNNING at once
            }
            // Safety bound: if the engine thread died without a
            // terminal state, stop polling rather than spin forever.
            if (!NovaBigDownload.Registry.isRunning(t.id) &&
                s.state == NovaBigDownload.State.IDLE
            ) {
                settle(t, false, "FAILED", statusJson, "the download stopped before it started — nothing was saved")
                return
            }
        }
    }

    private fun settle(t: Tracked, ok: Boolean, state: String, status: JSONObject, message: String) {
        if (t.settled) return
        t.settled = true
        tracked.remove(t.id)
        // Switch seal (W-SEAL3 — close-seal.md §10.4.2, closed):
        // EVERY poll-loop terminal path funnels through here, so
        // this is the one fence for download completions. If the
        // account generation / scope captured at start has
        // moved, the completion is dropped-by-switch: the
        // caller's callback is NOT invoked (no note, no
        // attachToLastNova, no `dl` write into the incoming
        // account's store or attachments), and the pill is not
        // settled under the incoming account (the reseal already
        // cleared its activities). The engine's own publish to
        // the device Downloads folder is NOT undone — that folder
        // is device-level, outside any account partition (see
        // the header note); what is sealed is delivery into a
        // session. With no switch, generation and scope are
        // unchanged and this path is statement-for-statement the
        // old one.
        if (isStaleForAccount(t.generationAtStart, t.scopeAtStart)) {
            recordAttachDrop("a download completion for “${t.name}” (state $state)", t.scopeAtStart)
            return
        }
        try {
            t.onDone?.invoke(DownloadOutcome(t.id, ok, state, status, message))
        } catch (e: Exception) {
            // A caller's callback must never kill the poller silently.
        }
    }

    // ---------- INV-491 / INV-492: the attachment Save doors ----------

    /** NovaBigDownloads.handles (v14): a card goes through the big
     *  engine when it carries a URL, or when its size is over the
     *  15 MB bridge-save ceiling ([BRIDGE_SAVE_BYTES] — that
     *  threshold is about the bridge save, NOT the receipt cap,
     *  and did not move when the receipt cap rose under F-AC). */
    fun handles(att: JSONObject): Boolean {
        if (att.optString("url", "").isNotEmpty()) return true
        return att.has("size") && att.optLong("size", 0) > BRIDGE_SAVE_BYTES
    }

    /**
     * NovaBigDownloads.save (INV-492): the Save action for a
     * big-handled attachment record ({name, mime, url, sha256?}).
     * Requires the URL — a size-only record has no address to
     * download from and says so. On DONE the record gains the
     * same `dl` block the v14 card painted from ({state:"saved",
     * name, bytes, uri, sha256, at}) — set ONLY on the engine's
     * verified DONE, exactly Lane B's rule one engine down.
     * Returns the download id ("" when refused, reason in
     * [lastStartError]).
     */
    fun saveFromChat(
        ctx: Context,
        att: JSONObject,
        gated: Boolean = true,
        onDone: ((DownloadOutcome) -> Unit)? = null
    ): String {
        val url = att.optString("url", "")
        if (url.isEmpty()) {
            lastStartError = "this card has no download address for the file"
            return ""
        }
        // Switch seal (W-SEAL3): capture at THIS door's entry —
        // before the gated leg's gate wait — and check in the
        // wrapper itself, because the wrapper is the path that
        // WRITES: on success it stamps the caller's `att` record
        // with the `dl` block. The download legs below carry
        // their own captures for the poller's settle fence; this
        // one guards the record write + the caller's callback
        // even if a future leg forgets its own.
        val genAtStart = NovaChat.accountGeneration()
        val scopeAtStart = try { NovaStore.accountScope } catch (e: Exception) { "" }
        val wrapped: (DownloadOutcome) -> Unit = { out ->
            if (isStaleForAccount(genAtStart, scopeAtStart)) {
                recordAttachDrop(
                    "a Save-door completion for “${att.optString("name", "file")}”",
                    scopeAtStart
                )
            } else {
                if (out.ok) {
                    val st = out.status
                    att.put(
                        "dl", JSONObject()
                            .put("state", "saved")
                            .put("name", att.optString("name", "file"))
                            .put("bytes", st.optLong("bytesDone", 0))
                            .put("uri", st.optString("publishedTo", ""))
                            .put("sha256", st.optString("sha256", ""))
                            .put("at", System.currentTimeMillis())
                    )
                }
                onDone?.invoke(out)
            }
        }
        return if (gated) {
            startDownloadFromChat(
                ctx, url, att.optString("name", "file"),
                att.optString("mime", ""), att.optString("sha256", ""), onDone = wrapped,
                generationAtStart = genAtStart, scopeAtStart = scopeAtStart
            )
        } else {
            startDownload(
                ctx, url, att.optString("name", "file"),
                att.optString("mime", ""), att.optString("sha256", ""), onDone = wrapped,
                generationAtStart = genAtStart, scopeAtStart = scopeAtStart
            )
        }
    }

    /**
     * NovaDownloads.attachFile (INV-491): build the attachment
     * record for a file Nova has on this phone (e.g. a finished
     * download or a bridge-saved artifact) in the shape the chat
     * transcript and the Save doors consume. The caller attaches
     * it to a message (see the MainActivity hooks in
     * work/impl-attach.md); this function only builds the record —
     * it never invents a saved state: `dl` is present only when a
     * verified publishedTo locator is supplied.
     */
    fun fileRecord(
        name: String,
        mime: String = "",
        size: Long = -1,
        url: String = "",
        publishedTo: String = "",
        sha256: String = ""
    ): JSONObject {
        val rec = JSONObject()
            .put("name", name)
            .put("mime", mime)
            .put("kind", "file")
        if (size >= 0) rec.put("size", size)
        if (url.isNotEmpty()) rec.put("url", url)
        if (sha256.isNotEmpty()) rec.put("sha256", sha256)
        if (publishedTo.isNotEmpty()) {
            rec.put(
                "dl", JSONObject()
                    .put("state", "saved")
                    .put("name", name)
                    .put("bytes", if (size >= 0) size else 0)
                    .put("uri", publishedTo)
                    .put("at", System.currentTimeMillis())
            )
        }
        return rec
    }
}
