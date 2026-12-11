package com.nova.agent

/**
 * NovaApkRoad — THE FULL APK ROAD (Lane C, owner order
 * 2026-11-29: "give nova the full road to build any app... Add
 * worksop in the loop"). The pure core of the road that builds
 * ANY Android project on the phone — not only her scaffolds —
 * and hands the finished package to the WORKSHOP for signing.
 * Host-fixture driven (ApkRoadFixture); this file holds no
 * Android Context. The Android seams live in
 * NovaChatDoors.buildAppTool / verifySignedAppTool (the job
 * machinery), NovaLinux.submitApkRoadBuild (the job's glue) and
 * NovaLinuxCore.apkRoadBuildScript (the job's script); the
 * packaging itself is the shipped apk-build.sh running in its
 * full-road mode (APK_ROAD=full) inside her Linux.
 *
 * The road, end to end:
 *  1. INTAKE — any Android project: her scaffold layout, a
 *     plain root layout, or a Gradle app module. [intakeFor]
 *     is the decision the pipeline's step 0 mirrors.
 *  2. BUILD — source → compile → dex → package, in her Linux.
 *     The finished package is UNSIGNED (signed by no one) or
 *     TEST-STAMPED (her on-phone test key), and NAMED so it
 *     can never be mistaken for a signed app:
 *     <Name>-UNSIGNED.apk / <Name>-TEST-STAMP.apk.
 *  3. HAND-OFF — she composes the workshop hand-off from the
 *     build's own facts file ([handoffText] over
 *     [parseFacts]): what it is, the file, its size and both
 *     hashes, and its stamp in plain words. Material crosses
 *     by the owner's hand — there is no Muse↔Nova channel
 *     (control model of record) — so the hand-off is a record
 *     he carries, and the pending record ([handoffRecordText])
 *     is what the return leg checks against.
 *  3b. FINISH (vc209, owner order 2026-11-30: "she have be
 *     able to do full pipline apps" — her key inside her
 *     workshop signs her apps, not the workshop): with the
 *     stamp word "hers" the same road runs the pipeline in
 *     its perapp output mode and the package FINISHES on the
 *     phone — signed with her own persistent built-app key
 *     (the pipeline's step 8: $HOME/.nova-android/signing/
 *     nova-app.keystore inside her Linux, minted once and
 *     fingerprint-checked on every build), reported by its
 *     signer digest ([finishedText] over
 *     [signerDigestFromBuildLog]) and handed over with its
 *     install card. No workshop step stands in the middle,
 *     no hand-off record is opened, and a finished package
 *     whose signer cannot be read — or reads as the
 *     workshop's fingerprint — is refused by name instead
 *     ([isHerSigner]). The unsigned and test shapes keep
 *     the hand-off road above, exactly as shipped.
 *  4. RETURN — the signed package comes back by his hand and
 *     she VERIFIES before she calls anything done: the
 *     returned file must be the same app (package +
 *     versionCode, [returnMatches]) and its signer must be
 *     the workshop's fingerprint of record
 *     ([verdictFor] against NovaRecovery.LINEAGE_CERT_SHA256 —
 *     the identity record's own constant, referenced, never
 *     re-typed here). Only a WORKSHOP_SIGNED verdict may be
 *     called signed or offered for install.
 *
 * What she never does on this road: hold the lineage key,
 * sign as the workshop, or call an unsigned / test-stamped /
 * wrong-signer package signed. The per-app key road
 * (build_project, for her scaffolded apps) is a different,
 * shipped road and stands untouched beside this one.
 */
object NovaApkRoad {

    // ---------- the workshop's fingerprint of record ----------

    /** The comparison of record for a returned package: the
     *  identity record's constant itself (NovaRecovery holds
     *  it as the lineage certificate's SHA-256, owner order
     *  2026-11-19). Referenced, never duplicated, so the road
     *  can never drift from the record. */
    val WORKSHOP_SIGNER_SHA256: String get() = NovaRecovery.LINEAGE_CERT_SHA256

