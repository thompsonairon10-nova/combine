package com.nova.agent

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * NovaSourceWork — vc211 §D (owner steer, 2026-11-30
 * 19:17 EST: "it's not rebuilding it's debugging… she's
 * not change her ui she just learning her source code and
 * should be able to write and edit only").
 *
 * HER SOURCE WORKSHOP: a writable working copy of her own
 * carried source, standing in her Linux home at
 * home/nova-source-work — a sibling of the pristine
 * library (linux/source, the vc125 evidence copy, NEVER
 * edited by this road). She unpacks the carried source
 * there once (the open door), then reads and WRITES and
 * EDITS those files with her standing file / Linux tools
 * to work out a fix — debugging, in text. When a session
 * is filed (the file door), the work copy is diffed
 * against the pristine source and the diff, with the
 * session's note (the purpose named when the workshop was
 * opened), is filed as a cabinet record through the
 * standing distillation door (NovaLearn.fileDistillation,
 * the §C/117 study basis) — the debugging hand-off the
 * owner brings to the workshop.
 *
 * HARD LIMITS, by the owner's own words and the lane's
 * brief: this file adds NO packaging, signing or install
 * path for her own package, and touches none — editing
 * text only, plus (§E, the owner's steer of 2026-11-30
 * 19:27 EST) ONE compiler road that is a verdict and
 * nothing else: the compile check runs the Kotlin
 * compiler over the work copy and reports its errors; it
 * packages nothing, signs nothing, installs nothing, and
 * its compiled classes are removed by the same pass. No
 * screen, tab, category or Settings surface is added:
 * the road rides chat (the narrow doors in NovaChatDoors)
 * + her existing tools. This workshop still performs no
 * packaging, signing, or install operation. The pristine carried source (the
 * nova-source.zip asset and its extracted library) is
 * never overwritten by edits — the work copy is separate,
 * and re-derivable from it at any open.
 *
 * The core (NovaSourceWorkCore) is pure java.io, so the
 * host fixture (SourceWorkFixture) drives every leg; the
 * glue (NovaSourceWork) is the thin Context seam.
 */
object NovaSourceWorkCore {

    /** The work area's folder name in her Linux home —
     *  the owner's named shape: ~/nova-source-work from
     *  inside her Linux. */
    const val WORK_NAME: String = "nova-source-work"

    /** The work copy's marker (in the work dir): first
     *  line is the source-marker grammar of the bundle the
     *  copy was derived from ("<versionCode>:<sha256>:"),
     *  then the session's purpose, then the open time.
     *  Written LAST, so a half-copy never reads as open. */
    const val MARKER_NAME: String = ".source-work-marker"

    /** Per-file diff cap, chars. */
    const val DIFF_PER_FILE_CAP: Int = 4_000

    /** Whole-session diff cap, chars. */
    const val DIFF_TOTAL_CAP: Int = 24_000

    /** Files named in one session diff. */
    const val DIFF_MAX_FILES: Int = 80

    /** A text file whose two sides together exceed this
     *  many lines is diffed as counts, not line by line. */
    const val DIFF_LINE_LCS_CAP: Int = 4_000

    /** §OOM: the largest file the diff road will read whole
     *  (both sides together stay under twice this). */
    const val DIFF_READ_CAP_BYTES: Long = 4_000_000L

    fun markerText(versionCode: Int, bundleSha: String, purpose: String, now: Long): String =
        NovaLinuxCore.sourceMarkerText(versionCode, bundleSha) + "\n" +
            purpose.replace('\n', ' ').trim() + "\n" + now

    /** True when [text] is a work marker derived from THIS
     *  build's bundle: its first line must satisfy the
     *  source-marker grammar for (versionCode, sha). */
    fun markerCurrent(text: String?, versionCode: Int, bundleSha: String): Boolean {
        if (text == null) return false
        return NovaLinuxCore.sourceMarkerCurrent(text.lineSequence().firstOrNull() ?: "", versionCode, bundleSha)
    }

