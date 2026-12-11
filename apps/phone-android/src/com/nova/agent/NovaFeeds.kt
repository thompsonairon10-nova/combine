package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * NovaFeeds — the Feeds tab's PURE core (vc74 charter item 4;
 * Track 4 census in workers/track4/REPORT.md).
 *
 * The Feeds surface AUTOMATICALLY gathers news from the public
 * web. vc134 (owner order 2026-11-20 20:19 EST — "The auto
 * feed i want all ai news"): the tab carries AI NEWS AND
 * NOTHING ELSE. The pre-vc134 set (11 general-news wires plus
 * the keyless public JSON APIs of the social sources) is
 * out entire; [SOURCES] is now the AI
 * set — lab blogs, AI-section feeds of the tech press,
 * research wires and AI-only publications, all ordinary
 * RSS/Atom. Every URL in [SOURCES] was fetched and parsed
 * live at census time (2026-11-21); sources that do not
 * answer keyless are NOT in the list and are never claimed —
 * the census names them dead, and dead sources stay out
 * until an authenticated connector can carry them. Two
 * known gaps are named, not papered over: Anthropic and
 * Meta AI publish no feed at all, so their news reaches the
 * tab second-hand, through the AI press in the set.
 *
 * HONESTY LAW (inherited from NovaWeather, verbatim in spirit):
 * nothing here is ever invented. A source that does not answer
 * contributes nothing; a curation brain that does not answer
 * leaves the list UNRANKED and labelled as such ([UNRANKED_LABEL]);
 * no cache and no answer is the plain DOWN state ([DOWN_LINE]).
 * Summaries exist only inside a [Digest] parsed from a real
 * brain reply whose picks resolve to real items — see
 * [parseCuration]. There is no fallback text that resembles a
 * headline anywhere in this design.
 *
 * PARSING: the tree has no XML parser (host fixtures run on JVM
 * stubs, Android has no javax.xml), so [parseFeed] is a small
 * hand-rolled tolerant scanner for the three dialects verified
 * live: RSS 2.0 (channel/item), RSS 1.0/RDF (items are channel
 * SIBLINGS under rdf:RDF, namespaced tags, dc:date) and Atom
 * (entry, link rel="alternate" href). It runs byte-identically
 * on host and device, exactly like the tree's other pure
 * parsers.
 *
 * vc94 Order 15 (owner, 2026-11-19 08:03 EST — "Change
 * mines to be like muse exact way", his Muse Feed
 * screenshot the reference of record): every story renders
 * as a CARD in Muse's Feed form — the headline whole
 * (never clipped), the story's own image when the source
 * provides one ([Item.imageUrl], extracted at parse time
 * from the source's own media fields — never a stock or
 * planted image), the source's name with a SHORT relative
 * age ([ageShort]), a summary that is the curation brain's
 * when it answered and otherwise the source's own
 * description ([summaryFor] — never invented), thumbs
 * up/down the owner can record per story ([toggledVote])
 * whose tallies feed the next curation prompt
 * ([feedbackNote]), a Discuss door that seeds a chat with
 * the story ([discussSeed]), and an info affordance naming
 * the source, the published time and the URL. Her truthful
 * status lines (cached digest, why unranked) stand.
 *
 * Structure, after NovaWeather: this file is the
 * pure core (sources, parsers, dedupe, curation contract, the
 * serve decision, cache (de)serialisation, the real fetcher).
 * The device glue (NovaStore cache, single-flight refresh
 * thread, brain calls) is NovaFeedsDevice.kt; the surface is
 * NovaFeedsPage.kt.
 */
object NovaFeeds {

    /** A cached digest younger than this is served as current. */
    const val FRESH_MS: Long = 30L * 60 * 1000

    /** The source-set version stamped into every cache this
     *  build writes ([cacheToJson]) and demanded back by
     *  [cacheFromJson]. vc134 = 2: the all-AI-news set. A cache
     *  written under any other version (including every
     *  pre-vc134 cache, which carries no stamp) reads as NO
     *  cache, so the old set's items can never render under
     *  the new set — the serve decision then reports EMPTY
     *  and a refresh is due. */
    const val SOURCE_SET_VERSION: Int = 2

    /** Refresh never runs more often than this, however often
     *  the page opens (the device glue enforces it via [serve]). */
    const val PER_SOURCE_CAP: Int = 5
    const val POOL_CAP: Int = 60
    const val PICKS_CAP: Int = 12
    const val SUMMARY_CAP: Int = 140
    const val EXCERPT_CAP: Int = 400

    const val CONNECT_TIMEOUT_MS: Int = 5_000
    const val READ_TIMEOUT_MS: Int = 10_000
    /** A feed response is external input; keep its body bounded. */
    const val MAX_FEED_BYTES: Int = 2 * 1024 * 1024

    /** The honest empty state: no cache, no source answered.
     *  A state line, never a headline. */
    const val DOWN_LINE: String =
        "Feeds is DOWN: I couldn't reach any source just now — nothing here is made up; pull Refresh or come back in a bit."

    /** The honest uncurated state: items are real, the ranking
     *  brain did not answer, so the order is the sources' own. */
    const val UNRANKED_LABEL: String =
        "Unranked — my curation brain didn't answer, so this is newest first, exactly as the sources published it."

    const val CURATION_SYSTEM: String =
        "You are Nova, curating your owner's news digest from the items listed. " +
            "Use ONLY the items given — never add a story, a fact or a name that is not in an item. " +
            "Reply with strict JSON only, no prose around it."

    // ---------- plain values ----------

    /** vc134: FEED is the only kind left standing. The four
     *  social kinds, their JSON
     *  parsers and the Source.social flag were removed with
     *  their sources when the tab became all AI news — the
     *  removal is pinned by Vc134FeedFixture. */
    enum class Kind { FEED }

    data class Source(
        val id: String,
        val label: String,
        val kind: Kind,
        val url: String
    )

    data class Item(
        val sourceId: String,
        val sourceLabel: String,
        val title: String,
        val url: String,
        val excerpt: String,
        val publishedMs: Long,
        val guid: String,
        val score: Int? = null,
        /** vc94 Order 15: the story's own image, when the
         *  source provides one (the feed's own media /
         *  enclosure / img fields). "" when the source
         *  carries none — the card then shows no image;
         *  one is never substituted. */
        val imageUrl: String = ""
    )

    data class Pick(val itemIndex: Int, val summary: String)

    data class Digest(
        val curatedAtMs: Long,
        val itemsHash: String,
        val headline: String,
        val picks: List<Pick>
    )

    /** The stored cache: components only, never composed lines. */
    data class Cache(
        val fetchedAtMs: Long,
        val items: List<Item>,
        val digest: Digest?,
        val curationState: String
    )

    enum class ServeState { FRESH, STALE, EMPTY }

    data class ServeResult(val state: ServeState, val cache: Cache?) {
        val needsRefresh: Boolean get() = state != ServeState.FRESH
    }

    // ---------- the source list (census-verified) ----------
    //
    // vc134 census, 2026-11-21: every URL below was fetched
    // keyless and parsed live in the build that ships it —
    // the standing discipline of this list since vc74. All 18
    // answered with real items (OpenAI's feed carries its
    // whole archive, 1,400+ items; the pool caps bound what
    // renders). NOT admitted: Stanford HAI (its news address
    // answered with no items at census) and VentureBeat AI
    // (stale at census) — unproven sources stay out and are
    // never claimed. Anthropic and Meta AI publish no feed;
    // their coverage arrives via the AI press below.

    val SOURCES: List<Source> = listOf(
        Source("openai", "OpenAI", Kind.FEED, "https://openai.com/news/rss.xml"),
        Source("deepmind", "Google DeepMind", Kind.FEED, "https://deepmind.google/blog/rss.xml"),
        Source("google-ai", "Google AI", Kind.FEED, "https://blog.google/innovation-and-ai/technology/ai/rss/"),
        Source("google-research", "Google Research", Kind.FEED, "https://research.google/blog/rss/"),
        Source("microsoft-ai", "Microsoft AI", Kind.FEED, "https://www.microsoft.com/en-us/ai/blog/feed/"),
        Source("huggingface", "Hugging Face", Kind.FEED, "https://huggingface.co/blog/feed.xml"),
        Source("nvidia", "NVIDIA", Kind.FEED, "https://blogs.nvidia.com/feed/"),
        Source("aws-ml", "AWS Machine Learning", Kind.FEED, "https://aws.amazon.com/blogs/machine-learning/feed/"),
        Source("decoder", "The Decoder", Kind.FEED, "https://the-decoder.com/feed/"),
        Source("marktechpost", "MarkTechPost", Kind.FEED, "https://www.marktechpost.com/feed/"),
        Source("import-ai", "Import AI", Kind.FEED, "https://importai.substack.com/feed"),
        Source("bens-bites", "Ben's Bites", Kind.FEED, "https://www.bensbites.com/feed"),
        Source("techcrunch-ai", "TechCrunch AI", Kind.FEED, "https://techcrunch.com/category/artificial-intelligence/feed/"),
        Source("verge-ai", "The Verge AI", Kind.FEED, "https://www.theverge.com/rss/ai-artificial-intelligence/index.xml"),
        Source("ars-ai", "Ars Technica AI", Kind.FEED, "https://arstechnica.com/ai/feed/"),
        Source("mit-tr", "MIT Technology Review", Kind.FEED, "https://www.technologyreview.com/topic/artificial-intelligence/feed/"),
        Source("arxiv", "arXiv cs.AI + cs.LG", Kind.FEED, "https://rss.arxiv.org/rss/cs.AI+cs.LG"),
        Source("mit-news", "MIT News", Kind.FEED, "https://news.mit.edu/rss/topic/artificial-intelligence2")
    )

    fun sourceById(id: String): Source? = SOURCES.firstOrNull { it.id == id }

    // ---------- text cleaning ----------

    private val TAG_RE = Regex("<[^>]*>")
    private val WS_RE = Regex("\\s+")

    /** Decode the XML/HTML entity set the feeds actually use:
     *  numeric (decimal + hex) first, then the named five and
     *  nbsp; &amp; resolves last so an escaped escape survives
     *  one round exactly as the publisher intended. */
    fun decodeEntities(s: String): String {
        var out = s
        out = Regex("&#x([0-9a-fA-F]+);").replace(out) { m ->
            runCatching { m.groupValues[1].toInt(16).toChar().toString() }.getOrDefault("")
        }
        out = Regex("&#(\\d+);").replace(out) { m ->
            runCatching { m.groupValues[1].toInt().toChar().toString() }.getOrDefault("")
        }
        out = out.replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&nbsp;", " ")
        out = out.replace("&amp;", "&")
        return out
    }

    /** Strip markup to plain text: CDATA unwraps raw, escaped
     *  HTML decodes then strips, whitespace collapses. */
    fun stripHtml(raw: String): String {
        val cdata = StringBuilder()
        var rest = raw
        while (true) {
            val start = rest.indexOf("<![CDATA[")
            if (start < 0) break
            val end = rest.indexOf("]]>", start)
            if (end < 0) break
            cdata.append(rest.substring(start + 9, end)).append(' ')
            rest = rest.substring(0, start) + " " + rest.substring(end + 3)
        }
        val base = if (cdata.isNotEmpty()) cdata.toString() + " " + rest else rest
        val decoded = decodeEntities(base)
        val untagged = TAG_RE.replace(decoded, " ")
        return WS_RE.replace(decodeEntities(untagged), " ").trim()
    }

    // ---------- dates ----------

    private val DATE_FORMATS: List<Pair<String, Boolean>> = listOf(
        // RFC-822 (RSS 2.0 pubDate), named and numeric zones.
        "EEE, dd MMM yyyy HH:mm:ss zzz" to false,
        "EEE, dd MMM yyyy HH:mm:ss Z" to false,
        "dd MMM yyyy HH:mm:ss zzz" to false,
        "dd MMM yyyy HH:mm:ss Z" to false,
        // ISO-8601 (dc:date, Atom, the JSON APIs).
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX" to false,
        "yyyy-MM-dd'T'HH:mm:ssXXX" to false,
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'" to true,
        "yyyy-MM-dd'T'HH:mm:ss'Z'" to true,
        "yyyy-MM-dd'T'HH:mm:ss" to true,
        "yyyy-MM-dd" to true
    )

    /** Parse a feed/API date to epoch ms; 0 when unparseable —
     *  an unknown age sorts last and labels as unknown, never
     *  as a guessed time. */
    fun parseDate(s: String): Long {
        val t = s.trim()
        if (t.isEmpty()) return 0L
        for ((pattern, utc) in DATE_FORMATS) {
            try {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                fmt.isLenient = false
                if (utc) fmt.timeZone = TimeZone.getTimeZone("UTC")
                val d = fmt.parse(t) ?: continue
                return d.time
            } catch (e: Exception) {
                // Try the next shape.
            }
        }
        return 0L
    }

    /** How long ago, in her words (NovaWeather.agePhrase's
     *  wording — the two stay in step by discipline). */
    fun agePhrase(ageMs: Long): String {
        if (ageMs < 0L) return "age unknown"
        return when {
            ageMs < 60_000L -> "just now"
            ageMs < 3_600_000L -> {
                val m = ageMs / 60_000L
                "$m minute${if (m == 1L) "" else "s"} ago"
            }
            ageMs < 86_400_000L -> {
                val h = ageMs / 3_600_000L
                "$h hour${if (h == 1L) "" else "s"} ago"
            }
            else -> {
                val d = ageMs / 86_400_000L
                "$d day${if (d == 1L) "" else "s"} ago"
            }
        }
    }

    /** The Muse-Feed short age (vc94 Order 15): "just
     *  now", "5 min", "1 hr", "3 hr", "2 d" — the card
     *  header's form. "" when the age is unknown (the card
     *  then shows the source alone, never a guessed time). */
    fun ageShort(ageMs: Long): String {
        if (ageMs < 0L) return ""
        return when {
            ageMs < 60_000L -> "just now"
            ageMs < 3_600_000L -> "${ageMs / 60_000L} min"
            ageMs < 86_400_000L -> "${ageMs / 3_600_000L} hr"
            else -> "${ageMs / 86_400_000L} d"
        }
    }

    /** The summary a card shows (vc94 Order 15): the
     *  curation brain's one-liner when it answered for
     *  this item, otherwise the source's OWN description
     *  (the item's excerpt). Never anything else — a card
     *  with neither shows no summary line. */
    fun summaryFor(item: Item, curatedSummary: String?): String =
        if (!curatedSummary.isNullOrEmpty()) curatedSummary else item.excerpt

    /** One thumbs tap (vc94 Order 15): tapping the
     *  direction already recorded WITHDRAWS it; any other
     *  tap records that direction (+1 up / -1 down) for
     *  the story's guid. Pure — the device glue persists
     *  the returned map. */
    fun toggledVote(current: Map<String, Int>, guid: String, dir: Int): Map<String, Int> {
        val out = LinkedHashMap(current)
        if (out[guid] == dir) out.remove(guid) else out[guid] = dir
        return out
    }

    /**
     * The feedback paragraph folded into the curation
     * prompt (vc94 Order 15): composed ONLY from recorded
     * votes and per-source tallies — counts and leans,
     * never a story that does not exist. "" when the owner
     * has recorded nothing, so an unrated digest's prompt
     * is byte-identical to the pre-Order-15 form.
     */
    fun feedbackNote(votes: Map<String, Int>, sourceTallies: Map<String, Int>): String {
        if (votes.isEmpty() && sourceTallies.isEmpty()) return ""
        val ups = votes.values.count { it > 0 }
        val downs = votes.values.count { it < 0 }
        val sb = StringBuilder()
        sb.append("Owner feedback on earlier stories: ")
        sb.append(ups).append(if (ups == 1) " story" else " stories")
        sb.append(" marked thumbs-up, ")
        sb.append(downs).append(" marked thumbs-down. ")
        val liked = sourceTallies.entries.filter { it.value > 0 }
            .sortedByDescending { it.value }.take(3)
        val disliked = sourceTallies.entries.filter { it.value < 0 }
            .sortedBy { it.value }.take(3)
        if (liked.isNotEmpty()) {
            sb.append("Sources he leans toward: ")
            sb.append(liked.joinToString(", ") { "${it.key} (+${it.value})" })
            sb.append(". ")
        }
        if (disliked.isNotEmpty()) {
            sb.append("Sources he leans away from: ")
            sb.append(disliked.joinToString(", ") { "${it.key} (${it.value})" })
            sb.append(". ")
        }
        sb.append("Favour stories in the spirit of what he marked up; push down what resembles what he marked down.")
        return sb.toString()
    }

    /** The seed a card's Discuss door opens its chat with
     *  (vc94 Order 15): the story itself — headline, the
     *  summary the card showed, source, published time and
     *  the URL — so the conversation starts from the real
     *  item, not a paraphrase of it. */
    fun discussSeed(item: Item, summary: String): String {
        val sb = StringBuilder()
        sb.append("Let's talk about this story from my Feeds tab.\n\n")
        sb.append(item.title).append('\n')
        if (summary.isNotEmpty()) sb.append(summary).append('\n')
        sb.append(item.sourceLabel)
        if (item.publishedMs > 0) {
            val whenText = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US)
                .format(java.util.Date(item.publishedMs))
            sb.append(" · published ").append(whenText)
        }
        sb.append('\n').append(item.url)
        return sb.toString()
    }

    // ---------- the XML scanner (RSS 2.0 / RSS 1.0-RDF / Atom) ----------

    private fun localName(tag: String): String =
        tag.substringAfter(':').lowercase(Locale.US)

    /** The text of the first child element with this local name
     *  inside [block] (any namespace prefix), entity-decoded and
     *  markup-stripped; "" when absent. */
    private fun childText(block: String, name: String): String {
        val re = Regex(
            "<(?:[A-Za-z0-9_.-]+:)?$name(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_.-]+:)?$name\\s*>",
            RegexOption.DOT_MATCHES_ALL
        )
        val m = re.find(block) ?: return ""
        return stripHtml(m.groupValues[1])
    }

    /** The raw (decoded, unstripped) text of a child element —
     *  for URLs and ids, where markup-stripping would mangle. */
    private fun childRaw(block: String, name: String): String {
        val re = Regex(
            "<(?:[A-Za-z0-9_.-]+:)?$name(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_.-]+:)?$name\\s*>",
            RegexOption.DOT_MATCHES_ALL
        )
        val m = re.find(block) ?: return ""
        val inner = m.groupValues[1]
        val cdStart = inner.indexOf("<![CDATA[")
        if (cdStart >= 0) {
            val cdEnd = inner.indexOf("]]>", cdStart)
            if (cdEnd > cdStart) return inner.substring(cdStart + 9, cdEnd).trim()
        }
        return decodeEntities(inner).trim()
    }

    /** Atom link rule: the rel="alternate" href, else the first
     *  href; RSS/RDF links are element text. */
    private fun atomLink(block: String): String {
        val linkTags = Regex("<(?:[A-Za-z0-9_.-]+:)?link\\b[^>]*>", RegexOption.DOT_MATCHES_ALL)
            .findAll(block).map { it.value }.toList()
        var firstHref = ""
        for (tag in linkTags) {
            val href = Regex("href\\s*=\\s*\"([^\"]*)\"").find(tag)?.groupValues?.get(1)
                ?: Regex("href\\s*=\\s*'([^']*)'").find(tag)?.groupValues?.get(1)
                ?: continue
            val decoded = decodeEntities(href).trim()
            if (firstHref.isEmpty()) firstHref = decoded
            if (tag.contains("rel=\"alternate\"") || tag.contains("rel='alternate'")) return decoded
        }
        return firstHref
    }

    /**
     * Parse an RSS 2.0, RSS 1.0/RDF or Atom body into items for
     * [source]. The scanner finds <item>/<entry> blocks wherever
     * they sit in the document (RSS 1.0 items are siblings of
     * <channel>, not children — a channel-scoped search would
     * find none), then reads named children by local name, so
     * namespaced tags (ns1:title, dc:date) resolve. An item with
     * no title or no link is dropped: it cannot be shown or
     * opened, and a half-item is never dressed up.
     */
    fun parseFeed(xml: String, source: Source): List<Item> {
        if (xml.isEmpty()) return emptyList()
        val out = mutableListOf<Item>()
        val openRe = Regex("<((?:[A-Za-z0-9_.-]+:)?(item|entry))(\\s[^>]*)?>", RegexOption.DOT_MATCHES_ALL)
        var searchFrom = 0
        while (true) {
            val m = openRe.find(xml, searchFrom) ?: break
            val fullTag = m.groupValues[1]
            val closeTag = "</$fullTag>"
            val blockStart = m.range.last + 1
            val blockEnd = xml.indexOf(closeTag, blockStart)
            if (blockEnd < 0) break
            val block = xml.substring(blockStart, blockEnd)
            searchFrom = blockEnd + closeTag.length
            val item = feedItem(block, source, localName(m.groupValues[2]) == "entry")
            if (item != null) out.add(item)
        }
        return out
    }

    private fun feedItem(block: String, source: Source, isEntry: Boolean): Item? {
        val title = childText(block, "title")
        if (title.isEmpty()) return null
        var link = childRaw(block, "link")
        if (link.isEmpty() && isEntry) link = atomLink(block)
        if (link.isEmpty()) link = atomLink(block)
        if (link.isEmpty()) return null
        var excerpt = childText(block, "description")
        if (excerpt.isEmpty()) excerpt = childText(block, "summary")
        if (excerpt.isEmpty()) excerpt = childText(block, "content")
        var dateText = childRaw(block, "pubDate")
        if (dateText.isEmpty()) dateText = childRaw(block, "date")
        if (dateText.isEmpty()) dateText = childRaw(block, "published")
        if (dateText.isEmpty()) dateText = childRaw(block, "updated")
        var guid = childRaw(block, "guid")
        if (guid.isEmpty()) guid = childRaw(block, "id")
        if (guid.isEmpty()) guid = link
        // Some feeds carry the origin publisher per item in
        // <source>; when present it is the item's origin label.
        val origin = childText(block, "source")
        return Item(
            sourceId = source.id,
            sourceLabel = origin.ifEmpty { source.label },
            title = title,
            url = link,
            excerpt = excerpt.take(EXCERPT_CAP),
            publishedMs = parseDate(dateText),
            guid = guid,
            imageUrl = feedImage(block)
        )
    }

    /**
     * The item's own image (vc94 Order 15), from the feed's
     * own media fields, in the order publishers actually
     * use them: a media:content / media:thumbnail URL, an
     * image enclosure, then the first <img> inside the
     * item's description/summary/content HTML. "" when the
     * item carries none — never substituted.
     */
    private fun feedImage(block: String): String {
        val media = Regex(
            "<(?:[A-Za-z0-9_.-]+:)?(content|thumbnail)\\b[^>]*?url\\s*=\\s*\"([^\"]+)\"",
            RegexOption.DOT_MATCHES_ALL
        ).find(block)
        if (media != null) return decodeEntities(media.groupValues[2]).trim()
        val enc = Regex("<enclosure\\b[^>]*>", RegexOption.DOT_MATCHES_ALL).find(block)
        if (enc != null) {
            val tag = enc.value
            val type = Regex("type\\s*=\\s*\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: ""
            val url = Regex("url\\s*=\\s*\"([^\"]+)\"").find(tag)?.groupValues?.get(1) ?: ""
            if (type.startsWith("image/") && url.isNotEmpty()) return decodeEntities(url).trim()
        }
        var raw = childRaw(block, "description")
        if (raw.isEmpty()) raw = childRaw(block, "summary")
        if (raw.isEmpty()) raw = childRaw(block, "content")
        val img = Regex("<img\\b[^>]*?src\\s*=\\s*\"([^\"]+)\"", RegexOption.DOT_MATCHES_ALL).find(raw)
            ?: Regex("<img\\b[^>]*?src\\s*=\\s*'([^']+)'", RegexOption.DOT_MATCHES_ALL).find(raw)
        return if (img != null) img.groupValues[1].trim() else ""
    }

    // ---------- the JSON API parsers: REMOVED (vc134) ----------

    // The social JSON parsers stood here.
    // Their sources were the tab's social half; when the tab
    // became all AI news (vc134) the sources, the kinds, the
    // parsers and the fan-out fetch branches were removed
    // entire. Every source in [SOURCES] is an RSS/Atom feed
    // read by [parseFeed]. The removal is pinned by
    // Vc134FeedFixture; the converted vc74/vc94 legs are
    // named in the vc134 fence.

    // ---------- dedupe + the fallback order ----------

    /** Canonical URL for matching: scheme/host lowered, the
     *  fragment and the tracking parameters dropped, remaining
     *  parameters sorted, a trailing slash forgiven. */
    fun canonicalUrl(url: String): String {
        var u = url.trim()
        if (u.isEmpty()) return ""
        val hash = u.indexOf('#')
        if (hash >= 0) u = u.substring(0, hash)
        val schemeSep = u.indexOf("://")
        val q = u.indexOf('?')
        val head = if (q >= 0) u.substring(0, q) else u
        val loweredHead = if (schemeSep >= 0) {
            val scheme = head.substring(0, schemeSep).lowercase(Locale.US)
            val rest = head.substring(schemeSep + 3)
            val slash = rest.indexOf('/')
            if (slash >= 0) {
                scheme + "://" + rest.substring(0, slash).lowercase(Locale.US) + rest.substring(slash)
            } else {
                scheme + "://" + rest.lowercase(Locale.US)
            }
        } else head
        val params = if (q >= 0) {
            u.substring(q + 1).split('&').filter { p ->
                val name = p.substringBefore('=').lowercase(Locale.US)
                name.isNotEmpty() && !name.startsWith("utm_") &&
                    name != "at_medium" && name != "at_campaign" && name != "oc"
            }.sorted()
        } else emptyList()
        val joined = loweredHead.trimEnd('/')
        return if (params.isEmpty()) joined else joined + "?" + params.joinToString("&")
    }

    /** A title reduced to its matching skeleton: lowercased,
     *  punctuation to spaces, whitespace collapsed. */
    fun normalisedTitle(title: String): String =
        WS_RE.replace(title.lowercase(Locale.US).map { c -> if (c.isLetterOrDigit()) c else ' ' }.joinToString(""), " ").trim()

    /** The same skeleton with a trailing " - <attribution>"
     *  segment removed (aggregators append the origin's name;
     *  the publisher's own copy does not carry it). */
    fun normalisedTitleBare(title: String): String {
        val idx = title.lastIndexOf(" - ")
        if (idx <= 0) return normalisedTitle(title)
        return normalisedTitle(title.substring(0, idx))
    }

    private fun dedupeKeys(item: Item): Set<String> {
        val keys = mutableSetOf<String>()
        val cu = canonicalUrl(item.url)
        if (cu.isNotEmpty()) keys.add("u:$cu")
        val nt = normalisedTitle(item.title)
        if (nt.isNotEmpty()) keys.add("t:$nt")
        val nb = normalisedTitleBare(item.title)
        if (nb.isNotEmpty() && nb != nt) keys.add("t:$nb")
        return keys
    }

    /**
     * Collapse the same story carried by several sources into
     * one item: matched by canonical URL or by normalised
     * title (either form). The earliest-published copy is kept;
     * the other copies' source labels merge into it as
     * " · via <label>", so attribution is never lost.
     */
    fun dedupe(items: List<Item>): List<Item> {
        val kept = mutableListOf<Item>()
        val keptKeys = mutableListOf<Set<String>>()
        for (item in items) {
            val keys = dedupeKeys(item)
            var matchIdx = -1
            for (i in kept.indices) {
                if (keptKeys[i].intersect(keys).isNotEmpty()) {
                    matchIdx = i
                    break
                }
            }
            if (matchIdx < 0) {
                kept.add(item)
                keptKeys.add(keys)
            } else {
                val cur = kept[matchIdx]
                val earlier = if (item.publishedMs > 0 && (cur.publishedMs == 0L || item.publishedMs < cur.publishedMs)) item else cur
                val later = if (earlier === cur) item else cur
                var label = earlier.sourceLabel
                if (later.sourceLabel.isNotEmpty() && !label.split(" · via ").contains(later.sourceLabel)) {
                    label = "$label · via ${later.sourceLabel}"
                }
                kept[matchIdx] = earlier.copy(sourceLabel = label)
                keptKeys[matchIdx] = keptKeys[matchIdx] + keys
            }
        }
        return kept
    }

    /**
     * The honest unranked order and the curation pool in one:
     * newest first (unknown dates last), at most
     * [PER_SOURCE_CAP] items per source, at most [POOL_CAP]
     * overall. This is the order the page shows when curation
     * is DOWN, and the pool the curation prompt numbers.
     */
    fun rankFallback(items: List<Item>): List<Item> {
        val sorted = items.sortedWith(
            compareByDescending<Item> { if (it.publishedMs > 0) it.publishedMs else Long.MIN_VALUE }
        )
        val perSource = mutableMapOf<String, Int>()
        val out = mutableListOf<Item>()
        for (item in sorted) {
            val n = perSource.getOrDefault(item.sourceId, 0)
            if (n >= PER_SOURCE_CAP) continue
            perSource[item.sourceId] = n + 1
            out.add(item)
            if (out.size >= POOL_CAP) break
        }
        return out
    }

    /** The deduped set's fingerprint (SHA-256, first 16 hex —
     *  the D9 volume-law shape): curation re-runs only when
     *  this changes. */
    fun itemsHash(items: List<Item>): String {
        val sb = StringBuilder()
        for (item in items) {
            sb.append(canonicalUrl(item.url)).append('|').append(normalisedTitle(item.title)).append('\n')
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    // ---------- the curation contract ----------

    /**
     * The prompt handed to the curation brain: the pooled items
     * as a numbered list, and the strict-JSON reply shape. The
     * numbers in the reply are the ONLY way a pick can name an
     * item — [parseCuration] resolves them against this exact
     * list, so an invented story has no way to render.
     */
    fun curationPrompt(items: List<Item>, nowMs: Long, feedback: String = ""): String {
        val sb = StringBuilder()
        sb.append("Pick the ")
        sb.append(PICKS_CAP)
        sb.append(" items that matter most across ALL sources — news before noise; the list is already deduplicated. ")
        sb.append("For each pick write ONE plain summary sentence of at most ")
        sb.append(SUMMARY_CAP)
        sb.append(" characters, using no fact beyond the item itself. ")
        sb.append("Also give a one-line headline naming the single biggest story. ")
        sb.append("Reply with ONLY this JSON, nothing else: ")
        sb.append("{\"headline\": \"<one line>\", \"picks\": [{\"n\": <item number>, \"summary\": \"<one sentence>\"}]}\n")
        if (feedback.isNotEmpty()) {
            sb.append(feedback).append('\n')
        }
        items.forEachIndexed { idx, item ->
            val age = if (item.publishedMs > 0) agePhrase(nowMs - item.publishedMs) else "age unknown"
            sb.append('[').append(idx + 1).append("] ")
            sb.append(item.sourceLabel).append(" · ").append(age).append(" · ")
            sb.append(item.title)
            if (item.excerpt.isNotEmpty()) {
                sb.append(" — ").append(item.excerpt.take(200))
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    /**
     * Parse a curation reply against the exact pooled list it
     * was given. Returns null — curation DOWN for this cycle —
     * on ANY shape failure: no JSON object, no headline, no
     * picks, or no pick that resolves. Picks naming unknown
     * numbers are dropped, summaries are capped at
     * [SUMMARY_CAP], duplicate picks collapse. A partial
     * invention is structurally impossible: every rendered pick
     * is an index into [items].
     */
    fun parseCuration(replyText: String, items: List<Item>, nowMs: Long): Digest? {
        val start = replyText.indexOf('{')
        val end = replyText.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            val root = JSONObject(replyText.substring(start, end + 1))
            val headline = root.optString("headline", "").trim()
            if (headline.isEmpty()) return null
            val arr = root.optJSONArray("picks") ?: return null
            val picks = mutableListOf<Pick>()
            val seen = mutableSetOf<Int>()
            for (i in 0 until arr.length()) {
                if (picks.size >= PICKS_CAP) break
                val p = arr.optJSONObject(i) ?: continue
                val n = p.optInt("n", -1)
                if (n < 1 || n > items.size) continue
                if (!seen.add(n)) continue
                val summary = p.optString("summary", "").trim()
                if (summary.isEmpty()) continue
                picks.add(Pick(n - 1, summary.take(SUMMARY_CAP)))
            }
            if (picks.isEmpty()) return null
            Digest(nowMs, itemsHash(items), headline, picks)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- the serve decision ----------

    /**
     * Pure serve decision over the stored cache:
     *  - a cache younger than [FRESH_MS] with items → FRESH;
     *  - an older cache with items → STALE (served age-labelled,
     *    a refresh is due);
     *  - no cache, or a cache with no items → EMPTY (the DOWN
     *    state; a refresh is due).
     */
    fun serve(cache: Cache?, nowMs: Long): ServeResult {
        if (cache == null || cache.items.isEmpty() || cache.fetchedAtMs <= 0L) {
            return ServeResult(ServeState.EMPTY, null)
        }
        val age = nowMs - cache.fetchedAtMs
        return if (age in 0..FRESH_MS) {
            ServeResult(ServeState.FRESH, cache)
        } else {
            ServeResult(ServeState.STALE, cache)
        }
    }

    // ---------- cache (de)serialisation (components only) ----------

    fun cacheToJson(cache: Cache): JSONObject {
        val itemsArr = JSONArray()
        for (item in cache.items) {
            val o = JSONObject()
                .put("sourceId", item.sourceId)
                .put("sourceLabel", item.sourceLabel)
                .put("title", item.title)
                .put("url", item.url)
                .put("excerpt", item.excerpt)
                .put("publishedMs", item.publishedMs)
                .put("guid", item.guid)
            item.score?.let { o.put("score", it) }
            if (item.imageUrl.isNotEmpty()) o.put("img", item.imageUrl)
            itemsArr.put(o)
        }
        val root = JSONObject()
            .put("fetchedAtMs", cache.fetchedAtMs)
            .put("sourceSet", SOURCE_SET_VERSION)
            .put("items", itemsArr)
            .put("curationState", cache.curationState)
        val d = cache.digest
        if (d != null) {
            val picksArr = JSONArray()
            for (pick in d.picks) {
                picksArr.put(JSONObject().put("itemIndex", pick.itemIndex).put("summary", pick.summary))
            }
            root.put(
                "digest", JSONObject()
                    .put("curatedAtMs", d.curatedAtMs)
                    .put("itemsHash", d.itemsHash)
                    .put("headline", d.headline)
                    .put("picks", picksArr)
            )
        }
        return root
    }

    fun cacheFromJson(root: JSONObject?): Cache? {
        if (root == null) return null
        // vc134: a cache from another source-set version is no
        // cache at all (see SOURCE_SET_VERSION) — its items
        // belong to sources this build does not carry.
        if (root.optInt("sourceSet", 0) != SOURCE_SET_VERSION) return null
        return try {
            val fetchedAt = root.optLong("fetchedAtMs", 0L)
            val arr = root.optJSONArray("items") ?: return null
            val items = mutableListOf<Item>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title", "")
                val url = o.optString("url", "")
                if (title.isEmpty() || url.isEmpty()) continue
                items.add(
                    Item(
                        sourceId = o.optString("sourceId", ""),
                        sourceLabel = o.optString("sourceLabel", ""),
                        title = title,
                        url = url,
                        excerpt = o.optString("excerpt", ""),
                        publishedMs = o.optLong("publishedMs", 0L),
                        guid = o.optString("guid", url),
                        score = if (o.has("score")) o.optInt("score") else null,
                        imageUrl = o.optString("img", "")
                    )
                )
            }
            var digest: Digest? = null
            val d = root.optJSONObject("digest")
            if (d != null) {
                val picksArr = d.optJSONArray("picks")
                val picks = mutableListOf<Pick>()
                if (picksArr != null) {
                    for (i in 0 until picksArr.length()) {
                        val p = picksArr.optJSONObject(i) ?: continue
                        val idx = p.optInt("itemIndex", -1)
                        val summary = p.optString("summary", "")
                        if (idx >= 0 && summary.isNotEmpty()) picks.add(Pick(idx, summary))
                    }
                }
                val headline = d.optString("headline", "")
                if (headline.isNotEmpty() && picks.isNotEmpty()) {
                    digest = Digest(d.optLong("curatedAtMs", 0L), d.optString("itemsHash", ""), headline, picks)
                }
            }
            Cache(fetchedAt, items, digest, root.optString("curationState", "none"))
        } catch (e: Exception) {
            null
        }
    }

    // ---------- the real fetcher ----------

    /**
     * The production fetch (NovaWeather.httpFetch generalised):
     * a plain HTTPS GET, the body on HTTP 200 only, null on
     * everything else — no network, a refusal, a timeout all
     * read the same honest way: no answer. Never throws. Runs
     * ONLY on the device glue's refresh thread.
     */
    fun httpFetch(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.setRequestProperty("User-Agent", "Nova (personal build)")
            if (conn.responseCode != 200) {
                null
            } else {
                val declared = conn.contentLengthLong
                if (declared > MAX_FEED_BYTES) return null
                val bytes = java.io.ByteArrayOutputStream(
                    if (declared in 0..MAX_FEED_BYTES.toLong()) declared.toInt() else 8192
                )
                conn.inputStream.use { input ->
                    val chunk = ByteArray(8192)
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        if (bytes.size() + n > MAX_FEED_BYTES) return null
                        bytes.write(chunk, 0, n)
                    }
                }
                bytes.toByteArray().toString(Charsets.UTF_8)
            }
        } catch (e: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Exception) {
                // Disconnect is best-effort; the answer stands.
            }
        }
    }
}
