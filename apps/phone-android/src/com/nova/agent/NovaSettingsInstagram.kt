package com.nova.agent

import android.content.Intent
import android.widget.LinearLayout

/**
 * NovaSettingsInstagram — vc118-B (Track C6): the Instagram
 * connector's registration door. A STATE door in one small
 * file, in the AgentMail pattern's shape but NOT its kind:
 *
 *  - SLOT-LESS. Instagram's road on this phone is Nova driving
 *    the Instagram app itself (design §5.7, Track E §6.5) —
 *    there is no personal-account API (shut down 2024-12-04)
 *    and no credential exists to save, so this door holds NO
 *    vault slot and NO credential. The Professional-account
 *    API leg is not built in this build (it needs a Meta app
 *    + App Review — a creator-side, pre-ship action — and
 *    activates only where an account qualifies).
 *  - [doorState] is a TWO-STATE truth over live machinery —
 *    CONNECTED when the driving road is live (the app is
 *    installed AND Nova's accessibility service is on),
 *    NOT_CONNECTED otherwise. The tri-state collapses
 *    honestly: there is no KEY_SAVED for a credential that
 *    does not exist, so NovaConnectorDoor.doorState (the
 *    credential-shaped scaffold derivation) is NOT used here.
 *    The live read is fail-safe: any exception reads
 *    NOT_CONNECTED.
 *  - App presence resolves the way the driver resolves it
 *    (NovaInstagram's seam): the canonical package id
 *    com.instagram.android through the bridge's NOTFOUND
 *    presence check, falling back to a launcher-label match
 *    ("Instagram") through the installed-apps machinery.
 *
 * The limits in [page] are part of the shipped surface
 * (Track E §6.6): foreground only, visible only, no
 * analytics, a login wall is a stop.
 */
object NovaSettingsInstagram {

    const val APP_NAME = "Instagram"

    // ---------- the two-state truth (pure seam, fixture-pinned) ----------

    /** CONNECTED exactly when the driving road is live: the
     *  app installed AND accessibility on. Pure — the live
     *  wrapper passes the two facts. */
    fun doorState(appInstalled: Boolean, accessibilityOn: Boolean): String =
        if (appInstalled && accessibilityOn) "CONNECTED" else "NOT_CONNECTED"

    /** The honest status line for the two facts, pure. */
    fun statusLine(appInstalled: Boolean, accessibilityOn: Boolean): String = when {
        appInstalled && accessibilityOn -> "Connected — Nova drives Instagram in its own app"
        !appInstalled -> "Not connected — Instagram is not installed"
        else -> "Not connected — accessibility is off; the setup card turns it on"
    }

    // ---------- live state (fail-safe: any exception → NOT_CONNECTED) ----------

    private fun accessibilityOn(): Boolean = try {
        NovaAccessibilityService.isEnabled()
    } catch (e: Exception) {
        false
    }

    fun doorState(): String = try {
        doorState(NovaInstagram.appInstalled(), accessibilityOn())
    } catch (e: Exception) {
        "NOT_CONNECTED"
    }

    fun statusText(): String = try {
        statusLine(NovaInstagram.appInstalled(), accessibilityOn())
    } catch (e: Exception) {
        "Not connected — Instagram is not installed"
    }

    fun isConnected(): Boolean = doorState() == "CONNECTED"

    // ---------- actions (the tree's existing idioms) ----------

