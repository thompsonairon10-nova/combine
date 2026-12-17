package com.nova.agent

/**
 * NovaLinkify — the pure span finder behind vc60 G23 (owner
 * order 2026-11-16 12:32 EST): EVERYTHING in a chat message is
 * tappable. Website URLs and bare domains open the browser,
 * phone numbers the dialer, email addresses the mail client.
 * One rule for the whole thread — her bare messages and his
 * bubble bodies alike (both are built by the one helper in
 * NovaMainActivity that consults [findLinks]).
 *
 * This file is PURE (no Android imports) so the host fixture
 * (tests/fixtures/LinkifyFixture.kt) can prove the span rules
 * on the JVM; the renderer only turns each span into a URLSpan
 * over [LinkSpan.target], which already carries its scheme
 * (https: / tel: / mailto:), so the tap lands in the right app.
 *
 * HARD EXCLUSIONS (the order's own fence):
 *  - Steps are never linkified — this finder is only consulted
 *    for chat MESSAGE bodies, never for NovaStepsView rows.
 *  - A candidate that is part of a longer file-path token is
 *    rejected: anything preceded inside its whitespace token
 *    by '/' or '\' (e.g. the "build.gradle" inside
 *    "/storage/emulated/0/app/build.gradle", or the
 *    "NovaChat.kt" inside "com/nova/agent/NovaChat.kt").
 *  - A bare token whose final label is a FILE EXTENSION is a
 *    filename, never a website ("NovaChat.kt", "build.gradle"
 *    — see FILE_EXTENSIONS), even when that extension is also
 *    a real TLD (.md, .so, .zip).
 *  - Version-like and date-like digit strings are not phones
 *    ("15.2.3", "2026-11-16", "11/16/2026").
 *
 * Overlaps resolve longest-first (a URL containing an
 * email-like segment stays ONE web span), no span nests inside
 * another, and the result is sorted by start.
 */
object NovaLinkify {

    enum class Kind { WEB, PHONE, EMAIL, ADDRESS, BUSINESS }

    /** One tappable span: [start, end) over the source text. */
    data class LinkSpan(val start: Int, val end: Int, val kind: Kind, val target: String)

    /**
     * File extensions that must never read as a TLD. The spec
     * list first (kt, java, gradle, json, xml, md, txt, apk,
     * so), then the same family: build/source/archive/media
     * suffixes a chat message plausibly names as files.
     */
    private val FILE_EXTENSIONS = setOf(
        "kt", "kts", "java", "gradle", "json", "xml", "md", "txt", "apk", "so",
        "aar", "jar", "class", "properties", "yaml", "yml", "toml", "zip", "gz",
        "tar", "png", "jpg", "jpeg", "gif", "svg", "webp", "pdf", "csv", "log",
        "sh", "py", "js", "ts", "css", "html", "htm", "mp3", "mp4", "wav",
        "mov", "db", "sql", "bin", "dat", "ttf", "otf", "ini", "cfg", "lock"
    )

