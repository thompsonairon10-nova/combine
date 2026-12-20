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

    private const val PUBLIC_URL = "https://opencode.ai/inference/v1/models"
    private const val SNAPSHOT = "opencode-chat.json"
    @Volatile private var preview: List<Model> = emptyList()
    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)
    private var lastAttempt = 0L
    private var lastHadKey = false
    @Volatile private var refreshFailed = false

    fun fetch(key: String): List<Model> {
        val public = key.isBlank()
        val connection = URL(if (public) PUBLIC_URL else MODELS_URL).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            if (!public) connection.setRequestProperty("Authorization", "Bearer $key")
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return if (public) parsePublic(JSONObject(body)) else parse(JSONObject(body))
        } finally { connection.disconnect() }
    }

    internal fun parsePublic(root: JSONObject): List<Model> {
        val rows = root.optJSONArray("data") ?: return emptyList()
        val models = JSONObject()
        for (i in 0 until rows.length()) {
            val item = rows.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            if (id.isNotEmpty() && item.optString("type") == "chat") models.put(id, item)
        }
        return parse(JSONObject().put("opencode", JSONObject().put("name", "OpenCode").put("models", models)))
    }

    private fun list() = cached.ifEmpty { preview }

    fun status(): String {
        val source = if (cached.isEmpty()) "Public preview" else "Workspace catalog"
        val key = when {
            NovaVault.plainKey(KEY_SLOT).isBlank() -> "API key missing. Browse only."
            !NovaVault.keyUsable(KEY_SLOT) -> "API key recently failed."
            cached.isEmpty() -> "Workspace access unverified."
            else -> "API key present."
        }
        return "$source · $key" + if (refreshFailed) " Refresh failed. Showing the last available list." else ""
    }

    @Synchronized fun shouldRefresh(): Boolean {
        val hasKey = NovaVault.plainKey(KEY_SLOT).isNotBlank()
        val now = System.currentTimeMillis()
        val wait = if (refreshFailed) 60000L else 15 * 60000L
        if (refreshing.get() || (hasKey == lastHadKey && now - lastAttempt in 0 until wait)) return false
        lastAttempt = now
        lastHadKey = hasKey
        return true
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
                val api = model.optJSONObject("api")
                val compatible = api == null || api.has("chat-completions")
                out.add(Model(
                    id = uniqueId,
                    name = display,
                    detail = "$providerName · $priceLabel" +
                        if (onlyInOpenCode) " · Free tier unavailable in Nova" else if (!compatible) " · Unsupported API" else "",
                    requestModel = if (providerId == "opencode" || providerId == "opencode-go") modelId
                        else model.optString("canonical_id", "").ifEmpty { uniqueId },
                    free = free,
                    availableOutsideOpenCode = !onlyInOpenCode && compatible,
                    context = model.optJSONObject("limit")?.optLong("context", 0L) ?: 0L,
                    efforts = efforts.distinct()
                ))
            }
        }
        return out.sortedWith(compareBy<Model> { !it.free }.thenBy { it.name.lowercase() })
    }

    fun refresh(ctx: Context): String {
        if (!refreshing.compareAndSet(false, true)) return "OpenCode refresh already running."
        return try {
            val key = NovaVault.plainKey(KEY_SLOT)
            val models = fetch(key)
            check(models.isNotEmpty())
            if (key.isBlank()) {
                preview = models
                refreshFailed = false
                return "Updated the public OpenCode preview."
            }
            val array = JSONArray()
            models.forEach { m ->
                array.put(JSONObject()
                    .put("id", m.id).put("name", m.name).put("detail", m.detail)
                    .put("requestModel", m.requestModel)
                    .put("free", m.free).put("available", m.availableOutsideOpenCode)
                    .put("context", m.context).put("efforts", JSONArray(m.efforts)))
            }
            val file = File(ctx.filesDir, "nova_opencode_console_models_v1.json")
            val temp = File(ctx.filesDir, file.name + ".tmp")
            temp.writeText(array.toString(), Charsets.UTF_8)
            check(temp.renameTo(file))
            cached = models
            refreshFailed = false
            "Workspace list refreshed (${models.size} chat models)."
        } catch (_: Exception) {
            refreshFailed = true
            "OpenCode refresh failed. Kept the last available catalog."
        } finally { refreshing.set(false) }
    }

    @Synchronized
    fun loadCached(ctx: Context) {
        if (list().isNotEmpty()) return
        try {
            val file = File(ctx.filesDir, "nova_opencode_console_models_v1.json")
            if (!file.exists()) throw java.io.FileNotFoundException()
            val array = JSONArray(file.readText(Charsets.UTF_8))
            cached = (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val effortArray = o.optJSONArray("efforts")
                val efforts = if (effortArray == null) emptyList() else
                    (0 until effortArray.length()).map { effortArray.optString(it) }
                if (o.optString("id").isBlank() || o.optString("name").isBlank() ||
                    o.optString("requestModel").isBlank()) return@mapNotNull null
                Model(o.optString("id"), o.optString("name"), o.optString("detail"),
                    o.optString("requestModel"), o.optBoolean("free"), o.optBoolean("available"),
                    o.optLong("context"), efforts)
            }
        } catch (_: Exception) { /* Missing or unreadable workspace cache. */ }
        if (cached.isEmpty()) preview = runCatching {
            ctx.assets.open(SNAPSHOT).bufferedReader().use { parsePublic(JSONObject(it.readText())) }
        }.getOrDefault(emptyList())
    }

    fun entries(ctx: Context): List<NovaBrains.ModelEntry> {
        if (list().isEmpty()) {
            loadCached(ctx)
        }
        return list().map { m ->
            NovaBrains.ModelEntry(
                provider = "opencode", id = m.id, name = m.name, ctx = m.context,
                priceClass = if (m.free) "free" else null,
                promptPrice = if (m.free) 0.0 else null,
                completionPrice = if (m.free) 0.0 else null,
                family = "opencode", category = "chat_text", status = "current",
                vision = null, deprecated = false, fromKey = cached.isNotEmpty(),
                inputs = listOf("text"), outputs = listOf("text"),
                tools = true, reasoning = m.efforts.isNotEmpty()
            )
        }
    }

    fun detail(ctx: Context, id: String): String? {
        if (list().isEmpty()) loadCached(ctx)
        return list().firstOrNull { it.id == id }?.detail
    }

    fun isSelectable(id: String): Boolean = cached.firstOrNull { it.id == id }?.availableOutsideOpenCode ?: false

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
