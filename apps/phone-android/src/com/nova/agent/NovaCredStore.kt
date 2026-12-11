package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * NovaCredStore — the SCOPE-KEYED credential store (vc86 W4,
 * built per the coordinator's design decision on the W1 census
 * correction: the shipped vault, NovaVault, keys entries by
 * fixed service slot only — there was NO per-app/per-site
 * credential schema to match a foreground app/site against, so
 * this store is that schema).
 *
 * Schema: one JSONArray under the NovaStore root key
 * [STORE_KEY], in the signed-in account's own partition (the
 * store is per-account by construction — NovaStore is). Each
 * entry:
 *   { scope, scopeKind, username, secretEnc, kind, savedAt }
 *  - scope:     the app package ("com.example.app") when
 *               scopeKind="package", or a site host
 *               ("example.com") when scopeKind="host". An entry
 *               is only ever used for EXACTLY this scope (the
 *               match rule itself is NovaAutoRun.credScopeMatches
 *               / decideCredentialFill).
 *  - username:  the login name for the scope (shown on owner
 *               surfaces like the existing googlemail slot is;
 *               never journalled by this file).
 *  - secretEnc: the secret as an "enc1:" AES-256-GCM token —
 *               produced by NovaVault.encryptValue, the same
 *               machinery (NovaKeyVault via the bridge) the
 *               shipped slot vault uses. Plaintext secrets are
 *               NEVER written to the store: [buildEntry] fails
 *               closed (null) when encryption does not produce
 *               an enc1: token, and [credEntries] drops any entry
 *               whose token does not decrypt.
 *  - kind:      "login" (username + password pair) or "payment"
 *               (secret = the card number; the decision only
 *               ever fills it into a card-number field).
 *
 * Population paths (honest census):
 *  - Entries written by [saveEntry] remain encrypted in this
 *    scoped store and feed NovaAutoRun's owner-set credential
 *    matching.
 *  - Agent Browser also adapts Settings › Secure credentials'
 *    older `logins` rows through [browserLoginEntries]. Those
 *    passwords are decrypted only in memory and can be filled
 *    only after exact address-bar host matching and a per-use
 *    in-chat approval. The settings array itself is not copied
 *    or rewritten.
 *  - Deliberately NOT a population path: a secret pasted in chat.
 *    The pasted-secrets law revokes those on sight; nothing here
 *    stores or uses chat-pasted secrets.
 *
 * The pure legs ([buildEntry], [parseEntry], [upsert],
 * [credEntries] with its decrypt lambda) carry no Android or
 * store calls and are host-fixture proven
 * (tests/fixtures/Vc86CredFixture.kt).
 */
object NovaCredStore {

    /** NovaStore root key for the entry array. */
    const val STORE_KEY = "credEntries"

    const val KIND_LOGIN = "login"
    const val KIND_PAYMENT = "payment"
    const val SCOPE_PACKAGE = "package"
    const val SCOPE_HOST = "host"

    private const val ENC_PREFIX = "enc1:"

    /** One stored entry, as read back (secret still encrypted). */
    class RawEntry(
        val scope: String,
        val scopeKind: String,
        val username: String,
        val secretEnc: String,
        val kind: String,
        val savedAt: Long
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("scope", scope).put("scopeKind", scopeKind)
            .put("username", username).put("secretEnc", secretEnc)
            .put("kind", kind).put("savedAt", savedAt)

        override fun toString(): String =
            "RawEntry(scope=$scope, scopeKind=$scopeKind, kind=$kind, username=••••, secretEnc=••••)"
    }


    /** Parse one stored entry; null when the shape is off
     *  (blank scope, unknown scopeKind/kind, or a secret that is
     *  not an enc1: token — a plaintext secret in this array is
     *  corruption, never a usable entry). */
    fun parseEntry(o: JSONObject?): RawEntry? {
        if (o == null) return null
        val scope = o.optString("scope", "").trim()
        val scopeKind = o.optString("scopeKind", "")
        val kind = o.optString("kind", "")
        val secretEnc = o.optString("secretEnc", "")
        if (scope.isEmpty()) return null
        if (scopeKind != SCOPE_PACKAGE && scopeKind != SCOPE_HOST) return null
        if (kind != KIND_LOGIN && kind != KIND_PAYMENT) return null
        if (!secretEnc.startsWith(ENC_PREFIX)) return null
        return RawEntry(scope, scopeKind, o.optString("username", ""), secretEnc, kind, o.optLong("savedAt", 0L))
    }

    /**
     * Build an entry from a plaintext secret (pure): encrypts
     * through [encrypt] and FAILS CLOSED — returns null when the
     * inputs are invalid or encryption does not produce an
     * enc1: token. The plaintext is never placed in the result.
     */
    fun buildEntry(
        scope: String, scopeKind: String, username: String,
        secretPlain: String, kind: String, now: Long,
        encrypt: (String) -> String?
    ): RawEntry? {
        val s = scope.trim()
        if (s.isEmpty() || secretPlain.isEmpty()) return null
        if (scopeKind != SCOPE_PACKAGE && scopeKind != SCOPE_HOST) return null
        if (kind != KIND_LOGIN && kind != KIND_PAYMENT) return null
        val enc = try { encrypt(secretPlain) } catch (e: Exception) { null }
        if (enc == null || !enc.startsWith(ENC_PREFIX)) return null
        return RawEntry(s, scopeKind, username.trim(), enc, kind, now)
    }

