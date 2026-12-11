package com.nova.agent

import java.io.File

/**
 * NovaToolRecord — vc108 / v15.5.21, Mechanism 3 (tool-result
 * pruning): the durable home for a tool result's FULL output.
 *
 * A tool result is captured here AT PRODUCTION TIME — in the
 * turn loops immediately after executeTool returns, before the
 * result is appended to the turn's carried array — so the
 * pruning seam (NovaChat.pruneStaleToolResults) may later fold
 * the carried copy to a one-line marker whose pointer names
 * this record, and a later turn can re-read the full output
 * through the retrieval door (NovaRetrieval's stage-2 RESULTS
 * scan reads this store through [listNewest] / [read] only).
 * A result whose capture write failed is NEVER pruned (the
 * loops mark only captured entries; see NovaChat).
 *
 * Layout (the fixed vc108 contract, NovaArchive idiom —
 * dir-based, no Android Context in the core):
 *
 *     <storeDir>/archive/tool-results/<chatId>/<toolCallId>.txt
 *
 * File form: ONE capture header line, then the result text
 * verbatim:
 *
 *     #!nova-tool-record v1 tool=<toolName> ts=<millis> chars=<n> retrieved_at=<millis> source=<toolName>
 *     (the retrieved_at / source tokens are LD-5's §5 stamp;
 *     pre-LD-5 records carry neither and read as before)
 *     <result text, byte-identical>
 *
 * [read] strips the header when present and returns the result
 * text alone, so a record written by [write] reads back
 * byte-identical to what was captured. A BARE .txt planted at
 * the contract path (no header) is a record too: [read]
 * returns its body verbatim and [listNewest] derives its tool
 * name from the body's first line — the body's first word is
 * the tool that ran ("shell ran: ..." -> "shell") — with the
 * capture header as the primary source for records this
 * writer made.
 *
 * Lifecycle — joins the archive family: the store's total
 * size is capped at [CAP_BYTES] (64 MB, the NovaArchive
 * snapshot idiom's number) under archive/tool-results;
 * pruning is oldest-first, each prune journalled like
 * NovaArchive's ("archive" / "prune"), and the newest chat's
 * records are never pruned while that chat is live (the
 * caller names the live chat; the chat holding the newest
 * record is protected besides, and the single newest record
 * is never pruned — NovaArchive's size>1 guard, same shape).
 *
 * The no-dir doors ([listNewest] / [read] / [capture])
 * resolve the store home from the loaded store
 * (NovaStore.currentFile's parent dir), per the contract
 * NovaRetrieval codes against; the dir-based overloads are
 * the host-fixture seams.
 *
 * vc116 (the cabinet — tiered retrieval): the scan is now
 * honest about scan-then-read. [listNewest] reads only a
 * bounded head of each file ([SCAN_PREFIX_CHARS] — the header
 * line plus the first body line), takes `chars` from the
 * header's `chars=` token when a header is present (else the
 * file length — a bare record's whole file is its body), and
 * carries that first body line on the entry as its scan
 * summary. A body is opened beyond that head only through
 * [readPrefix] (a bounded prefix of the body) or the full
 * [read]. Records are immutable after capture, so a label
 * derived from the header + first line can never go stale.
 */
object NovaToolRecord {

    const val CAP_BYTES: Long = 64L * 1024 * 1024

    const val HEADER_PREFIX: String = "#!nova-tool-record v1"

    /** vc116 scan bound: [listNewest] reads at most this many
     *  chars from the head of a record file — enough for the
     *  header line plus the first body line — and stops at the
     *  end of that first body line when it comes sooner. No
     *  whole-file read ever happens on the listing path. */
    const val SCAN_PREFIX_CHARS: Int = 1_024

    data class Entry(
        val chatId: String,
        val toolCallId: String,
        val toolName: String,
        val ts: Long,
        val chars: Int,
        /** The record's scan summary (its L0 line): the first
         *  non-blank line of the body, read from the bounded
         *  head only. Empty when the head holds no body line. */
        val summaryLine: String = ""
    )

    /** One record as [readPrefix] returns it: the header's
     *  facts (tool name, capture ts, full body char count —
     *  the header's `chars=` token, else the file length for a
     *  bare record) plus a bounded prefix of the body. The full
     *  body still comes only from [read]. */
    data class Record(
        val toolName: String,
        val ts: Long,
        val chars: Int,
        val body: String
    )

    fun toolResultsDir(storeDir: File): File = NovaArchive.toolResultsDir(storeDir)

