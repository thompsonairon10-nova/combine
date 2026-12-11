package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors

/** Quiet, evidence-backed reflection on Nova's growth and the user's
 * explicitly expressed interests. Saves summaries, never transcripts. */
object NovaGrowthNotes {
    private val reflectionQueue = Executors.newSingleThreadExecutor { task ->
        Thread(task, "NovaGrowthNotes").apply { isDaemon = true }
    }

    private const val SYSTEM = """
You are Nova's private learner. From supplied objective evidence, propose up to three distinct IDEAS and two concrete GOALS for Nova, and up to two user-business IDEAS and two user GOALS, only where evidence is strong. Empty arrays are correct when it is not.
Nova ideas/goals improve her capability, reliability, product direction, and ability to stand out. Competitive differentiation must be framed as a research opportunity until verified; never claim nobody else offers something without current sourced research. User ideas/goals are allowed when the user explicitly discusses a business, project, or desired outcome, or when repeated use clearly establishes it. Phrase them as useful options, not assumptions. Never infer sensitive personal traits, diagnoses, finances, or private circumstances, and never turn an ordinary request into an unsupported life goal.
Do not propose an immediate source edit, self-build, signing, deployment, or permission change. Those require the existing review/approval process. Do not propose generic aspirations, duplicate capabilities, or speculative fixes. If evidence is weak, return empty arrays.
Never quote or repeat message text, names, contact details, secrets, paths, or private third-party details. Return only concise standalone improvement text with no identifying content. The evidence field must be an exact short substring of supplied evidence and is used only for validation; it is never stored.
Each entry must include scope: "nova" or "user" and a links array of relevant real https sources, with title and an image URL only when the source has one. Never invent a source URL. Return only JSON: {"ideas":[{"scope":"nova","text":"...","evidence":"...","links":[{"url":"https://...","title":"...","image":"https://..."}]}],"goals":[{"scope":"user","text":"...","evidence":"...","links":[{"url":"https://...","title":"...","image":"https://..."}]}]}
"""

    fun considerTurn(
        ctx: Context,
        userText: String,
        steps: List<String>,
        reply: String,
        completed: Boolean
    ) {
        if (!completed) return
        val evidence = buildString {
            append("User request: ").append(userText.take(1400))
            if (steps.isNotEmpty()) append("\nObserved Nova actions: ").append(steps.take(12).joinToString("; ").take(1000))
            if (reply.isNotBlank()) append("\nNova outcome: ").append(reply.take(700))
        }
        if (userText.trim().length < 18 && steps.isEmpty()) return
        enqueue(ctx.applicationContext, evidence, "chat_usage")
    }

    /** Call only after a send was confirmed. Sender and raw message text stay transient. */
    fun considerAutoReply(ctx: Context, app: String, incoming: String, sent: String) {
        if (incoming.trim().length < 18 && sent.trim().length < 24) return
        // Content is transient input to the learner so it can notice
        // repeated task types; only a generalized improvement is saved.
        val evidence = "A reply was successfully sent in ${app.take(80)}.\nIncoming content (transient evidence; do not quote): ${incoming.take(1000)}\nSent content (transient evidence; do not quote): ${sent.take(700)}"
        enqueue(ctx.applicationContext, evidence, "auto_reply")
    }

    private fun enqueue(ctx: Context, evidence: String, basis: String) {
        if (!memoryEnabled() || !NovaStore.isLoaded()) return
        val scope = NovaStore.accountScope
        try {
            reflectionQueue.execute {
            try {
                if (!eligible(scope)) return@execute
                val messages = JSONArray().put(
                    JSONObject().put("role", "user").put("content", evidence)
                )
                val result = NovaBrains.sendSyncForRole(ctx, "learner", SYSTEM, messages, false)
                if (result.error != null || !eligible(scope)) return@execute
                val parsed = parseObject(result.text) ?: return@execute
                saveCandidates(parsed.optJSONArray("ideas"), "ideas", evidence, basis, scope)
                saveCandidates(parsed.optJSONArray("goals"), "goals", evidence, basis, scope)
            } catch (_: Exception) {
                // Reflection is optional and must never disrupt the user-facing work.
            }
            }
        } catch (_: Exception) {
            // A shut-down process executor simply waits for the next app process.
        }
    }

    private fun memoryEnabled(): Boolean = try {
        NovaStore.isLoaded() && NovaStore.settings().optBoolean("memoryOn", true)
    } catch (_: Exception) { false }

    private fun eligible(scope: String): Boolean =
        NovaStore.isLoaded() && NovaStore.accountScope == scope && memoryEnabled()

