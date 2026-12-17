package com.nova.agent

import org.json.JSONObject

/**
 * NovaVault — the shipped key-slot semantics (spec §1.4) over the
 * carried bridge vault: values live in settings fields as enc1:
 * tokens; plaintext exists only in memory for one call. storeKey
 * FAILS CLOSED — a key that cannot be encrypted is never stored
 * in plaintext.
 *
 * MERGE-FIX BAR (vc55 B-C, applied by W-GOOGLE2 phase 2,
 * 2026-11-16): all 16 KEY_SLOTS (the Google drive credential
 * pair googlemail/googlepass included); an UNKNOWN slot refuses
 * — it never falls through onto another slot's field (the
 * pre-phase-2 `?: "orKey"` fall-through could silently
 * read/write the OpenRouter key); legacy plaintext is MIGRATED
 * to enc1: by [migrateKeys111] and is NEVER read back verbatim —
 * a value that has not (or cannot) migrate reads as not-saved.
 *
 * vc80 (Settings & Setup): six slots added by the Settings
 * restore — openai + anthropic (provider keys and provider
 * choice), agentmail (the Email connect door), stripe +
 * link + shoppay (the Wallet doors). Same fail-closed
 * semantics throughout.
 *
 * vc118-A (Track A §6.1): the brain-provider slots (google,
 * openrouter, abliteration, parasail, bailian,
 * custom-endpoint, openai, anthropic, nova-router) LEAVE
 * KEY_SLOTS — provider keys are baked into the build
 * (NovaBakedKeys) and are never the user's to hold, type or
 * manage. The vc94 precedent applies exactly: every accessor
 * fails closed on the removed slots, and any values already
 * stored under their old backing fields stay in the owner's
 * saved data, unread — data is never wiped by a removal.
 * [plainKey] gains the baked fallback for the six provider
 * slots NovaBakedKeys knows; the baked value is never written
 * into the vault or settings by any path here.
 *
 * vc118-B (Track C0): GitHub and Plaid RETURN in new form —
 * five connector slots join KEY_SLOTS (github, plaid,
 * spotify, dropbox, zoom), each backing a NEW settings field
 * (<id>Key). This is not a resurrection of the vc94-removed
 * doors: their values sit under dead backing fields (ghKey,
 * the plaid* fields) and stay unread, exactly as the vc94
 * precedent left them. A connector slot's value is the
 * scaffold's JSON token record (NovaConnectorDoor's codec);
 * the decode discipline means a bare legacy value landing
 * in a NEW field reads as no credential, never KEY_SAVED.
 * The Meta three (instagram, facebook, messenger) hold NO
 * slot — app-driving needs no credential, and an
 * always-empty slot would invite a fake KEY_SAVED state.
 */
object NovaVault {
    private const val ENC_PREFIX = "enc1:"

    val KEY_SLOTS = mapOf(
        // vc118-A (Track A §6.1): the brain-provider slots are
        // gone — google, openrouter, abliteration, parasail,
        // bailian, custom-endpoint, openai, anthropic and
        // nova-router name nothing here now, and every
        // accessor fails closed on them. Provider keys are
        // baked into the build (NovaBakedKeys); [plainKey]
        // consults it directly for the six baked slots, NOT
        // through this map. (Any values already stored under
        // the old backing fields — googleKey, orKey, ablKey,
        // parasailKey, bailianKey, customEndpointKey,
        // openaiKey, anthropicKey, novaRouterKey — stay in
        // the owner's saved data, unread — data is never
        // wiped by a removal. The vc94 Order 12 note that
        // stood here for the removed connectors' slots
        // (github, googleclient, googlesecret, googletokens,
        // googleandroid, gmailapp, googlemail, googlepass,
        // plaidclient, plaidsecret) stands unchanged in
        // effect: those names too fail closed.)
        "agentmail" to "agentMailKey",
        // vc118-B (Track C0): the five connector slots — new
        // slots, new backing fields; the vc94-era values under
        // the dead fields stay unread (see the header note).
        "github" to "githubKey",
        "plaid" to "plaidKey",
        "spotify" to "spotifyKey",
        "dropbox" to "dropboxKey",
        "zoom" to "zoomKey",
        "stripe" to "stripeKey",
        "link" to "linkKey",
        "shoppay" to "shopPayKey",
        // vc92 Lane H (P-18, 2026-11-19): the PayPal wallet door's slot, same fail-closed semantics.
        "paypal" to "payPalKey",
        // vc102: the PC link's pairing secret (NovaLink) — the
        // raw secret from the NOVA1- pairing code, stored only
        // as an enc1: token here; only its SHA-256 ever leaves
        // the phone. Deliberately NOT the "link" slot above:
        // that one is Stripe Link's.
        "pc-link" to "pcLinkSecret",
        // vc220 (build 29, OpenCode): the OpenCode session
        // token (NovaOpenCodeLink) — minted by HIS PC's
        // server from its own password at pairing, stored
        // only as an enc1: token here; it leaves the phone
        // only as the Basic-auth password on her own calls
        // to that server. The server password itself never
        // crosses and is never stored anywhere.
        "opencode-link" to "opencodeLinkToken"
    )