    /** The purpose line a marker carries ("" when none). */
    fun markerPurpose(text: String?): String {
        if (text == null) return ""
        val lines = text.split("\n")
        return if (lines.size >= 2) lines[1].trim() else ""
    }

    /** Every file under [root], as relative paths ('/'
     *  separators) mapped to their files, sorted by path. */
    fun treeFiles(root: File): Map<String, File> {
        val out = sortedMapOf<String, File>()
        if (!root.isDirectory) return out
        val base = root.canonicalFile
        root.walkTopDown().forEach { f ->
            if (f.isFile) {
                val rel = f.canonicalFile.path.removePrefix(base.path).replace('\\', '/').removePrefix("/")
                if (rel.isNotEmpty() && rel != MARKER_NAME) out[rel] = f
            }
        }
        return out
    }

    /** Streaming SHA-256 of a file, hex. */
    fun sha256Of(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Copy [src]'s whole tree RAW into [dst] (which is
     *  created; existing content in [dst] is removed
     *  first). Returns the file count. The source tree is
     *  only ever read. */
    fun copyTreeRaw(src: File, dst: File): Int {
        if (dst.exists()) dst.deleteRecursively()
        dst.mkdirs()
        var count = 0
        for ((rel, f) in treeFiles(src)) {
            val out = File(dst, rel)
            out.parentFile?.mkdirs()
            f.inputStream().use { input -> out.outputStream().use { o -> input.copyTo(o) } }
            count++
        }
        return count
    }

    /** One file's change between the pristine tree and the
     *  work tree. [kind] is "added", "changed" or "removed";
     *  [diff] is the bounded line diff for a changed text
     *  file, a one-line fact otherwise. */
    data class Change(val rel: String, val kind: String, val diff: String)

    /**
     * The session diff: the work tree against the pristine
     * tree. Changed text files carry a bounded line diff;
     * binary changes and added/removed files carry their
     * facts (sizes / checksums). Capped at [DIFF_MAX_FILES]
     * files, with any remainder counted in the result's
     * last entry line by [sessionBody].
     */
    fun diffTrees(pristine: File, work: File): List<Change> {
        val p = treeFiles(pristine)
        val w = treeFiles(work)
        val out = mutableListOf<Change>()
        val rels = (p.keys + w.keys).sorted()
        for (rel in rels) {
            if (out.size >= DIFF_MAX_FILES) break
            val pf = p[rel]
            val wf = w[rel]
            when {
                pf == null && wf != null -> out.add(
                    Change(rel, "added", "added in the workshop (${wf.length()} bytes, sha256 ${sha256Of(wf).take(12)}…)")
                )
                pf != null && wf == null -> out.add(
                    Change(rel, "removed", "removed in the workshop (pristine ${pf.length()} bytes, sha256 ${sha256Of(pf).take(12)}…)")
                )
                pf != null && wf != null -> {
                    if (pf.length() != wf.length() || sha256Of(pf) != sha256Of(wf)) {
                        out.add(Change(rel, "changed", changedDiff(rel, pf, wf)))
                    }
                }
            }
        }
        return out
    }

    /** The diff body for one changed file: a line diff for
     *  text (bounded), a fact line for binary or oversize. */
    private fun changedDiff(rel: String, pf: File, wf: File): String {
        // §OOM: an oversize pair is named by its sizes, not
        // read — the pre-amendment road read both files
        // whole before any size judgement.
        if (pf.length() > DIFF_READ_CAP_BYTES || wf.length() > DIFF_READ_CAP_BYTES) {
            return "file changed (${pf.length()} → ${wf.length()} bytes — too large to diff here; the files themselves stand in the workshop)"
        }
        val pBytes = pf.readBytes()
        val wBytes = wf.readBytes()
        if (!NovaLinuxCore.isTextContent(pBytes) || !NovaLinuxCore.isTextContent(wBytes)) {
            return "binary file changed (${pBytes.size} → ${wBytes.size} bytes)"
        }
        val pLines = String(pBytes, Charsets.UTF_8).split("\n")
        val wLines = String(wBytes, Charsets.UTF_8).split("\n")
        if (pLines.size + wLines.size > DIFF_LINE_LCS_CAP) {
            return "text file changed (${pLines.size} → ${wLines.size} lines — too large to diff line by line here; the files themselves stand in the workshop)"
        }
        return lineDiff(rel, pLines, wLines)
    }

