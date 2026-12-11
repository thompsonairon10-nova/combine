package com.nova.agent;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Properties;

/**
 * NovaBigDownload — v12.7 Lane I: the big-file download engine.
 *
 * Downloads ONE file up to the transfer ceiling of record
 * (TRANSFER_CEILING_BYTES = 2 GB per file/transfer, owner order
 * 2026-11-16, fence F-AF §3 — no artificial cap below it exists
 * here; free storage is the only other limit and is named when
 * it binds) as a single file, streamed to disk in fixed 64 KiB
 * chunks. The whole
 * file is NEVER held in memory and NEVER crosses the JS bridge as
 * base64 — that is exactly the path this class exists to bypass
 * (NovaBridge.saveAttachment caps at 15 MB and base64s its payload).
 *
 * Contract (every claim is made only after it is checked):
 *  - RESUME: an interrupted transfer keeps its partial in the work
 *    dir; the next download() call for the same URL resumes with an
 *    HTTP Range request from the partial's exact byte offset.
 *  - NO SILENT RESTARTS: if the server answers 200 instead of 206,
 *    offers no Range support, rejects the range (416), or its
 *    ETag / Last-Modified no longer matches the partial's, the
 *    engine restarts from zero AND says so — status.restarted is
 *    true and status.restartReason names the cause.
 *  - INTEGRITY: at end of stream the byte count is checked against
 *    the known total (Content-Length / Content-Range) and the
 *    SHA-256 computed over the whole file is checked against the
 *    caller's expected hash when one was supplied. A mismatch is a
 *    FAILED state, the file is NOT published, and
 *    status.partialDisposition states what happened to the partial.
 *  - PUBLISH LAST: the Publisher (MediaStore Downloads on device)
 *    is invoked only after size + hash verification passes, and it
 *    streams its copy and re-verifies what it wrote.
 *
 * The engine core depends only on java.* so it can be compiled and
 * driven off-device. The network sits behind the narrow Transport
 * seam (one open() call): production uses HttpTransport; a test
 * harness whose JVM cannot open sockets can inject another
 * Range-capable transport and still drive THIS code — chunking,
 * resume offsets, validator checks, hashing and the state machine
 * are all here, never in the transport.
 *
 * Threading: download() is synchronous and blocking; callers run it
 * on a worker thread (the bridge glue does). cancel() may be called
 * from any thread. All sizes are long — a 5 GiB file overflows int.
 */
public final class NovaBigDownload {

    /** Fixed bounded buffer: 64 KiB, whatever the file size. */
    public static final int BUFFER_BYTES = 64 * 1024;

    /**
     * The transfer ceiling of record: 2 GB per file/transfer
     * (2_147_483_648 bytes; owner order 2026-11-16, fence F-AF
     * §3). A transfer whose known size exceeds it fails plainly
     * BEFORE streaming (and mid-stream if the server understated
     * its size) — never silently truncated, never partially
     * published. NovaLimits.TRANSFER_CEILING_BYTES is the
     * Kotlin-facing alias of this one constant.
     */
    public static final long TRANSFER_CEILING_BYTES = 2147483648L;

    public enum State { IDLE, RUNNING, INTERRUPTED, VERIFYING, PUBLISHING, DONE, FAILED }

    // ------------------------------------------------------------------
    // Transport seam
    // ------------------------------------------------------------------

    /** One HTTP-like response. body may be null for error statuses. */
    public static final class Response {
        public final int status;            // 200, 206, 416, ...
        public final long bodyLength;       // bytes this body will deliver, -1 unknown
        public final long totalLength;      // whole-file length from Content-Range, -1 unknown
        public final long rangeStart;       // parsed Content-Range start, -1 if none
        public final String etag;           // may be null
        public final String lastModified;   // may be null
        public final boolean acceptRanges;
        public final InputStream body;
        public Response(int status, long bodyLength, long totalLength, long rangeStart,
                        String etag, String lastModified, boolean acceptRanges, InputStream body) {
            this.status = status; this.bodyLength = bodyLength; this.totalLength = totalLength;
            this.rangeStart = rangeStart; this.etag = etag; this.lastModified = lastModified;
            this.acceptRanges = acceptRanges; this.body = body;
        }
    }

