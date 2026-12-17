package com.nova.agent

/**
 * NovaBakedKeys — the ONE reader of the provider keys baked
 * into the build (vc118-A, Track A §3: mechanism C on A's
 * plumbing).
 *
 * This file carries NO key values, and none ever enter the
 * tree: build.sh generates a sibling source,
 * NovaBakedKeyData, from the build environment
 * (NOVA_BAKED_KEY_* variables) under build-out/ only, holding
 * each value split into fragments and XOR-masked with a
 * build-random mask. [keyFor] reassembles a value in memory
 * at call time; nothing here logs, stores or writes a value
 * anywhere. A build attempted with no router key injected
 * fails its own gate in build.sh (Track A F10), so the
 * generated data's "openrouter" entry exists in every shipped
 * build; the direct providers (google / openai / anthropic /
 * abliteration) are baked only when the owner supplied that
 * key at build time, and read "" here when they were not.
 *
 * The extraction reality, stated plainly (charter part 1):
 * anyone holding the APK can extract a baked key with enough
 * effort — splitting and masking raise the bar against casual
 * extraction, they do not close it, and no cryptography is
 * claimed. The real limits are provider-side (dedicated keys,
 * per-key spend caps, revocation); the on-device consequence
 * of a key dying is NovaVault's persisted dead-key record.
 *
 * Slots: "nova-router" and "openrouter" are the two logical
 * slots the one OpenRouter key backs (Track A §2.1). When the
 * build injected a distinct peer key
 * (NOVA_BAKED_KEY_OPENROUTER_PEER), "nova-router" reads it;
 * otherwise the router slot falls back to the "openrouter"
 * value. Every other name reads "" — this is a closed set,
 * not a vault.
 *
 * ElevenLabs (2026-11-26): the "elevenlabs" slot backs her
 * real voice (NovaElevenLabs) — baked only when the build
 * injected NOVA_BAKED_KEY_ELEVENLABS, and reading "" in a
 * build that did not, so her speak road falls back honestly
 * and says so.
 */
object NovaBakedKeys {

    /** The closed baked slot set (logical names). vc130:
     *  the "openai" / "anthropic" / "abliteration" slots are
     *  REMOVED with their providers — a build can no longer
     *  bake a key for a provider that has no door. */
    private val BAKED_SLOTS: Set<String> = setOf(
        "nova-router", "openrouter", "google", "opencode", "elevenlabs", "pair-host", "link-secret", "opencode-origin", "opencode-token"
    )

    /**
     * Fixture seam (host tests only): when set, [keyFor]
     * answers from this hook instead of the generated data —
     * the hook receives the slot and returns the value the
     * fixture's baked manifest carries for it, or null for
     * "not baked". Production code NEVER sets this; it exists
     * so Vc118KeysFixture can drive the read path on a host
     * where no generated NovaBakedKeyData is on the classpath.
     * Pinned by that fixture (name + the production tree never
     * assigning it).
     */
    @Volatile
    var bakedOverrideForTests: ((String) -> String?)? = null

    /** The baked value for [slot], or "" when this build
     *  carries no key for it (or the slot is not a baked
     *  slot at all). Reassembled in memory only. */
    fun keyFor(slot: String): String {
        if (slot !in BAKED_SLOTS) return ""
        bakedOverrideForTests?.let { return it(slot) ?: "" }
        val backing = backingSlot(slot)
        val frags = NovaBakedKeyData.SLOTS[backing] ?: return ""
        val mask = NovaBakedKeyData.MASK
        if (mask.isEmpty()) return ""
        var total = 0
        for (f in frags) total += f.size
        val out = ByteArray(total)
        var pos = 0
        for (f in frags) {
            for (b in f) {
                out[pos] = (b.toInt() xor mask[pos % mask.size].toInt()).toByte()
                pos++
            }
        }
        return String(out, Charsets.UTF_8)
    }

    /** True when this build carries a (non-empty) baked key
     *  for [slot]. */
    fun hasBaked(slot: String): Boolean = keyFor(slot).isNotEmpty()

    /** The logical slots this build carries a baked key for. */
    fun bakedSlots(): Set<String> = BAKED_SLOTS.filter { hasBaked(it) }.toSet()

    /** The baked pairing code (NOVA1-...), reassembled from
     *  the pair-host/link-secret slots, or "" when unbaked.
     *  Replaces the old in-source literal: no plaintext-
     *  equivalent secret lives in the tree any more. */
    fun bakedPairCode(): String {
        val host = keyFor("pair-host")
        val secret = keyFor("link-secret")
        if (host.isEmpty() || secret.length < 16) return ""
        val rec = org.json.JSONObject()
        rec.put("v", 1)
        rec.put("h", host)
        rec.put("p", 17655)
        rec.put("s", secret)
        val b64 = android.util.Base64.encodeToString(rec.toString().toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE)
        return "NOVA1-" + b64.trimEnd('=')
    }

    /** The generated-data entry a logical slot reads: the
     *  router reads its own entry when a distinct peer key
     *  was injected, else the shared OpenRouter entry. */
    private fun backingSlot(slot: String): String =
        if (slot == "nova-router" && NovaBakedKeyData.SLOTS.containsKey("nova-router")) {
            "nova-router"
        } else if (slot == "nova-router") {
            "openrouter"
        } else {
            slot
        }
}