    /** Open Android's accessibility settings — the
     *  NovaScreens/NovaSettings intent idiom
     *  (Settings.ACTION_ACCESSIBILITY_SETTINGS, the same
     *  action NovaBridge.openSettingsScreen("accessibility")
     *  fires). */
    fun openAccessibilitySettings(act: NovaMainActivity) {
        try {
            act.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {
            NovaChat.surfaceNote("Could not open accessibility settings: ${e.message}")
        }
    }

    /** Open Instagram itself, through the bridge (resolved
     *  package when known, the spoken name otherwise — the
     *  bridge's own label resolution is the fallback). */
    fun openApp(act: NovaMainActivity) {
        try {
            val b = NovaBridgeHost.bridge
            val pkg = if (b != null) NovaInstagram.resolvedPackage(b) else null
            val r = b?.openApp(pkg ?: APP_NAME) ?: ""
            if (!r.startsWith("OK")) {
                NovaChat.surfaceNote("Instagram could not be opened from here — open it from your app drawer.")
            }
        } catch (e: Exception) {
            NovaChat.surfaceNote("Instagram could not be opened from here — open it from your app drawer.")
        }
    }

    /** Fire the generic connector setup card for this door
     *  (the platform's NovaConnectorCard, by connector id;
     *  the card renders this door's standing state from
     *  [CARD_SPEC] through the platform's spec table). */
    fun postSetupCard() {
        NovaConnectorCard.postCard("instagram")
    }

    /** The card spec (the platform's top-level CardSpec,
     *  NovaConnectorCard.kt): the generic card reads this
     *  door's state through these lambdas — no fields, nothing
     *  is pasted on this road. Connect drives the one missing
     *  piece: already live → the card settles connected; the
     *  app missing → the honest failure line; accessibility
     *  off → it opens Accessibility settings and the card
     *  stays actionable with the plain reason, so a second
     *  Connect tap verifies the road live once he is back. */
    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = "instagram",
        title = "Instagram",
        subtitle = "Nova drives Instagram in its own app — no API key, no password, nothing to paste",
        steps = listOf(
            "Install/open Instagram and sign in yourself — Nova never types passwords",
            "Turn on Nova's accessibility service",
            "Nova verifies the road live"
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { act, _ ->
            when {
                doorState() == "CONNECTED" -> NovaConnectorCard.markConnected()
                !NovaInstagram.appInstalled() ->
                    NovaConnectorCard.markFailed("Instagram is not installed — install it, sign in yourself there, then tap Connect again.")
                !accessibilityOn() -> {
                    openAccessibilitySettings(act)
                    NovaConnectorCard.markFailed("accessibility is off — I opened Accessibility settings; turn Nova on there, come back and tap Connect again, and I'll verify the road live.")
                }
                else -> NovaConnectorCard.markConnected()
            }
        }
    )

    // ---------- the page (Connectors detail dispatch renders this) ----------

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val installed = try {
            NovaInstagram.appInstalled()
        } catch (e: Exception) {
            false
        }
        val acc = accessibilityOn()
        NovaScreens.section(act, inner, "Status")
        NovaScreens.bodyText(act, inner, statusText())
        NovaScreens.section(act, inner, "How this road works")
        NovaScreens.mutedText(
            act, inner,
            "There is no Instagram API for a personal account — Meta shut the last one down in December 2024, and the APIs that remain serve Professional accounts only, behind a Meta app review this build does not hold. So Nova connects the way that actually works on this phone: she drives the Instagram app itself, with her accessibility hands — she opens it, reads what is on screen, and taps and types there, exactly as she already drives Messenger. There is no key and nothing to paste: the connection is the app, signed in, plus her hands turned on. The separate API leg for Professional accounts is not built in this build; it activates only where an account qualifies, behind approvals this build does not hold."
        )
        NovaScreens.section(act, inner, "The limits, plainly")
        NovaScreens.mutedText(
            act, inner,
            "Foreground only: every read and post happens with Instagram open on screen — there are no background reads and no sync. Visible only: Nova sees what a screen shows — paged, ranked and cut off by the app itself — so there are no complete exports, no full history and no analytics; the numbers on your profile are read as shown, nothing more. If Instagram is signed out or asks for an identity check, that is a stop: sign in yourself (Nova never types passwords or codes), then she picks up from there. She works at a human pace, one thing at a time — no bulk liking, following or commenting. Creating a post is the fragile leg: the create flow changes between app versions, and a step she cannot confirm stops the post with a named failure rather than a guess."
        )
        NovaScreens.section(act, inner, "Set up")
        if (!acc) {
            NovaScreens.secondaryButton(act, inner, "Open accessibility settings") {
                openAccessibilitySettings(act)
            }
        }
        if (installed) {
            NovaScreens.secondaryButton(act, inner, "Open Instagram") {
                openApp(act)
            }
        }
        NovaScreens.secondaryButton(act, inner, "Set up in chat") {
            postSetupCard()
            act.show("chat")
        }
    }
}
