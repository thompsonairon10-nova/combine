package com.nova.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.io.ByteArrayOutputStream

/** One foreground session. No disk cache, no redirection and no cloud fallback. */
class NovaLocalSession {
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var closed = false
    private val history = ArrayDeque<JSONObject>()
    fun close() {
        closed = true
        connection?.disconnect()
    }

    private fun read(url: String, limit: Int, body: String? = null, auth: String? = null): ByteArray {
        check(!closed)
        val http = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        connection = http
        try {
            check(!closed)
            http.instanceFollowRedirects = false
            http.useCaches = false
            http.connectTimeout = 3000
            http.readTimeout = if (body == null) 7000 else 90000
            if (auth != null) http.setRequestProperty("Authorization","Bearer $auth")
            if (body != null) {
                http.requestMethod = "POST"
                http.doOutput = true
                http.setRequestProperty("Content-Type","application/json")
                val bytes = body.toByteArray()
                http.setFixedLengthStreamingMode(bytes.size)
                http.outputStream.use { it.write(bytes) }
            }
            check(http.responseCode == 200)
            if (auth != null) check(http.contentType?.startsWith("image/jpeg") == true)
            return http.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16384)
                while (!closed) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    check(out.size()+n <= limit)
                    out.write(buffer,0,n)
                }
                check(!closed)
                out.toByteArray()
            }
        } finally { connection = null; http.disconnect() }
    }

    fun frame(): Bitmap {
        val host = NovaStore.settings().optString("linkHost").trim()
        check(validHost(host))
        val linkKey = NovaVault.plainKey(NovaLink.VAULT_SLOT)
        check(linkKey.isNotEmpty())
        val bytes = read("http://$host:17659/frame",8*1024*1024,auth=NovaLink.secretHashHex(linkKey))
        val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)
        check(opt.outWidth in 1..16384 && opt.outHeight in 1..16384)
        opt.inJustDecodeBounds = false
        opt.inSampleSize = 1
        while (maxOf(opt.outWidth,opt.outHeight)/opt.inSampleSize > 1440) opt.inSampleSize *= 2
        return checkNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt))
    }

    fun ask(model: String, question: String): String {
        require(model.isNotBlank() && model.length <= 160 && question.isNotBlank() && question.length <= 4000)
        val messages = JSONArray()
        history.forEach { messages.put(it) }
        val user = JSONObject().put("role","user").put("content",question)
        val request = JSONObject().put("model",model).put("stream",false).put("max_tokens",512)
            .put("messages",messages.put(user))
        val bytes = read("http://127.0.0.1:8080/v1/chat/completions",262144,request.toString())
        val answer = JSONObject(String(bytes,Charsets.UTF_8)).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content").trim().take(6000)
        check(answer.isNotEmpty() && !closed)
        history.addLast(user)
        history.addLast(JSONObject().put("role","assistant").put("content",answer))
        while (history.size > 6) history.removeFirst()
        return answer
    }

    companion object {
        fun validHost(host: String): Boolean {
            if (host.endsWith(".ts.net",true) && Regex("[A-Za-z0-9.-]+").matches(host)) return true
            val parts = host.split('.')
            return parts.size == 4 && parts[0]=="100" && parts[1].toIntOrNull() in 64..127 &&
                parts.all { it.toIntOrNull() in 0..255 && it.toInt().toString()==it }
        }
    }
}
