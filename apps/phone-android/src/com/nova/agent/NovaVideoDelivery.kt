package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaVideoDelivery — BUILD 67, the carried item from build
 * 66's freeze report: THE CLIP DELIVERY LEG. A clip finished
 * by his video package (the LTX-2 stage on its seat) lands on
 * this phone as a file — through his own hand, a download, or
 * any road that puts files in Downloads — together with a
 * small delivery record the package writes beside it:
 * `<clip>.delivery.json` carrying {"jobId": …, "file": …}.
 * Until this leg existed, such a clip could only ever read
 * NotOnThisPhone on the Video tab's watch screen: no job
 * record held its path.
 *
 * [ingest] is the pure seam over the shipped record law
 * (NovaVideoJobs): for each delivery record —
 *  - the job must stand in the record (else NoSuchJob);
 *  - the clip file must exist on this device (else
 *    ClipNotOnDevice — the record is not touched);
 *  - a job already carrying the path reads AlreadyLanded
 *    (a second scan never duplicates it);
 *  - else LANDED: the clip's on-device path is written into
 *    the job's `queuePaths` and its status is set to
 *    `queued` — a finished state in the record law, so
 *    NovaVideoJobs.watchState reads Playable from the
 *    standing law, unchanged. The write is a direct record
 *    write, deliberately NOT NovaVideoJobs.transition: the
 *    package's finishing legs "arrive as facts" (the record
 *    law's own words on its transition table), and a landed
 *    clip is exactly such a fact.
 *
 * The pick and the gates are NOT touched: a landed job is
 * still unchosen, and approve(GATE_POST) still refuses it
 * until he picks it and approves the cut list — exactly as
 * shipped in 66, at both doors.
 */
object NovaVideoDelivery {

    /** One delivery record, as the package writes it. */
    data class Delivery(val jobId: String, val clipPath: String)

    enum class Verdict { LANDED, NO_SUCH_JOB, CLIP_NOT_ON_DEVICE, ALREADY_LANDED }

    data class Outcome(val delivery: Delivery, val verdict: Verdict)

    /** The sidecar suffix the package writes beside a clip. */
    const val SIDECAR_SUFFIX: String = ".delivery.json"

    /** Parse one sidecar's text into a [Delivery], resolved
     *  against the folder the sidecar stands in: the record
     *  names the clip by file name; the on-device path is
     *  the sidecar's sibling. Null on a malformed record. */
    fun parseSidecar(sidecarText: String, folderPath: String): Delivery? {
        return try {
            val o = JSONObject(sidecarText)
            val jobId = o.optString("jobId", "").trim()
            val file = o.optString("file", "").trim()
            if (jobId.isEmpty() || file.isEmpty()) null
            else Delivery(jobId, folderPath.trimEnd('/') + "/" + file)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Ingest [deliveries] into [jobs] (the record's job
     * objects, mutated in place on a landing — the caller
     * saves the ones that changed). [fileExists] is the
     * device read. Returns one [Outcome] per delivery, in
     * order. Pure over the records.
     */
    fun ingest(
        jobs: List<JSONObject>,
        deliveries: List<Delivery>,
        nowMs: Long,
        fileExists: (String) -> Boolean
    ): List<Outcome> {
        val byId = HashMap<String, JSONObject>()
        for (j in jobs) byId[j.optString("id", "")] = j
        val out = ArrayList<Outcome>(deliveries.size)
        for (d in deliveries) {
            val job = byId[d.jobId]
            if (job == null) {
                out.add(Outcome(d, Verdict.NO_SUCH_JOB))
                continue
            }
            if (!fileExists(d.clipPath)) {
                out.add(Outcome(d, Verdict.CLIP_NOT_ON_DEVICE))
                continue
            }
            val paths = job.optJSONArray("queuePaths") ?: JSONArray()
            var already = false
            for (i in 0 until paths.length()) {
                if (paths.optString(i, "") == d.clipPath) already = true
            }
            if (already) {
                out.add(Outcome(d, Verdict.ALREADY_LANDED))
                continue
            }
            paths.put(d.clipPath)
            job.put("queuePaths", paths)
            job.put("status", NovaVideoJobs.STATE_QUEUED)
            job.put("deliveredAt", nowMs)
            job.put("updatedAt", nowMs)
            out.add(Outcome(d, Verdict.LANDED))
        }
        return out
    }

    /**
     * The device leg: scan for delivery sidecars, ingest
     * what stands there into the job record, and save every
     * job that landed. Runs when the Video tab opens (its
     * refresh seam) — a delivered clip is standing on the
     * watch screen the next time he opens the tab. Returns
     * the outcomes (the tab ignores them; the seam's callers
     * and the journal read them).
     *
     * BUILD 69 (downloads to her side): the drop point is
     * RE-POINTED to her own downloads folder (her Linux
     * home/downloads) — the package writes there now. The
     * pre-69 public-Downloads drop is still scanned, under
     * the fetch-and-clean rule: a delivery package found
     * there is ingested, and its shared-storage copies (the
     * sidecar and the clip) are then deleted, so her working
     * files do not stay in his storage. Only files paired
     * with a delivery sidecar are ever cleaned — a lone clip
     * in Downloads is his and is never touched.
     */
    fun scanDownloads(ctx: android.content.Context, nowMs: Long): List<Outcome> {
        val out = ArrayList<Outcome>()
        out.addAll(scanFolder(NovaLinux.downloadsDir(ctx), nowMs, cleanAfter = false))
        val pub = android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOWNLOADS
        )
        if (pub != null) out.addAll(scanFolder(pub, nowMs, cleanAfter = true))
        return out
    }

    private fun scanFolder(folder: java.io.File, nowMs: Long, cleanAfter: Boolean): List<Outcome> {
        val files = try {
            folder.listFiles { f -> f.isFile && f.name.endsWith(SIDECAR_SUFFIX) }?.toList() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        if (files.isEmpty()) return emptyList()
        val deliveries = ArrayList<Delivery>()
        for (f in files) {
            val text = try { f.readText() } catch (e: Exception) { continue }
            parseSidecar(text, folder.absolutePath)?.let { deliveries.add(it) }
        }
        if (deliveries.isEmpty()) return emptyList()
        val jobs = NovaVideoJobs.jobs()
        val outcomes = ingest(jobs, deliveries, nowMs) { File(it).isFile }
        val landedIds = outcomes.filter { it.verdict == Verdict.LANDED }.map { it.delivery.jobId }.toSet()
        for (job in jobs) {
            if (job.optString("id", "") in landedIds) NovaVideoJobs.saveJob(job)
        }
        if (cleanAfter) {
            for (o in outcomes) {
                if (o.verdict != Verdict.LANDED) continue
                val clip = File(o.delivery.clipPath)
                val sidecar = File(o.delivery.clipPath + SIDECAR_SUFFIX)
                val clipGone = try { !clip.exists() || clip.delete() } catch (e: Exception) { false }
                val sideGone = try { !sidecar.exists() || sidecar.delete() } catch (e: Exception) { false }
                try {
                    NovaJournal.write(
                        "video", "delivery-fetch-clean",
                        "Fetched a delivered clip out of his Downloads into the watch queue and cleaned the shared copies (clip ${if (clipGone) "removed" else "NOT removed"}, sidecar ${if (sideGone) "removed" else "NOT removed"})."
                    )
                } catch (e: Exception) { }
            }
        }
        return outcomes
    }
}