    fun recordFile(storeDir: File, chatId: String, toolCallId: String): File =
        File(File(toolResultsDir(storeDir), chatId), "$toolCallId.txt")

    fun loadedStoreDir(): File? = try {
        NovaStore.currentFile()?.parentFile
    } catch (e: Exception) {
        null
    }

    private fun safeId(id: String): Boolean =
        id.isNotEmpty() && !id.contains('/') && !id.contains('\\') && !id.contains("..")

    private fun headerLine(toolName: String, ts: Long, chars: Int): String =
        // LD-5: the §5 provenance stamp rides the same token
        // line — retrieved_at (the capture instant: this
        // result's retrieval time) and source (the tool that
        // produced it) — so the durable form of every tool
        // result carries its source and its age for any later
        // turn or automation that re-reads it. The header is
        // token-parsed; records written before LD-5 carry no
        // such tokens and read exactly as before (and, under
        // the bar, a record with no stamp is age-unknown).
        "$HEADER_PREFIX tool=$toolName ts=$ts chars=$chars retrieved_at=$ts source=$toolName"

    private class Parsed(
        val toolName: String?,
        val ts: Long,
        val body: String,
        /** The header's `chars=` token (the full body's char
         *  count at capture time), when a header carries one.
         *  vc116: the bounded scan paths trust this token
         *  instead of measuring a body they must not read. */
        val headerChars: Int? = null
    )

    private fun parse(raw: String, fileTs: Long): Parsed {
        if (!raw.startsWith(HEADER_PREFIX)) return Parsed(null, fileTs, raw)
        val nl = raw.indexOf('\n')
        if (nl < 0) return Parsed(null, fileTs, raw)
        val head = raw.substring(0, nl)
        var tool: String? = null
        var ts = fileTs
        var chars: Int? = null
        for (tok in head.split(' ')) {
            when {
                tok.startsWith("tool=") -> tool = tok.substring(5).ifEmpty { null }
                tok.startsWith("ts=") -> ts = tok.substring(3).toLongOrNull() ?: fileTs
                tok.startsWith("chars=") -> chars = tok.substring(6).toIntOrNull()
            }
        }
        return Parsed(tool, ts, raw.substring(nl + 1), chars)
    }

    /** Read at most [maxChars] chars from the head of [f] —
     *  the bounded reader behind every scan path. A read that
     *  fails part-way yields what was gathered, never a throw. */
    private fun readHeadChars(f: File, maxChars: Int): String {
        if (maxChars <= 0) return ""
        val sb = StringBuilder(minOf(maxChars, SCAN_PREFIX_CHARS))
        try {
            f.bufferedReader(Charsets.UTF_8).use { r ->
                while (sb.length < maxChars) {
                    val ch = r.read()
                    if (ch < 0) break
                    sb.append(ch.toChar())
                }
            }
        } catch (e: Exception) {
            // Partial head stands; the scan degrades, never dies.
        }
        return sb.toString()
    }

    /** The listing head of [f]: at most [SCAN_PREFIX_CHARS]
     *  chars, stopping as soon as the first non-blank body line
     *  is complete (for a header record that is the file's
     *  second line; for a bare record, its first line) — enough
     *  for the header facts plus the scan summary line, and
     *  never the whole file. */
    private fun readScanHead(f: File): String {
        val sb = StringBuilder()
        try {
            f.bufferedReader(Charsets.UTF_8).use { r ->
                while (sb.length < SCAN_PREFIX_CHARS) {
                    val ch = r.read()
                    if (ch < 0) break
                    val c = ch.toChar()
                    sb.append(c)
                    if (c == '\n') {
                        val lines = sb.toString().split('\n')
                        val bodyLines =
                            if (lines[0].startsWith(HEADER_PREFIX)) lines.drop(1) else lines
                        if (bodyLines.any { it.isNotBlank() }) break
                    }
                }
            }
        } catch (e: Exception) {
            // Partial head stands, as in readHeadChars.
        }
        return sb.toString()
    }

    /** Split a bounded head into (parsed header, body prefix):
     *  a complete header line is stripped exactly as [parse]
     *  strips it; a head that is only a header line running
     *  past the bound has no body prefix yet; anything else is
     *  a bare record whose head IS its body prefix. */
    private fun splitHead(head: String, fileTs: Long): Pair<Parsed, String> {
        val p = parse(head, fileTs)
        val nl = head.indexOf('\n')
        val bodyPrefix = when {
            head.startsWith(HEADER_PREFIX) && nl >= 0 -> head.substring(nl + 1)
            head.startsWith(HEADER_PREFIX) -> ""
            else -> head
        }
        return p to bodyPrefix
    }