    /** The fingerprint's short form (first 8 hex chars) — the
     *  shape her lines name a signer by. */
    fun fingerprintShort(normalizedHex: String): String =
        normalizedHex.take(8)

    /** Normalize a certificate fingerprint from any of the
     *  forms the tools print it in (colon-separated upper-case
     *  from keytool, bare lower-case hex from apksigner) to
     *  bare lower-case hex; "" when the input carries no hex
     *  at all. */
    fun normalizeFingerprint(raw: String): String {
        val hex = raw.lowercase().filter { it in '0'..'9' || it in 'a'..'f' }
        return if (hex.length == 64) hex else ""
    }

    // ---------- stamps: what a finished package IS ----------

    enum class Stamp { UNSIGNED, TEST_STAMP, PER_APP, WORKSHOP, UNKNOWN }

    /** The output file names the pipeline writes in each
     *  output mode — the unsigned and test names carry their
     *  stamp in the name itself, so the file can never be
     *  mistaken for a finished signed app in any list it
     *  appears in. */
    fun unsignedName(appName: String): String = "$appName-UNSIGNED.apk"
    fun testStampName(appName: String): String = "$appName-TEST-STAMP.apk"

    /** The stamp a finished file's NAME declares. Only the
     *  two full-road stamps ride in names; a per-app-signed or
     *  workshop-signed package is told by its signer, never
     *  by its name, so any other .apk name is UNKNOWN here. */
    fun stampForOutputName(fileName: String): Stamp = when {
        fileName.endsWith("-UNSIGNED.apk") -> Stamp.UNSIGNED
        fileName.endsWith("-TEST-STAMP.apk") -> Stamp.TEST_STAMP
        else -> Stamp.UNKNOWN
    }

    /** The stamp word the pipeline's facts file carries
     *  (stamp=unsigned|test|perapp) as this road's enum. */
    fun stampForFactsWord(word: String): Stamp = when (word.trim().lowercase()) {
        "unsigned" -> Stamp.UNSIGNED
        "test" -> Stamp.TEST_STAMP
        "perapp" -> Stamp.PER_APP
        else -> Stamp.UNKNOWN
    }

    /** The plain-words stamp line for a hand-off: what the
     *  package's signature state IS, said so it cannot be
     *  misread as more than it is. */
    fun stampLine(stamp: Stamp): String = when (stamp) {
        Stamp.UNSIGNED ->
            "Stamp: UNSIGNED — signed by no one. It cannot be installed as a finished app until the workshop signs it."
        Stamp.TEST_STAMP ->
            "Stamp: TEST STAMP — sealed with Nova's on-phone test key. It is NOT the workshop signature; it proves the package seals, nothing more, and it is not the finished app."
        Stamp.PER_APP ->
            "Stamp: signed with Nova's own built-app key — her one persistent key inside her Linux, the same key on every road she builds by. It is NOT the workshop signature."
        Stamp.WORKSHOP ->
            "Stamp: signed by the workshop — signer verified against the fingerprint of record."
        Stamp.UNKNOWN ->
            "Stamp: not established — the package's signature state was not read, so nothing about it is claimed."
    }

    // ---------- her key: the finishing mode (vc209) ----------

    /** The pipeline output mode the build_app tool's stamp
     *  word selects: "test" seals with her TEST key, "hers"
     *  signs with her own persistent built-app key and the
     *  package finishes on the phone, and anything else —
     *  "unsigned", blank, an unknown word — is the unsigned
     *  workshop hand-off shape, exactly as the road shipped. */
    fun outModeForStampWord(word: String): String = when (word.trim().lowercase()) {
        "test" -> "test"
        "hers" -> "perapp"
        else -> "unsigned"
    }

    /** The signer digest a finished build's own log reports.
     *  The pipeline prints its signing key's fingerprint at
     *  step 8 ("signing key fingerprint (SHA-256): …", colon
     *  form) and its step-9 verify prints the finished APK's
     *  signer digest; the step-8 line is the build's own
     *  statement of the key it signed with, so it wins when
     *  both stand. Normalized bare hex; "" when the log
     *  carries neither — a signer that cannot be read is
     *  never guessed. */
    fun signerDigestFromBuildLog(text: String): String {
        for (line in text.lines()) {
            val i = line.indexOf("signing key fingerprint (SHA-256):")
            if (i >= 0) {
                val d = normalizeFingerprint(line.substring(i + "signing key fingerprint (SHA-256):".length))
                if (d.isNotEmpty()) return d
            }
        }
        return signerDigestFromVerifyOutput(text)
    }

