package com.nova.agent

import org.json.JSONArray

/** Explicit presentation preferences only. Stored in the account's local store. */
object NovaPreferenceMemory {
    private const val KEY = "presentationPreferences"
    private const val ENABLED = "presentationPreferenceLearning"
    private val sensitive = Regex("password|secret|token|credential|api.?key|bank|payment|medical|diagnos|address|phone number|https?://|[\\r\\n]", RegexOption.IGNORE_CASE)
    private val phrase = Regex("^(?:remember (?:that )?)?I prefer ([^.!?]+)[.!]?$", RegexOption.IGNORE_CASE)
    private val patterns = listOf(
        Regex("^(concise|short|brief) (answers|responses|replies)$", RegexOption.IGNORE_CASE) to "Prefers concise answers",
        Regex("^(detailed|thorough|long) (answers|responses|replies|explanations)$", RegexOption.IGNORE_CASE) to "Prefers detailed explanations",
        Regex("^(examples|code examples)( in (answers|responses|replies))?$", RegexOption.IGNORE_CASE) to "Prefers examples in answers",
        Regex("^bullet points( in (answers|responses|replies))?$", RegexOption.IGNORE_CASE) to "Prefers bullet points",
        Regex("^(dark|light) (theme|mode)$", RegexOption.IGNORE_CASE) to "theme"
    )
    fun extract(text: String): String? {
        if (text.length > 180 || sensitive.containsMatchIn(text)) return null
        val value = phrase.matchEntire(text.trim())?.groupValues?.get(1)?.trim() ?: return null
        for ((pattern, label) in patterns) {
            val match = pattern.matchEntire(value) ?: continue
            return if (label == "theme") "Prefers ${match.groupValues[1].lowercase()} theme" else label
        }
        val language = Regex("^(python|javascript|typescript|kotlin|java|rust|swift) (code|examples)$", RegexOption.IGNORE_CASE).matchEntire(value)
        return language?.let { "Prefers ${it.groupValues[1]} examples" }
    }

    fun observeAndBlock(text: String): String {
        var changed = false
        val block = NovaStore.mutate {
            val store = NovaStore.store()
            val old = store.optJSONArray(KEY) ?: JSONArray()
            val items = (0 until old.length()).mapNotNull { old.optString(it).takeIf(String::isNotBlank) }.toMutableList()
            val command = text.trim().lowercase()
            when {
                Regex("^(forget|clear|delete) my preferences[.!]?$").matches(command) -> { items.clear(); changed = true }
                Regex("^stop learning my preferences[.!]?$").matches(command) -> { store.put(ENABLED, false); changed = true }
                Regex("^(start|resume) learning my preferences[.!]?$").matches(command) -> { store.put(ENABLED, true); changed = true }
                store.optBoolean(ENABLED, true) -> {
                    val p = extract(text)
                    if (p != null && items.none { it.equals(p, true) }) { items.add(p); changed = true }
                }
            }
            if (changed) {
                val arr = JSONArray()
                items.takeLast(20).forEach { arr.put(it) }
                store.put(KEY, arr)
            }
            if (store.optBoolean(ENABLED, true) && items.isNotEmpty())
                "\n[Explicit presentation preferences, for style only]\n" + items.takeLast(20).joinToString("\n") { "- $it" }
            else ""
        }
        if (changed) try { NovaStore.saveNow() } catch (_: Exception) { }
        return block
    }
}