    /** The full body char count for a bounded head: the
     *  header's `chars=` token when present; for a header
     *  record missing the token, the file length past the
     *  header line; for a bare record, the file length (the
     *  whole file is body). */
    private fun headChars(f: File, head: String, p: Parsed): Int {
        p.headerChars?.let { return it }
        val nl = head.indexOf('\n')
        return if (head.startsWith(HEADER_PREFIX) && nl >= 0) {
            (f.length() - nl - 1).coerceAtLeast(0L).toInt()
        } else {
            f.length().coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        }
    }

    fun derivedToolName(body: String): String {
        val firstLine = body.lineSequence().firstOrNull { it.isNotBlank() } ?: return "tool"
        val word = firstLine.trim().split(Regex("\\s+")).firstOrNull()
            ?.trim(':', ',', ';') ?: ""
        return word.ifEmpty { "tool" }
    }

    @Synchronized
    fun write(
        storeDir: File,
        chatId: String,
        toolCallId: String,
        toolName: String,
        text: String,
        ts: Long = System.currentTimeMillis(),
        liveChatId: String = chatId
    ): Boolean {
        if (!safeId(chatId) || !safeId(toolCallId)) return false
        val name = toolName.trim().split(Regex("\\s+")).firstOrNull()?.ifEmpty { "tool" } ?: "tool"
        return try {
            val f = recordFile(storeDir, chatId, toolCallId)
            f.parentFile?.mkdirs()
            // LD-3: a guarded call's record header carries its
            // audit run + snapshot ids as extra tokens on the
            // same header line (the parser reads the tokens it
            // knows and ignores the rest). Unguarded calls pass
            // an empty suffix — their headers stay byte-identical.
            f.writeText(headerLine(name, ts, text.length) + NovaAudit.recordHeaderSuffix() + NovaPackets.recordHeaderSuffix() + "\n" + text, Charsets.UTF_8)
            pruneToCap(storeDir, liveChatId)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun capture(chatId: String, toolCallId: String, toolName: String, text: String): Boolean {
        // LD-3: settle the dispatched call's audit run first —
        // capture is where every dispatched call's result
        // lands, and the settle stamps this call's run +
        // snapshot ids for the header written below.
        NovaAudit.settleCurrentDispatch()
        val dir = loadedStoreDir() ?: return false
        val ok = write(dir, chatId, toolCallId, toolName, text, liveChatId = chatId)
        NovaAudit.clearRecordIds()
        return ok
    }

    fun read(storeDir: File, chatId: String, toolCallId: String): String? {
        if (!safeId(chatId) || !safeId(toolCallId)) return null
        val f = recordFile(storeDir, chatId, toolCallId)
        if (!f.isFile) return null
        val raw = try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        return parse(raw, f.lastModified()).body
    }

    fun read(chatId: String, toolCallId: String): String? {
        val dir = loadedStoreDir() ?: return null
        return read(dir, chatId, toolCallId)
    }

    /**
     * The vc116 prefix door: parse [f]'s header if it carries
     * one and return the record with body = the first
     * [maxBodyChars] chars of its body (for a bare record, the
     * first [maxBodyChars] chars of the file). The read itself
     * is bounded — at most [maxBodyChars] body chars plus one
     * scan-prefix of header room is ever pulled from disk — so
     * a scan can test content match over a prefix without
     * opening the whole body the way [read] does. Null when
     * [f] is not a file. [parse] / [read] keep their exact
     * full-read behaviour; this door is additive.
     */
    fun readPrefix(f: File, maxBodyChars: Int): Record? {
        if (!f.isFile) return null
        val cap = maxBodyChars.coerceAtLeast(0)
        val head = readHeadChars(f, cap + SCAN_PREFIX_CHARS)
        val (p, bodyPrefix) = splitHead(head, f.lastModified())
        return Record(
            toolName = p.toolName ?: derivedToolName(bodyPrefix),
            ts = p.ts,
            chars = headChars(f, head, p),
            body = bodyPrefix.take(cap)
        )
    }

    /** [readPrefix] by contract path (the dir-based seam, as
     *  [read]). Null for unsafe ids or a missing record. */
    fun readPrefix(storeDir: File, chatId: String, toolCallId: String, maxBodyChars: Int): Record? {
        if (!safeId(chatId) || !safeId(toolCallId)) return null
        return readPrefix(recordFile(storeDir, chatId, toolCallId), maxBodyChars)
    }

    /** [readPrefix] through the loaded store (the no-dir twin,
     *  as [read]). */
    fun readPrefix(chatId: String, toolCallId: String, maxBodyChars: Int): Record? {
        val dir = loadedStoreDir() ?: return null
        return readPrefix(dir, chatId, toolCallId, maxBodyChars)
    }

    fun listNewest(storeDir: File, limit: Int): List<Entry> {
        if (limit <= 0) return emptyList()
        val root = toolResultsDir(storeDir)
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<Entry>()
        val chatDirs = try {
            root.listFiles()?.filter { it.isDirectory } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        for (chatDir in chatDirs) {
            val files = try {
                chatDir.listFiles()?.filter { it.isFile && it.name.endsWith(".txt") } ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
            for (f in files) {
                // vc116: header-only scan — a bounded head of
                // the file (see readScanHead), never the whole
                // body. chars comes from the header's chars=
                // token when a header is present, else the
                // file length; summaryLine is the first
                // non-blank body line inside that head.
                val head = readScanHead(f)
                val (p, bodyPrefix) = splitHead(head, f.lastModified())
                out.add(
                    Entry(
                        chatId = chatDir.name,
                        toolCallId = f.name.removeSuffix(".txt"),
                        toolName = p.toolName ?: derivedToolName(bodyPrefix),
                        ts = p.ts,
                        chars = headChars(f, head, p),
                        summaryLine = bodyPrefix.lineSequence()
                            .firstOrNull { it.isNotBlank() }?.trim() ?: ""
                    )
                )
            }
        }
        return out.sortedWith(compareByDescending<Entry> { it.ts }.thenByDescending { it.toolCallId })
            .take(limit)
    }

    fun listNewest(limit: Int): List<Entry> {
        val dir = loadedStoreDir() ?: return emptyList()
        return listNewest(dir, limit)
    }

    fun totalBytes(storeDir: File): Long {
        val root = toolResultsDir(storeDir)
        if (!root.exists()) return 0L
        var total = 0L
        try {
            root.walkTopDown().forEach { f -> if (f.isFile) total += f.length() }
        } catch (e: Exception) {
        }
        return total
    }

    fun count(storeDir: File): Int {
        val root = toolResultsDir(storeDir)
        if (!root.isDirectory) return 0
        var n = 0
        try {
            root.walkTopDown().forEach { f -> if (f.isFile && f.name.endsWith(".txt")) n++ }
        } catch (e: Exception) {
        }
        return n
    }

    @Synchronized
    fun pruneToCap(
        storeDir: File,
        liveChatId: String = "",
        capBytes: Long = CAP_BYTES
    ): List<String> {
        val pruned = mutableListOf<String>()
        val entries = listAllOldestFirst(storeDir)
        if (entries.size <= 1) return pruned
        var bytes = totalBytes(storeDir)
        if (bytes <= capBytes) return pruned
        val newest = entries.last()
        val protectedChats = mutableSetOf<String>()
        if (liveChatId.isNotEmpty()) protectedChats.add(liveChatId)
        protectedChats.add(newest.chatId)
        while (bytes > capBytes && entries.size - pruned.size > 1) {
            val victim = entries.firstOrNull {
                it.chatId !in protectedChats && (it.chatId + "/" + it.toolCallId) !in pruned
            } ?: break
            val f = recordFile(storeDir, victim.chatId, victim.toolCallId)
            val size = if (f.exists()) f.length() else 0L
            val deleted = if (f.exists()) f.delete() else true
            if (!deleted && f.exists()) {
                NovaJournal.write(
                    "archive", "prune",
                    "Could not prune tool record '${victim.chatId}/${victim.toolCallId}' - " +
                        "its file would not delete; it is still in the store."
                )
                break
            }
            try {
                val parent = f.parentFile
                if (parent != null && (parent.listFiles()?.isEmpty() == true)) parent.delete()
            } catch (e: Exception) {
            }
            bytes -= size
            pruned.add(victim.chatId + "/" + victim.toolCallId)
            NovaJournal.write(
                "archive", "prune",
                "Pruned tool record '${victim.chatId}/${victim.toolCallId}' " +
                    "(${NovaArchive.sizeLine(size)}) - oldest first, over the cap " +
                    "(${NovaArchive.sizeLine(capBytes)} of tool results); " +
                    "${count(storeDir)} tool record(s) remain."
            )
        }
        return pruned
    }

    private fun listAllOldestFirst(storeDir: File): List<Entry> =
        listNewest(storeDir, Int.MAX_VALUE).reversed()
}