    /** A digest is HERS when it stands and is not the
     *  workshop's fingerprint of record: her built-app key
     *  is a separate, non-lineage key by construction, so a
     *  finished package reading as the workshop's signer is
     *  not a package she signed, whatever its facts say. */
    fun isHerSigner(signerSha256: String): Boolean {
        val n = normalizeFingerprint(signerSha256)
        return n.isNotEmpty() && n != WORKSHOP_SIGNER_SHA256
    }

    /** The finished build's report (vc209): what it is, the
     *  file, its size and both hashes, and its signer named
     *  by digest — the same key on every app she builds, so
     *  a rebuild of this app update-installs over this one.
     *  Composed only from verified facts + a read signer;
     *  the caller appends the exports / Downloads / install
     *  sentence, as the hand-off leg does. */
    fun finishedText(f: Facts, signerSha256: String): String {
        val digest = normalizeFingerprint(signerSha256)
        val sb = StringBuilder()
        sb.append("BUILT AND SIGNED ON THIS PHONE — ${f.app}\n")
        sb.append("What it is: ${f.app}, package ${f.pkg}, version ${f.versionName} (versionCode ${f.versionCode}) — built end to end on this phone by Nova's full APK road and signed with her own built-app key. No workshop step stands in the middle of this build.\n")
        sb.append("File: ${f.file} (${f.bytes} bytes)\n")
        sb.append("SHA-256: ${f.sha256}\n")
        if (f.md5.isNotEmpty()) sb.append("MD5: ${f.md5}\n")
        sb.append("Signer: Nova's built-app key, SHA-256 $digest (${fingerprintShort(digest)}…) — the same key signs every app she builds, so a rebuild of this app update-installs over this one.\n")
        sb.append(stampLine(Stamp.PER_APP))
        return sb.toString()
    }

    // ---------- intake: what project shape stands ----------

    enum class Intake { SCAFFOLD, PLAIN_ROOT, GRADLE_APP, NONE }

    /** The intake decision, in the pipeline's own order: a
     *  marker + manifest at the root is her scaffold; a
     *  Gradle app module (app/src/main/AndroidManifest.xml)
     *  is staged from the module; a manifest at the root
     *  with no marker is a plain root layout; anything else
     *  is not an Android project this road can take. */
    fun intakeFor(
        hasRootMarker: Boolean,
        hasRootManifest: Boolean,
        hasGradleAppManifest: Boolean
    ): Intake = when {
        hasRootMarker && hasRootManifest -> Intake.SCAFFOLD
        hasGradleAppManifest -> Intake.GRADLE_APP
        hasRootManifest -> Intake.PLAIN_ROOT
        else -> Intake.NONE
    }

    // ---------- the build's facts (dist/handoff-facts.txt) ----------

    /** One finished build's facts, as the pipeline's full
     *  road writes them (key=value lines) and as the hand-off
     *  is composed from. [stamp] is the facts word, raw. */
    data class Facts(
        val app: String = "",
        val pkg: String = "",
        val versionCode: String = "",
        val versionName: String = "",
        val minSdk: String = "",
        val targetSdk: String = "",
        val file: String = "",
        val stamp: String = "",
        val sha256: String = "",
        val md5: String = "",
        val bytes: Long = 0L
    )

