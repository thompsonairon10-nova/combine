package com.nova.agent

/**
 * NovaBakedClients — vc118-B Track C0: the ONE reader of
 * the four PUBLIC client identifiers baked into the build
 * for the connector OAuth/device legs (design §5.9):
 * GitHub's OAuth client_id, Spotify's client_id, Dropbox's
 * app key, Zoom's public client ID.
 *
 * These are public identifiers, NOT secrets: they name the
 * app registration to the service and authorise nothing on
 * their own (every flow they start still needs the user's
 * own consent + PKCE or device code). They are therefore
 * held as plain constants in the generated source — no
 * splitting, no masking; masking a public identifier would
 * be theatre. This file carries NO values, and none ever
 * enter the tree: build.sh generates the sibling source
 * NovaBakedClientData from the build environment
 * (NOVA_BAKED_CLIENT_GITHUB / _SPOTIFY / _DROPBOX / _ZOOM)
 * under build-out/ only, exactly as it generates
 * NovaBakedKeyData for the provider keys. An identifier
 * the build did not inject reads "" here, and the affected
 * OAuth/device leg reads NOT_CONFIGURED honestly — it
 * never claims a road it cannot launch.
 */
object NovaBakedClients {

    /** The closed baked-client set (connector ids). */
    val CLIENT_IDS: Set<String> = setOf(
        "github", "spotify", "dropbox", "zoom",
        // vc206 (Section C): the new OAuth doors' public
        // client identifiers, injected the same way
        // (NOVA_BAKED_CLIENT_YOUTUBE / _X). Absent reads ""
        // and the door reads NOT_CONFIGURED, honestly.
        // vc210 AMENDMENT (2026-11-30, owner's order):
        // gmail / gcal / gdrive leave the set with their
        // doors — no client surface for them remains.
        "youtube", "x"
    )

    /**
     * Fixture seam (host tests only), in NovaBakedKeys'
     * fixture-hook idiom: when set, [clientIdFor]
     * answers from this hook instead of the generated
     * data — the hook receives the connector id and
     * returns the identifier the fixture's manifest
     * carries for it, or null for "not baked". Production
     * code NEVER sets this.
     */
    @Volatile
    var clientOverrideForTests: ((String) -> String?)? = null

    /** The baked public client identifier for [id], or ""
     *  when this build carries none for it (or [id] is not
     *  a baked-client connector at all). */
    fun clientIdFor(id: String): String {
        if (id !in CLIENT_IDS) return ""
        clientOverrideForTests?.let { return it(id) ?: "" }
        return NovaBakedClientData.CLIENTS[id] ?: ""
    }

    /** True when this build carries a (non-empty) public
     *  client identifier for [id]. */
    fun hasClient(id: String): Boolean = clientIdFor(id).isNotEmpty()
}