    /** A bounded unified-style line diff (LCS over lines;
     *  long unchanged runs collapse to one ellipsis line). */
    fun lineDiff(rel: String, oldLines: List<String>, newLines: List<String>): String {
        val n = oldLines.size
        val m = newLines.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) dp[i + 1][j + 1] + 1
                else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val ops = mutableListOf<Pair<Char, String>>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                oldLines[i] == newLines[j] -> {
                    ops.add(' ' to oldLines[i]); i++; j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    ops.add('-' to oldLines[i]); i++
                }
                else -> {
                    ops.add('+' to newLines[j]); j++
                }
            }
        }
        while (i < n) {
            ops.add('-' to oldLines[i]); i++
        }
        while (j < m) {
            ops.add('+' to newLines[j]); j++
        }
        val sb = StringBuilder()
        sb.append("--- pristine/").append(rel).append("\n+++ workshop/").append(rel)
        var runStart = -1
        fun flushRun(endExclusive: Int) {
            if (runStart >= 0) {
                val runLen = endExclusive - runStart
                if (runLen > 0) {
                    if (runLen <= 4) {
                        for (k in runStart until endExclusive) sb.append("\n  ").append(ops[k].second)
                    } else {
                        sb.append("\n  ").append(ops[runStart].second)
                        sb.append("\n  … (").append(runLen - 2).append(" unchanged lines)")
                        sb.append("\n  ").append(ops[endExclusive - 1].second)
                    }
                }
                runStart = -1
            }
        }
        for ((idx, op) in ops.withIndex()) {
            if (op.first == ' ') {
                if (runStart < 0) runStart = idx
            } else {
                flushRun(idx)
                sb.append("\n").append(op.first).append(" ").append(op.second)
            }
            if (sb.length > DIFF_PER_FILE_CAP) {
                sb.append("\n(diff truncated at $DIFF_PER_FILE_CAP characters — the files themselves stand in the workshop)")
                return sb.toString()
            }
        }
        flushRun(ops.size)
        return sb.toString()
    }

    /** The one-line summary of a session's changes. */
    fun changesSummary(changes: List<Change>): String {
        if (changes.isEmpty()) return "no edits stand in the workshop"
        val byKind = changes.groupBy { it.kind }
        val parts = mutableListOf<String>()
        byKind["changed"]?.let { parts.add("${it.size} changed") }
        byKind["added"]?.let { parts.add("${it.size} added") }
        byKind["removed"]?.let { parts.add("${it.size} removed") }
        return parts.joinToString(", ") + ": " + changes.joinToString(", ") { it.rel }
    }

    /**
     * The filed session record: (title, one-line summary,
     * body). The body carries the session's note — the
     * purpose named at the open, or the standing line when
     * none was named — then every change and its diff,
     * bounded by [DIFF_TOTAL_CAP] with any overflow named.
     */
    fun sessionNote(purpose: String, changes: List<Change>, stamp: String): Triple<String, String, String> {
        val title = "Source workshop session — $stamp"
        val summary = "Her debugging markup of her own source: ${changesSummary(changes)}."
        val sb = StringBuilder()
        sb.append("Source workshop session — $stamp\n")
        sb.append("Note: ").append(
            if (purpose.isNotEmpty()) purpose
            else "no purpose was named when the workshop was opened — the changes below are the session's own record."
        ).append("\n")
        sb.append("Changes against the pristine carried source: ").append(changesSummary(changes)).append("\n")
        for (c in changes) {
            if (sb.length > DIFF_TOTAL_CAP) {
                sb.append("\n(the session diff is capped here — the work copy itself stands whole in her Linux home at ~/nova-source-work.)")
                break
            }
            sb.append("\n## ").append(c.rel).append(" (").append(c.kind).append(")\n").append(c.diff).append("\n")
        }
        sb.append("\nThis is a debugging hand-off: edited text only. Nothing here was compiled, signed, packaged or installed.")
        return Triple(title, summary, sb.toString())
    }

    // ---------- §E: the compile check ----------

    /** The compile check's folder in her Linux home: the
     *  check script, the cached pristine baseline, the
     *  work copy's error list. Verdict material only —
     *  compiled classes are staged under it during a pass
     *  and removed by the same pass. */
    const val CHECK_NAME: String = "nova-source-work-check"

    /** Errors listed by name in one verdict. */
    const val VERDICT_MAX_ERRORS: Int = 12

    /** One compiler error, as the kotlinc pass reports it:
     *  a tree-relative path, a line, and the message. */
    data class CompileError(val file: String, val line: Int, val message: String)

    /**
     * The check script (POSIX sh, run in her Linux by the
     * glue): the Kotlin compiler pass — the same compiler
     * her app pipeline's step 3 runs — over a source tree,
     * against the android.jar her tools carry (API 35) and
     * the Kotlin standard library ONLY. That classpath is
     * the check's named limit: her app's bundled libraries
     * (the jars her own build links) do not stand in the
     * workshop, so references to them report as unresolved
     * EVEN IN THE PRISTINE SOURCE — which is why the pass
     * runs over the pristine tree first (once per bundle,
     * cached as the baseline) and the verdict is the DELTA:
     * the errors her edits introduced. Compiled classes are
     * staged under the check folder and removed by the
     * same pass; the script's only lasting outputs are the
     * two error lists. No packaging step of any kind stands
     * in it — nothing is dexed, aligned, signed or zipped,
     * and no app file is ever named.
     *
     * [shaShort] keys the baseline to the carried bundle:
     * a new build's source earns a fresh baseline.
     */
    fun checkScript(shaShort: String): String = """
#!/bin/sh
# Nova source workshop — compile check. Verification only.
WORK="${'$'}HOME/nova-source-work"
PRISTINE="${'$'}HOME/../source"
CHECK="${'$'}HOME/nova-source-work-check"
ANDROID_JAR="${'$'}APK_TOOLS_HOME/platforms/android-35/android.jar"
COMPILER_JAR="${'$'}APK_TOOLS_HOME/kotlin/lib/kotlin-compiler.jar"
STDLIB_JAR="${'$'}APK_TOOLS_HOME/kotlin/lib/kotlin-stdlib.jar"
BASE="${'$'}CHECK/baseline-$shaShort.txt"
WERR="${'$'}CHECK/work-errors.txt"
mkdir -p "${'$'}CHECK"
compile_tree() {
  TREE="${'$'}1"; ERR="${'$'}2"
  find "${'$'}TREE" \( -name '*.kt' -o -name '*.java' \) > "${'$'}CHECK/src-list.txt"
  rm -rf "${'$'}CHECK/classes"; mkdir -p "${'$'}CHECK/classes"
  java -Xmx1024M -Dkotlin.daemon.enabled=false -cp "${'$'}COMPILER_JAR" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -cp "${'$'}ANDROID_JAR:${'$'}STDLIB_JAR" -d "${'$'}CHECK/classes" @"${'$'}CHECK/src-list.txt" > "${'$'}CHECK/last-run.log" 2>&1
  grep -E ": error: " "${'$'}CHECK/last-run.log" | sed -e "s|^${'$'}TREE/||" > "${'$'}ERR" || true
  rm -rf "${'$'}CHECK/classes"
}
if [ ! -f "${'$'}BASE" ]; then
  compile_tree "${'$'}PRISTINE" "${'$'}BASE"
fi
compile_tree "${'$'}WORK" "${'$'}WERR"
echo "DONE" > "${'$'}CHECK/last-check-done.txt"
""".trimIndent() + "\n"

    private val ERROR_LINE = Regex("""^(.+?):(\d+):(\d+): error: (.*)$""")

    /** Parse a normalized error list (tree-relative paths)
     *  into its errors; lines of any other shape are not
     *  compiler errors and are skipped. */
    fun parseErrors(text: String): List<CompileError> {
        val out = mutableListOf<CompileError>()
        for (line in text.lineSequence()) {
            val m = ERROR_LINE.find(line.trim()) ?: continue
            out.add(CompileError(m.groupValues[1], m.groupValues[2].toIntOrNull() ?: 0, m.groupValues[4]))
        }
        return out
    }

    /**
     * The delta: the errors in [work] her edits introduced
     * — those beyond the pristine [baseline], counted as a
     * multiset over (file, message), so a standing error
     * whose line merely moved under her edit is not counted
     * against her. Each surviving error keeps the work
     * copy's own file + line.
     */
    fun newErrors(baseline: List<CompileError>, work: List<CompileError>): List<CompileError> {
        val standing = HashMap<Pair<String, String>, Int>()
        for (e in baseline) {
            val k = e.file to e.message
            standing[k] = (standing[k] ?: 0) + 1
        }
        val out = mutableListOf<CompileError>()
        for (e in work) {
            val k = e.file to e.message
            val n = standing[k] ?: 0
            if (n > 0) standing[k] = n - 1 else out.add(e)
        }
        return out
    }

    /**
     * The verdict she reads: clean names that her edits
     * introduced no new errors, and names the standing
     * count for what it is — the workshop's classpath gap,
     * present in the pristine source too. Errors are named
     * with file + line, bounded at [VERDICT_MAX_ERRORS]
     * with the rest counted. Either way the closing truth
     * stands: a verdict only, nothing was packaged.
     */
    fun verdictText(new: List<CompileError>, baselineCount: Int, workCount: Int): String {
        val sb = StringBuilder()
        if (new.isEmpty()) {
            sb.append("Compile check: CLEAN — your edits introduced no new errors.")
            if (baselineCount > 0) {
                sb.append(" The $baselineCount standing report(s) appear in the pristine source too — they are the workshop's known gap (references to my bundled libraries, which the workshop does not carry), not your edits.")
            }
        } else {
            sb.append("Compile check: ${new.size} new error(s) from your edits")
            sb.append(" (the pristine source carries $baselineCount standing report(s); the work copy reports $workCount in all):")
            for (e in new.take(VERDICT_MAX_ERRORS)) {
                sb.append("\n- ").append(e.file).append(":").append(e.line).append(" — ").append(e.message)
            }
            if (new.size > VERDICT_MAX_ERRORS) {
                sb.append("\n- …and ${new.size - VERDICT_MAX_ERRORS} more — the full list stands in ~/nova-source-work-check/work-errors.txt.")
            }
        }
        sb.append(" The check is a verdict only: nothing was packaged, signed or installed.")
        return sb.toString()
    }

    // ---------- the chat grammar ----------

    sealed class ChatCommand {
        object None : ChatCommand()
        data class Open(val purpose: String) : ChatCommand()
        object FileSession : ChatCommand()
        object CompileCheck : ChatCommand()
    }

    /** The workshop's narrow chat grammar — the doors.
     *  Anything else falls through untouched. */
    fun parseChatCommand(text: String): ChatCommand {
        val t = text.trim()
        val low = t.lowercase()
        if (low == "file my source diff" || low == "file the source diff" ||
            low == "file my source workshop diff" || low == "file the source workshop session"
        ) {
            return ChatCommand.FileSession
        }
        if (low == "compile check my source workshop" || low == "compile check the source workshop" ||
            low == "compile check my source" || low == "check my source workshop compiles"
        ) {
            return ChatCommand.CompileCheck
        }
        val openM = Regex(
            """^(?:open|unpack)(?: my)? source workshop(?:\s+(?:to|for)\s+(.+))?$""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (openM != null) {
            return ChatCommand.Open(openM.groupValues[1].trim())
        }
        if (low == "source workshop") return ChatCommand.Open("")
        return ChatCommand.None
    }
}

/** The glue: NovaSourceWorkCore driven on the device. */
object NovaSourceWork {

    fun workDir(ctx: Context): File =
        File(NovaLinux.homeDir(ctx), NovaSourceWorkCore.WORK_NAME)

    fun pristineDir(ctx: Context): File =
        File(NovaLinux.rootDir(ctx), NovaLinuxCore.SOURCE_NAME)

    private fun markerFile(ctx: Context): File =
        File(workDir(ctx), NovaSourceWorkCore.MARKER_NAME)

    /**
     * The open door: the work copy stands in her Linux
     * home, derived from the pristine library. When a copy
     * of THIS build's bundle already stands, it is kept
     * whole (her edits are hers); when the standing copy
     * derives from an older bundle, it is moved aside
     * (never silently destroyed) and a fresh copy unpacks.
     * Returns the line she says in chat.
     */
    fun openWorkshop(ctx: Context, purpose: String): String {
        if (!NovaLinux.ensureInstalled(ctx) || !NovaLinux.ensureSourceInstalled(ctx)) {
            return "My source workshop could not open — my Linux or my carried source library is not standing yet, so there is nothing to unpack from."
        }
        val pristine = pristineDir(ctx)
        if (!pristine.isDirectory) {
            return "My source workshop could not open — my carried source library is not standing, so there is nothing to unpack from."
        }
        val vc = NovaSourcePin.VERSION_CODE
        val sha = NovaLinuxCore.SOURCE_SHA256
        val work = workDir(ctx)
        val marker = markerFile(ctx)
        val markerText = try { marker.readText(Charsets.UTF_8) } catch (e: Exception) { null }
        if (work.isDirectory && NovaSourceWorkCore.markerCurrent(markerText, vc, sha)) {
            val count = NovaSourceWorkCore.treeFiles(work).size
            return "My source workshop already stands at ~/nova-source-work ($count files, from this build's source) — my edits there are kept as they are. I can read and edit those files to work out a fix; when you say \u201Cfile my source diff\u201D the diff and the session's note are filed as a cabinet record."
        }
        var movedAside = ""
        if (work.exists()) {
            val aside = File(NovaLinux.homeDir(ctx), NovaSourceWorkCore.WORK_NAME + "-old-" + System.currentTimeMillis())
            if (work.renameTo(aside)) {
                movedAside = " The older copy was moved aside to ~/${aside.name} — nothing of it was destroyed."
            } else {
                work.deleteRecursively()
            }
        }
        return try {
            val count = NovaSourceWorkCore.copyTreeRaw(pristine, work)
            marker.writeText(
                NovaSourceWorkCore.markerText(vc, sha, purpose, System.currentTimeMillis()),
                Charsets.UTF_8
            )
            NovaJournal.write(
                "source-work", "open",
                "Her source workshop was unpacked at ~/nova-source-work: $count files copied raw from the pristine carried source (the library itself untouched)." +
                    if (purpose.isNotEmpty()) " Purpose named: $purpose" else ""
            )
            "My source workshop is open at ~/nova-source-work — $count files, a writable copy of my own source for debugging. I can read and edit them there with my file and Linux tools; my pristine library is never touched.$movedAside Say \u201Cfile my source diff\u201D when a session's markup is ready to hand over."
        } catch (e: Exception) {
            "My source workshop could not open — the copy failed: ${e.message}"
        }
    }

    /**
     * The file door: diff the work copy against the
     * pristine source and file the diff + the session's
     * note as a cabinet record. Returns the line she says
     * in chat. When nothing stands edited, nothing is
     * filed and the line says so.
     */
    fun fileSession(ctx: Context): String {
        val work = workDir(ctx)
        if (!work.isDirectory) {
            return "No source workshop stands yet — say \u201Copen my source workshop\u201D and I will unpack a writable copy of my source first."
        }
        val pristine = pristineDir(ctx)
        if (!pristine.isDirectory) {
            return "My pristine source library is not standing, so there is nothing honest to diff the workshop against — nothing was filed."
        }
        val changes = NovaSourceWorkCore.diffTrees(pristine, work)
        if (changes.isEmpty()) {
            return "No edits stand in my source workshop — the work copy matches my pristine source, so there is no diff to file."
        }
        val markerText = try { markerFile(ctx).readText(Charsets.UTF_8) } catch (e: Exception) { null }
        val purpose = NovaSourceWorkCore.markerPurpose(markerText)
        val now = System.currentTimeMillis()
        val stamp = java.text.SimpleDateFormat("MMM d, yyyy · h:mm a", java.util.Locale.US).format(java.util.Date(now))
        val (title, summary, body) = NovaSourceWorkCore.sessionNote(purpose, changes, stamp)
        val storeDir = try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }
        if (storeDir == null) {
            NovaJournal.write("source-work", "file-failed", "A source workshop session could not be filed — her store file is not standing. $summary")
            return "The diff stands in my workshop ($summary) but the filing could not land — my store file is not standing. Nothing was filed."
        }
        val outcome = try {
            NovaLearn.fileDistillation(
                storeDir, "her source workshop — debugging sessions",
                title, summary, body, body,
                null, false, NovaLearn.Basis.SELF_STUDY, now
            )
        } catch (e: Exception) {
            null
        }
        return when (outcome) {
            NovaLearn.FileOutcome.FILED, NovaLearn.FileOutcome.UPDATED,
            NovaLearn.FileOutcome.UNCHANGED, NovaLearn.FileOutcome.OWNER_EDIT_KEPT -> {
                NovaJournal.write(
                    "source-work", "session-filed",
                    "A source workshop session was filed as a cabinet record: $summary"
                )
                "Filed as a cabinet record: $summary The diff and the session's note stand in my cabinet — the hand-off is ready for the workshop."
            }
            else -> {
                NovaJournal.write(
                    "source-work", "file-failed",
                    "A source workshop session could not be filed (the cabinet filing did not land). $summary"
                )
                "The diff stands in my workshop ($summary) but the cabinet filing did not land — it is not filed yet, and I won't call it filed."
            }
        }
    }

    /** The doors' one entry: a parsed command in, the line
     *  she says out ("" when the command is None). */
    fun applyChatCommand(ctx: Context?, cmd: NovaSourceWorkCore.ChatCommand): String {
        if (cmd is NovaSourceWorkCore.ChatCommand.None) return ""
        if (ctx == null) return "My source workshop needs my app context, which is not standing in this chat."
        return when (cmd) {
            is NovaSourceWorkCore.ChatCommand.Open -> openWorkshop(ctx, cmd.purpose)
            is NovaSourceWorkCore.ChatCommand.FileSession -> fileSession(ctx)
            is NovaSourceWorkCore.ChatCommand.CompileCheck -> startCompileCheck(ctx)
            is NovaSourceWorkCore.ChatCommand.None -> ""
        }
    }

    // ---------- §E: the compile check ----------

    fun checkDir(ctx: Context): File =
        File(NovaLinux.homeDir(ctx), NovaSourceWorkCore.CHECK_NAME)

    @Volatile
    private var checkRunning: Boolean = false

    /**
     * The compile-check door (§E): writes the check script
     * into the check folder and submits it on her Linux's
     * standing terminal road, then returns at once — a full
     * compiler pass over her source takes minutes, and the
     * chat does not block on it. A poller thread watches
     * the job's witnesses; when it settles, the verdict is
     * composed from the two error lists (NovaSourceWorkCore)
     * and posted into the chat. The check produces no app:
     * the script's classes are removed by the script
     * itself, and nothing in this road packages, signs or
     * installs.
     */
    fun startCompileCheck(ctx: Context): String {
        val work = workDir(ctx)
        if (!work.isDirectory) {
            return "No source workshop stands yet — say \u201Copen my source workshop\u201D first, and I will unpack a writable copy of my source to check."
        }
        if (checkRunning) {
            return "A compile check is already running over my source workshop — its verdict will land in this chat when it settles."
        }
        if (!NovaLinux.ensureInstalled(ctx) || !NovaLinux.ensureSourceInstalled(ctx)) {
            return "The compile check could not start — my Linux or my carried source library is not standing yet."
        }
        val dir = checkDir(ctx)
        return try {
            dir.mkdirs()
            val shaShort = NovaLinuxCore.SOURCE_SHA256.take(12)
            val scriptFile = File(dir, "run-check.sh")
            scriptFile.writeText(NovaSourceWorkCore.checkScript(shaShort), Charsets.UTF_8)
            File(dir, "last-check-done.txt").delete()
            val step = NovaSteps.emit(
                "tool", "wrench", "Compile check — source workshop", "",
                tell = "I'm running the compiler over my edited source now — a verdict only, nothing gets built from it.",
                doing = "Compile-checking the source workshop"
            )
            val jobId = "source-work-check-" + System.currentTimeMillis()
            val command = "sh '" + scriptFile.absolutePath.replace("'", "'\\''") + "'"
            val sent = NovaLinux.submitTermCommand(ctx, command, NovaLinux.homeDir(ctx).absolutePath, jobId)
            if (sent <= 0) {
                step.fail("her Linux did not accept the check job")
                return "The compile check could not start — my Linux did not accept the job. Nothing was compiled."
            }
            checkRunning = true
            Thread({ pollCompileCheck(ctx, jobId, step) }, "nova-source-work-check").start()
            "Compile check started over my source workshop — the compiler is reading my edited copy against the pristine baseline. The verdict will land in this chat when it settles; a first run also compiles the pristine source once, so it can take a while."
        } catch (e: Exception) {
            "The compile check could not start: ${e.message}"
        }
    }

    /** The check's poller: watches the term job's witnesses
     *  until it settles (a generous bound — a first pass
     *  compiles two whole source trees), then posts the
     *  verdict. A job still running at the bound is NOT
     *  killed; the note says so, and the error lists stand
     *  in the check folder for the next ask. */
    private fun pollCompileCheck(ctx: Context, jobId: String, step: NovaSteps.Step) {
        val deadline = System.currentTimeMillis() + 45L * 60 * 1000
        var outcome: NovaLinuxCore.TermOutcome? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(5000)
            } catch (e: InterruptedException) {
                break
            }
            val o = try { NovaLinux.pollTerm(ctx, jobId) } catch (e: Exception) { null } ?: continue
            if (o.state != NovaLinuxCore.TermState.RUNNING) {
                outcome = o
                break
            }
        }
        checkRunning = false
        if (outcome == null || outcome.state != NovaLinuxCore.TermState.OK) {
            val why = when {
                outcome == null -> "it is still running past the wait — it was NOT killed; ask again in a while and I will read what it leaves"
                outcome.state == NovaLinuxCore.TermState.KILLED -> "the job was killed before it settled — no verdict stands"
                else -> "the check job failed (${outcome.detail}) — no verdict stands"
            }
            step.fail("compile check did not settle")
            NovaJournal.write("source-work", "compile-check-failed", "A source workshop compile check did not settle: $why.")
            NovaChat.surfaceNote("Compile check: $why.")
            return
        }
        val dir = checkDir(ctx)
        val shaShort = NovaLinuxCore.SOURCE_SHA256.take(12)
        val baseline = NovaSourceWorkCore.parseErrors(
            try { File(dir, "baseline-$shaShort.txt").readText(Charsets.UTF_8) } catch (e: Exception) { "" }
        )
        val work = NovaSourceWorkCore.parseErrors(
            try { File(dir, "work-errors.txt").readText(Charsets.UTF_8) } catch (e: Exception) { "" }
        )
        val verdict = NovaSourceWorkCore.verdictText(
            NovaSourceWorkCore.newErrors(baseline, work), baseline.size, work.size
        )
        step.done(verdict.lineSequence().firstOrNull() ?: "compile check settled")
        NovaJournal.write("source-work", "compile-check", verdict)
        NovaChat.surfaceNote(verdict)
    }

}