    /** The settings field for a slot, or null for an unknown
     *  slot. Every accessor goes through here so an unknown slot
     *  can never land on another slot's key. */
    fun fieldFor(which: String): String? = KEY_SLOTS[which]

    fun storedKey(which: String): String {
        val field = KEY_SLOTS[which] ?: return ""
        return NovaStore.settings().optString(field, "")
    }

    fun plainKey(which: String): String {
        ensureMigrated()
        val v = storedKey(which)
        if (v.isNotEmpty()) {
            if (v.startsWith(ENC_PREFIX)) {
                val b = NovaBridgeHost.bridge
                if (b != null) {
                    val d = try {
                        b.decryptSecret(v) ?: ""
                    } catch (e: Exception) {
                        ""
                    }
                    if (!d.startsWith("BLOCKED:") && d.isNotEmpty()) return d
                }
            }
            // Legacy plaintext (pre-v11.1): NEVER returned
            // verbatim. migrateKeys111 converts it to enc1:;
            // until it has run (or when a value cannot
            // migrate) the slot reads as not-saved — the
            // merge-fix B-C rule: no plaintext keep-alive on
            // the read side either. Falls through to the
            // baked read below, which answers "" for every
            // non-provider slot.
        }
        // vc118-A (Track A §3.2): the baked fallback — for
        // the six provider slots NovaBakedKeys knows, the
        // build's own key serves when the vault holds none.
        // (Post-removal the provider slots are not in
        // KEY_SLOTS, so storedKey above already read "" for
        // them and the baked value is their only source; for
        // the kept service slots keyFor answers "" and this
        // changes nothing.) The baked value is NEVER written
        // into the vault or settings by any path — it is not
        // the user's data, and no settings dump, export or
        // backup of the phone ever carries it.
        return NovaBakedKeys.keyFor(which)
    }

    /** Returns true when the key was stored (encrypted).
     *  An unknown slot refuses (false) and writes nothing. */
    fun storeKey(which: String, value: String): Boolean {
        val field = KEY_SLOTS[which] ?: return false
        ensureMigrated()
        val b = NovaBridgeHost.bridge ?: return false
        var out = value
        if (out.isNotEmpty()) {
            val enc = try {
                b.encryptSecret(out) ?: ""
            } catch (e: Exception) {
                ""
            }
            if (enc.startsWith(ENC_PREFIX)) {
                out = enc
            } else {
                return false // fail closed: never plaintext
            }
        }
        NovaStore.settings().put(field, out)
        NovaStore.saveNow()
        return true
    }

    /** Remove a saved key (the credentials pages' Remove).
     *  An unknown slot removes nothing. */
    fun removeKey(which: String) {
        val field = KEY_SLOTS[which] ?: return
        NovaStore.settings().put(field, "")
        NovaStore.saveNow()
    }

    // ---------- legacy migration (merge-fix migrateKeys111) ----------

    @Volatile private var migrationDone = false