    /**
     * Real TLDs a bare domain may end in — a bare "host.tld" is
     * a website only when its final label is one of these (and
     * not a file extension above). Curated to the TLDs chat
     * prose actually carries: the common generics plus the
     * country codes. Deliberately conservative: an exotic TLD
     * not listed here simply stays plain text.
     */
    private val TLDS = setOf(
        // Common generics.
        "com", "org", "net", "edu", "gov", "mil", "int", "info", "biz", "name",
        "pro", "aero", "asia", "cat", "coop", "jobs", "mobi", "museum", "post",
        "tel", "travel", "xxx", "geo", "kid", "kids",
        "io", "co", "ai", "app", "dev", "me", "tv", "gg", "fm", "am", "ly",
        "site", "online", "tech", "store", "blog", "news", "video", "music",
        "art", "life", "world", "today", "live", "fun", "club", "top", "vip",
        "buzz", "click", "link", "help", "uno", "lat", "guru", "zone", "city",
        "center", "company", "email", "group", "land", "ninja", "rocks",
        "social", "solutions", "systems", "academy", "agency", "audio",
        "band", "bar", "bargains", "beauty", "beer", "best", "bid", "bike",
        "bingo", "bio", "black", "blue", "boutique", "boxes", "build",
        "builders", "business", "cab", "cafe", "camera", "camp", "capital",
        "cards", "care", "careers", "cars", "cash", "casino", "catering",
        "center", "ceo", "chat", "cheap", "church", "claims", "cleaning",
        "clinic", "clothing", "cloud", "club", "coach", "codes", "coffee",
        "college", "color", "community", "company", "computer", "condos",
        "construction", "consulting", "contact", "contractors", "cool",
        "country", "coupons", "courses", "credit", "cricket", "cruises",
        "dance", "date", "dating", "day", "deals", "degree", "delivery",
        "democrat", "dental", "dentist", "design", "dev", "diamonds",
        "digital", "direct", "directory", "discount", "doctor", "dog",
        "domains", "download", "earth", "education", "email", "energy",
        "engineer", "engineering", "enterprises", "equipment", "estate",
        "events", "exchange", "expert", "exposed", "express", "fail",
        "faith", "family", "fans", "farm", "fashion", "feedback", "finance",
        "financial", "fish", "fishing", "fit", "fitness", "flights",
        "florist", "flowers", "fly", "football", "forsale", "forum",
        "foundation", "fun", "fund", "furniture", "futbol", "fyi",
        "gallery", "game", "games", "garden", "gay", "gifts", "gives",
        "glass", "global", "gmbh", "gold", "golf", "graphics", "gratis",
        "green", "gripe", "group", "guide", "guitars", "guru",
        "haus", "health", "healthcare", "help", "hiphop", "hockey",
        "holdings", "holiday", "homes", "horse", "hospital", "host",
        "hosting", "house", "how",
        "icu", "immo", "immobilien", "industries", "ink", "institute",
        "insure", "international", "investments", "irish",
        "jewelry", "juegos",
        "kaufen", "kim", "kitchen", "land", "lawyer", "lease", "legal",
        "life", "lighting", "limited", "limo", "live", "living", "loan",
        "loans", "lol", "love", "ltd", "luxury",
        "maison", "management", "market", "marketing", "markets", "mba",
        "media", "meet", "meme", "memorial", "men", "menu", "mint",
        "mobi", "moda", "moe", "mom", "money", "monster", "mortgage",
        "motorcycles", "mov", "movie", "nagoya", "name", "navy", "network",
        "news", "ninja", "now", "observer", "okinawa", "one", "ong",
        "online", "organic", "page", "partners", "parts", "party",
        "payer", "pet", "pharmacy", "photo", "photography", "photos",
        "physio", "pics", "pictures", "pink", "pizza", "place", "plumbing",
        "plus", "poker", "porn", "press", "pro", "productions", "promo",
        "properties", "property", "protection", "pub",
        "qpon", "quebec",
        "racing", "radio", "realty", "recipes", "red", "rehab", "reise",
        "reisen", "rent", "rentals", "repair", "report", "republican",
        "restaurant", "review", "reviews", "rich", "rip", "rocks", "rodeo",
        "rugby", "run",
        "sale", "salon", "school", "science", "security", "select",
        "services", "sex", "sexy", "shoes", "shopping", "show", "singles",
        "site", "ski", "soccer", "social", "software", "solar",
        "solutions", "soy", "space", "sport", "storage", "store",
        "stream", "studio", "study", "style", "sucks", "supplies",
        "supply", "support", "surf", "surgery", "systems",
        "tattoo", "tax", "taxi", "team", "tech", "technology", "tel",
        "tennis", "theater", "theatre", "tickets", "tienda", "tips",
        "tires", "today", "tokyo", "tools", "top", "tours", "town",
        "toys", "trade", "training", "travel", "tube",
        "university", "uno", "vacations", "vegas", "ventures", "vet",
        "viajes", "video", "villas", "vin", "vip", "vision", "la",
        "vodka", "vote", "voting", "voto", "voyage",
        "watch", "webcam", "website", "wedding", "wiki", "win", "wine",
        "work", "works", "world", "wow", "wtf",
        "xyz", "yachts", "yoga", "yokohama", "zone",
        // Country codes (the ones chat prose plausibly carries).
        "us", "uk", "ca", "au", "nz", "za", "ie", "de", "fr", "es", "it",
        "pt", "nl", "be", "lu", "ch", "at", "dk", "se", "no", "fi", "is",
        "pl", "cz", "sk", "hu", "hr", "rs", "si", "gr", "bg", "ro", "lt",
        "lv", "ee", "tr", "cy", "mt", "ru", "ua", "by", "kz", "cn", "hk",
        "tw", "jp", "kr", "sg", "my", "id", "th", "vn", "ph", "in", "pk",
        "bd", "lk", "np", "mm", "kh", "ae", "sa", "qa", "kw", "om", "bh",
        "il", "jo", "lb", "eg", "ma", "dz", "tn", "ke", "gh", "ng", "tz",
        "ug", "zm", "zw", "ao", "cm", "sn", "ci", "ml", "mu", "sc", "vc",
        "lc", "gd", "dm", "ag", "kn", "ms", "aw", "bm", "ky", "pr", "vi",
        "gu", "as", "mp", "do", "cu", "jm", "tt", "bs", "bz", "cr", "gt",
        "hn", "ni", "pa", "py", "pe", "uy", "ve", "cl", "ar", "bo", "ec",
        "gf", "gp", "mq", "re", "yt", "eu", "su"
    )