    /** Parse the facts file's key=value lines. A missing or
     *  malformed file parses to empty facts — the callers
     *  treat empty facts as "the hand-off cannot be composed
     *  from verified facts" and say so, never guess. */
    fun parseFacts(text: String): Facts {
        if (text.isBlank()) return Facts()
        val m = LinkedHashMap<String, String>()
        for (line in text.lines()) {
            val i = line.indexOf('=')
            if (i > 0) m[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        return Facts(
            app = m["app"] ?: "",
            pkg = m["package"] ?: "",
            versionCode = m["versionCode"] ?: "",
            versionName = m["versionName"] ?: "",
            minSdk = m["minSdk"] ?: "",
            targetSdk = m["targetSdk"] ?: "",
            file = m["file"] ?: "",
            stamp = m["stamp"] ?: "",
            sha256 = (m["sha256"] ?: "").lowercase(),
            md5 = (m["md5"] ?: "").lowercase(),
            bytes = (m["bytes"] ?: "").toLongOrNull() ?: 0L
        )
    }

    /** A facts record is complete enough to compose a
     *  hand-off from when the app, its package, its file and
     *  its SHA-256 all stand — the four facts the hand-off
     *  exists to carry. */
    fun factsComplete(f: Facts): Boolean =
        f.app.isNotEmpty() && f.pkg.isNotEmpty() && f.file.isNotEmpty() && f.sha256.length == 64

    // ---------- the hand-off ----------

    /**
     * The workshop hand-off, in the standing form: what it
     * is, the file, its size and both hashes, its stamp in
     * plain words, and the road back. This is the text she
     * shows him and the text that rides with the file — the
     * workshop signs what this record describes, and the
     * return is checked against the pending record composed
     * from the same facts ([handoffRecordText]).
     */
    fun handoffText(f: Facts): String {
        val sb = StringBuilder()
        sb.append("WORKSHOP HAND-OFF — ${f.app}\n")
        sb.append("What it is: ${f.app}, package ${f.pkg}, version ${f.versionName} (versionCode ${f.versionCode}) — built on this phone by Nova's full APK road.\n")
        sb.append("File: ${f.file} (${f.bytes} bytes)\n")
        sb.append("SHA-256: ${f.sha256}\n")
        if (f.md5.isNotEmpty()) sb.append("MD5: ${f.md5}\n")
        sb.append(stampLine(stampForFactsWord(f.stamp))).append("\n")
        sb.append("The road back: hand this file to the workshop for signing. The signed package returns by your hand, and Nova verifies its signer against the workshop's fingerprint of record before she calls it done or offers it for install.")
        return sb.toString()
    }

    /** The pending hand-off record she keeps (line-based,
     *  key=value — the same grammar as the facts file, plus
     *  the project it came from and when it was handed off),
     *  so the return leg checks the returned file against
     *  the build that actually went out. */
    fun handoffRecordText(f: Facts, project: String, handedOffAtMs: Long): String {
        val sb = StringBuilder()
        sb.append("app=").append(f.app).append('\n')
        sb.append("package=").append(f.pkg).append('\n')
        sb.append("versionCode=").append(f.versionCode).append('\n')
        sb.append("versionName=").append(f.versionName).append('\n')
        sb.append("file=").append(f.file).append('\n')
        sb.append("stamp=").append(f.stamp).append('\n')
        sb.append("sha256=").append(f.sha256).append('\n')
        sb.append("project=").append(project).append('\n')
        sb.append("handedOffAt=").append(handedOffAtMs)
        return sb.toString()
    }

    /** The pending record read back; empty facts when no
     *  hand-off is pending (or the record is unreadable). */
    fun parseHandoffRecord(text: String): Facts = parseFacts(text)

    /** The project a pending record names ("" when none). */
    fun handoffRecordProject(text: String): String {
        for (line in text.lines()) {
            if (line.startsWith("project=")) return line.substringAfter('=').trim()
        }
        return ""
    }

    // ---------- the return: verify before "done" ----------

    enum class Verdict { WORKSHOP_SIGNED, WRONG_SIGNER, NOT_SIGNED }

    /**
     * The verdict on a returned package's signer. [signerSha256]
     * is the signer's SHA-256 in any printed form (apksigner's
     * bare hex, keytool's colon form) or null/blank when the
     * file carries no signature at all. The comparison is
     * against the identity record's constant — a match is the
     * ONLY road to calling a returned package signed.
     */
    fun verdictFor(signerSha256: String?): Verdict {
        val n = normalizeFingerprint(signerSha256 ?: "")
        if (n.isEmpty()) return Verdict.NOT_SIGNED
        return if (n == WORKSHOP_SIGNER_SHA256) Verdict.WORKSHOP_SIGNED else Verdict.WRONG_SIGNER
    }

    /** The returned file must be the app that went out —
     *  same package and same versionCode — before its signer
     *  is even weighed. A different app is not a bad return
     *  of this hand-off; it is not this hand-off's return at
     *  all. */
    fun returnMatches(pending: Facts, returnedPkg: String, returnedVersionCode: String): Boolean =
        pending.pkg.isNotEmpty() && returnedPkg == pending.pkg &&
            (pending.versionCode.isEmpty() || returnedVersionCode.isEmpty() || pending.versionCode == returnedVersionCode)

    /** The one plain line she says for a return verdict —
     *  composed so a wrong or absent signature can never be
     *  phrased as a success. [observedSigner] is the returned
     *  file's signer fingerprint as printed (any form). */
    fun verdictLine(verdict: Verdict, fileName: String, observedSigner: String): String = when (verdict) {
        Verdict.WORKSHOP_SIGNED ->
            "$fileName is back and verified: its signer is the workshop's fingerprint of record (${fingerprintShort(WORKSHOP_SIGNER_SHA256)}…). It is signed, and it is offered for install — the final install tap is yours."
        Verdict.WRONG_SIGNER -> {
            val short = fingerprintShort(normalizeFingerprint(observedSigner))
            "$fileName is signed, but NOT by the workshop: its signer's fingerprint reads ${if (short.isNotEmpty()) "$short…" else "unreadable"}, and the workshop's of record is ${fingerprintShort(WORKSHOP_SIGNER_SHA256)}…. I won't call it signed and I won't offer it for install. The hand-off stays open for the real return."
        }
        Verdict.NOT_SIGNED ->
            "$fileName carries no signature at all — it is not the workshop's signed return (it may be the unsigned file that went out). I won't call it signed and I won't offer it for install. The hand-off stays open for the real return."
    }

    /** The line for a returned file that is not the app the
     *  pending hand-off describes. */
    fun returnMismatchLine(pending: Facts, fileName: String, returnedPkg: String): String =
        "$fileName is package ${if (returnedPkg.isNotEmpty()) returnedPkg else "unreadable"}, and the hand-off waiting is for ${pending.app} (${pending.pkg}) — this file is not that app's return, so I did not weigh its signer. The hand-off stays open."

    // ---------- reading the verify job's output ----------

    /** The signer SHA-256 digest in an apksigner
     *  `verify --print-certs` output (the "Signer #1
     *  certificate SHA-256 digest:" line), normalized to
     *  bare hex; "" when the output carries none (an
     *  unsigned file's verify output names no signer). */
    fun signerDigestFromVerifyOutput(text: String): String {
        return signerDigestsFromVerifyOutput(text).firstOrNull() ?: ""
    }

    /** All certificate digests reported by apksigner. Update
     *  verification must reject multi-signer packages rather than
     *  trusting only the first signer in the output. */
    fun signerDigestsFromVerifyOutput(text: String): List<String> {
        val out = ArrayList<String>()
        for (line in text.lines()) {
            val i = line.indexOf("certificate SHA-256 digest:")
            if (i >= 0) {
                val digest = normalizeFingerprint(line.substring(i + "certificate SHA-256 digest:".length))
                if (digest.isNotEmpty()) out.add(digest)
            }
        }
        return out
    }

    /** The (package, versionCode) pair in an aapt2 badging
     *  dump's first line; ("" to "") when it doesn't stand. */
    fun badgingFromOutput(text: String): Pair<String, String> {
        for (line in text.lines()) {
            val t = line.trim()
            if (!t.startsWith("package: name='")) continue
            val pkg = t.substringAfter("package: name='").substringBefore('\'')
            val vc = if (t.contains("versionCode='")) {
                t.substringAfter("versionCode='").substringBefore('\'')
            } else {
                ""
            }
            return pkg to vc
        }
        return "" to ""
    }
}