    /**
     * One-shot per process, run before the first vault read or
     * write so migration-first ordering holds: a legacy value is
     * converted (or cleared) before anything can read it.
     * Skipped entirely while the bridge (the vault) is not up —
     * migration is retried on the next access once it is; the
     * read side stays fail-closed in the meantime ([plainKey]).
     */
    fun ensureMigrated() {
        if (migrationDone) return
        if (NovaBridgeHost.bridge == null) return
        migrateKeys111()
    }

    /**
     * The migration decision for ONE stored value (pure, so the
     * fixture can prove it with a fake encryptor): empty and
     * enc1: values pass through untouched; a legacy plaintext
     * value becomes its enc1: token, or "" (cleared, fail-closed)
     * when encryption does not produce one.
     */
    fun migrateSlotValue(v: String, encrypt: (String) -> String): String {
        if (v.isEmpty() || v.startsWith(ENC_PREFIX)) return v
        val enc = try {
            encrypt(v)
        } catch (e: Exception) {
            ""
        }
        return if (enc.startsWith(ENC_PREFIX)) enc else ""
    }

    /**
     * Re-encrypt EVERY slot's legacy plaintext value in place.
     * Fail-closed per slot: a value that cannot be encrypted is
     * CLEARED, never left as a working plaintext credential (it
     * reads as not-saved and the owner re-saves it). Returns a
     * report {ran, migrated:[slots], cleared:[slots]} — slot
     * names only, never values. With no bridge the migration
     * does not run and reports ran=false.
     */
    @Synchronized
    fun migrateKeys111(): JSONObject {
        val report = JSONObject()
            .put("ran", false)
            .put("migrated", org.json.JSONArray())
            .put("cleared", org.json.JSONArray())
        val b = NovaBridgeHost.bridge ?: return report
        val s = NovaStore.settings()
        var changed = false
        for ((slot, field) in KEY_SLOTS) {
            val v = s.optString(field, "")
            if (v.isEmpty() || v.startsWith(ENC_PREFIX)) continue
            val nv = migrateSlotValue(v) { plain ->
                try {
                    b.encryptSecret(plain) ?: ""
                } catch (e: Exception) {
                    ""
                }
            }
            s.put(field, nv)
            if (nv.startsWith(ENC_PREFIX)) {
                report.getJSONArray("migrated").put(slot)
            } else {
                report.getJSONArray("cleared").put(slot)
            }
            changed = true
        }
        if (changed) NovaStore.saveNow()
        migrationDone = true
        report.put("ran", true)
        return report
    }

    /**
     * Raw value encryption for non-slot secrets (site logins):
     * returns the enc1: token, or null when encryption is
     * unavailable — callers must fail closed, never plaintext.
     */
    fun encryptValue(value: String): String? {
        val b = NovaBridgeHost.bridge ?: return null
        val enc = try {
            b.encryptSecret(value) ?: ""
        } catch (e: Exception) {
            ""
        }
        return if (enc.startsWith(ENC_PREFIX)) enc else null
    }

    /** Decrypt an enc1: token produced by encryptValue. */
    fun decryptValue(token: String): String {
        if (!token.startsWith(ENC_PREFIX)) return ""
        val b = NovaBridgeHost.bridge ?: return ""
        return try {
            val d = b.decryptSecret(token) ?: ""
            if (d.startsWith("BLOCKED:")) "" else d
        } catch (e: Exception) {
            ""
        }
    }

    fun keyLast4(which: String): String {
        // vc118-A: a baked-backed slot has no masked tail to
        // show — status surfaces say "built in", never a tail
        // of the build's key. Refused here, at the root, so
        // no caller can surface the baked value's tail by
        // accident.
        if (NovaBakedKeys.keyFor(which).isNotEmpty()) return ""
        val k = plainKey(which)
        return if (k.length >= 4) k.substring(k.length - 4) else k
    }

    fun providerKey(): String {
        return when (NovaStore.settings().optString("provider", "google")) {
            "google" -> plainKey("google")
            "openrouter" -> plainKey("openrouter")
            // vc101: the current pick may be the Nova router —
            // its key is its own slot's.
            "nova-router" -> plainKey("nova-router")
            else -> ""
        }
    }