    // Full URL: scheme + everything up to whitespace / a quote /
    // a tag bracket. Trailing sentence punctuation is trimmed
    // after the match (see trimEnd).
    private val URL_RE = Regex("""https?://[^\s<>"“”]+""")

    // Email: local@host.tld — the final label is letters-only,
    // so a trailing sentence period is never swallowed.
    private val EMAIL_RE =
        Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)*\.[A-Za-z]{2,24}""")

    // Bare domain: label(.label)+.TLD, optional port, optional
    // path/query (same trailing-trim as URLs). The TLD itself is
    // validated against TLDS / FILE_EXTENSIONS after the match.
    private val DOMAIN_RE =
        Regex("""(?:[A-Za-z0-9](?:[A-Za-z0-9\-]*[A-Za-z0-9])?\.)+[A-Za-z]{2,24}(?::\d{1,5})?(?:/[^\s<>"“”]*)?""")

    /**
     * Phone candidates, most specific first (the regex engine
     * tries the alternatives in order at each position):
     *  1. (area) exchange-number, optional +country;
     *  2. 3-3-4 grouped (space/dot/dash separators), optional
     *     +country — the "+1 555-123-4567" / "555.123.4567" form;
     *  3. international grouped ("+44 20 7946 0958"): +country
     *     then 2–3 short groups;
     *  4. 7-digit local ("555-1234") — a separator is required,
     *     so a bare digit run is never guessed at this length;
     *  5. plain contiguous 10–11 digits ("5551234567").
     * Dates and versions match NONE of these shapes (a year-led
     * "2026-11-16" has a 4-digit first group no alternative
     * accepts; "15.2.3" is far too short), and isSanePhone
     * re-checks the date/version fences explicitly.
     */
    private val PHONE_RE = Regex(
        """(?:\+\d{1,3}[\s.\-]?)?\(\d{3}\)[\s.\-]?\d{3}[\s.\-]?\d{4}""" +
            """|(?:\+\d{1,3}[\s.\-]?)?\d{3}[\s.\-]?\d{3}[\s.\-]?\d{4}""" +
            """|\+\d{1,3}(?:[\s.\-]\d{2,4}){2,3}""" +
            """|\d{3}[\s.\-]\d{4}""" +
            """|\d{10,11}"""
    )

    // Conservative street-address matcher. It requires a street number and
    // recognized street suffix so ordinary numbered lists and dates stay plain.
    private val ADDRESS_RE = Regex(
        """(?<![A-Za-z0-9/\\])\d{1,6}\s+(?:(?:N|S|E|W|NE|NW|SE|SW)\.?\s+)?[A-Za-z0-9][A-Za-z0-9.'’\-]*(?:\s+[A-Za-z0-9][A-Za-z0-9.'’\-]*){0,4}\s+(?:St(?:reet)?|Ave(?:nue)?|Rd|Road|Blvd|Boulevard|Dr(?:ive)?|Ln|Lane|Ct|Court|Cir(?:cle)?|Hwy|Highway|Pkwy|Parkway|Pl(?:ace)?|Ter(?:race)?|Way|Trl|Trail|Sq(?:uare)?)\.?(?:,\s*[A-Za-z][A-Za-z .'-]{1,50})?(?:,\s*[A-Z]{2}\s+\d{5}(?:-\d{4})?)?""",
        RegexOption.IGNORE_CASE
    )

    // Business names are linkified when clearly labeled. Web result cards
    // already link their titles directly to the source page.
    private val BUSINESS_RE = Regex(
        """(?i)\b(?:business|company|restaurant|store|shop|hotel|clinic|provider)\s*:\s*([^\n,;]{2,80})"""
    )

    private val DATE_LIKE_RE = Regex("""^\d{4}[-.]\d{1,2}[-.]\d{1,2}$|^\d{1,2}[-.]\d{1,2}[-.]\d{4}$""")

    /** All tappable spans in [text], sorted by start, never overlapping. */
    fun findLinks(text: String): List<LinkSpan> {
        if (text.isEmpty()) return emptyList()
        val candidates = ArrayList<LinkSpan>()

        for (m in URL_RE.findAll(text)) {
            val start = m.range.first
            var end = m.range.last + 1
            end = trimEnd(text, start, end)
            if (end <= start) continue
            // A URL glued to a preceding letter/digit or slash is
            // part of a longer token, not a link of its own.
            if (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '/')) continue
            candidates += LinkSpan(start, end, Kind.WEB, text.substring(start, end))
        }

        for (m in EMAIL_RE.findAll(text)) {
            val start = m.range.first
            val end = m.range.last + 1
            val raw = m.value
            val local = raw.substringBefore('@')
            val tld = raw.substringAfterLast('.').lowercase()
            if (local.startsWith('.') || local.endsWith('.')) continue
            if (tld in FILE_EXTENSIONS || tld !in TLDS) continue
            if (!boundaryOk(text, start, end)) continue
            if (insidePathToken(text, start)) continue
            candidates += LinkSpan(start, end, Kind.EMAIL, "mailto:$raw")
        }

        for (m in DOMAIN_RE.findAll(text)) {
            val start = m.range.first
            var end = m.range.last + 1
            end = trimEnd(text, start, end)
            if (end <= start) continue
            val raw = text.substring(start, end)
            val host = raw.substringBefore('/').substringBefore(':')
            val tld = host.substringAfterLast('.').lowercase()
            if (tld in FILE_EXTENSIONS) continue
            if (tld !in TLDS) continue
            // A host with no letter at all ("1.22.33.com" aside,
            // pure digit/dot runs are numbers, not sites).
            if (host.none { it.isLetter() }) continue
            if (!boundaryOk(text, start, end)) continue
            if (insidePathToken(text, start)) continue
            candidates += LinkSpan(start, end, Kind.WEB, "https://$raw")
        }

        for (m in PHONE_RE.findAll(text)) {
            val start = m.range.first
            val end = m.range.last + 1
            val raw = m.value
            if (!isSanePhone(raw)) continue
            if (!phoneBoundaryOk(text, start, end)) continue
            if (insidePathToken(text, start)) continue
            val digits = raw.filter { it.isDigit() }
            val target = if (raw.startsWith("+")) "tel:+$digits" else "tel:$digits"
            candidates += LinkSpan(start, end, Kind.PHONE, target)
        }

        for (m in ADDRESS_RE.findAll(text)) {
            val start = m.range.first
            var end = m.range.last + 1
            end = trimEnd(text, start, end)
            if (end <= start || !boundaryOk(text, start, end) || insidePathToken(text, start)) continue
            val address = text.substring(start, end)
            candidates += LinkSpan(start, end, Kind.ADDRESS, mapsTarget(address))
        }

        for (m in BUSINESS_RE.findAll(text)) {
            val group = m.groups[1] ?: continue
            val raw = text.substring(group.range.first, group.range.last + 1)
            val name = raw.trim().trimEnd('.', ':')
            if (name.length < 2) continue
            val start = group.range.first + raw.indexOf(name)
            candidates += LinkSpan(start, start + name.length, Kind.BUSINESS, mapsTarget(name))
        }

        // Overlap resolution: longest first (ties: earliest
        // start, then WEB before EMAIL before PHONE), greedily
        // keep spans that overlap nothing already kept.
        val byPriority = candidates.sortedWith(
            compareByDescending<LinkSpan> { it.end - it.start }
                .thenBy { it.start }
                .thenBy { it.kind.ordinal }
        )
        val kept = ArrayList<LinkSpan>()
        for (c in byPriority) {
            if (kept.none { c.start < it.end && it.start < c.end }) kept += c
        }
        return kept.sortedBy { it.start }
    }

    /** True for a short, explicit shell/terminal command rendered as inline code. */
    fun isTerminalCommand(value: String): Boolean {
        val command = value.trim().removePrefix("\$ ").removePrefix("❯ ")
        return command.length in 2..240 && TERMINAL_COMMAND_RE.containsMatchIn(command)
    }

    private val TERMINAL_COMMAND_RE = Regex(
        """(?i)^\s*(?:adb|fastboot|git|gh|npm|npx|node|python3?|pip3?|brew|gradle|\./gradlew|bash|sh|zsh|cd|ls|pwd|cat|rg|grep|curl|wget|open|pm|settings|am|cmd|chmod|chown|sqlite3|jq|find|mkdir|cp|mv|rm|docker|podman|launchctl|kill|ps|sudo)\b"""
    )

    private fun mapsTarget(query: String): String =
        "https://www.google.com/maps/search/?api=1&query=" +
            java.net.URLEncoder.encode(query.trim(), "UTF-8")

    /**
     * Trim trailing sentence punctuation a match may have
     * swallowed: . , ; : ! ? always; a closing ) ] } only when
     * it is unbalanced inside the span (a Wikipedia-style
     * balanced "(...)" in a URL survives).
     */
    private fun trimEnd(text: String, start: Int, end: Int): Int {
        var e = end
        while (e > start) {
            val c = text[e - 1]
            if (c in ".,;:!?") {
                e--
                continue
            }
            if (c == ')' || c == ']' || c == '}') {
                val open = if (c == ')') '(' else if (c == ']') '[' else '{'
                val span = text.substring(start, e)
                if (span.count { it == c } > span.count { it == open }) {
                    e--
                    continue
                }
            }
            break
        }
        return e
    }

    /**
     * True when [start] sits inside a whitespace-delimited
     * token that a '/' or '\' precedes within the token — the
     * candidate is a path segment, not a link. (A candidate at
     * the very head of its token passes: "nova.example.com/x"
     * scans back to whitespace without meeting a slash.)
     */
    private fun insidePathToken(text: String, start: Int): Boolean {
        var i = start - 1
        while (i >= 0 && !text[i].isWhitespace()) {
            if (text[i] == '/' || text[i] == '\\') return true
            i--
        }
        return false
    }

    /**
     * Token-boundary fence for emails and bare domains: the
     * neighbours must not glue the candidate to a longer token
     * (a letter/digit/dot/dash/underscore/@/: before, a
     * letter/digit/dash after).
     */
    private fun boundaryOk(text: String, start: Int, end: Int): Boolean {
        if (start > 0) {
            val p = text[start - 1]
            if (p.isLetterOrDigit() || p in "._-/@:") return false
        }
        if (end < text.length) {
            val n = text[end]
            if (n.isLetterOrDigit() || n == '-') return false
        }
        return true
    }

    /**
     * Token-boundary fence for phones: not glued to a digit or
     * letter on either side, and not continuing into a longer
     * separated digit token ("555-123-4567-89" is one longer
     * token, not a phone plus change). A sentence-final period
     * ("." NOT followed by a digit) is fine.
     */
    private fun phoneBoundaryOk(text: String, start: Int, end: Int): Boolean {
        if (start > 0) {
            val p = text[start - 1]
            if (p.isLetterOrDigit() || p == '@' || p == '/' || p == '_') return false
            if ((p == '.' || p == '-') && start > 1 && text[start - 2].isDigit()) return false
        }
        if (end < text.length) {
            val n = text[end]
            if (n.isLetterOrDigit() || n == '/' || n == '_') return false
            if ((n == '.' || n == '-') && end + 1 < text.length && text[end + 1].isDigit()) return false
        }
        return true
    }

    /**
     * The sanity gate every phone candidate must pass:
     *  - never date-like (ISO or month-first shapes);
     *  - 7–15 digits in total (ITU ceiling), last group exactly
     *    4 digits (every shape in PHONE_RE ends in the 4-digit
     *    subscriber group; a date's 2-digit tail fails here);
     *  - no group longer than 4 digits unless the candidate is
     *    one contiguous run (the plain 10–11 digit form);
     *  - dot-separated candidates must be exactly the 3-3-4 or
     *    3-4 phone shapes — anything else dot-grouped is a
     *    version number ("1.22.333.4444" is not dialled);
     *  - no doubled separators.
     */
    private fun isSanePhone(raw: String): Boolean {
        if (DATE_LIKE_RE.matches(raw)) return false
        if (raw.contains("..") || raw.contains("--") || raw.contains("  ")) return false
        val digits = raw.filter { it.isDigit() }
        if (digits.length < 7 || digits.length > 15) return false
        val groups = raw.trimStart('+')
            .split(Regex("""[\s.\-]+"""))
            .map { g -> g.filter { it.isDigit() } }
            .filter { it.isNotEmpty() }
        if (groups.isEmpty()) return false
        if (groups.size == 1) {
            // The plain contiguous form ("5551234567"): one run,
            // 10–11 digits national, up to the 15-digit ITU
            // ceiling with an explicit '+' country prefix.
            return digits.length in 10..15 && (raw.startsWith("+") || digits.length <= 11)
        }
        if (groups.last().length != 4) return false
        if (groups.any { it.length > 4 }) return false
        if (raw.contains('.') && !raw.contains(' ') && !raw.contains('-')) {
            // Dot-separated only: exactly the phone shapes pass;
            // any other dot grouping is a version number. A
            // leading '+' country group is not part of the shape.
            val shapeGroups = if (raw.startsWith("+")) groups.drop(1) else groups
            val shape = shapeGroups.map { it.length }
            if (shape != listOf(3, 3, 4) && shape != listOf(3, 4)) return false
        }
        return true
    }
}
