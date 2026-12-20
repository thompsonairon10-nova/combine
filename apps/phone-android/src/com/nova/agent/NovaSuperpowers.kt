package com.nova.agent

import android.content.Context
import org.json.JSONObject

internal object NovaSuperpowers {
    fun prompt(ctx: Context, input: String): String = try {
        fun read(path: String) = ctx.assets.open("superpowers/$path").bufferedReader().use { it.readText() }
        val config = JSONObject(read("routes.json"))
        val routes = config.getJSONArray("routes")
        val entries = (0 until routes.length()).map { routes.getJSONArray(it) }
        fun matches(pattern: String) = Regex("\\b(?:$pattern)\\b", RegexOption.IGNORE_CASE).containsMatchIn(input)
        val route = entries.firstOrNull { matches(it.getString(0)) }
            ?: entries.firstOrNull { matches(it.getString(1)) }
        if (route == null) "" else "\n\n" + config.getString("guide") + "\n" +
            read("skills/${route.getString(0)}/SKILL.md")
    } catch (_: Exception) {
        ""
    }
}
