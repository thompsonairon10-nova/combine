package com.nova.agent

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.net.URL
import java.util.Collections
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaFeedsPage — the Feeds surface (vc74 charter item 4).
 *
 * Renders ONLY what the cache honestly holds (NovaFeedsDevice
 * / NovaFeeds.serve):
 *  - a digest exists → her one-line headline + the curated Top
 *    stories (each pick is a real cached item + the brain's
 *    one-line summary of it);
 *  - no digest → the same items in the sources' own newest-
 *    first order under NovaFeeds.UNRANKED_LABEL;
 *  - no cache → NovaFeeds.DOWN_LINE. There is no fourth state
 *    and no invented content in any of them.
 * Curation orders; it does not censor: every cached item the
 * digest did not pick still renders under More headlines
 * (vc134: the Social pulse section is gone with the social
 * sources — the tab is all AI news now). Tapping an item opens
 * its URL (the tree's ACTION_VIEW pattern). The page never
 * touches the network itself: opening it serves the cache and
 * nudges the single-flight refresh when the serve decision
 * says one is due.
 *
 * vc94 Order 15 (owner, 2026-11-19 08:03 EST): EVERY story
 * is a card in Muse's Feed form — the old one-line rows
 * (headline clipped mid-word by the row's maxLines) are
 * gone. A card carries: the source's name/mark with the
 * SHORT relative age ("1 hr", "3 hr" — NovaFeeds.ageShort),
 * an info (ⓘ) affordance opening the source / published /
 * URL line, the headline WHOLE (wrapping, never clipped),
 * the story's own image when the source provides one
 * (loaded by the page's small image loader below — the
 * only network the page itself ever touches, and only for
 * an image URL a source actually published), the summary
 * (the curation brain's for a pick; the source's own
 * description otherwise — NovaFeeds.summaryFor), thumbs
 * up/down recorded through NovaFeedsDevice.recordVote (and
 * used by the next curation), and Discuss, which opens a
 * chat seeded with the story. Her truthful status lines
 * (fresh/stale header, the unranked label, the DOWN line)
 * stand unchanged.
 */
object NovaFeedsPage {

    /** A3-22: page-level "a user Refresh is in flight" flag —
     *  set by the Refresh button, rendered as a "Refreshing…"
     *  line on the immediate re-render, and cleared by the
     *  re-show NovaFeedsDevice performs when the refresh lands
     *  (or fails — see NovaFeedsDevice's failure counterpart). */
    @Volatile var refreshing: Boolean = false

    fun page(act: NovaMainActivity, box: LinearLayout) {
        val inner = scrollBox(act, box)
        val now = System.currentTimeMillis()
        val served = NovaFeeds.serve(NovaFeedsDevice.loadCache(), now)
        if (served.needsRefresh) NovaFeedsDevice.requestRefresh(act)

        NovaScreens.secondaryButton(act, inner, "Refresh") {
            // A3-22: immediate feedback — flag the refresh as
            // user-requested, kick it, and re-render at once so
            // the tap never looks dead.
            refreshing = true
            NovaFeedsDevice.userRequested = true
            NovaFeedsDevice.requestRefresh(act)
            act.show("feeds")
        }
        if (refreshing) {
            NovaScreens.mutedText(act, inner, "Refreshing…")
        }

        val cache = served.cache
        if (served.state == NovaFeeds.ServeState.EMPTY || cache == null) {
            NovaScreens.mutedText(act, inner, NovaFeeds.DOWN_LINE)
            footer(act, inner)
            return
        }

        // Header: when this picture was gathered, and from how
        // many of the sources.
        val sourceCount = cache.items.map { it.sourceId }.distinct().size
        val timeText = SimpleDateFormat("h:mm a", Locale.US).format(Date(cache.fetchedAtMs))
        if (served.state == NovaFeeds.ServeState.FRESH) {
            NovaScreens.mutedText(act, inner, "Updated $timeText · from $sourceCount sources")
        } else {
            NovaScreens.mutedText(
                act, inner,
                "Last updated ${NovaFeeds.agePhrase(now - cache.fetchedAtMs)} ($timeText) — you're seeing the cached digest"
            )
        }

        val votes = NovaFeedsDevice.loadVotes()
        val digest = cache.digest
        val picked = mutableSetOf<Int>()
        if (digest != null) {
            NovaScreens.bodyText(act, inner, digest.headline, 16f)
            NovaScreens.section(act, inner, "Top stories")
            for (pick in digest.picks) {
                val item = cache.items.getOrNull(pick.itemIndex) ?: continue
                picked.add(pick.itemIndex)
                storyCard(act, inner, item, NovaFeeds.summaryFor(item, pick.summary), now, votes)
            }
        } else {
            NovaScreens.mutedText(act, inner, NovaFeeds.UNRANKED_LABEL)
        }

        // vc134: no social split — every unpicked item renders
        // under More headlines; there is no Social pulse.
        val remaining = cache.items.withIndex().filter { it.index !in picked }
        if (remaining.isNotEmpty()) {
            NovaScreens.section(act, inner, "More headlines")
            for ((_, item) in remaining) {
                storyCard(act, inner, item, NovaFeeds.summaryFor(item, null), now, votes)
            }
        }
        footer(act, inner)
    }

    /** The card header's line (Order 15): the source's name
     *  with the SHORT relative age — "OpenAI · 1 hr" — plus
     *  the source's own score when the item carries one. An
     *  unknown age shows the source alone, never a guessed time. */
    private fun cardMeta(item: NovaFeeds.Item, nowMs: Long): String {
        val age = if (item.publishedMs > 0) NovaFeeds.ageShort(nowMs - item.publishedMs) else ""
        val base = if (age.isNotEmpty()) "${item.sourceLabel} · $age" else item.sourceLabel
        return base + (item.score?.let { " · $it" } ?: "")
    }

    /** The info (ⓘ) line: the facts behind the card —
     *  source, the published time in full, and the URL the
     *  card opens. */
    private fun infoLine(item: NovaFeeds.Item): String {
        val whenText = if (item.publishedMs > 0) {
            "published " + SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(Date(item.publishedMs))
        } else {
            "published time not given by the source"
        }
        return "${item.sourceLabel} · $whenText · ${item.url}"
    }

    private fun storyCard(
        act: NovaMainActivity,
        parent: LinearLayout,
        item: NovaFeeds.Item,
        summary: String,
        nowMs: Long,
        votes: Map<String, Int>
    ) {
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 10))
        card.background = NovaUi.flatCard(act, NovaTheme.Radius.MEDIUM)

        // Header: source + short age, and the info affordance.
        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        val meta = NovaUi.text(act, cardMeta(item, nowMs), 12f, act.theme.muted)
        header.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val info = NovaUi.text(act, "\u24D8", 14f, act.theme.muted)
        info.setPadding(NovaUi.dp(act, 8), 0, NovaUi.dp(act, 2), 0)
        header.addView(info)
        card.addView(header)
        val infoText = NovaUi.text(act, infoLine(item), 11.5f, act.theme.muted)
        infoText.setPadding(0, NovaUi.dp(act, 2), 0, NovaUi.dp(act, 2))
        infoText.visibility = View.GONE
        card.addView(infoText)
        info.setOnClickListener {
            infoText.visibility = if (infoText.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        // The headline, whole — it wraps; nothing clips it.
        val title = NovaUi.text(act, item.title, 15f, act.theme.text, bold = true)
        title.setPadding(0, NovaUi.dp(act, 2), 0, NovaUi.dp(act, 2))
        card.addView(title)

        // The story's own image, when the source gave one.
        if (item.imageUrl.isNotEmpty()) {
            val iv = ImageView(act)
            iv.adjustViewBounds = true
            iv.setMaxHeight(NovaUi.dp(act, 200))
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.visibility = View.GONE
            val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            ilp.topMargin = NovaUi.dp(act, 4)
            ilp.bottomMargin = NovaUi.dp(act, 4)
            card.addView(iv, ilp)
            loadImage(act, item.imageUrl, iv)
        }

        if (summary.isNotEmpty()) {
            card.addView(NovaUi.text(act, summary, 13.5f, act.theme.text))
        }

        // Actions: thumbs (recorded, and used by curation)
        // and Discuss. The recorded direction wears the
        // primary fill; tapping it again withdraws it.
        val actions = LinearLayout(act)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        val myVote = votes[item.guid] ?: 0
        actions.addView(chip(act, "\uD83D\uDC4D", myVote > 0) {
            NovaFeedsDevice.recordVote(item, 1)
            act.show("feeds")
        })
        actions.addView(chip(act, "\uD83D\uDC4E", myVote < 0) {
            NovaFeedsDevice.recordVote(item, -1)
            act.show("feeds")
        })
        actions.addView(chip(act, "Discuss", false) { discuss(act, item, summary) })
        card.addView(actions)

        card.setOnClickListener { open(act, item) }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = NovaUi.dp(act, 8)
        parent.addView(card, lp)
    }

    /** A compact chip button for a card's action row (the
     *  shared NovaScreens buttons are full-width by design;
     *  a card's row needs its own small form, in the same
     *  flat fills). */
    private fun chip(act: NovaMainActivity, label: String, active: Boolean, onTap: () -> Unit): View {
        val tv = NovaUi.text(act, label, 13f, if (active) NovaTheme.onPrimary() else NovaTheme.secondaryText())
        tv.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 6), NovaUi.dp(act, 12), NovaUi.dp(act, 6))
        tv.background = if (active) NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM) else NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
        tv.setOnClickListener { onTap() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.rightMargin = NovaUi.dp(act, 8)
        tv.layoutParams = lp
        return tv
    }

    /** Discuss: a NEW chat, titled with the story, seeded
     *  with the story itself (NovaFeeds.discussSeed), then
     *  the chat screen. The feed is left exactly as it was. */
    private fun discuss(act: NovaMainActivity, item: NovaFeeds.Item, summary: String) {
        try {
            val chat = NovaChat.newChat()
            val id = chat.optString("id", "")
            if (id.isNotEmpty()) {
                NovaChat.renameChat(id, item.title.take(80))
            }
            NovaChat.surfaceNote(NovaFeeds.discussSeed(item, summary))
        } catch (e: Exception) {
            // The chat door below still lands him in chat.
        }
        act.show("chat")
    }

    // ---------- the story-image loader ----------
    // The one network this page touches: an image URL a
    // source itself published for the story. Small memory
    // cache, one fetch per URL per process, sampled decode
    // (never a full-size bitmap), a hard byte cap. A failed
    // or slow image simply never appears — the card stands
    // without it.

    private val imageCache: MutableMap<String, Bitmap> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 24
        }
    )
    private val imageInFlight: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    private fun loadImage(act: NovaMainActivity, url: String, target: ImageView) {
        imageCache[url]?.let {
            target.setImageBitmap(it)
            target.visibility = View.VISIBLE
            return
        }
        target.tag = url
        if (!imageInFlight.add(url)) return
        val t = Thread {
            val bmp = decodeSampled(url)
            imageInFlight.remove(url)
            if (bmp != null) {
                imageCache[url] = bmp
                act.runOnUiThread {
                    if (target.tag == url) {
                        target.setImageBitmap(bmp)
                        target.visibility = View.VISIBLE
                    }
                }
            }
        }
        t.isDaemon = true
        t.name = "nova-feeds-image"
        t.start()
    }

    private fun decodeSampled(url: String): Bitmap? {
        return try {
            val conn = URL(url).openConnection() as java.net.HttpURLConnection
            try {
                conn.connectTimeout = NovaFeeds.CONNECT_TIMEOUT_MS
                conn.readTimeout = NovaFeeds.READ_TIMEOUT_MS
                conn.setRequestProperty("User-Agent", "Nova (personal build)")
                if (conn.responseCode != 200 || conn.contentLengthLong > 4_000_000) return null
                val bytes = conn.inputStream.use { input ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(32 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        total += n
                        if (total > 4_000_000) return@use null
                        buf.write(chunk, 0, n)
                    }
                    buf.toByteArray()
                } ?: return null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1080 && sample < 16) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun footer(act: NovaMainActivity, parent: LinearLayout) {
        val labels = NovaFeeds.SOURCES.map { it.label }.distinct().joinToString(", ")
        NovaScreens.section(act, parent, "Sources")
        NovaScreens.mutedText(act, parent, labels)
    }

    private fun open(act: NovaMainActivity, item: NovaFeeds.Item) {
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)))
        } catch (e: Exception) {
            // A source URL the device cannot open is a dead tap,
            // not a crash; the item itself stays readable here.
        }
    }

    private fun scrollBox(act: NovaMainActivity, box: LinearLayout): LinearLayout {
        val scroll = ScrollView(act)
        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        inner.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 12), NovaUi.dp(act, 16), NovaUi.dp(act, 16))
        scroll.addView(inner)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return inner
    }
}
