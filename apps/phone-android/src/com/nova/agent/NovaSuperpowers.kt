package com.nova.agent

import android.content.Context
import org.json.JSONObject

internal object NovaSuperpowers {
    private class Route(val name: String, val nameRe: Regex, val patternRe: Regex)
    private var routes: List<Route>? = null
    private var guide: String = ""
    private val skillCache = HashMap<String, String>()

    fun prompt(ctx: Context, input: String): String = try {
        fun read(path: String) = ctx.assets.open("superpowers/$path").bufferedReader().use { it.readText() }
        val loaded = routes ?: run {
            val config = JSONObject(read("routes.json"))
            val arr = config.getJSONArray("routes")
            val list = (0 until arr.length()).map { i ->
                val pair = arr.getJSONArray(i)
                val name = pair.getString(0)
                Route(
                    name,
                    Regex("\\b(?:${Regex.escape(name)})\\b", RegexOption.IGNORE_CASE),
                    Regex("\\b(?:${pair.getString(1)})\\b", RegexOption.IGNORE_CASE)
                )
            }
            guide = config.getString("guide")
            list.also { routes = it }
        }
        val route = loaded.firstOrNull { it.nameRe.containsMatchIn(input) }
            ?: loaded.firstOrNull { it.patternRe.containsMatchIn(input) }
            ?: return ""
        val skill = skillCache.getOrPut(route.name) { read("skills/${route.name}/SKILL.md") }
        "\n\n" + guide + "\n" + skill
    } catch (_: Exception) {
        ""
    }
}