    // ---------- vc118-A: the persisted dead-key record ----------
    //
    // A baked key can die — revoked, spent out (402), or the
    // account closed (Track A §4.1). Plain "plainKey
    // non-empty" would offer a dead key forever, so the
    // failure is recorded, persisted in settings as
    // "bakedDead_<slot>" -> "<httpStatus>|<epochMs>" — slot,
    // status and when, NEVER the key value. Any leg's
    // 401/403/402 on a baked-backed slot records it (the
    // record/clear CALLS live at the provider error sites in
    // NovaBrains); any successful call or probe for the slot
    // clears it — dead is a last-failure record, not a life
    // sentence, so a transient provider-side rejection cannot
    // brick a provider until rebuild. Only a slot with a
    // baked key behind it can carry a record.

    private fun deadField(slot: String): String = "bakedDead_$slot"

    /** Record [slot]'s baked key as dead on an HTTP
     *  401/403/402. Any other code records nothing; a slot
     *  with no baked key records nothing. */
    fun recordKeyFailure(slot: String, httpCode: Int) {
        if (httpCode != 401 && httpCode != 403 && httpCode != 402) return
        if (NovaBakedKeys.keyFor(slot).isEmpty()) return
        NovaStore.settings().put(deadField(slot), "$httpCode|${System.currentTimeMillis()}")
        NovaStore.saveNow()
    }

    /** Clear [slot]'s dead record (a call or probe for the
     *  slot succeeded). No record, no write. */
    fun clearKeyFailure(slot: String) {
        val s = NovaStore.settings()
        if (!s.has(deadField(slot))) return
        s.remove(deadField(slot))
        NovaStore.saveNow()
    }

    private fun deadRecord(slot: String): Pair<Int, Long>? {
        val raw = NovaStore.settings().optString(deadField(slot), "")
        if (raw.isEmpty()) return null
        val parts = raw.split("|")
        val code = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val at = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        return code to at
    }

    /** True when [slot]'s baked key stands recorded dead. */
    fun keyDead(slot: String): Boolean = deadRecord(slot) != null

    /** The HTTP status [slot]'s dead record carries, or 0
     *  when there is no record. */
    fun keyDeadCode(slot: String): Int = deadRecord(slot)?.first ?: 0

    /**
     * THE availability predicate for a baked-backed slot
     * (Track A §4.2): a key is on hand AND not recorded
     * dead. Availability seams (routerCanRun, the fallback
     * chain, turn dispatch, brain-card adoption) read this,
     * never plainKey-non-empty, for provider slots.
     */
    fun keyUsable(slot: String): Boolean {
        if (plainKey(slot).isEmpty()) return false
        val dead = deadRecord(slot) ?: return true
        // A provider rejection may be temporary. Retry after five minutes;
        // the normal successful-call path clears the recorded failure.
        return System.currentTimeMillis() - dead.second >= 5 * 60 * 1000L
    }

    /** The masked one-line key status for settings surfaces. */
    private val SLOT_LABELS = mapOf(
        // vc118-A (Track A §6.1): the provider slots' labels
        // are gone with their slots (google, openrouter,
        // abliteration, parasail, bailian, custom-endpoint,
        // openai, anthropic, nova-router) — the same removal
        // that took the vc94 connectors' labels (github,
        // googleclient, googlesecret, googletokens,
        // googleandroid, gmailapp, googlemail, googlepass,
        // plaidclient, plaidsecret) before them. Only the
        // kept service-credential slots carry labels now.
        "agentmail" to "AgentMail",
        // vc118-B (Track C0): the connector slots' labels.
        "github" to "GitHub", "plaid" to "Plaid", "spotify" to "Spotify", "dropbox" to "Dropbox", "zoom" to "Zoom",
        "stripe" to "Stripe", "link" to "Link", "shoppay" to "Shop Pay", "paypal" to "PayPal",
        // vc102: the PC link's pairing secret.
        "pc-link" to "PC link",
        // vc220 (build 29): the OpenCode session token.
        "opencode-link" to "OpenCode link"
    )

    fun slotLabel(slot: String): String = SLOT_LABELS[slot] ?: slot


}
