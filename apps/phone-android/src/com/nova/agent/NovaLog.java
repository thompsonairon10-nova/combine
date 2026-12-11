package com.nova.agent;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Single place for "best effort" failures that must not crash Nova but
 * should not vanish either. Replaces empty catch blocks on paths where
 * a swallowed failure would make a bug untraceable. Pure Java so both
 * the Java and Kotlin faces can call it with no interop fences.
 *
 * vc97 (Items 1 + 5, owner order 2026-11-19 12:07/12:09 EST): the
 * system log alone was a write-only door — Nova herself could not
 * read it back. Every call now ALSO lands in her own in-app error
 * journal under <archiveHome>/journal (see [init]): one raw line in
 * raw.log, and one collapsed entry in summary.json — repeated
 * identical failures fold into a single entry carrying count,
 * firstSeen, lastSeen, the FIRST full line as its sample (never
 * overwritten) and the newest full line. The summary is what she
 * reads first (NovaErrorJournal); the raw bulk is what ages out:
 * raw.log rolls at 256 KB into raw-archive-<ts>.log segments, at
 * most 2 kept, and a roll never loses a count because the summary
 * is updated in the same write, before any prune. The summary
 * itself is capped at 20 keys; eviction folds the
 * least-recently-seen key into one __folded__ aggregate entry so
 * totals never silently vanish.
 *
 * Discipline: this class is called from hot and failure paths in
 * both languages. w() is synchronized, allocation-light, and
 * NEVER throws — every journal operation is guarded, and an
 * uninitialised journal (init never called) is a safe no-op
 * beside the system-log write, which stays exactly as it was.
 */
public final class NovaLog {
    private NovaLog() {}

    /** Raw segment cap (vc97 Item 3 lifecycle): 256 KB. */
    static final long RAW_CAP_BYTES = 256L * 1024L;

    /** Rolled raw segments kept beside the live one. */
    static final int RAW_ARCHIVES_KEPT = 2;

    /** Distinct failure keys the summary holds at most. */
    static final int SUMMARY_KEY_CAP = 20;

    /** The aggregate key evicted counts fold into. */
    static final String FOLDED_KEY = "__folded__";

    /** Message text cap in one raw line / summary line. */
    private static final int MESSAGE_CAP = 300;

    /** The journal directory (<archiveHome>/journal), or null
     *  until [init] points it at the loaded store's archive home.
     *  Volatile: init lands on the store thread, w() everywhere. */
    private static volatile File journalDir = null;

    /**
     * Point the journal at one store's archive home: the journal
     * lives in <archiveHome>/journal (created here). Called from
     * NovaStore.init and NovaStore.initForAccount — per-account by
     * construction, since each account's store carries its own
     * archive home. Never throws.
     */
    public static synchronized void init(File archiveHome) {
        try {
            if (archiveHome == null) return;
            File dir = new File(archiveHome, "journal");
            try {
                dir.mkdirs();
            } catch (Throwable ignored) {
                /* the append path re-tries the mkdir per write */
            }
            journalDir = dir;
            trimSummary(dir);
        } catch (Throwable ignored) {
            /* logging setup must never throw */
        }
    }

    /** Bring older summaries under the current key cap while
     *  folding their counts into the aggregate entry. */
    private static void trimSummary(File dir) {
        try {
            File summary = new File(dir, "summary.json");
            List<Entry> entries = readSummary(summary);
            if (entries.size() <= SUMMARY_KEY_CAP) return;
            evictToCap(entries, "");
            writeSummary(summary, entries);
        } catch (Throwable ignored) {
            /* a retention pass must never take logging down */
        }
    }

    public static synchronized void w(String where, Throwable t) {
        try {
            android.util.Log.w("Nova", where + ": " + t);
        } catch (Throwable ignored) {
            /* logging itself must never throw */
        }
        try {
            journalAppend(where, t);
        } catch (Throwable ignored) {
            /* the journal must never throw either */
        }
    }

    // ---------------- the journal write ----------------