    /**
     * Insert-or-replace in the entry array (pure): one entry per
     * (scope, kind) — re-saving a scope replaces its entry, so
     * this store can never make the fill decision ambiguous
     * against itself. Unparseable existing rows are dropped
     * (they could never be used anyway).
     */
    fun upsert(arr: JSONArray, e: RawEntry): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val old = parseEntry(arr.optJSONObject(i)) ?: continue
            if (old.scope == e.scope && old.kind == e.kind) continue
            out.put(old.toJson())
        }
        out.put(e.toJson())
        return out
    }

    /**
     * Convert stored entries to decision candidates (pure given
     * [decrypt]): an entry whose token does not decrypt to a
     * non-empty secret is DROPPED — fail closed, never a
     * plaintext or empty fill.
     */
    fun credEntries(raw: List<RawEntry>, decrypt: (String) -> String): List<NovaAutoRun.CredEntry> {
        val out = mutableListOf<NovaAutoRun.CredEntry>()
        for (r in raw) {
            val secret = try { decrypt(r.secretEnc) } catch (e: Exception) { "" }
            if (secret.isEmpty()) continue
            out.add(
                NovaAutoRun.CredEntry(
                    scopeKey = r.scope, scopeKind = r.scopeKind, scopeLabel = r.scope,
                    kind = r.kind, username = r.username, secret = secret
                )
            )
        }
        return out
    }

    // ---------- store-backed legs ----------

    /** All stored entries (empty on any store failure). */
    fun rawEntries(): List<RawEntry> {
        val out = mutableListOf<RawEntry>()
        try {
            val arr = NovaStore.store().optJSONArray(STORE_KEY) ?: return out
            for (i in 0 until arr.length()) {
                parseEntry(arr.optJSONObject(i))?.let { out.add(it) }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    /** Decision candidates from this store, decrypted through
     *  NovaVault's bridge machinery (fail-closed per entry). */
    fun credEntries(): List<NovaAutoRun.CredEntry> =
        credEntries(rawEntries()) { token -> NovaVault.decryptValue(token) }

    /** Agent Browser's saved-login candidates. Settings › Secure
     *  credentials predates this scoped store and keeps its
     *  encrypted rows in NovaStore's `logins` array. Adapt those
     *  rows in memory so the browser can use them after its own
     *  per-use chat approval; never copy plaintext into NovaStore. */
    fun browserLoginEntries(): List<NovaAutoRun.CredEntry> {
        val out = credEntries().toMutableList()
        val arr = try { NovaStore.store().optJSONArray("logins") } catch (e: Exception) { null }
            ?: return out
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            val site = row.optString("site", "").trim()
            val token = row.optString("pass", "")
            val user = row.optString("user", "").trim()
            val host = hostFromSavedLogin(row.optString("url", ""), site) ?: continue
            if (!token.startsWith(ENC_PREFIX)) continue
            val secret = try { NovaVault.decryptValue(token) } catch (e: Exception) { "" }
            if (secret.isEmpty()) continue
            out.add(
                NovaAutoRun.CredEntry(
                    scopeKey = host,
                    scopeKind = SCOPE_HOST,
                    scopeLabel = site.ifEmpty { host },
                    kind = KIND_LOGIN,
                    username = user,
                    secret = secret
                )
            )
        }
        return out
    }

    private fun hostFromSavedLogin(url: String, site: String): String? {
        val candidate = url.trim().ifEmpty { site.trim() }
        if (candidate.isEmpty()) return null
        return try {
            val withScheme = if (candidate.contains("://")) candidate else "https://$candidate"
            val host = URI(withScheme).host?.lowercase()?.trimEnd('.') ?: return null
            if (host.isBlank() || !host.contains('.') || host.any { it.isWhitespace() }) null else host
        } catch (e: Exception) {
            null
        }
    }

    /** Parse a host only from the browser's address-bar value. */
    internal fun hostFromBrowserAddress(value: String): String? =
        hostFromSavedLogin(value, "")

    /**
     * Save (or replace) the entry for a scope. Returns false —
     * and writes NOTHING — when encryption is unavailable
     * ([NovaVault.encryptValue] null): a credential that cannot
     * be encrypted is never stored in plaintext. On success the
     * save is journalled by scope only ('saved your login for
     * <scope>'); the value never enters a journal line.
     */
    fun saveEntry(scope: String, scopeKind: String, username: String, secret: String, kind: String): Boolean {
        val e = buildEntry(scope, scopeKind, username, secret, kind, System.currentTimeMillis()) { plain ->
            NovaVault.encryptValue(plain)
        } ?: return false
        try {
            val root = NovaStore.store()
            val arr = root.optJSONArray(STORE_KEY) ?: JSONArray()
            root.put(STORE_KEY, upsert(arr, e))
            NovaStore.saveSoon()
        } catch (ex: Exception) {
            return false
        }
        NovaJournal.write("credentials", "cred-save", "saved your login for ${e.scope}")
        NovaJournal.logAction("Saved your login for ${e.scope}", "done")
        return true
    }


}
