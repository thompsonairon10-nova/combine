package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * The tool-schema helper family — the ONE body of record
 * (cleanup Class 7, 2026-11-24). Thirteen tool files carried
 * copies of these builders (the OpenAI-shaped "oa" forms and
 * the Gemini-shaped "g" forms); each now keeps its private
 * one-line delegate under its own signature, so every call
 * site stands unchanged.
 *
 * oaTool / gTool stand in the nullable-required form: the
 * "required" key is present exactly when a list is passed —
 * which reproduces all three former variants (non-null List
 * and Array callers always passed one; the nullable callers
 * pass theirs through, null included).
 */
object NovaToolSchema {

    fun strOa(desc: String): JSONObject = JSONObject().put("type", "string").put("description", desc)
    fun strG(): JSONObject = JSONObject().put("type", "STRING")
    fun intOa(desc: String): JSONObject = JSONObject().put("type", "integer").put("description", desc)
    fun intG(): JSONObject = JSONObject().put("type", "INTEGER")
    fun boolOa(desc: String): JSONObject = JSONObject().put("type", "boolean").put("description", desc)
    fun boolG(): JSONObject = JSONObject().put("type", "BOOLEAN")
    fun arrOa(desc: String): JSONObject = JSONObject().put("type", "array").put("description", desc)
    fun arrG(): JSONObject = JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING"))

    fun oaEnum(vararg values: String): JSONObject {
        val e = JSONArray()
        for (v in values) e.put(v)
        return JSONObject().put("type", "string").put("enum", e)
    }

    fun gEnum(vararg values: String): JSONObject {
        val e = JSONArray()
        for (v in values) e.put(v)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject {
        val params = JSONObject().put("type", "object").put("properties", props)
        if (required != null) {
            val req = JSONArray()
            for (r in required) req.put(r)
            params.put("required", req)
        }
        return JSONObject().put("type", "function").put(
            "function", JSONObject().put("name", name).put("description", desc).put("parameters", params)
        )
    }

    fun gTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject {
        val params = JSONObject().put("type", "OBJECT").put("properties", props)
        if (required != null) {
            val req = JSONArray()
            for (r in required) req.put(r)
            params.put("required", req)
        }
        return JSONObject().put("name", name).put("description", desc).put("parameters", params)
    }
}
