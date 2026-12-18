package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaJournal — the action journal (INV-452/333): actions,
 * refusals, gate decisions and failures, recorded as they happen
 * and answerable in status questions. Two rings in the store:
 *  - journal: {ts, kind, stage, text} — the detailed record
 *    (the shipped journalWrite shape), newest last, cap 20.
 *  - actions: {ts, text, status} — the plain action history
 *    behind Today / approvals history, cap 20.
 * Credential values are never journalled — callers pass labels,
 * never values (the gate's labels already obey this).
 */
object NovaJournal {

    const val JOURNAL_CAP = 20
    const val ACTIONS_CAP = 20

    @Synchronized
    fun write(kind: String, stage: String, text: String) {
        try {
            val root = NovaStore.store()
            val arr = root.optJSONArray("journal") ?: JSONArray().also { root.put("journal", it) }
            arr.put(
                JSONObject()
                    .put("ts", System.currentTimeMillis())
                    .put("kind", kind)
                    .put("stage", stage)
                    .put("text", text)
            )
            while (arr.length() > JOURNAL_CAP) arr.remove(0)
            NovaStore.saveSoon()
            NovaActivityLedger.record("journal", JSONObject().put("category", kind)
                .put("stage", stage).put("text", text))
        } catch (e: Exception) {
            // The journal must never take the product down.
        }
    }

    @Synchronized
    fun logAction(text: String, status: String) {
        try {
            val root = NovaStore.store()
            val arr = root.optJSONArray("actions") ?: JSONArray().also { root.put("actions", it) }
            arr.put(
                JSONObject()
                    .put("ts", System.currentTimeMillis())
                    .put("text", text)
                    .put("status", status)
            )
            while (arr.length() > ACTIONS_CAP) arr.remove(0)
            NovaStore.saveSoon()
            NovaActivityLedger.record("action", JSONObject().put("status", status).put("text", text))
        } catch (e: Exception) {
        }
    }

    fun entries(): JSONArray = NovaStore.store().optJSONArray("journal") ?: JSONArray()

    fun actions(): JSONArray = NovaStore.store().optJSONArray("actions") ?: JSONArray()

    fun lastAction(): JSONObject? {
        val a = actions()
        return if (a.length() > 0) a.optJSONObject(a.length() - 1) else null
    }
}