    public interface Transport {
        /**
         * Open url. If rangeStart > 0 the implementation requests
         * "Range: bytes=<rangeStart>-" and, when a validator is
         * known, "If-Range" with it. Implementations must NOT follow
         * a redirect that drops the Range header silently — the
         * stock HttpURLConnection keeps headers on same-protocol
         * redirects only; cross-protocol redirects surface as their
         * 3xx status and the engine reports them.
         */
        Response open(String url, long rangeStart, String etag, String lastModified) throws IOException;
    }

    /** Stock transport: HttpURLConnection, streamed, no buffering of the body. */
    public static final class HttpTransport implements Transport {
        public Response open(String url, long rangeStart, String etag, String lastModified) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(30000);
            c.setReadTimeout(120000);
            c.setRequestProperty("Accept-Encoding", "identity"); // ranges are meaningless over gzip
            if (rangeStart > 0) {
                c.setRequestProperty("Range", "bytes=" + rangeStart + "-");
                String v = etag != null && etag.length() > 0 ? etag : lastModified;
                if (v != null && v.length() > 0) c.setRequestProperty("If-Range", v);
            }
            int status = c.getResponseCode();
            long total = -1, rStart = -1;
            String cr = c.getHeaderField("Content-Range"); // bytes start-end/total
            if (cr != null && cr.startsWith("bytes ")) {
                try {
                    String rest = cr.substring(6);
                    int dash = rest.indexOf('-'), slash = rest.indexOf('/');
                    if (dash > 0) rStart = Long.parseLong(rest.substring(0, dash).trim());
                    if (slash > 0) { String t = rest.substring(slash + 1).trim(); if (!"*".equals(t)) total = Long.parseLong(t); }
                } catch (Exception ignored) { /* malformed Content-Range: total stays unknown, byte-count check is skipped, hash still guards */ }
            }
            long bodyLen = c.getContentLengthLong();
            String ar = c.getHeaderField("Accept-Ranges");
            InputStream body = null;
            if (status >= 200 && status < 300) body = c.getInputStream();
            return new Response(status, bodyLen, total, rStart,
                    c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"),
                    ar != null && ar.contains("bytes"), body);
        }
    }

    // ------------------------------------------------------------------
    // Publisher seam (Downloads lives behind this)
    // ------------------------------------------------------------------

    public interface Publisher {
        /**
         * Stream-copy src into the destination (Downloads), then
         * re-read what was written and verify byte count AND SHA-256
         * against the expected values. Throws IOException on any
         * mismatch (after removing the bad copy). Returns a locator
         * for the published file (content URI on device, path in a
         * directory-backed publisher).
         */
        String publish(File src, String name, String mime, long expectedBytes, String expectedSha256) throws IOException;
    }

    /** Directory-backed publisher: the API 26-28 fallback shape and the harness stand-in for Downloads. */
    public static final class DirectoryPublisher implements Publisher {
        private final File dir;
        public DirectoryPublisher(File dir) { this.dir = dir; }
        public String publish(File src, String name, String mime, long expectedBytes, String expectedSha256) throws IOException {
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("destination folder could not be created");
            File dst = new File(dir, name);
            int i = 1;
            while (dst.exists()) { // never overwrite silently: file, file (1), ...
                int dot = name.lastIndexOf('.');
                dst = new File(dir, dot > 0 ? name.substring(0, dot) + " (" + i + ")" + name.substring(dot) : name + " (" + i + ")");
                i++;
            }
            copyAndVerify(src, dst, expectedBytes, expectedSha256);
            return dst.getAbsolutePath();
        }
        static void copyAndVerify(File src, File dst, long expectedBytes, String expectedSha256) throws IOException {
            MessageDigest md = newDigest();
            long n = 0;
            FileInputStream in = new FileInputStream(src);
            try {
                FileOutputStream out = new FileOutputStream(dst);
                try {
                    byte[] buf = new byte[BUFFER_BYTES];
                    int r;
                    while ((r = in.read(buf)) != -1) { out.write(buf, 0, r); md.update(buf, 0, r); n += r; }
                    out.flush();
                    try { out.getFD().sync(); } catch (Exception ignored) {}
                } finally { out.close(); }
            } finally { in.close(); }
            if (n != expectedBytes) { dst.delete(); throw new IOException("published copy has " + n + " bytes, expected " + expectedBytes + " — copy removed"); }
            // Re-read what actually landed and hash THAT. Each digest
            // is taken ONCE into a String: MessageDigest.digest()
            // resets the digest, so a second call would hash nothing.
            MessageDigest md2 = newDigest();
            long back = hashFile(dst, md2);
            String copyHash = toHex(md.digest());
            String backHash = toHex(md2.digest());
            if (back != expectedBytes || (expectedSha256 != null && expectedSha256.length() > 0 && !expectedSha256.equalsIgnoreCase(backHash))) {
                dst.delete();
                throw new IOException("published copy failed read-back verification — copy removed");
            }
            if (!copyHash.equals(backHash)) { dst.delete(); throw new IOException("published copy differs from the verified source — copy removed"); }
        }
    }

    // ------------------------------------------------------------------
    // Status — the surface the page polls
    // ------------------------------------------------------------------

    public static final class Status {
        public volatile State state = State.IDLE;
        public volatile long bytesDone = 0;        // bytes safely in the partial / final file
        public volatile long totalBytes = -1;      // -1 = server did not say
        public volatile long resumedFrom = 0;      // offset a successful 206 resume continued from (0 = fresh)
        public volatile boolean restarted = false; // a restart-from-zero happened during this download() call
        public volatile String restartReason = ""; // plain words, set whenever restarted is true
        public volatile String sha256 = "";        // computed over the whole file, once known
        public volatile String error = "";         // plain-words failure / interruption reason
        public volatile String publishedTo = "";   // locator returned by the Publisher, DONE only
        public volatile String partialDisposition = ""; // what happened / will happen to the partial
        public volatile long partialBytes = 0;     // partial size on disk right now
        Status copy() {
            Status s = new Status();
            s.state = state; s.bytesDone = bytesDone; s.totalBytes = totalBytes; s.resumedFrom = resumedFrom;
            s.restarted = restarted; s.restartReason = restartReason; s.sha256 = sha256; s.error = error;
            s.publishedTo = publishedTo; s.partialDisposition = partialDisposition; s.partialBytes = partialBytes;
            return s;
        }
    }

    public interface Listener { void onProgress(Status snapshot); }

    // ------------------------------------------------------------------
    // Engine
    // ------------------------------------------------------------------

    private final File partialFile;
    private final File metaFile;
    private final Transport transport;
    private final Publisher publisher;
    private final Status status = new Status();
    private volatile boolean cancelled = false;
    private volatile InputStream activeBody = null;
    private volatile Listener listener = null;

    public NovaBigDownload(File workDir, String id, Transport transport, Publisher publisher) {
        if (!workDir.exists()) workDir.mkdirs();
        String safe = id == null ? "dl" : id.replaceAll("[^A-Za-z0-9_-]", "");
        if (safe.length() == 0) safe = "dl";
        this.partialFile = new File(workDir, safe + ".part");
        this.metaFile = new File(workDir, safe + ".meta");
        this.transport = transport;
        this.publisher = publisher;
        if (partialFile.exists()) { status.partialBytes = partialFile.length(); status.bytesDone = status.partialBytes; }
    }

    public Status status() { return status.copy(); }
    public File partialFile() { return partialFile; }

    public void cancel() {
        cancelled = true;
        try { if (activeBody != null) activeBody.close(); } catch (Exception ignored) {}
    }

    private void emit() { Listener l = listener; if (l != null) { try { l.onProgress(status.copy()); } catch (Exception ignored) {} } }

    /**
     * Run (or resume) the download to completion. Returns the final
     * status snapshot; never throws for network/integrity failures —
     * those are states (INTERRUPTED = call again to resume,
     * FAILED = terminal, see error + partialDisposition).
     */
    public Status download(String url, String name, String mime, String expectedSha256) {
        cancelled = false;
        status.restarted = false; status.restartReason = ""; status.error = "";
        String safeName = sanitiseName(name);
        try {
            run(url, safeName, mime, expectedSha256 == null ? "" : expectedSha256.trim());
        } catch (Exception e) {
            status.state = State.FAILED;
            status.error = "Download failed: " + String.valueOf(e.getMessage());
            status.partialBytes = partialFile.exists() ? partialFile.length() : 0;
            status.partialDisposition = status.partialBytes > 0
                    ? "partial kept in Nova's private store — calling download again resumes it"
                    : "no partial on disk";
        }
        // BUILD 95: a download that ends FAILED — by the
        // catch above or by any of run()'s own failure
        // exits, all of which settle here — records its hit
        // on the big download's own blocker, at this one
        // door every download returns through. INTERRUPTED
        // is a state, not a failure, and records nothing.
        if (status.state == State.FAILED) {
            try {
                NovaBlockerLog.INSTANCE.programHit(
                    "download-failed", "big download", status.error,
                    "download " + safeName, "the download failed");
            } catch (Exception ignored) {
                /* the seam guards itself; never take the download down */
            }
        }
        emit();
        return status();
    }

    private void run(String url, String name, String mime, String expectedSha256) throws Exception {
        Properties meta = loadMeta();
        if (partialFile.exists() && meta.getProperty("url") != null && !meta.getProperty("url").equals(url)) {
            truncatePartial("the partial on disk belongs to a different address, so it was discarded and the download restarted from zero");
            meta = new Properties();
        }
        int restarts = 0;
        while (true) {
            long offset = partialFile.exists() ? partialFile.length() : 0;
            status.bytesDone = offset; status.partialBytes = offset;
            long knownTotal = parseLong(meta.getProperty("total"), -1);
            if (knownTotal > TRANSFER_CEILING_BYTES) {
                // A partial from an earlier run already proves the
                // file is over the ceiling: refuse before any
                // verify/publish of an over-ceiling transfer.
                failOverCeiling(knownTotal);
                return;
            }
            if (offset > 0 && knownTotal > 0 && offset == knownTotal) {
                // A previous run finished the transfer but died before
                // verify/publish. Skip straight to verification.
                status.totalBytes = knownTotal;
                MessageDigest mdFull = newDigest();
                hashFile(partialFile, mdFull);
                finishVerifyPublish(name, mime, expectedSha256, mdFull);
                return;
            }
            if (offset > 0 && knownTotal > 0 && offset > knownTotal) {
                truncatePartial("the partial on disk is larger than the file the server described, so it was discarded and the download restarted from zero");
                meta = new Properties(); offset = 0; status.bytesDone = 0;
            }

            MessageDigest md = newDigest();
            if (offset > 0) {
                // The digest must cover the WHOLE file, so re-hash the
                // partial's prefix (streamed) before appending to it.
                hashFile(partialFile, md);
            }
            status.state = State.RUNNING; emit();

            Response resp = transport.open(url, offset, meta.getProperty("etag"), meta.getProperty("lastModified"));
            String whyRestart = null;
            if (offset > 0) {
                if (resp.status == 200) {
                    whyRestart = resp.acceptRanges
                            ? "the server answered 200 instead of 206 to the resume request, so the download restarted from zero rather than pretend to resume"
                            : "the server offers no Range support (it answered the resume request with a plain 200), so the download restarted from zero";
                } else if (resp.status == 206) {
                    if (resp.rangeStart >= 0 && resp.rangeStart != offset)
                        whyRestart = "the server's 206 response started at byte " + resp.rangeStart + " instead of the partial's " + offset + ", so the download restarted from zero";
                    else if (validatorChanged(meta.getProperty("etag"), resp.etag, meta.getProperty("lastModified"), resp.lastModified))
                        whyRestart = "the file on the server changed since the partial was downloaded (its ETag / Last-Modified no longer matches), so the download restarted from zero";
                } else if (resp.status == 416) {
                    if (knownTotal > 0 && offset == knownTotal) {
                        closeQuiet(resp.body);
                        finishVerifyPublish(name, mime, expectedSha256, md);
                        return;
                    }
                    whyRestart = "the server rejected the resume range (416) before the file was complete, so the download restarted from zero";
                } else {
                    closeQuiet(resp.body);
                    failHttp(resp.status, offset);
                    return;
                }
            } else {
                if (resp.status != 200 && resp.status != 206) { closeQuiet(resp.body); failHttp(resp.status, 0); return; }
                if (resp.status == 206 && resp.rangeStart > 0) { closeQuiet(resp.body); status.state = State.FAILED; status.error = "The server answered a fresh request with a partial response starting at byte " + resp.rangeStart + " — refusing to build a file with a hole in it."; return; }
            }
            if (whyRestart != null) {
                closeQuiet(resp.body);
                restarts++;
                if (restarts > 3) {
                    status.state = State.FAILED;
                    status.error = "The server forced a restart three times (" + whyRestart + ") — giving up rather than loop.";
                    status.restarted = true; status.restartReason = whyRestart;
                    return;
                }
                truncatePartial(whyRestart);
                meta = new Properties();
                continue; // fresh attempt from zero, reason already recorded
            }

            // Headers accepted: pin the validators + total BEFORE streaming.
            long total;
            if (resp.status == 206) total = resp.totalLength > 0 ? resp.totalLength : (resp.bodyLength >= 0 ? offset + resp.bodyLength : knownTotal);
            else total = resp.bodyLength >= 0 ? resp.bodyLength : (resp.totalLength > 0 ? resp.totalLength : -1);
            status.totalBytes = total;
            if (total > TRANSFER_CEILING_BYTES) {
                closeQuiet(resp.body);
                failOverCeiling(total);
                return;
            }
            if (total > 0) {
                // Free storage is the honest binding limit under
                // the ceiling: name it plainly when it binds,
                // before a single byte is streamed.
                long usable = usableSpaceBytes();
                if (usable > 0 && total - offset > usable) {
                    closeQuiet(resp.body);
                    status.state = State.FAILED;
                    status.error = "Not enough free storage for this download: the file is " + total +
                            " bytes and only " + usable + " bytes are free on this device — " +
                            "free storage, not a Nova limit, is what binds here.";
                    status.partialBytes = partialFile.exists() ? partialFile.length() : 0;
                    status.partialDisposition = status.partialBytes > 0
                            ? "earlier partial kept in Nova's private store for resume once space is freed"
                            : "no partial on disk";
                    return;
                }
            }
            if (offset > 0 && resp.status == 206) status.resumedFrom = offset;
            meta.setProperty("url", url);
            if (resp.etag != null) meta.setProperty("etag", resp.etag);
            if (resp.lastModified != null) meta.setProperty("lastModified", resp.lastModified);
            if (total > 0) meta.setProperty("total", String.valueOf(total));
            saveMeta(meta);

            // ---- stream, chunk by bounded chunk ----
            InputStream in = resp.body;
            if (in == null) { status.state = State.FAILED; status.error = "The server sent no file body (HTTP " + resp.status + ")."; return; }
            activeBody = in;
            FileOutputStream out = new FileOutputStream(partialFile, offset > 0);
            boolean dropped = false; String dropWhy = "";
            boolean overCeiling = false;
            try {
                byte[] buf = new byte[BUFFER_BYTES];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    status.bytesDone += n;
                    status.partialBytes = status.bytesDone;
                    emit();
                    if (status.bytesDone > TRANSFER_CEILING_BYTES) { overCeiling = true; break; }
                    if (cancelled) { dropped = true; dropWhy = "cancelled"; break; }
                }
                out.flush();
                try { out.getFD().sync(); } catch (Exception ignored) {}
            } catch (IOException ioe) {
                dropped = true; dropWhy = String.valueOf(ioe.getMessage());
            } finally {
                try { out.close(); } catch (Exception ignored) {}
                closeQuiet(in); activeBody = null;
            }
            status.partialBytes = partialFile.exists() ? partialFile.length() : 0;
            status.bytesDone = status.partialBytes;
            if (overCeiling) {
                // The server understated its size and the stream
                // crossed the ceiling mid-flight: terminal, never
                // published, partial kept for inspection only.
                status.state = State.FAILED;
                status.error = "The server sent more than the 2 GB transfer ceiling " +
                        "(2,147,483,648 bytes) — the download was stopped at " + status.bytesDone +
                        " bytes and was NOT published.";
                status.partialDisposition = "partial kept in Nova's private store for inspection; it was NOT published to Downloads";
                return;
            }
            if (dropped) {
                status.state = State.INTERRUPTED;
                status.error = cancelled
                        ? "Download stopped by request at " + status.bytesDone + " bytes — the partial is kept, and downloading again resumes from there."
                        : "The connection dropped at " + status.bytesDone + " bytes (" + dropWhy + ") — the partial is kept, and downloading again resumes from there.";
                status.partialDisposition = "partial kept in Nova's private store at " + status.partialBytes + " bytes for resume";
                return;
            }
            if (total > 0 && status.bytesDone != total) {
                if (status.bytesDone < total) {
                    status.state = State.INTERRUPTED;
                    status.error = "The stream ended early at " + status.bytesDone + " of " + total + " bytes — the partial is kept, and downloading again resumes from there.";
                    status.partialDisposition = "partial kept in Nova's private store at " + status.partialBytes + " bytes for resume";
                    return;
                }
                status.state = State.FAILED;
                status.error = "The server sent " + status.bytesDone + " bytes but described a " + total + "-byte file — refusing to publish an oversized mismatch.";
                status.partialDisposition = "partial kept in Nova's private store for inspection; it was NOT published to Downloads";
                return;
            }
            finishVerifyPublish(name, mime, expectedSha256, md);
            return;
        }
    }

    private void finishVerifyPublish(String name, String mime, String expectedSha256, MessageDigest mdWholeFile) {
        status.state = State.VERIFYING; emit();
        String sha = toHex(mdWholeFile.digest());
        status.sha256 = sha;
        if (status.totalBytes > 0 && status.bytesDone != status.totalBytes) {
            status.state = State.FAILED;
            status.error = "Byte-count check failed: " + status.bytesDone + " bytes on disk, " + status.totalBytes + " expected — NOT published to Downloads.";
            status.partialDisposition = "partial kept in Nova's private store; it was NOT published to Downloads";
            return;
        }
        if (expectedSha256.length() > 0 && !expectedSha256.equalsIgnoreCase(sha)) {
            status.state = State.FAILED;
            status.error = "SHA-256 check failed: expected " + expectedSha256.toLowerCase() + " but the downloaded file hashes to " + sha + " — NOT published to Downloads.";
            // The partial's bytes are wrong; resuming them would only
            // continue bad data. Delete it and SAY so.
            try { partialFile.delete(); } catch (Exception ignored) {}
            try { metaFile.delete(); } catch (Exception ignored) {}
            status.partialBytes = 0;
            status.partialDisposition = "partial deleted because its bytes failed the SHA-256 check — resuming it would only continue bad data; a retry starts from zero";
            return;
        }
        status.state = State.PUBLISHING; emit();
        try {
            String where = publisher.publish(partialFile, name, mime, status.bytesDone, sha);
            status.publishedTo = where == null ? "" : where;
        } catch (Exception e) {
            status.state = State.FAILED;
            status.error = "The file downloaded and verified, but publishing it to Downloads failed: " + String.valueOf(e.getMessage());
            status.partialDisposition = "verified partial kept in Nova's private store — downloading again re-publishes without re-downloading";
            status.partialBytes = partialFile.exists() ? partialFile.length() : 0;
            return;
        }
        try { partialFile.delete(); } catch (Exception ignored) {}
        try { metaFile.delete(); } catch (Exception ignored) {}
        status.partialBytes = 0;
        status.partialDisposition = "partial removed after its verified copy was published to Downloads";
        status.state = State.DONE;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Terminal refusal for a transfer over the 2 GB ceiling. */
    private void failOverCeiling(long total) {
        status.state = State.FAILED;
        status.totalBytes = total;
        status.error = "That file is " + total + " bytes — over Nova's 2 GB transfer ceiling " +
                "(2,147,483,648 bytes per file/transfer), so it was not downloaded.";
        status.partialBytes = partialFile.exists() ? partialFile.length() : 0;
        status.partialDisposition = status.partialBytes > 0
                ? "earlier partial kept in Nova's private store for inspection; an over-ceiling file is never published"
                : "no partial on disk";
    }

    /** Usable bytes on the volume holding the partial, or -1
     *  when the platform cannot say (the check then skips —
     *  an unreadable value is never treated as zero space). */
    private long usableSpaceBytes() {
        try {
            File dir = partialFile.getAbsoluteFile().getParentFile();
            if (dir == null) return -1;
            long u = dir.getUsableSpace();
            return u > 0 ? u : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private void failHttp(int httpStatus, long offset) {
        status.state = State.FAILED;
        status.error = "The server answered HTTP " + httpStatus + (offset > 0 ? " to the resume request" : "") + " — no file was downloaded.";
        status.partialBytes = partialFile.exists() ? partialFile.length() : 0;
        status.partialDisposition = status.partialBytes > 0 ? "earlier partial kept in Nova's private store" : "no partial on disk";
    }

    private void truncatePartial(String reason) {
        try { if (partialFile.exists()) partialFile.delete(); } catch (Exception ignored) {}
        try { if (metaFile.exists()) metaFile.delete(); } catch (Exception ignored) {}
        status.restarted = true;
        status.restartReason = reason;
        status.resumedFrom = 0;
        status.bytesDone = 0; status.partialBytes = 0; status.totalBytes = -1;
    }

    private static boolean validatorChanged(String oldEtag, String newEtag, String oldLm, String newLm) {
        if (oldEtag != null && oldEtag.length() > 0 && newEtag != null && newEtag.length() > 0) return !oldEtag.equals(newEtag);
        if ((oldEtag == null || oldEtag.length() == 0) && oldLm != null && oldLm.length() > 0 && newLm != null && newLm.length() > 0) return !oldLm.equals(newLm);
        return false;
    }

    private Properties loadMeta() {
        Properties p = new Properties();
        if (metaFile.exists()) {
            FileInputStream in = null;
            try { in = new FileInputStream(metaFile); p.load(in); } catch (Exception ignored) { p = new Properties(); }
            finally { if (in != null) try { in.close(); } catch (Exception ignored) {} }
        }
        return p;
    }

    private void saveMeta(Properties p) {
        FileOutputStream out = null;
        try { out = new FileOutputStream(metaFile); p.store(out, "nova-big-download"); }
        catch (Exception ignored) { /* meta is a resume optimisation; its loss restarts honestly, never corrupts */ }
        finally { if (out != null) try { out.close(); } catch (Exception ignored) {} }
    }

    static MessageDigest newDigest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (Exception e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }

    static long hashFile(File f, MessageDigest md) throws IOException {
        long n = 0;
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[BUFFER_BYTES];
            int r;
            while ((r = in.read(buf)) != -1) { md.update(buf, 0, r); n += r; }
        } finally { in.close(); }
        return n;
    }

    static String toHex(byte[] bs) {
        StringBuilder sb = new StringBuilder(bs.length * 2);
        for (byte b : bs) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    static String sanitiseName(String name) {
        String s = name == null ? "" : name.replaceAll("[^A-Za-z0-9._-]", "_");
        int dot = s.lastIndexOf('.');
        if (dot > 0 && s.length() > 80) s = s.substring(0, 60) + s.substring(dot);
        if (s.length() == 0 || s.equals(".") || s.equals("..")) s = "nova-download";
        return s;
    }

    private static long parseLong(String s, long dflt) {
        if (s == null) return dflt;
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return dflt; }
    }

    private static void closeQuiet(InputStream in) { if (in != null) try { in.close(); } catch (Exception ignored) {} }
    private static void closeQuiet(OutputStream out) { if (out != null) try { out.close(); } catch (Exception ignored) {} }

    // ------------------------------------------------------------------
    // Registry — the chat-facing start/status surface (native face)
    // ------------------------------------------------------------------

    /**
     * Registry — a process-wide id → engine map so the NATIVE face
     * (NovaAttach, Kotlin) can start and poll big downloads without
     * the JS bridge. The bridge keeps its own private map for the
     * carried page; both maps drive THIS engine class, so resume,
     * verification and publish-last semantics are identical on both
     * surfaces. Ids are unique across both surfaces by construction
     * (this registry's ids carry the "chat" prefix segment).
     *
     * The registry stays pure-JVM like the rest of this file: the
     * caller supplies the Transport and Publisher (the native face
     * supplies an HttpTransport and a MediaStore/Downloads
     * publisher), so the engine core still compiles and runs
     * off-device unchanged.
     */
    public static final class Registry {
        private static final java.util.Map<String, NovaBigDownload> ENGINES = new java.util.HashMap<String, NovaBigDownload>();
        private static final java.util.Map<String, Thread> THREADS = new java.util.HashMap<String, Thread>();
        private static int seq = 0;

        private Registry() {}

        /**
         * Start (or, for a known id whose thread has finished,
         * resume) a download on a worker thread. Returns the id —
         * a fresh one when idOrNull is null/unknown, otherwise the
         * same id (resume keeps the partial, per the engine
         * contract). Returns "" when the URL is not http(s).
         */
        public static String start(File workDir, String idOrNull, final String url, final String name,
                                   final String mime, final String expectedSha256,
                                   Transport transport, Publisher publisher) {
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return "";
            final String id;
            final NovaBigDownload dl;
            synchronized (ENGINES) {
                NovaBigDownload existing = idOrNull == null ? null : ENGINES.get(idOrNull);
                Thread t = idOrNull == null ? null : THREADS.get(idOrNull);
                if (existing != null && (t == null || !t.isAlive())) {
                    id = idOrNull; dl = existing;
                } else if (existing != null) {
                    return idOrNull; // already running — a second start is a no-op, never a duplicate transfer
                } else {
                    id = "chatbig" + (++seq) + "-" + System.currentTimeMillis();
                    dl = new NovaBigDownload(workDir, id,
                            transport != null ? transport : new HttpTransport(), publisher);
                    ENGINES.put(id, dl);
                }
            }
            Thread t = new Thread(new Runnable() {
                public void run() { dl.download(url, name, mime, expectedSha256); }
            }, "nova-big-download-" + id);
            synchronized (ENGINES) { THREADS.put(id, t); }
            t.start();
            return id;
        }

        /** The live engine for id, or null when the id is unknown. */
        public static NovaBigDownload engine(String id) {
            synchronized (ENGINES) { return ENGINES.get(id == null ? "" : id); }
        }

        /** Latest status snapshot for id, or null when unknown. */
        public static Status status(String id) {
            NovaBigDownload dl = engine(id);
            return dl == null ? null : dl.status();
        }

        /** True while id's worker thread is alive. */
        public static boolean isRunning(String id) {
            synchronized (ENGINES) {
                Thread t = THREADS.get(id == null ? "" : id);
                return t != null && t.isAlive();
            }
        }

        /** Cancel id's transfer (the partial is kept for resume). */
        public static boolean cancel(String id) {
            NovaBigDownload dl = engine(id);
            if (dl == null) return false;
            dl.cancel();
            return true;
        }
    }

    /**
     * The status object as a JSON string with exactly the fields
     * the bridge's bigDownloadStatus returns (state, bytesDone,
     * totalBytes, resumedFrom, restarted, restartReason, sha256,
     * error, publishedTo, partialDisposition, partialBytes), so
     * native consumers read the same shape the page always did.
     */
    public static String statusJson(Status s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(256);
        b.append('{');
        b.append("\"state\":\"").append(s.state.name()).append('"');
        b.append(",\"bytesDone\":").append(s.bytesDone);
        b.append(",\"totalBytes\":").append(s.totalBytes);
        b.append(",\"resumedFrom\":").append(s.resumedFrom);
        b.append(",\"restarted\":").append(s.restarted);
        b.append(",\"restartReason\":").append(jsonString(s.restartReason));
        b.append(",\"sha256\":").append(jsonString(s.sha256));
        b.append(",\"error\":").append(jsonString(s.error));
        b.append(",\"publishedTo\":").append(jsonString(s.publishedTo));
        b.append(",\"partialDisposition\":").append(jsonString(s.partialDisposition));
        b.append(",\"partialBytes\":").append(s.partialBytes);
        b.append('}');
        return b.toString();
    }

    private static String jsonString(String v) {
        if (v == null) return "\"\"";
        StringBuilder b = new StringBuilder(v.length() + 2);
        b.append('"');
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        b.append('"');
        return b.toString();
    }
}