    private fun parseObject(raw: String): JSONObject? = try {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end < start) null else JSONObject(raw.substring(start, end + 1))
    } catch (_: Exception) { null }

    private fun saveCandidates(
        candidates: JSONArray?, key: String, evidence: String,
        basis: String, scope: String
    ) {
        if (candidates == null || !eligible(scope)) return
        val now = System.currentTimeMillis()
        val accepted = ArrayList<JSONObject>()
        for (i in 0 until minOf(candidates.length(), 5)) {
            val item = candidates.optJSONObject(i) ?: continue
            val text = cleanCandidate(item.optString("text")) ?: continue
            val subject = item.optString("scope").lowercase(Locale.ROOT)
            if (subject != "nova" && subject != "user") continue
            val proof = item.optString("evidence")
            if (proof.length < 8 || !evidence.contains(proof, ignoreCase = true)) continue
            if (containsCopiedPhrase(text, evidence)) continue
            // Do not persist obvious contact data or credential-like strings.
            if (Regex("(?i)([A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}|\\b\\+?\\d[\\d ()-]{8,}\\d\\b|api[_ -]?key|password|secret|token)").containsMatchIn(text)) continue
            val label = when {
                subject == "nova" && key == "ideas" -> "Nova idea — "
                subject == "nova" -> "Nova goal — "
                key == "ideas" -> "Your idea — "
                else -> "Your goal — "
            }
            val links = cleanLinks(item.optJSONArray("links"))
            if (links.length() == 0) links.put(searchLinkFor(text))
            accepted.add(JSONObject()
                .put("id", UUID.randomUUID().toString())
                .put("text", label + text)
                .put("subject", subject)
                .put("ts", now)
                .put("done", false)
                .put("source", "nova")
                .put("origin", "self-awareness")
                .put("basis", basis)
                .put("links", links)
            )
        }
        if (accepted.isEmpty() || !eligible(scope)) return
        NovaStore.mutate {
            if (!eligible(scope)) return@mutate
            val store = NovaStore.store()
            val arr = store.optJSONArray(key) ?: JSONArray().also { store.put(key, it) }
            val normalizedExisting = HashSet<String>()
            for (i in 0 until arr.length()) {
                val old = arr.optJSONObject(i) ?: continue
                val oldText = normalize(old.optString("text"))
                if (oldText.isNotEmpty()) normalizedExisting.add(oldText)
            }
            for (item in accepted) {
                val normalized = normalize(item.optString("text"))
                if (normalized.isEmpty() || normalized in normalizedExisting) continue
                arr.put(item)
                normalizedExisting.add(normalized)
            }
        }
        NovaStore.saveNow()
    }

    /** A clickable discovery link and site-icon thumbnail for entries lacking a cited URL. */
    fun searchLinkFor(text: String): JSONObject {
        val query = URLEncoder.encode(text, Charsets.UTF_8.name())
        val url = "https://www.google.com/search?q=$query"
        return JSONObject()
            .put("url", url)
            .put("title", "Search related sources")
            .put("image", "https://www.google.com/s2/favicons?domain=google.com&sz=128")
    }

    private fun cleanLinks(raw: JSONArray?): JSONArray {
        val links = JSONArray()
        if (raw == null) return links
        for (i in 0 until minOf(raw.length(), 3)) {
            val item = raw.optJSONObject(i) ?: continue
            val url = safeHttps(item.optString("url")) ?: continue
            val title = cleanCandidate(item.optString("title"))?.take(90) ?: try {
                java.net.URI(url).host.orEmpty()
            } catch (_: Exception) { "Open source" }
            val image = safeHttps(item.optString("image"))
                ?: faviconFor(url)
            links.put(JSONObject().put("url", url).put("title", title).put("image", image))
        }
        return links
    }

    private fun safeHttps(raw: String): String? = try {
        val uri = java.net.URI(raw.trim())
        if (uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null) uri.toString() else null
    } catch (_: Exception) { null }

    private fun faviconFor(url: String): String {
        val host = try { java.net.URI(url).host.orEmpty() } catch (_: Exception) { "" }
        val domain = URLEncoder.encode(host, Charsets.UTF_8.name())
        return "https://www.google.com/s2/favicons?domain=$domain&sz=128"
    }

    private fun cleanCandidate(raw: String): String? {
        val text = raw.replace(Regex("\\s+"), " ").trim()
        if (text.length !in 20..180 || text.count { it == '.' || it == '!' || it == '?' } > 2) return null
        if (text.contains("http", true) || text.contains("/")) return null
        return text
    }

    private fun normalize(text: String): String = text.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    /** Refuse an entry that copies a long phrase from the transient evidence. */
    private fun containsCopiedPhrase(candidate: String, evidence: String): Boolean {
        val sourceWords = normalize(evidence).split(' ').filter { it.isNotBlank() }
        val candidateWords = normalize(candidate).split(' ').filter { it.isNotBlank() }
        if (candidateWords.size < 6) return false
        val source = " ${sourceWords.joinToString(" ")} "
        // Exact adjacent six-word runs are unlikely to be generic product prose.
        return (0..candidateWords.size - 6).any { start ->
            val phrase = candidateWords.subList(start, start + 6).joinToString(" ")
            " $phrase " in source
        }
    }
}
