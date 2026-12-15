package com.nova.agent

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** A shell-delta snapshot index: relative path (forward
 *  slashes, relative to the Linux root) → its stamp.
 *  (Top-level: Kotlin allows no typealias inside an object.) */
typealias ShellIndex = Map<String, NovaDeliver.FileStamp>

/**
 * NovaDeliver — DEFECT-FIX lane, Track 1 (owner phone report
 * 2026-11-22 14:36–14:54 EST; design of record:
 * the defect-fix lane's tracks/TRACK-1-DELIVERY.md §3.0 + §3.3).
 *
 * The last mile that never existed: a thing she builds ends as
 * bytes in HER private storage (her Linux tree, files/exports)
 * plus words in chat — the calculator-3d.html defect. This file
 * owns delivery: detect a produced artifact, publish a VERIFIED
 * copy to the owner's shared storage, and hand back a receipt
 * the claim path can be checked against.
 *
 * Discipline (the NovaAttach.fileRecord discipline, extended):
 * a VERIFIED [Receipt] is minted ONLY by a [VerifiedPublisher]
 * after byte-count + read-back SHA-256 verification
 * ([receiptFromReadBack] is the single mint, called only from
 * publisher implementations). Every other code path may mint a
 * FAILED receipt, or none. A save/install claim in her answer
 * is checked by the pure [claimGuard] against these receipts —
 * never against "a tool succeeded".
 *
 * Pure seams (host-fixture driven, DeliverFixture): [mimeFor],
 * [storeFor], [claimGuard], the shell-delta index
 * ([snapshotIndex] / [delta] / [isExcludedPath]), the receipt
 * JSON round-trip, [messageActionsEligible] /
 * [deleteEligibility] / [removeMessageById] (the §3.2 pure
 * helpers NovaChat's widened gate and deleteMessage delegate
 * to). Android seams: [MediaStoreVerifiedPublisher] and
 * [deliverTurnArtifacts].
 */
object NovaDeliver {

    // ---------- the receipt (§3.0) ----------

    /** Where a delivered file landed, in the owner's words. */
    enum class Store { DOWNLOADS, DOCUMENTS }

    /** VERIFIED only after read-back verification; FAILED
     *  carries the honest reason and never a checkmark. */
    enum class State { VERIFIED, FAILED }

    data class Receipt(
        val name: String,
        val mime: String,
        val bytes: Long,
        val sha256: String,
        val locator: String,
        val store: Store,
        val state: State,
        val reason: String = "",
        val at: Long = System.currentTimeMillis()
    )

    /** The message rider form: `deliver: {state, name, bytes,
     *  sha256, uri, store, at}` (+ `reason` on FAILED). */
    fun receiptJson(r: Receipt): JSONObject {
        val j = JSONObject()
            .put("state", r.state.name)
            .put("name", r.name)
            .put("bytes", r.bytes)
            .put("sha256", r.sha256)
            .put("uri", r.locator)
            .put("store", r.store.name)
            .put("at", r.at)
        if (r.reason.isNotEmpty()) j.put("reason", r.reason)
        return j
    }

    /** Parse a `deliver` rider back into a [Receipt]; null
     *  when the rider is absent or malformed. A rider whose
     *  state word is not VERIFIED parses as FAILED — an
     *  unknown state never upgrades itself. */
    fun receiptFromJson(j: JSONObject?): Receipt? {
        if (j == null) return null
        val name = j.optString("name", "")
        if (name.isEmpty()) return null
        val store = try { Store.valueOf(j.optString("store", "DOWNLOADS")) } catch (e: Exception) { Store.DOWNLOADS }
        val state = if (j.optString("state", "") == "VERIFIED") State.VERIFIED else State.FAILED
        return Receipt(
            name = name,
            mime = j.optString("mime", mimeFor(name)),
            bytes = j.optLong("bytes", 0),
            sha256 = j.optString("sha256", ""),
            locator = j.optString("uri", ""),
            store = store,
            state = state,
            reason = j.optString("reason", ""),
            at = j.optLong("at", 0)
        )
    }

    /** The folder word the owner can find the file by. */
    fun storeWord(store: Store): String = when (store) {
        Store.DOWNLOADS -> "Downloads"
        Store.DOCUMENTS -> "Documents"
    }

    /** The code-authored delivery line (§3.3(i)) — authored
     *  here, never by the model. FAILED never reads as success. */
    fun deliveryLine(r: Receipt): String = when (r.state) {
        State.VERIFIED ->
            "Saved ${r.name} to ${storeWord(r.store)} — ${r.bytes} bytes, verified."
        State.FAILED ->
            "I built ${r.name} but saving it to your phone failed: ${r.reason.ifEmpty { "the save did not verify" }}. " +
                "It's still in my workspace — say 'try saving it again'."
    }

    // ---------- routing table (§3.0, pure) ----------

    fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "apk" -> "application/vnd.android.package-archive"
        "html", "htm" -> "text/html"
        "pdf" -> "application/pdf"
        "txt", "log", "md" -> "text/plain"
        "json" -> "application/json"
        "zip" -> "application/zip"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp3" -> "audio/mpeg"
        "mp4" -> "video/mp4"
        "csv" -> "text/csv"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else -> "application/octet-stream"
    }

    /**
     * The folder a built file is delivered to. Freeze decision
     * of record (TRACK-1 §3.0(iv), recommendation taken):
     * EVERYTHING owner-facing goes to Downloads — one folder he
     * has to look in, named by the receipt in words. The one
     * exception: when the record names Documents
     * ([requestedStore] — the model/owner's own word for this
     * artifact, e.g. a turn record carrying "Documents"), the
     * file goes to Documents. Pure; the table is one place.
     */
    fun storeFor(name: String, mime: String, requestedStore: String? = null): Store {
        if (requestedStore != null && requestedStore.contains("document", ignoreCase = true)) {
            return Store.DOCUMENTS
        }
        return Store.DOWNLOADS
    }

    /** Two-argument convenience over [storeFor]. */
    fun storeFor(name: String, mime: String): Store = storeFor(name, mime, null)

    // ---------- hashing (pure) ----------

    fun sha256Hex(bytes: ByteArray): String = NovaSkills.sha256Hex(bytes)

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    // ---------- the publisher seam (§3.0) ----------

    /**
     * The verified-publish seam: ONE production implementation
     * ([MediaStoreVerifiedPublisher]); the host fixture drives
     * a fake writing to a temp dir. Implementations MUST mint
     * their VERIFIED receipt through [receiptFromReadBack]
     * (or its streamed form [receiptFromReadBackDigest],
     * §OOM) after reading the published copy back — no implementation
     * may construct a VERIFIED receipt any other way.
     */
    interface VerifiedPublisher {
        /** Publish [src] under [name] to [store]; never throws —
         *  failure comes back as a FAILED [Receipt]. */
        fun publish(src: File, name: String, mime: String, store: Store): Receipt

        /** Publish in-memory [bytes] under [name] to [store]
         *  (the materialised-html-fence road). Never throws. */
        fun publishBytes(bytes: ByteArray, name: String, mime: String, store: Store): Receipt
    }

    /**
     * THE single VERIFIED mint. Given what was sent
     * ([expectedBytes] / [expectedSha256]) and what was read
     * back from the published location ([readBack] — null when
     * the read-back itself failed), returns a VERIFIED receipt
     * only when byte count AND hash match exactly; otherwise a
     * FAILED receipt naming why. Publisher implementations
     * call this and nothing else to decide their state.
     */
    /** vc212 amendment §OOM: the read-back verdict from a
     *  STREAMED digest (byte count + SHA-256 gathered in
     *  chunks) — the same verdict receiptFromReadBack
     *  gives, without ever holding the published body in
     *  memory. The pre-amendment publish read the whole
     *  copy back with readBytes(): delivering a body of
     *  the Everything-export class (~420 MB) attempted a
     *  single allocation of the body's size — the crash
     *  loop's fingerprint (421,790,680 bytes). [readable]
     *  false names an unreadable copy, the old null case. */
    fun receiptFromReadBackDigest(
        name: String, mime: String, store: Store, locator: String,
        expectedBytes: Long, expectedSha256: String,
        backBytes: Long, backSha256: String, readable: Boolean
    ): Receipt {
        if (!readable) {
            return Receipt(name, mime, expectedBytes, expectedSha256, "", store, State.FAILED,
                reason = "the published copy could not be read back for verification")
        }
        return when {
            backBytes != expectedBytes ->
                Receipt(name, mime, expectedBytes, expectedSha256, "", store, State.FAILED,
                    reason = "the published copy has $backBytes bytes, expected $expectedBytes")
            backSha256 != expectedSha256 ->
                Receipt(name, mime, expectedBytes, expectedSha256, "", store, State.FAILED,
                    reason = "the published copy failed read-back verification")
            else ->
                Receipt(name, mime, expectedBytes, expectedSha256, locator, store, State.VERIFIED)
        }
    }

    fun receiptFromReadBack(
        name: String, mime: String, store: Store, locator: String,
        expectedBytes: Long, expectedSha256: String, readBack: ByteArray?
    ): Receipt {
        if (readBack == null) {
            return Receipt(name, mime, expectedBytes, expectedSha256, "", store, State.FAILED,
                reason = "the published copy could not be read back for verification")
        }
        val backHash = sha256Hex(readBack)
        return when {
            readBack.size.toLong() != expectedBytes ->
                Receipt(name, mime, expectedBytes, expectedSha256, "", store, State.FAILED,
                    reason = "the published copy has ${readBack.size} bytes, expected $expectedBytes")
            backHash != expectedSha256 ->
                Receipt(name, mime, expectedBytes, expectedSha256, "", store, State.FAILED,
                    reason = "the published copy failed read-back verification")
            else ->
                Receipt(name, mime, expectedBytes, expectedSha256, locator, store, State.VERIFIED)
        }
    }

    /** A FAILED receipt — the only receipt non-publisher code
     *  may mint. */
    fun failedReceipt(name: String, mime: String, store: Store, reason: String, bytes: Long = 0, sha256: String = ""): Receipt {
        // BUILD 95: every publish failure returns through
        // this one door, so the delivery's hit on its own
        // blocker records here, once per failed publish.
        NovaBlockerLog.programHit(
            "delivery-failed", "deliver · publish", "$name — $reason",
            "publish the delivery", "the delivery did not go out"
        )
        return failedReceiptBody(name, mime, store, reason, bytes, sha256)
    }

    private fun failedReceiptBody(name: String, mime: String, store: Store, reason: String, bytes: Long = 0, sha256: String = ""): Receipt =
        Receipt(name, mime, bytes, sha256, "", store, State.FAILED, reason = reason)

    /**
     * The production publisher: NovaAttach.publishViaMediaStore
     * (NovaAttach.kt:2074) extended to a chosen folder —
     * MediaStore Files insert, IS_PENDING=1, copy, byte-count +
     * read-back SHA-256 verification, IS_PENDING=0 only on
     * match, entry deleted on any mismatch/error. The pre-29
     * leg refuses honestly, mirroring NovaChatExport.saveBytes:
     * this publisher never writes an unverified public copy.
     */
    class MediaStoreVerifiedPublisher(private val ctx: Context) : VerifiedPublisher {

        override fun publish(src: File, name: String, mime: String, store: Store): Receipt {
            if (!src.isFile) {
                return failedReceipt(name, mime, store, "the built file is not in my workspace anymore", 0, "")
            }
            val bytes = src.length()
            val sha = try { sha256Hex(src) } catch (e: Exception) {
                return failedReceipt(name, mime, store, "reading the built file failed: ${e.message}", bytes, "")
            }
            return publishVerified(name, mime, store, bytes, sha) { out ->
                FileInputStream(src).use { input -> input.copyTo(out) }
            }
        }

        override fun publishBytes(bytes: ByteArray, name: String, mime: String, store: Store): Receipt {
            val sha = sha256Hex(bytes)
            return publishVerified(name, mime, store, bytes.size.toLong(), sha) { out ->
                out.write(bytes)
                out.flush()
            }
        }

        private fun publishVerified(
            name: String, mime: String, store: Store,
            expectedBytes: Long, expectedSha256: String,
            writeTo: (java.io.OutputStream) -> Unit
        ): Receipt {
            if (Build.VERSION.SDK_INT < 29) {
                // NovaChatExport.saveBytes' honest refusal, in
                // its wording's shape: below 29 this publisher
                // would need the storage permission to write a
                // public copy it can read back and verify.
                return failedReceipt(name, mime, store,
                    "On this Android version, saving to ${storeWord(store)} needs the storage " +
                        "permission, which Nova does not have — nothing was published.",
                    expectedBytes, expectedSha256)
            }
            val relPath = when (store) {
                Store.DOWNLOADS -> Environment.DIRECTORY_DOWNLOADS
                Store.DOCUMENTS -> Environment.DIRECTORY_DOCUMENTS
            }
            val cr = ctx.contentResolver
            val cv = ContentValues()
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val collection = MediaStore.Files.getContentUri("external")
            val uri = try {
                cr.insert(collection, cv)
            } catch (e: Exception) {
                null
            } ?: return failedReceipt(name, mime, store,
                "Android's media store refused the file", expectedBytes, expectedSha256)
            try {
                val out = cr.openOutputStream(uri)
                    ?: throw java.io.IOException("no output stream for the media store entry")
                out.use { o -> writeTo(o) }
                // §OOM read-back, STREAMED: digest + count in
                // 64 KB chunks — the published body is never
                // held whole, however large the delivery.
                var backBytes = 0L
                var backSha = ""
                var readable = false
                try {
                    cr.openInputStream(uri)?.use { ins ->
                        val md = java.security.MessageDigest.getInstance("SHA-256")
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            md.update(buf, 0, n)
                            backBytes += n
                        }
                        backSha = md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
                        readable = true
                    }
                } catch (e: Exception) {
                    readable = false
                }
                val receipt = receiptFromReadBackDigest(
                    name, mime, store, uri.toString(), expectedBytes, expectedSha256,
                    backBytes, backSha, readable
                )
                if (receipt.state != State.VERIFIED) {
                    try { cr.delete(uri, null, null) } catch (ignored: Exception) { }
                    return receipt
                }
                val done = ContentValues()
                done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                cr.update(uri, done, null, null)
                return receipt
            } catch (e: Exception) {
                try { cr.delete(uri, null, null) } catch (ignored: Exception) { }
                return failedReceipt(name, mime, store,
                    e.message ?: "the save failed", expectedBytes, expectedSha256)
            }
        }
    }

    // ---------- claim guard (§3.0 / §3.3, pure) ----------

    private val LOCATION_WORDS = listOf("documents", "downloads", "your phone", "storage", "device")

    /** Verbs that claim a transfer to the owner BY THEMSELVES
     *  (installed / delivered / uploaded / published — each
     *  names his device as the destination). "saved" is NOT
     *  one: it claims a delivery only beside a location word
     *  ("saved … to your Documents"), so "I saved the draft in
     *  the app" stays clean (§5 leg 4). */
    private val STRONG_DELIVERY_VERBS = listOf("installed", "delivered", "uploaded", "published")
    private val FILE_NAME_RE = Regex("""[A-Za-z0-9][A-Za-z0-9._-]*\.[A-Za-z0-9]{1,5}\b""")

    /**
     * THE PURE CLAIM GUARD. Flags a first-person save / install
     * / deliver claim in [answerText] that this turn's
     * [receipts] do not back:
     *  - the claim sentence names a storage location
     *    (Documents / Downloads / "your phone" / storage /
     *    device) or uses an install/deliver verb, AND
     *  - no VERIFIED receipt backs it: when the sentence names
     *    a file, the receipt must be FOR THAT FILE; when it
     *    names Documents/Downloads, the receipt must be in
     *    THAT store (a Downloads receipt never backs a
     *    Documents claim — the calculator defect's exact shape);
     *    a FAILED receipt backs nothing.
     * A completion claim with no storage location and no
     * delivery verb ("I saved the draft in the app") is not a
     * delivery claim and stays clean. Findings are plain
     * fragments in the NovaLoop.claimFindings form, for the
     * settle seam to journal beside them.
     */
    fun claimGuard(answerText: String, receipts: List<Receipt>): List<String> {
        if (answerText.isBlank()) return emptyList()
        val findings = ArrayList<String>()
        val sentences = answerText.split(Regex("""(?<=[.!?])\s+|\n+"""))
        for (raw in sentences) {
            val s = raw.trim()
            if (s.isEmpty()) continue
            val low = s.lowercase()
            // First-person completion claim, NovaLoop's family.
            val verb = NovaLoop.COMPLETION_VERBS.firstOrNull { v ->
                Regex("""\bi(?:'ve|’ve| have)?\s+(?:have\s+)?$v\b""").containsMatchIn(low)
            } ?: continue
            val claimedStore: Store? = when {
                low.contains("documents") -> Store.DOCUMENTS
                low.contains("downloads") -> Store.DOWNLOADS
                else -> null
            }
            val hasLocation = LOCATION_WORDS.any { low.contains(it) }
            val hasDeliveryVerb = STRONG_DELIVERY_VERBS.contains(verb)
            if (!hasLocation && !hasDeliveryVerb) continue
            val namedFile = FILE_NAME_RE.find(s)?.value
            val backed = receipts.any { r ->
                r.state == State.VERIFIED &&
                    (namedFile == null || r.name.equals(namedFile, ignoreCase = true)) &&
                    (claimedStore == null || r.store == claimedStore)
            }
            if (!backed) {
                val what = when {
                    namedFile != null && claimedStore != null ->
                        "\"$verb\" $namedFile to ${storeWord(claimedStore)}"
                    namedFile != null -> "\"$verb\" $namedFile"
                    claimedStore != null -> "\"$verb\" to ${storeWord(claimedStore)}"
                    else -> "\"$verb\" to your phone's storage"
                }
                findings.add(
                    "the output claims a delivery ($what) with no VERIFIED delivery " +
                        "receipt for it in this turn — the claim has no verified save behind it"
                )
            }
        }
        return findings
    }

    // ---------- shell-delta index (§3.3 source 2, pure seams) ----------

    /** One indexed file: path relative to the Linux root
     *  (forward slashes), size, last-modified millis. */
    data class FileStamp(val path: String, val size: Long, val mtime: Long)

    /** A file the delta judges a delivery candidate. */
    data class Candidate(val path: String, val size: Long, val mtime: Long)

    /** The delta outcome: the candidates, plus the paths left
     *  out ONLY for exceeding the size cap (named, never
     *  silently dropped). */
    data class Delta(val candidates: List<Candidate>, val overCap: List<String>)

    /** Per-file size cap for shell-delta candidates (256 MB —
     *  a produced page/zip/app-support file fits; a toolchain
     *  blob does not ride the delivery road). Build-output APKs
     *  do NOT pass through this cap (source 1, §3.3). */
    const val SHELL_DELTA_MAX_FILE_BYTES: Long = 256L * 1024 * 1024

    /** Index-size guard: at most this many files are indexed;
     *  beyond it the walk stops adding (the delta stays sound
     *  for everything indexed). */
    const val SHELL_INDEX_MAX_FILES: Int = 4000

    /** At most this many candidates ride one turn's delivery. */
    const val SHELL_DELTA_MAX_CANDIDATES: Int = 32

    /**
     * Path segments that are never delivery candidates: her
     * own system dirs inside the Linux root (TRACK-1 §3.3 —
     * "source/, indexes/, jobs/, toolchain paths"), VCS and
     * dependency/cache trees. Pure constant + predicate,
     * fixture-tested.
     */
    val EXCLUDED_SEGMENTS: Set<String> = setOf(
        "source", "indexes", "jobs", ".git", ".gradle", "toolchain",
        "node_modules", ".cache", "__pycache__"
    )

    fun isExcludedPath(relPath: String): Boolean {
        val parts = relPath.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return true
        return parts.any { it in EXCLUDED_SEGMENTS }
    }

    /**
     * THE PURE DELTA. New files (in [after], not in [before])
     * and changed files (size or mtime moved) are candidates,
     * minus excluded paths, minus over-cap files (reported in
     * [Delta.overCap]), capped at [SHELL_DELTA_MAX_CANDIDATES]
     * in path order. Deleted files are never candidates.
     */
    fun delta(before: ShellIndex, after: ShellIndex): Delta {
        val candidates = ArrayList<Candidate>()
        val overCap = ArrayList<String>()
        for (path in after.keys.sorted()) {
            if (isExcludedPath(path)) continue
            val a = after.getValue(path)
            val b = before[path]
            if (b != null && b.size == a.size && b.mtime == a.mtime) continue
            if (a.size > SHELL_DELTA_MAX_FILE_BYTES) {
                overCap.add(path)
                continue
            }
            if (candidates.size < SHELL_DELTA_MAX_CANDIDATES) {
                candidates.add(Candidate(path, a.size, a.mtime))
            }
        }
        return Delta(candidates, overCap)
    }

    /** Snapshot the (path, size, mtime) index of [root]'s
     *  tree — the Android seam over the pure [delta]. Bounded
     *  by [SHELL_INDEX_MAX_FILES]; unreadable entries are
     *  skipped, never fatal. */
    fun snapshotIndex(root: File): ShellIndex {
        val out = LinkedHashMap<String, FileStamp>()
        if (!root.isDirectory) return out
        val stack = ArrayList<File>()
        stack.add(root)
        while (stack.isNotEmpty() && out.size < SHELL_INDEX_MAX_FILES) {
            val dir = stack.removeAt(stack.size - 1)
            val children = try { dir.listFiles() } catch (e: Exception) { null } ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name in EXCLUDED_SEGMENTS) continue
                    stack.add(child)
                } else if (child.isFile) {
                    if (out.size >= SHELL_INDEX_MAX_FILES) break
                    val rel = child.relativeTo(root).path.replace(File.separatorChar, '/')
                    out[rel] = FileStamp(rel, child.length(), child.lastModified())
                }
            }
        }
        return out
    }

    // ---------- §3.2 pure helpers (NovaChat delegates) ----------

    /** The widened actions gate (TRACK-1 §3.2): his messages
     *  AND hers carry Copy / Share / Reply / Delete; notes
     *  never do (system narration; several carry option/card
     *  riders whose "reply" makes no sense — decision of
     *  record, §3.2). NovaChat.showsMessageActions delegates
     *  here so the fixture pins the same truth the face reads. */
    fun messageActionsEligible(kind: String): Boolean = kind == "nova" || kind == "user"

    /** Why a delete may not run, or "ok": refuses while a turn
     *  is busy, while the message is the live reveal target,
     *  and when the id names no stored message. Pure. */
    fun deleteEligibility(busy: Boolean, isRevealTarget: Boolean, exists: Boolean): String = when {
        busy -> "busy"
        isRevealTarget -> "reveal"
        !exists -> "missing"
        else -> "ok"
    }

    /**
     * Remove exactly the message with [id] from [messages];
     * true when one was removed. Riders die with the object
     * (they live on it); a published file in the owner's
     * storage is NEVER touched by this — the receipt stays
     * true, the card is simply gone. Pure over the array;
     * NovaChat.deleteMessage wraps it with the store save.
     */
    fun removeMessageById(messages: JSONArray, id: String): Boolean {
        for (i in 0 until messages.length()) {
            val m = messages.optJSONObject(i) ?: continue
            if (m.optString("id") == id) {
                messages.remove(i)
                return true
            }
        }
        return false
    }

    // ---------- message-embedded artifacts (§3.1 case (ii)) ----------

    /** Is this fenced block an HTML page? A declared `html`
     *  lang, or an untagged fence whose content opens with
     *  `<!DOCTYPE` / `<html`. Pure. */
    fun isHtmlBlock(seg: NovaMark.Seg): Boolean {
        if (!seg.code || !seg.block) return false
        val lang = seg.lang?.lowercase()
        if (lang == "html" || lang == "htm") return true
        if (lang != null) return false
        val head = seg.text.trimStart().lowercase()
        return head.startsWith("<!doctype") || head.startsWith("<html")
    }

    /** The single html block of [text], or null when there is
     *  not exactly one (§3.1 case (ii) fires on exactly one). */
    fun singleHtmlBlock(text: String): NovaMark.Seg? {
        val html = NovaMark.codeBlocks(text).filter { isHtmlBlock(it) }
        return if (html.size == 1) html[0] else null
    }

    /** A file name for materialised HTML: the <title> slug,
     *  else the first <h1> slug, else `page-<ts>.html`. Pure. */
    fun htmlFileName(source: String, nowMs: Long): String {
        fun slug(raw: String): String =
            raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trim('-')
        val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(source)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
        val h1 = Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(source)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
        val s = slug(title).ifEmpty { slug(h1) }
        return if (s.isEmpty()) "page-$nowMs.html" else "$s.html"
    }

    /** The lang → extension table for a code block's
     *  "Save as file" road (§3.2). Pure. */
    fun extensionForLang(lang: String?): String = when (lang?.lowercase()) {
        "kotlin", "kt" -> "kt"
        "java" -> "java"
        "python", "py" -> "py"
        "html", "htm" -> "html"
        "javascript", "js" -> "js"
        "typescript", "ts" -> "ts"
        "json" -> "json"
        "xml" -> "xml"
        "bash", "sh", "shell" -> "sh"
        "css" -> "css"
        "markdown", "md" -> "md"
        null, "" -> "txt"
        else -> "txt"
    }

    // ---------- the delivery hook (§3.3) ----------

    /** What the settle seam hands the hook. Every field is
     *  optional; the hook collects from whichever sources the
     *  turn actually has. [shellBefore] is the index
     *  runShellTool's wrap captured before submit (the last
     *  shell call's pair wins — see the IMPL note). */
    data class TurnRecord(
        val apkName: String = "",
        val exportsDir: File? = null,
        val linuxRoot: File? = null,
        val shellBefore: ShellIndex? = null,
        val shellAfter: ShellIndex? = null,
        val settlingText: String = "",
        val settlingMessageId: String = "",
        val namedStore: String? = null,
        val postNotes: Boolean = true
    )

    /** One candidate's delivery outcome: the receipt, the
     *  rider data for its card (installCard / htmlCard JSON,
     *  when its kind carries one), and the code-authored note
     *  line. [sourcePath] is the retry entry point's handle. */
    data class Outcome(
        val candidateName: String,
        val receipt: Receipt,
        val installCard: JSONObject? = null,
        val htmlCard: JSONObject? = null,
        val noteText: String,
        val sourcePath: String = ""
    )

    data class DeliveryReport(
        val outcomes: List<Outcome>,
        val receipts: List<Receipt>,
        val claimFindings: List<String>
    )

    /** The most recent shell run's before/after indexes,
     *  handed from NovaChatDoors.runShellTool's delta wrap
     *  (IMPL note E) to the settle seam (IMPL note C): the
     *  wrap calls [noteShellDelta] as the run settles; the
     *  settle seam takes the pair ONCE via [takeShellDelta]
     *  into its TurnRecord. A pair is consumed by exactly one
     *  settle; a turn with no shell run takes nulls.
     *
     *  MULTI-JOB FREEZE 1 (vc164): the slot also carries the
     *  PRODUCING turn's id, stamped from the note-time owner
     *  scope (NovaSteps.currentOwnerKey — the attribution
     *  pattern the diff registry uses). With several jobs
     *  running at once, one global slot could otherwise be
     *  consumed by a sibling job's settle: the keyed take
     *  [takeShellDelta] (ownerKey) hands the pair only to
     *  the turn that produced it — a sibling's take reads
     *  nulls and the slot stands for its own turn. */
    @Volatile private var pendingShellBefore: ShellIndex? = null
    @Volatile private var pendingShellAfter: ShellIndex? = null
    @Volatile private var pendingShellTurnId: String? = null

    fun noteShellDelta(before: ShellIndex, after: ShellIndex) {
        pendingShellBefore = before
        pendingShellAfter = after
        pendingShellTurnId = NovaSteps.currentOwnerKey()
    }

    fun takeShellDelta(): Pair<ShellIndex?, ShellIndex?> {
        val pair = pendingShellBefore to pendingShellAfter
        pendingShellBefore = null
        pendingShellAfter = null
        pendingShellTurnId = null
        return pair
    }

    /** The keyed take: the pair goes only to the turn that
     *  produced it. A sibling job's settle reads nulls and
     *  the slot stands untouched for its own turn. */
    fun takeShellDelta(ownerKey: String): Pair<ShellIndex?, ShellIndex?> {
        if (pendingShellBefore == null && pendingShellAfter == null) {
            return null to null
        }
        if (pendingShellTurnId != ownerKey) return null to null
        return takeShellDelta()
    }

    /** The most recent build_project tool success, handed
     *  from NovaChatDoors.buildProjectTool to the settle seam
     *  in the same one-shot idiom as the shell delta above:
     *  the tool calls [noteBuildDelivery] when a build job
     *  settles BUILD_OK inside its in-turn window; the settle
     *  seam takes the pair ONCE via [takeBuildDelivery] into
     *  its TurnRecord, so the finished APK rides source 1 of
     *  [deliverTurnArtifacts] (build outputs) and is published
     *  + carded with the settling answer — the complete
     *  package in the same turn (APP-BUILD lane, 2026-11-23).
     *  A pair is consumed by exactly one settle; a turn with
     *  no finished build takes nulls.
     *
     *  MULTI-JOB FREEZE 1 (vc164): the producing turn's id
     *  stands beside the pair, exactly as on the shell-delta
     *  slot above — the keyed take [takeBuildDelivery]
     *  (ownerKey) hands the delivery only to the job that
     *  built it; a sibling's settle reads nulls and the
     *  pair stands for its own job. */
    @Volatile private var pendingBuildApk: String? = null
    @Volatile private var pendingBuildExports: File? = null
    @Volatile private var pendingBuildTurnId: String? = null

    fun noteBuildDelivery(apkName: String, exportsDir: File) {
        pendingBuildApk = apkName
        pendingBuildExports = exportsDir
        pendingBuildTurnId = NovaSteps.currentOwnerKey()
    }

    fun takeBuildDelivery(): Pair<String?, File?> {
        val pair = pendingBuildApk to pendingBuildExports
        pendingBuildApk = null
        pendingBuildExports = null
        pendingBuildTurnId = null
        return pair
    }

    /** The keyed take: the pair goes only to the turn that
     *  produced it. A sibling job's settle reads nulls and
     *  the slot stands untouched for its own turn. */
    fun takeBuildDelivery(ownerKey: String): Pair<String?, File?> {
        if (pendingBuildApk == null && pendingBuildExports == null) {
            return null to null
        }
        if (pendingBuildTurnId != ownerKey) return null to null
        return takeBuildDelivery()
    }

    /** Failed deliveries remembered (name → source path) so
     *  "try saving it again" and the htmlCard's retry tap have
     *  a road. In-memory only — a restart loses the handle,
     *  never the file. */
    private val retrySources = LinkedHashMap<String, String>()

    /** The retry entry point (§3.3 failure leg): re-run the
     *  verified publisher for a remembered failed delivery.
     *  Null when no source is remembered under [name]. */
    fun retryDelivery(ctx: Context, name: String): Outcome? {
        val srcPath = retrySources[name] ?: return null
        val src = File(srcPath)
        val mime = mimeFor(name)
        val store = storeFor(name, mime)
        val receipt = MediaStoreVerifiedPublisher(ctx).publish(src, name, mime, store)
        return outcomeFor(name, receipt, src)
    }

    /** The htmlCard retry tap's road, by file name. */
    fun retryPublishByName(act: Context, name: String): String {
        val outcome = retryDelivery(act, name)
            ?: return "I don't have $name in my workspace to retry the save."
        return outcome.noteText
    }

    private fun outcomeFor(name: String, receipt: Receipt, src: File?): Outcome {
        if (receipt.state == State.FAILED) {
            if (src != null) retrySources[name] = src.absolutePath
            return Outcome(name, receipt, noteText = deliveryLine(receipt), sourcePath = src?.absolutePath ?: "")
        }
        retrySources.remove(name)
        val lower = name.lowercase()
        return when {
            lower.endsWith(".apk") -> Outcome(
                name, receipt,
                installCard = installCardJson(name, receipt, src),
                noteText = deliveryLine(receipt),
                sourcePath = src?.absolutePath ?: ""
            )
            lower.endsWith(".html") || lower.endsWith(".htm") -> Outcome(
                name, receipt,
                htmlCard = htmlCardJson(name, receipt, ""),
                noteText = deliveryLine(receipt),
                sourcePath = src?.absolutePath ?: ""
            )
            else -> Outcome(name, receipt, noteText = deliveryLine(receipt), sourcePath = src?.absolutePath ?: "")
        }
    }

    /** The installCard rider (§3.3): {apkName, packageName,
     *  versionName, bytes, sha256, uri}. Package facts are read
     *  from the built file itself; unreadable facts ride empty,
     *  never invented. */
    fun installCardJson(apkName: String, receipt: Receipt, src: File?): JSONObject {
        var pkg = ""
        var ver = ""
        if (src != null) {
            try {
                val ctx = NovaChat.appCtx
                val pi = ctx.packageManager.getPackageArchiveInfo(src.absolutePath, 0)
                if (pi != null) {
                    pkg = pi.packageName ?: ""
                    ver = pi.versionName ?: ""
                }
            } catch (e: Exception) { }
        }
        return JSONObject()
            .put("apkName", apkName)
            .put("packageName", pkg)
            .put("versionName", ver)
            .put("bytes", receipt.bytes)
            .put("sha256", receipt.sha256)
            .put("uri", receipt.locator)
    }

    /** The htmlCard rider (§3.1): {name, uri, bytes, sha256,
     *  sourceMsgId}. */
    fun htmlCardJson(name: String, receipt: Receipt, sourceMsgId: String): JSONObject =
        JSONObject()
            .put("name", name)
            .put("uri", receipt.locator)
            .put("bytes", receipt.bytes)
            .put("sha256", receipt.sha256)
            .put("sourceMsgId", sourceMsgId)

    /**
     * THE DELIVERY HOOK (§3.3) — one settle-time pass over the
     * turn's produced artifacts, in source order:
     *  1. build outputs ([TurnRecord.apkName], already in
     *     files/exports);
     *  2. shell-produced files (the before/after delta);
     *  3. the message-embedded single-html-fence case
     *     (materialised to a file, then published, so the card
     *     always fronts a real verified file).
     * Every candidate is published through the verified
     * publisher and gets its default action (§3.3): apk →
     * installCard rider data; html → htmlCard rider data;
     * anything else → the receipt for the attachment record.
     * Code-authored delivery notes are posted here (a following
     * note carrying the card riders, via appendMessage's
     * verbatim merge) when [TurnRecord.postNotes] is set; the
     * returned [DeliveryReport] carries the same riders +
     * receipts + claimGuard findings for a coordinator seam
     * that would rather attach them to the settling message
     * itself. Worker-thread callers only (publishing does file
     * IO); the settle seam and narratePhoneBuild both qualify.
     *
     * ASSUMPTION (IMPL-1-DELIVERY note A1): there is no public
     * "mutate a stored message's riders" seam in NovaChat, so
     * riders ride a FOLLOWING note posted by this hook, not the
     * settling message; the coordinator snippet in the IMPL
     * note shows the pre-append variant if that is preferred.
     */
    fun deliverTurnArtifacts(ctx: Context, turn: TurnRecord): DeliveryReport {
        val publisher = MediaStoreVerifiedPublisher(ctx)
        val outcomes = ArrayList<Outcome>()
        val seen = HashSet<String>()

        fun deliverFile(src: File, displayName: String) {
            val key = displayName.lowercase()
            if (!seen.add(key)) return
            val mime = mimeFor(displayName)
            val store = storeFor(displayName, mime, turn.namedStore)
            val receipt = publisher.publish(src, displayName, mime, store)
            outcomes.add(outcomeFor(displayName, receipt, src))
        }

        // 1. Build outputs.
        if (turn.apkName.isNotEmpty() && turn.exportsDir != null) {
            deliverFile(File(turn.exportsDir, turn.apkName), turn.apkName)
        }

        // 2. Shell-produced files (directory delta).
        if (turn.linuxRoot != null && turn.shellBefore != null && turn.shellAfter != null) {
            val d = delta(turn.shellBefore, turn.shellAfter)
            for (c in d.candidates) {
                // Owner routing law (2026-12-14): built apps stay on
                // the phone; every other shell-produced file stays
                // off phone storage (it lives on the Mac / Obsidian).
                val nm = c.path.substringAfterLast('/').lowercase()
                if (nm.endsWith(".apk") || nm.endsWith(".aab")) {
                    deliverFile(File(turn.linuxRoot, c.path), c.path.substringAfterLast('/'))
                }
            }
        }

        // 3. Message-embedded single html fence.
        if (turn.settlingText.isNotEmpty()) {
            val block = singleHtmlBlock(turn.settlingText)
            if (block != null) {
                val name = htmlFileName(block.text, System.currentTimeMillis())
                if (seen.add(name.lowercase())) {
                    val mime = mimeFor(name)
                    val store = storeFor(name, mime, turn.namedStore)
                    val bytes = block.text.toByteArray(Charsets.UTF_8)
                    val receipt = publisher.publishBytes(bytes, name, mime, store)
                    val outcome = if (receipt.state == State.VERIFIED) {
                        Outcome(name, receipt,
                            htmlCard = htmlCardJson(name, receipt, turn.settlingMessageId),
                            noteText = deliveryLine(receipt))
                    } else {
                        // Materialise the source into her exports
                        // so the retry road has a file to re-run.
                        var srcPath = ""
                        try {
                            val dir = turn.exportsDir ?: File(ctx.filesDir, "exports")
                            dir.mkdirs()
                            val f = File(dir, name)
                            f.writeBytes(bytes)
                            srcPath = f.absolutePath
                            retrySources[name] = srcPath
                        } catch (e: Exception) { }
                        Outcome(name, receipt, noteText = deliveryLine(receipt), sourcePath = srcPath)
                    }
                    outcomes.add(outcome)
                }
            }
        }

        // Code-authored notes + riders (never the model's words).
        if (turn.postNotes) {
            for (o in outcomes) {
                try {
                    val extra = JSONObject().put("deliver", receiptJson(o.receipt))
                    if (o.installCard != null) extra.put("installCard", o.installCard)
                    if (o.htmlCard != null) extra.put("htmlCard", o.htmlCard)
                    NovaChat.appendMessage("note", o.noteText, extra)
                } catch (e: Exception) { }
            }
        }

        val receipts = outcomes.map { it.receipt }
        val findings = if (turn.settlingText.isNotEmpty()) {
            claimGuard(turn.settlingText, receipts)
        } else {
            emptyList()
        }
        return DeliveryReport(outcomes, receipts, findings)
    }
}