    /** Append one failure to raw.log + summary.json. Caller has
     *  already guarded; every step here is guarded again so a
     *  half-landed journal write can never take a caller down. */
    private static void journalAppend(String where, Throwable t) {
        File dir = journalDir;
        if (dir == null) return;
        long now = System.currentTimeMillis();
        String safeWhere = where == null ? "" : flatten(where);
        String cls = className(t);
        String rawMsg = t == null ? null : t.getMessage();
        String msg = rawMsg == null ? "" : flatten(rawMsg);
        if (msg.length() > MESSAGE_CAP) msg = msg.substring(0, MESSAGE_CAP);
        String fullLine = msg.isEmpty() ? cls : cls + ": " + msg;

        try {
            dir.mkdirs();
        } catch (Throwable ignored) {
        }
        // Raw first, summary in the same synchronized block: the
        // summary covers every raw line by construction, so a
        // roll may prune raw without ever losing a count.
        try {
            File raw = new File(dir, "raw.log");
            rollRawIfNeeded(dir, raw);
            String line = now + "\t" + safeWhere + "\t" + fullLine + "\n";
            FileOutputStream out = new FileOutputStream(raw, true);
            try {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (Throwable ignored) {
            /* raw is the detail; the summary below still lands */
        }
        try {
            updateSummary(dir, safeWhere, cls, msg, fullLine, now);
        } catch (Throwable ignored) {
        }
    }

    /** Roll raw.log once it passes the cap: rename to
     *  raw-archive-<ts>.log, keep at most [RAW_ARCHIVES_KEPT]
     *  archives (oldest deleted first). The roll is journalled
     *  through NovaJournal when the store is live; on host (or
     *  before load) that call is a guarded no-op. */
    private static void rollRawIfNeeded(File dir, File raw) {
        try {
            if (!raw.isFile() || raw.length() < RAW_CAP_BYTES) return;
            long ts = System.currentTimeMillis();
            File arch = new File(dir, "raw-archive-" + ts + ".log");
            while (arch.exists()) {
                ts++;
                arch = new File(dir, "raw-archive-" + ts + ".log");
            }
            if (!raw.renameTo(arch)) return;
            // vc97 integration note: anonymous classes, not lambdas —
            // build.sh compiles with -bootclasspath android.jar, where
            // the lambda metafactory is absent (the tree's only Java
            // lambdas failed there; found by Lane W6's replication).
            File[] archs = dir.listFiles(new java.io.FilenameFilter() {
                @Override public boolean accept(File d, String name) {
                    return name.startsWith("raw-archive-") && name.endsWith(".log");
                }
            });
            if (archs != null && archs.length > RAW_ARCHIVES_KEPT) {
                java.util.Arrays.sort(archs, new java.util.Comparator<File>() {
                    @Override public int compare(File a, File b) {
                        return a.getName().compareTo(b.getName());
                    }
                });
                for (int i = 0; i < archs.length - RAW_ARCHIVES_KEPT; i++) {
                    try {
                        archs[i].delete();
                    } catch (Throwable ignored) {
                    }
                }
            }
            try {
                NovaJournal.INSTANCE.write(
                    "archive", "journal-roll",
                    "My error journal's raw log passed its 256 KB cap and rolled to " +
                        arch.getName() + " (at most " + RAW_ARCHIVES_KEPT + " rolled segments are kept). " +
                        "Nothing was lost: the journal summary holds every failure's count, " +
                        "first seen and last seen, and each failure type's first full line."
                );
            } catch (Throwable ignored) {
                /* store not live (host / pre-load): the roll stands */
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------- the summary (Item 5) ----------------

    /** One collapsed failure: everything the summary keeps. */
    private static final class Entry {
        String key;
        String where;
        String sample;
        String newest;
        long count;
        long firstSeen;
        long lastSeen;
    }

    /** Failure KEY = where + "|" + exception class + "|" +
     *  normalized message (digits collapsed to #), so the same
     *  failure with different numbers in it is ONE failure. */
    private static String keyOf(String where, String cls, String msg) {
        return where + "|" + cls + "|" + normalizeDigits(msg);
    }

    private static String normalizeDigits(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            sb.append(c >= '0' && c <= '9' ? '#' : c);
        }
        return sb.toString();
    }

    /** Fold one occurrence into summary.json: an existing key
     *  gains count + lastSeen + newest (its sample — the first
     *  full line ever seen — is never overwritten); a new key is
     *  added with this line as both sample and newest. The key
     *  cap evicts least-recently-seen keys into __folded__. The
     *  file is rewritten atomically (tmp + rename). */
    private static void updateSummary(File dir, String where, String cls, String msg,
                                      String fullLine, long now) throws Exception {
        File f = new File(dir, "summary.json");
        List<Entry> entries = readSummary(f);
        String key = keyOf(where, cls, msg);
        Entry hit = null;
        for (Entry e : entries) {
            if (e.key.equals(key)) {
                hit = e;
                break;
            }
        }
        if (hit != null) {
            hit.count++;
            hit.lastSeen = now;
            hit.newest = fullLine;
        } else {
            Entry e = new Entry();
            e.key = key;
            e.where = where;
            e.sample = fullLine;
            e.newest = fullLine;
            e.count = 1;
            e.firstSeen = now;
            e.lastSeen = now;
            entries.add(e);
            evictToCap(entries, key);
        }
        writeSummary(f, entries);
    }

    /** Hold the summary at [SUMMARY_KEY_CAP] entries: fold the
     *  least-recently-seen real keys into the single __folded__
     *  aggregate (its count, earliest firstSeen and earliest
     *  sample are preserved; its newest/lastSeen track the
     *  latest fold). The key just added is never the victim of
     *  its own add. */
    private static void evictToCap(List<Entry> entries, String keepKey) {
        while (entries.size() > SUMMARY_KEY_CAP) {
            Entry folded = null;
            for (Entry e : entries) {
                if (FOLDED_KEY.equals(e.key)) {
                    folded = e;
                    break;
                }
            }
            // The first fold must free a slot outright: removing
            // one real key and adding __folded__ nets zero, so
            // the first eviction folds TWO real keys at once.
            int victims = folded == null ? 2 : 1;
            for (int v = 0; v < victims && entries.size() > 1; v++) {
                Entry lru = null;
                for (Entry e : entries) {
                    if (FOLDED_KEY.equals(e.key) || e.key.equals(keepKey)) continue;
                    if (lru == null || e.lastSeen < lru.lastSeen ||
                        (e.lastSeen == lru.lastSeen && e.firstSeen < lru.firstSeen)) {
                        lru = e;
                    }
                }
                if (lru == null) return;
                entries.remove(lru);
                if (folded == null) {
                    folded = new Entry();
                    folded.key = FOLDED_KEY;
                    folded.where = FOLDED_KEY;
                    folded.sample = lru.sample;
                    folded.newest = lru.newest;
                    folded.count = lru.count;
                    folded.firstSeen = lru.firstSeen;
                    folded.lastSeen = lru.lastSeen;
                    entries.add(folded);
                } else {
                    folded.count += lru.count;
                    if (lru.firstSeen < folded.firstSeen) {
                        folded.firstSeen = lru.firstSeen;
                        folded.sample = lru.sample; // earliest sample preserved
                    }
                    if (lru.lastSeen >= folded.lastSeen) {
                        folded.lastSeen = lru.lastSeen;
                        folded.newest = lru.newest;
                    }
                }
            }
        }
    }

    // ---------------- summary.json io ----------------
    // summary.json is a JSON array of flat objects written by
    // this class alone ({key, where, sample, newest, count,
    // firstSeen, lastSeen}); NovaErrorJournal reads it with the
    // platform JSON. Pure Java carries no JSON library, so the
    // writer escapes properly and the reader is a small strict
    // parser for exactly this shape — any deviation reads as an
    // empty summary rather than throwing.

    private static List<Entry> readSummary(File f) {
        List<Entry> out = new ArrayList<>();
        try {
            if (!f.isFile()) return out;
            byte[] bytes = Files.readAllBytes(f.toPath());
            if (bytes.length == 0) return out;
            List<Entry> parsed = new SummaryParser(new String(bytes, StandardCharsets.UTF_8)).parse();
            if (parsed != null) out = parsed;
        } catch (Throwable ignored) {
            /* a summary that cannot be read starts fresh */
        }
        return out;
    }

    private static void writeSummary(File f, List<Entry> entries) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (i > 0) sb.append(',');
            sb.append('{');
            field(sb, "key", e.key);
            sb.append(',');
            field(sb, "where", e.where);
            sb.append(',');
            field(sb, "sample", e.sample);
            sb.append(',');
            field(sb, "newest", e.newest);
            sb.append(',');
            sb.append("\"count\":").append(e.count);
            sb.append(',');
            sb.append("\"firstSeen\":").append(e.firstSeen);
            sb.append(',');
            sb.append("\"lastSeen\":").append(e.lastSeen);
            sb.append('}');
        }
        sb.append(']');
        File tmp = new File(f.getParentFile(), "summary.json.tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } finally {
            out.close();
        }
        try {
            Files.move(tmp.toPath(), f.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Throwable notAtomic) {
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void field(StringBuilder sb, String name, String value) {
        sb.append('"').append(name).append("\":");
        escape(sb, value == null ? "" : value);
    }

    private static void escape(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    /** Strict-enough parser for the flat array this class
     *  writes. Returns null on any deviation. */
    private static final class SummaryParser {
        private final String s;
        private int p;

        SummaryParser(String s) {
            this.s = s;
        }

        List<Entry> parse() {
            try {
                List<Entry> out = new ArrayList<>();
                ws();
                if (!eat('[')) return null;
                ws();
                if (eat(']')) return out;
                while (true) {
                    Entry e = object();
                    if (e == null) return null;
                    out.add(e);
                    ws();
                    if (eat(']')) return out;
                    if (!eat(',')) return null;
                }
            } catch (Throwable bad) {
                return null;
            }
        }

        private Entry object() {
            ws();
            if (!eat('{')) return null;
            Entry e = new Entry();
            ws();
            if (eat('}')) return e;
            while (true) {
                ws();
                String name = string();
                if (name == null) return null;
                ws();
                if (!eat(':')) return null;
                ws();
                if (peek() == '"') {
                    String v = string();
                    if (v == null) return null;
                    if (name.equals("key")) e.key = v;
                    else if (name.equals("where")) e.where = v;
                    else if (name.equals("sample")) e.sample = v;
                    else if (name.equals("newest")) e.newest = v;
                } else {
                    long v = number();
                    if (name.equals("count")) e.count = v;
                    else if (name.equals("firstSeen")) e.firstSeen = v;
                    else if (name.equals("lastSeen")) e.lastSeen = v;
                }
                ws();
                if (eat('}')) break;
                if (!eat(',')) return null;
            }
            if (e.key == null) return null;
            if (e.where == null) e.where = "";
            if (e.sample == null) e.sample = "";
            if (e.newest == null) e.newest = "";
            return e;
        }

        private String string() {
            if (!eat('"')) return null;
            StringBuilder sb = new StringBuilder();
            while (p < s.length()) {
                char c = s.charAt(p++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (p >= s.length()) return null;
                    char esc = s.charAt(p++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'u':
                            if (p + 4 > s.length()) return null;
                            sb.append((char) Integer.parseInt(s.substring(p, p + 4), 16));
                            p += 4;
                            break;
                        default: return null;
                    }
                } else {
                    sb.append(c);
                }
            }
            return null;
        }

        private long number() {
            int start = p;
            if (p < s.length() && s.charAt(p) == '-') p++;
            while (p < s.length() && Character.isDigit(s.charAt(p))) p++;
            if (p == start) throw new IllegalArgumentException("number");
            return Long.parseLong(s.substring(start, p));
        }

        private void ws() {
            while (p < s.length()) {
                char c = s.charAt(p);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') p++;
                else break;
            }
        }

        private char peek() {
            return p < s.length() ? s.charAt(p) : '\0';
        }

        private boolean eat(char c) {
            if (p < s.length() && s.charAt(p) == c) {
                p++;
                return true;
            }
            return false;
        }
    }

    // ---------------- small helpers ----------------

    private static String className(Throwable t) {
        if (t == null) return "UnknownError";
        String simple = t.getClass().getSimpleName();
        return simple == null || simple.isEmpty() ? t.getClass().getName() : simple;
    }

    /** One line means one line: raw newlines/tabs in a message
     *  (or a where-tag) would break the raw log's tab shape. */
    private static String flatten(String s) {
        return s.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }
}
