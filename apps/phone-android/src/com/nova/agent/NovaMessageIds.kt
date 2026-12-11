package com.nova.agent

import org.json.JSONObject

/**
 * Message identity repair (message-delete fix lane,
 * 2026-11-26; owner report on build 79: "any thing I delete
 * on my chat messages its doesn't delete at all it still
 * there").
 *
 * THE DEFECT this closes: the message-delete road keys
 * entirely on the stored message's "id" — the actions row
 * hands NovaChat.deleteMessage the id it read off the stored
 * object, and deleteMessage removes the stored message with
 * that id. But nothing in the app guaranteed a stored
 * message HAS an id. A message stored without one (written
 * by an older build, an import, or any road that put a
 * message object together by hand) is still offered the
 * Delete pill — the actions gate looks at the kind alone —
 * and its row hands over an empty id, which deleteMessage
 * refused on its first line, silently, forever: the message
 * could never be deleted, and no note or journal line ever
 * said why. A duplicated id was the same class from the
 * other side: removal takes the FIRST match, so the tapped
 * message could stay while its twin went.
 *
 * THE REPAIR: at store load (NovaStore.init /
 * initForAccount / installMigratedState, beside the memory
 * prune's precedent), every stored message in every chat
 * leaves this pass with an id that is present, non-blank
 * and unique within its chat. The FIRST holder of a
 * duplicated id keeps it — reply anchors and riders name
 * messages by id, and existing references must keep
 * pointing where they pointed. Later twins and id-less
 * messages are stamped fresh. Message content is never
 * touched; only the "id" field is ever written.
 *
 * Returns how many messages were stamped, so the caller
 * can persist the repair once (and a later load finds
 * nothing to do — the pass is idempotent).
 */
object NovaMessageIds {

    fun repair(root: JSONObject): Int {
        var stamped = 0
        val chats = root.optJSONArray("chats") ?: return 0
        for (ci in 0 until chats.length()) {
            val chat = chats.optJSONObject(ci) ?: continue
            val msgs = chat.optJSONArray("messages") ?: continue
            val seen = HashSet<String>()
            for (mi in 0 until msgs.length()) {
                val m = msgs.optJSONObject(mi) ?: continue
                val id = m.optString("id", "")
                if (id.isNotBlank() && seen.add(id)) continue
                var fresh = novaNewId()
                while (fresh.isBlank() || !seen.add(fresh)) fresh = novaNewId()
                m.put("id", fresh)
                stamped++
            }
        }
        return stamped
    }
}
