package com.nova.agent

import org.json.JSONObject
import org.json.JSONArray
import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** OpenCode Console model catalog. This is deliberately separate
 * from NovaOpenCodeLink/Provider: Console serves model inference;
 * the paired server remains the collaboration/session path. */
object NovaOpenCodeConsole {
    const val KEY_SLOT = "opencode"
    const val MODELS_URL = "https://opencode.ai/console/api/v1/models"
    const val CHAT_URL = "https://opencode.ai/inference/openai/v1/chat/completions"
    const val GO_CHAT_URL = "https://opencode.ai/inference/go/openai/v1/chat/completions"
    @Volatile private var cached: List<Model> = emptyList()

    data class Model(
        val id: String,
        val name: String,
        val detail: String,
        val requestModel: String,
        val free: Boolean,
        val availableOutsideOpenCode: Boolean,
        val context: Long,
        val efforts: List<String>
    )

    fun fetch(key: String): List<Model> {
        require(key.isNotBlank()) { "OpenCode Console key is not configured" }
        val connection = URL(MODELS_URL).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("Authorization", "Bearer $key")
        connection.setRequestProperty("Accept", "application/json")
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("OpenCode model list HTTP $code")
        return parse(JSONObject(text))
    }

    /** Keeps every OpenCode Models and Go chat model, including
     * zero-cost entries. Non-chat modalities and workspace-connected
     * providers use different API routes and are outside this picker. */
    fun parse(root: JSONObject): List<Model> {
        val out = mutableListOf<Model>()
        val providers = root.keys()
        while (providers.hasNext()) {
            val providerId = providers.next()
            // The OpenCode Console provider tab is for OpenCode Models
            // and Go. Workspace connections use their own API protocols
            // and are a separate integration surface.
            if (providerId != "opencode" && providerId != "opencode-go") continue
            val provider = root.optJSONObject(providerId) ?: continue
            val models = provider.optJSONObject("models") ?: continue
            val modelIds = models.keys()
            while (modelIds.hasNext()) {
                val modelId = modelIds.next()
                val model = models.optJSONObject(modelId) ?: continue
                if (model.optString("type", "") != "chat") continue
                val cost = model.optJSONObject("cost")?.optJSONObject("text")
                val inputPrice = cost?.optJSONObject("input")?.optDouble("price", -1.0) ?: -1.0
                val outputPrice = cost?.optJSONObject("output")?.optDouble("price", -1.0) ?: -1.0
                val free = inputPrice == 0.0 && outputPrice == 0.0
                val effortArray = model.optJSONObject("capabilities")
                    ?.optJSONObject("reasoning")?.optJSONArray("effort")
                val efforts = mutableListOf<String>()
                if (effortArray != null) for (i in 0 until effortArray.length()) {
                    val value = effortArray.optString(i).lowercase()
                    if (value.isNotBlank()) efforts.add(value)
                }
                val uniqueId = "$providerId/$modelId"
                val display = model.optString("name", modelId)
                val providerName = provider.optString("name", providerId)
                val pricingKnown = inputPrice >= 0.0 && outputPrice >= 0.0
                val priceLabel = if (free) "Free" else if (pricingKnown) "Paid" else "Price not listed"
                val onlyInOpenCode = free && providerId == "opencode"
                out.add(Model(
                    id = uniqueId,
                    name = display,
                    detail = "$providerName · $priceLabel" +
                        if (onlyInOpenCode) " · OpenCode app only" else "",
                    requestModel = if (providerId == "opencode" || providerId == "opencode-go") modelId
                        else model.optString("canonical_id", "").ifEmpty { uniqueId },
                    free = free,
                    availableOutsideOpenCode = !onlyInOpenCode,
                    context = model.optJSONObject("limit")?.optLong("context", 0L) ?: 0L,
                    efforts = efforts.distinct()
                ))
            }
        }
        return out.sortedWith(compareBy<Model> { !it.free }.thenBy { it.name.lowercase() })
    }

    fun refresh(ctx: Context): String {
        val key = NovaVault.plainKey(KEY_SLOT)
        if (key.isBlank()) return "OpenCode Console key is not baked into this build."
        return try {
            val models = fetch(key)
            if (models.isEmpty()) return "OpenCode returned no chat models."
            val array = JSONArray()
            models.forEach { m ->
                array.put(JSONObject()
                    .put("id", m.id).put("name", m.name).put("detail", m.detail)
                    .put("requestModel", m.requestModel)
                    .put("free", m.free).put("available", m.availableOutsideOpenCode)
                    .put("context", m.context).put("efforts", JSONArray(m.efforts)))
            }
            File(ctx.filesDir, "nova_opencode_console_models_v1.json")
                .writeText(array.toString(), Charsets.UTF_8)
            cached = models
            "OpenCode model list refreshed (${models.size} chat models, including free models)."
        } catch (e: Exception) {
            "OpenCode model list refresh failed (${e.message ?: "request error"})."
        }
    }

    fun loadCached(ctx: Context) {
        if (cached.isNotEmpty()) return
        try {
            val file = File(ctx.filesDir, "nova_opencode_console_models_v1.json")
            if (!file.exists()) return
            val array = JSONArray(file.readText(Charsets.UTF_8))
            cached = (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val effortArray = o.optJSONArray("efforts")
                val efforts = if (effortArray == null) emptyList() else
                    (0 until effortArray.length()).map { effortArray.optString(it) }
                Model(o.optString("id"), o.optString("name"), o.optString("detail"),
                    o.optString("requestModel"), o.optBoolean("free"), o.optBoolean("available"),
                    o.optLong("context"), efforts)
            }
        } catch (_: Exception) { cached = emptyList() }
    }

    fun entries(ctx: Context): List<NovaBrains.ModelEntry> {
        if (cached.isEmpty()) {
            loadCached(ctx)
        }
        return cached.map { m ->
            NovaBrains.ModelEntry(
                provider = "opencode", id = m.id, name = m.name, ctx = m.context,
                priceClass = if (m.free) "free" else null,
                promptPrice = if (m.free) 0.0 else null,
                completionPrice = if (m.free) 0.0 else null,
                family = "opencode", category = "chat_text", status = "current",
                vision = null, deprecated = false, fromKey = true,
                inputs = listOf("text"), outputs = listOf("text"),
                tools = true, reasoning = m.efforts.isNotEmpty()
            )
        }
    }

    fun detail(ctx: Context, id: String): String? {
        if (cached.isEmpty()) loadCached(ctx)
        return cached.firstOrNull { it.id == id }?.detail
    }

    fun isSelectable(id: String): Boolean = cached.firstOrNull { it.id == id }?.availableOutsideOpenCode ?: true

    fun variants(id: String): List<String> = cached.firstOrNull { it.id == id }?.efforts.orEmpty()

    fun requestModel(id: String): String = cached.firstOrNull { it.id == id }?.requestModel
        ?: id.substringAfter('/')

    fun chatUrl(id: String): String = if (id.startsWith("opencode-go/")) GO_CHAT_URL else CHAT_URL

    fun storedIdForRequest(id: String): String {
        val selected = NovaBrains.pick()
        if (selected.first == "opencode" && requestModel(selected.second) == id) return selected.second
        return cached.firstOrNull { it.requestModel == id }?.id ?: id
    }
}
