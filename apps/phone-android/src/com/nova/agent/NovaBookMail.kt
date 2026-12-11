package com.nova.agent

import org.json.JSONObject
import java.util.Locale

/**
 * NovaBookMail — vc129: the Book's inbound mail seam
 * (design §4.3). Pure classification + the one filing
 * write.
 *
 * [classify] reads the book through NovaBook (the store
 * is the singleton) and decides what one mail item is to
 * the book: File it on a record, Suggest it (an unknown
 * or ambiguous sender — a suggestion waits on his word
 * and is never a customer), or Ignore it. The rules run
 * in the design's order: her own address ignores; an
 * exact address match files (two or more records sharing
 * the address suggests — it files nowhere); a thread
 * match files a reply onto the one record its thread
 * already lives on (a thread split across records
 * suggests); an address that matches nothing suggests;
 * no address and no thread match ignores — a name alone
 * files nothing, ever.
 *
 * Her own address is read from the mail door's real
 * verified-address surface: NovaSettingsEmail
 * .verifiedAddress() — the same accessor NovaMail's
 * preconditions and executors read the verified inbox
 * from. It is never derived from the book's own filed
 * entries.
 *
 * [fileInbound] is CONSTRUCTION SITE #2 for email
 * timeline entries (design §11 B6): the email_in entry
 * is built here and only here, from a real parsed item,
 * carrying that item's own message id — the seam cannot
 * mint an entry from nothing. Filing is IDEMPOTENT via
 * the store's `bookFiledMail` index: listing, searching
 * and reading the same mail any number of times files
 * it once.
 */
object NovaBookMail {

    /** The address inside a `from` display text: the
     *  angle-bracket content when present, else the one
     *  @-bearing token; lowercased and trimmed. Null when
     *  the text carries no @ — a name alone matches
     *  nothing, ever. Pure. */
    fun extractAddress(from: String?): String? {
        val raw = from?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val lt = raw.indexOf('<')
        val gt = if (lt >= 0) raw.indexOf('>', lt) else -1
        if (lt >= 0 && gt > lt) {
            val inside = raw.substring(lt + 1, gt).trim().lowercase(Locale.US)
            return if (inside.contains("@")) inside else null
        }
        for (token in raw.split(Regex("[\\s,;]+"))) {
            val t = token.trim().trim('<', '>', '"', '\'')
            if (t.contains("@")) return t.lowercase(Locale.US)
        }
        return null
    }

    /** What one mail item is to the book. */
    sealed class Classify {
        /** File it on this customer. */
        data class File(val customerId: String) : Classify()

        /** Suggest it: nothing is filed. [ambiguousCustomerId]
         *  names one of the records in doubt when the match
         *  was ambiguous (an address on two records, a split
         *  thread); null when the sender is simply unknown. */
        data class Suggest(val ambiguousCustomerId: String?) : Classify()

        /** Not the book's business: her own mail, or an
         *  item with no address and no thread match. */
        object Ignore : Classify()
    }

    /**
     * Classify one parsed mail item against the book, in
     * the design §4.3 rule order. Pure read — classifying
     * writes nothing; filing is [fileInbound], and a
     * suggestion is stored by the caller that surfaces it.
     */
    fun classify(item: NovaMail.MailItem): Classify {
        val address = extractAddress(item.from)
        // Her own verified address ignores — read from the
        // door's verified-address accessor (see the header).
        if (address != null) {
            val own = NovaSettingsEmail.verifiedAddress().trim().lowercase(Locale.US)
            if (own.isNotEmpty() && address == own) return Classify.Ignore
            // Exact address match.
            val matches = mutableListOf<String>()
            val arr = NovaBook.customers()
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val emails = c.optJSONArray("emails") ?: continue
                var hit = false
                for (j in 0 until emails.length()) {
                    if (NovaBook.normalizeEmail(emails.optString(j, "")) == address) {
                        hit = true
                        break
                    }
                }
                if (hit) matches.add(c.optString("id", ""))
            }
            if (matches.size == 1) return Classify.File(matches[0])
            if (matches.size > 1) return Classify.Suggest(matches[0])
        }
        // Thread match: the item's thread already lives on
        // filed entries — all on one record files there (a
        // reply from a colleague's address still lands on
        // the right record); a split thread suggests.
        val threadId = item.threadId.trim()
        if (threadId.isNotEmpty()) {
            val holders = mutableListOf<String>()
            val arr = NovaBook.customers()
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val timeline = c.optJSONArray("timeline") ?: continue
                var holds = false
                for (j in 0 until timeline.length()) {
                    val e = timeline.optJSONObject(j) ?: continue
                    val ref = e.optJSONObject("ref") ?: continue
                    if (ref.optString("threadId", "") == threadId) {
                        holds = true
                        break
                    }
                }
                if (holds) holders.add(c.optString("id", ""))
            }
            if (holders.size == 1) return Classify.File(holders[0])
            if (holders.size > 1) return Classify.Suggest(holders[0])
        }
        // An address that matched nothing is a suggestion;
        // no address and no thread match is not the book's.
        return if (address != null) Classify.Suggest(null) else Classify.Ignore
    }

    /**
     * File one inbound item on [customer]'s record.
     * IDEMPOTENT: the item's message id already standing
     * in `bookFiledMail` files nothing and returns false;
     * an item with no message id cannot be filed (there
     * is nothing to be idempotent about) and returns
     * false. On a real filing the entry is
     * {kind email_in, by mail, ref {mailMessageId,
     * threadId}, text "<subject> — <preview clipped at
     * the door's own 200>"} and the write rides NovaBook's
     * mutation discipline — the id joins `bookFiledMail`
     * first, so the one save lands entry and index
     * together.
     */
    fun fileInbound(item: NovaMail.MailItem, customer: JSONObject): Boolean {
        val messageId = item.messageId.trim()
        if (messageId.isEmpty()) return false
        val filed = NovaBook.filedMail()
        for (i in 0 until filed.length()) {
            if (filed.optString(i, "") == messageId) return false
        }
        val ref = JSONObject().put("mailMessageId", messageId)
        if (item.threadId.isNotEmpty()) ref.put("threadId", item.threadId)
        val subject = item.subject.ifEmpty { "(no subject)" }
        val preview = NovaMail.clipPreview(item.preview)
        val text = if (preview.isNotEmpty()) "$subject — $preview" else subject
        // Construction site #2 (see the header): the one
        // place an email_in entry is built.
        val entry = JSONObject()
            .put("id", novaNewId())
            .put("ts", System.currentTimeMillis())
            .put("kind", "email_in")
            .put("text", text)
            .put("by", "mail")
            .put("ref", ref)
        filed.put(messageId)
        NovaBook.appendFiledEntry(
            customer, entry,
            "Mail filed on ${customer.optString("name")}: '$subject' (message $messageId)."
        )
        return true
    }
}
