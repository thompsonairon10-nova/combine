package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * NovaSelfMaintain — SELF-MAINTENANCE lane (Master Law Book 1.0,
 * Part 5; preparation 2026-11-23, DESIGN.md in the lane record):
 * the pure core of her self-maintenance workflow. She inspects
 * her carried source, prepares changes in a working copy, runs
 * the diagnostics and tests that genuinely run on the phone,
 * assembles a candidate where assembly fits, validates it,
 * writes the Part 5 build report, preserves the running build,
 * and delivers the candidate + report to her creator. This file
 * holds no Android Context; the tool dispatch and the Linux glue
 * that runs the composed scripts are freeze wiring.
 *
 * THE BOUNDARY (the book's Parts 4 + 6, non-negotiable, held
 * here as machinery — never as a document her lawmaking can
 * reach):
 *
 *  - This workflow holds NO signing key material. Candidate
 *    APKs are test harnesses; source packages can be handed to
 *    Nova's self-evolve road for a full build. Signing remains
 *    a separate, explicitly approved workshop operation.
 *  - The report's signing record is the compiled constant
 *    [SIGNING_RECORD_TEXT]. [validateRecord] refuses any record
 *    whose signing text deviates from it by one character, and
 *    refuses the statuses SIGNED and FROZEN — outcomes this
 *    workflow can never produce (Part 11's ladder, honestly
 *    applied; Part 12's false-completion fence).
 *
 * WHY SELF-MAINTENANCE DOES NOT ITSELF SIGN OR INSTALL A FULL
 * ON-PHONE UPDATE: the carried library
 * excludes the generated files the module references — the
 * baked-key data twin (gate G3 of record: mechanism present,
 * data absent; it may never be accessible to her runtime) and
 * the four generated pins — so the full module cannot compile
 * from the library alone; (W3) her own project needs AAR
 * resource merging + library R-class generation her pipeline
 * refuses by name and does not carry; (W4) a full-module
 * compile (224 files, 131,597 lines, 11,397 classes at the
 * last freeze) does not fit the device of record's memory —
 * the workshop itself runs d8 in capped passes after stock
 * heaps were OOM-killed, and her shipped pipeline caps its
 * tools at −Xmx512M for scaffolded single apps.
 *
 * WHAT RUNS INSTEAD (DESIGN §§2–4): the change set's
 * compile-closure is computed from the source itself; a closed
 * set compiles for real with her on-phone kotlinc at the
 * shipped pipeline's own cap, an open set names its unresolved
 * references as the wall. Her own shipped scanner
 * (NovaSecrets) + the signer-shape scan + the name rule run
 * over the change as the security leg; the shipped census seam
 * (NovaLinuxCore.sourceIndexProblems) checks the working copy
 * against its map. Where the compile closes, her shipped
 * apk-build.sh packages the change set + a generated harness
 * as a candidate TEST APK that installs ALONGSIDE her — never
 * over her, never as her.
 */
object NovaSelfMaintain {

    // ---------- identity + layout ----------

    /** The namespace every candidate test package lives
     *  under — inside the shipped pipeline's own gate. */
    const val CANDIDATE_NAMESPACE: String = "com.nova.built.selfmaintain"

    /** The workflow's root under her store dir: records live
     *  at <storeDir>/selfmaintain/<buildId>/record.json. */
    const val RECORDS_NAME: String = "selfmaintain"

    /** The workflow's root under her Linux home: working
     *  copies + candidate artifacts live at
     *  <linuxHome>/selfmaintain/<buildId>/ (work/, candidate/,
     *  evidence/). The pristine library is never under here. */
    const val WORK_NAME: String = "selfmaintain"

    /** Candidate artifacts kept on device (newest first);
     *  run RECORDS are never pruned (Part 7: build records
     *  are history). */
    const val CANDIDATES_KEPT: Int = 3

    // ---------- Part 5's report: the signing record ----------

    /**
     * The signing record, verbatim, in every report this
     * workflow writes. A compiled constant — not a document,
     * not a vault note, not amendable through her lawmaking
     * (Part 4). [validateRecord] pins it character for
     * character.
     */
    const val SIGNING_RECORD_TEXT: String =
        "Prepared by Nova on-device. This candidate is NOT signed with Nova's lineage signing key: " +
            "that key is never embedded in the application or accessible to her runtime, and lineage signing " +
            "is performed only in the trusted workshop environment. A candidate test package, when present, " +
            "is signed with the per-app built-apps key (a separate, non-lineage key) under a com.nova.built.* " +
            "package — it is not Nova and cannot update her."

    /** The final statuses a run of this workflow can carry.
     *  SIGNED and FROZEN are deliberately absent: this
     *  workflow can never produce them, and [validateRecord]
     *  refuses a record that claims either. */
    val LEGAL_STATUSES: Set<String> = setOf(
        "CANDIDATE_READY", "CANDIDATE_SOURCE_ONLY",
        "FAILED_PREPARE", "FAILED_COMPILE", "FAILED_GATES",
        "FAILED_ASSEMBLE", "FAILED_VALIDATE", "FAILED_PRESERVE"
    )

    // ---------- hashing ----------

    fun sha256Hex(bytes: ByteArray): String = NovaSkills.sha256Hex(bytes)

    fun sha256File(f: File): String = sha256Hex(f.readBytes())

    /**
     * A tree's hash: every file under [root], sorted by
     * root-relative path, chained as "path\n<file sha>\n".
     * The library-preservation witness: the run hashes the
     * pristine library at open and at settle and the two must
     * be equal — she prepared her changes in the working
     * copy, never in the library (DESIGN §2, step 8).
     */
    fun treeHash(root: File): String {
        if (!root.isDirectory) return ""
        val files = ArrayList<File>()
        root.walkTopDown().forEach { if (it.isFile) files.add(it) }
        files.sortBy { it.relativeTo(root).invariantSeparatorsPath }
        val sb = StringBuilder()
        for (f in files) {
            sb.append(f.relativeTo(root).invariantSeparatorsPath)
                .append('\n').append(sha256File(f)).append('\n')
        }
        return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
    }

    /** Every file under [root] as root-relative path →
     *  SHA-256 (the census leg's actual map, in the shipped
     *  seam's own input shape). */
    fun treeHashes(root: File): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (!root.isDirectory) return out
        val files = ArrayList<File>()
        root.walkTopDown().forEach { if (it.isFile) files.add(it) }
        files.sortBy { it.relativeTo(root).invariantSeparatorsPath }
        for (f in files) {
            out[f.relativeTo(root).invariantSeparatorsPath] = sha256File(f)
        }
        return out
    }

    // ---------- build ids ----------

    /** A build id's grammar: sm-<yyyymmdd>-<seq, 3+ digits>. */
    private val BUILD_ID: Regex = Regex("""^sm-(\d{8})-(\d{3,})$""")

    /**
     * The next build id for [yyyymmdd] over the records
     * already standing in [recordsDir]: one past the highest
     * sequence for that day, else 001. Unique + monotonic per
     * day by construction (Part 5: every build has a unique
     * identifier).
     */
    fun nextBuildId(recordsDir: File, yyyymmdd: String): String {
        var max = 0
        val kids = recordsDir.listFiles() ?: emptyArray()
        for (k in kids) {
            val m = BUILD_ID.matchEntire(k.name) ?: continue
            if (m.groupValues[1] == yyyymmdd) {
                val seq = m.groupValues[2].toIntOrNull() ?: continue
                if (seq > max) max = seq
            }
        }
        return "sm-%s-%03d".format(yyyymmdd, max + 1)
    }

    /** A build id's sequence (its harness versionCode), or
     *  -1 when the id is not in the grammar. */
    fun buildSeq(buildId: String): Int =
        BUILD_ID.matchEntire(buildId)?.groupValues?.get(2)?.toIntOrNull() ?: -1

    // ---------- source model: declarations + imports ----------

    private val PACKAGE_LINE: Regex = Regex("""^\s*package\s+([\w.]+)""")
    private val IMPORT_LINE: Regex = Regex("""^\s*import\s+([\w.*]+)""")
    private val TOP_DECL: Regex =
        Regex("""^(?:public\s+|internal\s+|private\s+|sealed\s+|data\s+|abstract\s+|open\s+|final\s+)*(?:class|object|interface|enum\s+class|fun|val|var|typealias)\s+(?:<[^>]+>\s+)?([A-Za-z_][\w]*)""")
    private val IDENT: Regex = Regex("""\b[A-Z][A-Za-z0-9_]*\b""")

    /** A source file's package ("" when none is declared). */
    fun packageOf(text: String): String {
        for (line in text.lines()) {
            val m = PACKAGE_LINE.find(line) ?: continue
            return m.groupValues[1]
        }
        return ""
    }

    /** A source file's top-level declaration names (the
     *  header-parse style of the bundle generator: column-0
     *  declarations only). */
    fun topLevelNames(text: String): List<String> {
        val out = ArrayList<String>()
        for (line in text.lines()) {
            if (line.isEmpty() || line[0].isWhitespace()) continue
            val m = TOP_DECL.find(line) ?: continue
            out.add(m.groupValues[1])
        }
        return out
    }

    /** A source file's import targets, in order. */
    fun importsOf(text: String): List<String> {
        val out = ArrayList<String>()
        for (line in text.lines()) {
            val m = IMPORT_LINE.find(line) ?: continue
            out.add(m.groupValues[1])
        }
        return out
    }

    /**
     * The carried library's name index: fully-qualified
     * top-level name → library-relative path, over every
     * .kt/.java file under [sourceRoot] (the extracted
     * library's own layout: com/…, res/…, AndroidManifest.xml,
     * INDEX.md at the root).
     */
    fun nameIndex(sourceRoot: File): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (!sourceRoot.isDirectory) return out
        val files = ArrayList<File>()
        sourceRoot.walkTopDown().forEach {
            if (it.isFile && (it.name.endsWith(".kt") || it.name.endsWith(".java"))) files.add(it)
        }
        files.sortBy { it.relativeTo(sourceRoot).invariantSeparatorsPath }
        for (f in files) {
            val text = try {
                f.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                continue
            }
            val pkg = packageOf(text)
            val rel = f.relativeTo(sourceRoot).invariantSeparatorsPath
            for (name in topLevelNames(text)) {
                val fq = if (pkg.isEmpty()) name else "$pkg.$name"
                if (fq !in out) out[fq] = rel
            }
        }
        return out
    }

    // ---------- the compile closure (DESIGN §3a) ----------

    /** Import prefixes her on-phone compile classpath really
     *  carries: the platform jar (android.*, org.json.*) and
     *  the Kotlin standard library (kotlin.*), plus the JDK
     *  (java.*, javax.*). Anything else must resolve to a
     *  carried file or it is an unresolved reference. */
    private val CLASSPATH_PREFIXES: List<String> =
        listOf("java.", "javax.", "kotlin.", "android.", "org.json.")

    data class Closure(
        val closed: Boolean,
        /** Library-relative paths in the compile set, sorted. */
        val files: List<String>,
        /** (import, importing file) pairs that resolve
         *  nowhere she can reach — the wall, named. */
        val unresolved: List<Pair<String, String>>
    )

    /**
     * The compile closure of [changed] (library-relative
     * paths) over the library at [sourceRoot]: imports are
     * followed into the files that declare them; same-package
     * references (Kotlin resolves them with no import) are
     * followed by scanning each set file's text for declared
     * names of other carried files. The scan is a conservative
     * approximation — it may pull a file whose name is only
     * mentioned — and the real compile is the judge: this is
     * the PLAN, the compiler's own output is the verdict
     * (DESIGN §3a). [Closure.closed] is true exactly when no
     * import in the final set resolves nowhere.
     */
    fun closureFor(sourceRoot: File, changed: List<String>): Closure {
        val index = nameIndex(sourceRoot)
        val bySimple = HashMap<String, String>()
        for ((fq, rel) in index) {
            val simple = fq.substringAfterLast('.')
            if (simple !in bySimple) bySimple[simple] = rel
        }
        val texts = HashMap<String, String>()
        fun textOf(rel: String): String? {
            if (rel in texts) return texts[rel]
            val f = File(sourceRoot, rel)
            if (!f.isFile) return null
            val t = try {
                f.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                return null
            }
            texts[rel] = t
            return t
        }
        val inSet = LinkedHashSet<String>()
        val unresolved = LinkedHashSet<Pair<String, String>>()
        val queue = ArrayDeque<String>()
        for (c in changed) {
            if (textOf(c) != null && inSet.add(c)) queue.add(c)
        }
        while (queue.isNotEmpty()) {
            val rel = queue.removeFirst()
            val text = textOf(rel) ?: continue
            val pkg = packageOf(text)
            // Imports.
            for (imp in importsOf(text)) {
                if (imp.endsWith(".*")) {
                    // A wildcard import of her own package is
                    // closed by the reference scan below; any
                    // other wildcard cannot be closed by name.
                    if (imp.removeSuffix(".*") != pkg) {
                        unresolved.add(imp to rel)
                    }
                    continue
                }
                if (CLASSPATH_PREFIXES.any { imp.startsWith(it) }) continue
                val target = index[imp]
                if (target != null) {
                    if (inSet.add(target)) queue.add(target)
                } else {
                    unresolved.add(imp to rel)
                }
            }
            // Same-package + cross-package references by name.
            val ownNames = topLevelNames(text).toSet()
            for (m in IDENT.findAll(text)) {
                val name = m.value
                if (name in ownNames) continue
                val target = bySimple[name] ?: continue
                if (target == rel) continue
                // Only follow a name its file's package makes
                // visible: same package, or an import of it
                // stands (imports were handled above — a name
                // with no import and another package is a
                // different name that happens to collide).
                val targetPkg = packageOf(textOf(target) ?: continue)
                if (targetPkg == pkg && inSet.add(target)) queue.add(target)
            }
        }
        return Closure(
            closed = unresolved.isEmpty(),
            files = inSet.sorted(),
            unresolved = unresolved.sortedWith(compareBy({ it.first }, { it.second }))
        )
    }

    // ---------- the compile script (DESIGN §3a) ----------

    /**
     * The compile leg's script, in the shipped pipeline's own
     * grammar (step lines, DONE exit=): kotlinc from her
     * payload (Kotlin 2.2.21) at the pipeline's own cap
     * (−Xmx512M), daemon off, against the API 35 platform jar
     * + kotlin-stdlib — the exact classpath [closureFor]'s
     * allowlist names. Inputs are the closure's files, staged
     * by the glue from the working copy into $WORK/src; the
     * file list rides in $WORK/compile-list.txt. The glue
     * runs it in her Linux with PREFIX set, as it runs the
     * packaging pipeline. The compiler's output is the
     * verdict: DONE exit=0 plus a non-zero class census, or
     * the failure line verbatim in the run's evidence.
     */
    fun compileScript(buildId: String, workDir: String): String = buildString {
        append("#!/usr/bin/env bash\n")
        append("# self-maintain compile leg for ").append(buildId)
        append(" — composed by NovaSelfMaintain; run by her Linux glue with PREFIX set.\n")
        append("set -u\n")
        append("TOOLS=\"\${PREFIX}/opt/android\"\n")
        append("ANDROID_JAR=\"\$TOOLS/platforms/android-35/android.jar\"\n")
        append("KOTLIN_COMPILER_JAR=\"\$TOOLS/kotlin/lib/kotlin-compiler.jar\"\n")
        append("KOTLIN_STDLIB_JAR=\"\$TOOLS/kotlin/lib/kotlin-stdlib.jar\"\n")
        append("WORK=\"").append(workDir).append("\"\n")
        append("OUT=\"\$WORK/compile-out\"; mkdir -p \"\$OUT\"\n")
        append("STEP=0; ROLE=\"stage\"\n")
        append("fail() { echo \"step \$STEP (\$ROLE): \$*\" >&2; echo \"DONE exit=1\"; exit 1; }\n")
        append("step() { STEP=\"\$1\"; ROLE=\"\$2\"; echo \"== step \$STEP (\$ROLE) ==\"; }\n")
        append("step 0 \"stage\"\n")
        append("[ -s \"\$WORK/compile-list.txt\" ] || fail \"compile list missing or empty\"\n")
        append("while IFS= read -r f; do [ -f \"\$WORK/src/\$f\" ] || fail \"compile input missing: \$f\"; done < \"\$WORK/compile-list.txt\"\n")
        append("step 1 \"kotlinc\"\n")
        append("java -Xmx512M -Dkotlin.daemon.enabled=false -cp \"\$KOTLIN_COMPILER_JAR\" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \\\n")
        append("  -cp \"\$ANDROID_JAR:\$KOTLIN_STDLIB_JAR\" -jvm-target 1.8 -d \"\$OUT\" @\"\$WORK/compile-list-abs.txt\" || fail \"kotlinc failed — its output above is the verdict\"\n")
        append("step 2 \"census\"\n")
        append("N=\$(find \"\$OUT\" -name '*.class' | wc -l); echo \"classes: \$N\"\n")
        append("[ \"\$N\" -gt 0 ] || fail \"compilation produced no .class files\"\n")
        append("echo \"DONE exit=0\"\n")
    }

    // ---------- the gates (DESIGN §3b + §3c) ----------

    /**
     * The security leg's secret scan: her own shipped scanner
     * (NovaSecrets.scan) over every changed file. Findings
     * are named by file + detector + the scanner's masked
     * tail — never by value (the shipped scanner's own
     * discipline, and gate G1's).
     */
    fun secretFindings(changedTexts: Map<String, String>): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in changedTexts.toSortedMap()) {
            val scan = NovaSecrets.scan(text)
            for (f in scan.findings) {
                out.add("$path: ${f.detector} detected (tail ••••${f.tail}) — the value is never printed")
            }
        }
        return out
    }

    /** Signer-material entry names (gate G4's class): a
     *  working copy carrying any of these is a failed run —
     *  her candidates never carry signing material. */
    private val SIGNER_ENTRY: Regex =
        Regex("""\.(keystore|jks|p12|pkcs12|pem)$""", RegexOption.IGNORE_CASE)

    /** A concrete private-key body: a BEGIN line followed by
     *  base64 — composed from fragments so this file's own
     *  text never carries the literal it detects (the G1
     *  fenced-exemption discipline, applied to this lane's
     *  own source). */
    private val KEY_BODY: Regex = Regex(
        "-----BEGIN [A-Z ]*PRIVATE " + "KEY-----\\s*[A-Za-z0-9+/=]{40,}"
    )

    /**
     * The security leg's signer scan over the whole working
     * copy at [workRoot]: signer-material entry names, and
     * concrete private-key bodies in any text file. Zero
     * exemptions (gate G4's rule, pointed at her own
     * candidate).
     */
    fun signerFindings(workRoot: File): List<String> {
        val out = ArrayList<String>()
        if (!workRoot.isDirectory) return out
        val files = ArrayList<File>()
        workRoot.walkTopDown().forEach { if (it.isFile) files.add(it) }
        files.sortBy { it.relativeTo(workRoot).invariantSeparatorsPath }
        for (f in files) {
            val rel = f.relativeTo(workRoot).invariantSeparatorsPath
            if (SIGNER_ENTRY.containsMatchIn(f.name)) {
                out.add("$rel: signer material (${f.name.substringAfterLast('.').lowercase()}) must never ride in a candidate")
                continue
            }
            val text = try {
                f.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                continue
            }
            if (KEY_BODY.containsMatchIn(text)) {
                out.add("$rel: a concrete private-key body stands in this file — candidates carry no key material")
            }
        }
        return out
    }

    /** Functional names the name rule exempts (provider /
     *  product identifiers of record — the workshop gate's
     *  exemption shape): the name as part of one of these is
     *  not a hit. */
    private val NAME_EXEMPT: List<String> =
        listOf("meta/muse-ember", "muse-ember", "muse-image", "muse-video", "muse spark")

    private val NAME_TOKEN: Regex = Regex("""\bclaude\b""", RegexOption.IGNORE_CASE)

    /**
     * The name-rule leg over the changed files: the build's
     * standing rule (her source and documents carry no
     * "Claude" — functional provider/API/package names are
     * not renamed) with the functional exemptions applied by
     * masking them out before the scan.
     */
    fun nameRuleFindings(changedTexts: Map<String, String>): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in changedTexts.toSortedMap()) {
            var masked = text
            for (ex in NAME_EXEMPT) {
                masked = masked.replace(ex, "•".repeat(ex.length), ignoreCase = true)
            }
            for (m in NAME_TOKEN.findAll(masked)) {
                val line = masked.substring(0, m.range.first).count { it == '\n' } + 1
                out.add("$path:$line: the name rule — her source carries no 'Claude' outside functional provider/API names")
            }
        }
        return out
    }

    /**
     * The census leg: the shipped seam
     * (NovaLinuxCore.sourceIndexProblems) over the working
     * copy — its INDEX.md against its actual files, in the
     * extracted library's own layout.
     */
    fun censusProblems(workRoot: File): List<String> {
        val indexFile = File(workRoot, "INDEX.md")
        if (!indexFile.isFile) {
            return listOf("the working copy carries no INDEX.md — it is not a copy of her library")
        }
        val indexText = try {
            indexFile.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return listOf("the working copy's INDEX.md could not be read")
        }
        return NovaLinuxCore.sourceIndexProblems(indexText, treeHashes(workRoot))
    }

    // ---------- diffs (DESIGN §2, step 3) ----------

    /**
     * A unified diff of [before] → [after] for one file:
     * common prefix/suffix trimmed, the middle aligned by an
     * LCS pass (a whole-block replace when the middle is too
     * large to align — the diff then shows the removal of the
     * old block and the addition of the new, which is true,
     * merely coarser). The diff is a record artifact: it
     * regenerates byte-identically from the same before/after
     * pair, which the coherence leg checks.
     */
    fun unifiedDiff(path: String, before: String, after: String): String {
        val a = before.split("\n")
        val b = after.split("\n")
        var pre = 0
        while (pre < a.size && pre < b.size && a[pre] == b[pre]) pre++
        var suf = 0
        while (suf < a.size - pre && suf < b.size - pre &&
            a[a.size - 1 - suf] == b[b.size - 1 - suf]
        ) suf++
        val aMid = a.subList(pre, a.size - suf)
        val bMid = b.subList(pre, b.size - suf)
        val sb = StringBuilder()
        sb.append("--- a/").append(path).append('\n')
        sb.append("+++ b/").append(path).append('\n')
        sb.append("@@ -").append(pre + 1).append(',').append(aMid.size)
            .append(" +").append(pre + 1).append(',').append(bMid.size).append(" @@\n")
        if (aMid.isEmpty() && bMid.isEmpty()) return sb.toString()
        if (aMid.size.toLong() * bMid.size.toLong() > 4_000_000L) {
            for (l in aMid) sb.append('-').append(l).append('\n')
            for (l in bMid) sb.append('+').append(l).append('\n')
            return sb.toString()
        }
        // LCS table over the middle.
        val n = aMid.size
        val m = bMid.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (aMid[i] == bMid[j]) dp[i + 1][j + 1] + 1
                else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                aMid[i] == bMid[j] -> {
                    sb.append(' ').append(aMid[i]).append('\n'); i++; j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    sb.append('-').append(aMid[i]).append('\n'); i++
                }
                else -> {
                    sb.append('+').append(bMid[j]).append('\n'); j++
                }
            }
        }
        while (i < n) {
            sb.append('-').append(aMid[i]).append('\n'); i++
        }
        while (j < m) {
            sb.append('+').append(bMid[j]).append('\n'); j++
        }
        return sb.toString()
    }

    /**
     * The coherence leg (DESIGN §3c): every recorded change
     * was prepared against the library she actually carries —
     * its before-hash must equal the pristine library's
     * current hash for that path, and its after-hash must
     * equal the working copy's file at [workRoot]. A mismatch
     * names the file and which side moved: a change prepared
     * against a stale library, or a working copy edited after
     * its hashes were recorded, is a failed run, never a
     * smoothed one.
     */
    fun changeCoherenceProblems(
        sourceRoot: File,
        workRoot: File,
        changes: List<Change>
    ): List<String> {
        val out = ArrayList<String>()
        for (c in changes) {
            val libFile = File(sourceRoot, c.path)
            if (!libFile.isFile) {
                out.add("${c.path}: the change names a file her library does not carry")
                continue
            }
            if (sha256File(libFile) != c.beforeSha) {
                out.add("${c.path}: the change's before-hash does not match her library's current file — it was prepared against a different library")
            }
            val workFile = File(workRoot, c.path)
            if (!workFile.isFile) {
                out.add("${c.path}: the working copy carries no file at the changed path")
            } else if (sha256File(workFile) != c.afterSha) {
                out.add("${c.path}: the working copy's file does not match the change's recorded after-hash — it moved after the change was recorded")
            }
        }
        return out
    }

    // ---------- the harness scaffold (DESIGN §4) ----------

    /**
     * The candidate test package for [buildId]:
     * com.nova.built.selfmaintain.<id-derived segment>, or
     * null when the id cannot derive a legal segment — the
     * refusal is by construction, so no id ever packages a
     * candidate outside the built namespace.
     */
    fun harnessPackageFor(buildId: String): String? {
        if (!BUILD_ID.matches(buildId)) return null
        val seg = buildId.replace("-", "")
        if (!seg.matches(Regex("""[a-z][a-z0-9_]*"""))) return null
        return "$CANDIDATE_NAMESPACE.$seg"
    }

    /** The harness activity's source: framework classes only.
     *  With a [smokeEntry] ("com.nova.agent.SomeObject.method")
     *  the harness invokes it reflectively and displays its
     *  return; without one, the screen says so in words. */
    fun harnessActivitySource(pkg: String, buildId: String, reportHead: List<String>, smokeEntry: String?): String {
        val head = reportHead.joinToString("\\n") { it.replace("\\", "\\\\").replace("\"", "\\\"") }
        val smoke = if (smokeEntry == null) {
            "        val smoke = \"No smoke entry was named for this change, so nothing was invoked.\""
        } else {
            val obj = smokeEntry.substringBeforeLast('.')
            val method = smokeEntry.substringAfterLast('.')
            "        val smoke = try {\n" +
                "            val inst = Class.forName(\"$obj\").getField(\"INSTANCE\").get(null)\n" +
                "            val r = inst.javaClass.getMethod(\"$method\").invoke(inst)\n" +
                "            \"Smoke entry $smokeEntry returned: \" + r\n" +
                "        } catch (e: Exception) {\n" +
                "            \"Smoke entry $smokeEntry failed: \" + e\n" +
                "        }"
        }
        return buildString {
            append("package ").append(pkg).append("\n\n")
            append("import android.app.Activity\n")
            append("import android.os.Bundle\n")
            append("import android.widget.ScrollView\n")
            append("import android.widget.TextView\n\n")
            append("/** Candidate harness for ").append(buildId)
            append(" — generated by NovaSelfMaintain. This package is a test\n")
            append(" *  candidate built from a prepared change set; it is not Nova. */\n")
            append("class MainActivity : Activity() {\n")
            append("    override fun onCreate(state: Bundle?) {\n")
            append("        super.onCreate(state)\n")
            append("        val head = \"").append(head).append("\"\n")
            append(smoke).append('\n')
            append("        val tv = TextView(this)\n")
            append("        tv.text = head + \"\\n\\n\" + smoke\n")
            append("        val sv = ScrollView(this)\n")
            append("        sv.addView(tv)\n")
            append("        setContentView(sv)\n")
            append("    }\n")
            append("}\n")
        }
    }

    /**
     * The harness project's files (project-relative path →
     * content) for the shipped pipeline: the marker its step 0
     * reads, the manifest (in the attribute spellings its
     * parsers read), and the harness source under src/. The
     * change set's own sources join it at the same src/ root
     * when the glue stages the project (DESIGN §4).
     */
    fun harnessProjectFiles(
        buildId: String,
        baseVersionName: String,
        reportHead: List<String>,
        smokeEntry: String?
    ): Map<String, String>? {
        val pkg = harnessPackageFor(buildId) ?: return null
        val seq = buildSeq(buildId)
        if (seq < 0) return null
        val seg = buildId.replace("-", "")
        val out = LinkedHashMap<String, String>()
        out["nova-apk.project"] = "name=SelfMaintain-$buildId\nshape=selfmaintain-candidate\n"
        out["AndroidManifest.xml"] = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\"\n")
            append("    package=\"").append(pkg).append("\"\n")
            append("    android:versionCode=\"").append(seq).append("\"\n")
            append("    android:versionName=\"").append(baseVersionName).append("+sm.").append(seq).append("\">\n")
            append("    <uses-sdk android:minSdkVersion=\"26\" android:targetSdkVersion=\"35\" />\n")
            append("    <application android:label=\"Self-Maintain Candidate ").append(buildId).append("\">\n")
            append("        <activity android:name=\".MainActivity\" android:exported=\"true\">\n")
            append("            <intent-filter>\n")
            append("                <action android:name=\"android.intent.action.MAIN\" />\n")
            append("                <category android:name=\"android.intent.category.LAUNCHER\" />\n")
            append("            </intent-filter>\n")
            append("        </activity>\n")
            append("    </application>\n")
            append("</manifest>\n")
        }
        out["src/com/nova/built/selfmaintain/$seg/MainActivity.kt"] =
            harnessActivitySource(pkg, buildId, reportHead, smokeEntry)
        return out
    }

    // ---------- the run record (DESIGN §5) ----------

    /** One prepared change: a library-relative path with its
     *  before/after hashes and its diff's file name in the
     *  run's record directory. */
    data class Change(
        val path: String,
        val beforeSha: String,
        val afterSha: String,
        val diffName: String
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("path", path)
            .put("beforeSha", beforeSha)
            .put("afterSha", afterSha)
            .put("diffName", diffName)

        companion object {
            fun fromJson(o: JSONObject): Change = Change(
                path = o.optString("path", ""),
                beforeSha = o.optString("beforeSha", ""),
                afterSha = o.optString("afterSha", ""),
                diffName = o.optString("diffName", "")
            )
        }
    }

    /**
     * A run's record — Part 5's eight report fields and the
     * legs' evidence, as one JSON object (record.json) with a
     * rendered text form ([renderReport]). The signing record
     * is written from [SIGNING_RECORD_TEXT] at build time and
     * pinned by [validateRecord] at read time.
     */
    data class Record(
        val buildId: String,
        val openedAt: String,
        val settledAt: String,
        val baseVersionCode: Int,
        val baseVersionName: String,
        val sourceMarker: String,
        val libraryHashAtOpen: String,
        val libraryHashAtSettle: String,
        val changeSourceKind: String,
        val changeSourceRef: String,
        val changeSourceText: String,
        val changes: List<Change>,
        val compileVerdict: String,
        val compileFiles: List<String>,
        val compileUnresolved: List<Pair<String, String>>,
        val secretFindings: List<String>,
        val signerFindings: List<String>,
        val nameFindings: List<String>,
        val censusProblems: List<String>,
        val candidateKind: String,
        val candidatePath: String,
        val candidateSha: String,
        val candidatePackage: String,
        val candidateKeyFingerprint: String,
        val status: String
    ) {
        fun toJson(): JSONObject {
            val ch = JSONArray()
            for (c in changes) ch.put(c.toJson())
            val cf = JSONArray()
            for (f in compileFiles) cf.put(f)
            val cu = JSONArray()
            for ((imp, from) in compileUnresolved) {
                cu.put(JSONObject().put("import", imp).put("from", from))
            }
            fun arr(xs: List<String>): JSONArray {
                val a = JSONArray()
                for (x in xs) a.put(x)
                return a
            }
            return JSONObject()
                .put("buildId", buildId)
                .put("openedAt", openedAt)
                .put("settledAt", settledAt)
                .put("baseVersionCode", baseVersionCode)
                .put("baseVersionName", baseVersionName)
                .put("sourceMarker", sourceMarker)
                .put("libraryHashAtOpen", libraryHashAtOpen)
                .put("libraryHashAtSettle", libraryHashAtSettle)
                .put("changeSourceKind", changeSourceKind)
                .put("changeSourceRef", changeSourceRef)
                .put("changeSourceText", changeSourceText)
                .put("changes", ch)
                .put("compileVerdict", compileVerdict)
                .put("compileFiles", cf)
                .put("compileUnresolved", cu)
                .put("secretFindings", arr(secretFindings))
                .put("signerFindings", arr(signerFindings))
                .put("nameFindings", arr(nameFindings))
                .put("censusProblems", arr(censusProblems))
                .put("candidateKind", candidateKind)
                .put("candidatePath", candidatePath)
                .put("candidateSha", candidateSha)
                .put("candidatePackage", candidatePackage)
                .put("candidateKeyFingerprint", candidateKeyFingerprint)
                .put("signingRecord", SIGNING_RECORD_TEXT)
                .put("status", status)
        }

        companion object {
            fun fromJson(o: JSONObject): Record {
                fun strs(key: String): List<String> {
                    val a = o.optJSONArray(key) ?: return emptyList()
                    val out = ArrayList<String>()
                    for (i in 0 until a.length()) out.add(a.optString(i, ""))
                    return out
                }
                val ch = ArrayList<Change>()
                val cha = o.optJSONArray("changes")
                if (cha != null) {
                    for (i in 0 until cha.length()) {
                        cha.optJSONObject(i)?.let { ch.add(Change.fromJson(it)) }
                    }
                }
                val cu = ArrayList<Pair<String, String>>()
                val cua = o.optJSONArray("compileUnresolved")
                if (cua != null) {
                    for (i in 0 until cua.length()) {
                        val u = cua.optJSONObject(i) ?: continue
                        cu.add(u.optString("import", "") to u.optString("from", ""))
                    }
                }
                return Record(
                    buildId = o.optString("buildId", ""),
                    openedAt = o.optString("openedAt", ""),
                    settledAt = o.optString("settledAt", ""),
                    baseVersionCode = o.optInt("baseVersionCode", -1),
                    baseVersionName = o.optString("baseVersionName", ""),
                    sourceMarker = o.optString("sourceMarker", ""),
                    libraryHashAtOpen = o.optString("libraryHashAtOpen", ""),
                    libraryHashAtSettle = o.optString("libraryHashAtSettle", ""),
                    changeSourceKind = o.optString("changeSourceKind", ""),
                    changeSourceRef = o.optString("changeSourceRef", ""),
                    changeSourceText = o.optString("changeSourceText", ""),
                    changes = ch,
                    compileVerdict = o.optString("compileVerdict", ""),
                    compileFiles = strs("compileFiles"),
                    compileUnresolved = cu,
                    secretFindings = strs("secretFindings"),
                    signerFindings = strs("signerFindings"),
                    nameFindings = strs("nameFindings"),
                    censusProblems = strs("censusProblems"),
                    candidateKind = o.optString("candidateKind", ""),
                    candidatePath = o.optString("candidatePath", ""),
                    candidateSha = o.optString("candidateSha", ""),
                    candidatePackage = o.optString("candidatePackage", ""),
                    candidateKeyFingerprint = o.optString("candidateKeyFingerprint", ""),
                    status = o.optString("status", "")
                )
            }
        }
    }

    /**
     * A stored record's problems, read back from its JSON:
     * the eight Part 5 fields present, the signing record
     * character-identical to [SIGNING_RECORD_TEXT], the
     * status in [LEGAL_STATUSES], the library preserved
     * (open hash == settle hash — a run that moved the
     * library is a FAILED_PRESERVE record or a forgery), and
     * the recorded candidate identity. An empty list is a record this workflow could
     * have written.
     */
    fun validateRecord(o: JSONObject): List<String> {
        val out = ArrayList<String>()
        val rec = Record.fromJson(o)
        if (!BUILD_ID.matches(rec.buildId)) out.add("build id '${rec.buildId}' is not in the sm-<yyyymmdd>-<seq> grammar")
        if (rec.openedAt.isEmpty() || rec.settledAt.isEmpty()) out.add("the build timestamps are missing")
        if (rec.baseVersionCode < 0 || rec.baseVersionName.isEmpty()) out.add("the base version is missing")
        if (rec.sourceMarker.isEmpty()) out.add("the source revision (library marker) is missing")
        if (rec.changes.isEmpty()) out.add("the change set is empty — a run with no prepared change is not a build")
        if (rec.compileVerdict.isEmpty()) out.add("the test report's compile verdict is missing")
        if (o.optString("signingRecord", "") != SIGNING_RECORD_TEXT) {
            out.add("the signing record deviates from the compiled text — this workflow writes exactly one signing record")
        }
        if (rec.status !in LEGAL_STATUSES) {
            out.add("status '${rec.status}' is not a status this workflow can produce (it never signs and never freezes)")
        }
        if (rec.libraryHashAtOpen.isEmpty() || rec.libraryHashAtOpen != rec.libraryHashAtSettle) {
            out.add("the library preservation witness fails: the pristine library's hash at settle differs from its hash at open")
        }
        return out
    }

    /** The rendered report (report.md) — the record's fields
     *  in the book's order, plain words, evidence named. */
    fun renderReport(rec: Record): String = buildString {
        append("# Self-maintenance build ").append(rec.buildId).append("\n\n")
        append("- Build id: ").append(rec.buildId).append('\n')
        append("- Version: base ").append(rec.baseVersionName)
        append(" (code ").append(rec.baseVersionCode).append(")")
        if (rec.candidateKind == "TEST_APK") {
            append("; candidate ").append(rec.candidatePackage)
        }
        append('\n')
        append("- Source revision: marker ").append(rec.sourceMarker)
        append("; library hash ").append(rec.libraryHashAtOpen.take(16)).append("…\n")
        append("- Timestamps: opened ").append(rec.openedAt)
        append(", settled ").append(rec.settledAt).append('\n')
        append("- Opened from: ").append(rec.changeSourceKind)
        if (rec.changeSourceRef.isNotEmpty()) append(" ").append(rec.changeSourceRef)
        append(" — ").append(rec.changeSourceText).append('\n')
        append("- Changes prepared: ").append(rec.changes.size).append(" file(s)\n")
        for (c in rec.changes) {
            append("  - ").append(c.path).append(" (")
            append(c.beforeSha.take(8)).append(" → ").append(c.afterSha.take(8))
            append(", diff ").append(c.diffName).append(")\n")
        }
        append("- Test report: compile verdict ").append(rec.compileVerdict)
        append(" over ").append(rec.compileFiles.size).append(" file(s)")
        if (rec.compileUnresolved.isNotEmpty()) {
            append("; unresolved: ")
            append(rec.compileUnresolved.joinToString(", ") { "${it.first} (from ${it.second})" })
        }
        append('\n')
        append("- Security report: ")
        val sec = rec.secretFindings + rec.signerFindings + rec.nameFindings
        if (sec.isEmpty()) {
            append("no secret, signer-material or name-rule findings")
        } else {
            append(sec.size).append(" finding(s): ").append(sec.joinToString("; "))
        }
        if (rec.candidateKeyFingerprint.isNotEmpty()) {
            append("; candidate key fingerprint ").append(rec.candidateKeyFingerprint)
        }
        append('\n')
        append("- Census: ")
        if (rec.censusProblems.isEmpty()) append("the working copy matches its map")
        else append(rec.censusProblems.joinToString("; "))
        append('\n')
        append("- Candidate: ").append(rec.candidateKind)
        if (rec.candidatePath.isNotEmpty()) {
            append(" at ").append(rec.candidatePath)
            append(" (sha256 ").append(rec.candidateSha.take(16)).append("…)")
        }
        append('\n')
        append("- Signing record: ").append(SIGNING_RECORD_TEXT).append('\n')
        append("- Final status: ").append(rec.status).append('\n')
    }

    /** The report's head lines for the harness screen: the
     *  build id, the status, and what this package is not. */
    fun reportHead(rec: Record): List<String> = listOf(
        "Self-maintain candidate ${rec.buildId}",
        "Status: ${rec.status}",
        "Base: ${rec.baseVersionName} (code ${rec.baseVersionCode})",
        "This is a test candidate built from a prepared change set.",
        "It is not Nova, and it cannot update her."
    )

    // ---------- delivery (DESIGN §2, step 9) ----------

    /**
     * The delivery text for a settled run: what the candidate
     * is, what it is not, and the wall when one stood — in
     * plain words, with NO code in it (the patch and the
     * source ride as files; NovaAppBuild's D-2 guard is the
     * caller's check over this text, pinned by fixture).
     */
    fun deliveryText(rec: Record): String = buildString {
        append("Self-maintenance build ").append(rec.buildId)
        append(" is ready as a ").append(
            when (rec.candidateKind) {
                "TEST_APK" -> "candidate test package"
                "SOURCE_PACKAGE" -> "candidate source package"
                else -> "build record with no candidate"
            }
        )
        append(" (status ").append(rec.status).append("). ")
        append("It carries ").append(rec.changes.size)
        append(" prepared change(s) against ").append(rec.baseVersionName).append(". ")
        if (rec.compileVerdict == "OPEN_WALL") {
            append("The on-phone compile hit its wall — unresolved references she cannot reach from her carried source: ")
            append(rec.compileUnresolved.joinToString(", ") { it.first })
            append(". The source package is the deliverable the workshop turns into a real build. ")
        }
        append("It is not signed with her lineage key and it does not install over Nova; ")
        append("the full report and the change files ride with this delivery.")
    }
}
