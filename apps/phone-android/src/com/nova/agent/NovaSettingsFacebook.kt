package com.nova.agent

import android.content.Intent
import android.widget.LinearLayout

/**
 * NovaSettingsFacebook — vc118-B (Track C6): the Facebook
 * connector's registration door. A STATE door in one small
 * file, in the AgentMail pattern's shape but NOT its kind:
 *
 *  - SLOT-LESS. This build ships the DRIVING road only
 *    (design §5.7, Track E §6.5): Nova works Facebook by
 *    driving the Facebook app itself. There is no credential
 *    to save for that road, so this door holds NO vault slot
 *    and NO credential. The API leg — Pages the user admins,
 *    through a Meta app + App Review — is NOT built here: it
 *    is a creator-side, pre-ship action, and it activates
 *    only where an account qualifies, behind approvals this
 *    build does not hold. The door and the doc state that
 *    plainly.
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
 *    (NovaFacebook's seam): the canonical package id
 *    com.facebook.katana through the bridge's NOTFOUND
 *    presence check, falling back to a launcher-label match
 *    ("Facebook") through the installed-apps machinery.
 *
 * The limits in [page] are part of the shipped surface
 * (Track E §6.6): foreground only, visible only (the feed is
 * a sample of what the app chose to show), no analytics, a
 * login wall is a stop.
 */
object NovaSettingsFacebook {

    const val APP_NAME = "Facebook"

    // ---------- the two-state truth (pure seam, fixture-pinned) ----------

    /** CONNECTED exactly when the driving road is live: the
     *  app installed AND accessibility on. Pure — the live
     *  wrapper passes the two facts. */
    fun doorState(appInstalled: Boolean, accessibilityOn: Boolean): String =
        if (appInstalled && accessibilityOn) "CONNECTED" else "NOT_CONNECTED"

    /** The honest status line for the two facts, pure. */
    fun statusLine(appInstalled: Boolean, accessibilityOn: Boolean): String = when {
        appInstalled && accessibilityOn -> "Connected — Nova drives Facebook in its own app"
        !appInstalled -> "Not connected — Facebook is not installed"
        else -> "Not connected — accessibility is off; the setup card turns it on"
    }

    // ---------- live state (fail-safe: any exception → NOT_CONNECTED) ----------

    private fun accessibilityOn(): Boolean = try {
        NovaAccessibilityService.isEnabled()
    } catch (e: Exception) {
        false
    }

    fun doorState(): String = try {
        doorState(NovaFacebook.appInstalled(), accessibilityOn())
    } catch (e: Exception) {
        "NOT_CONNECTED"
    }

    fun statusText(): String = try {
        statusLine(NovaFacebook.appInstalled(), accessibilityOn())
    } catch (e: Exception) {
        "Not connected — Facebook is not installed"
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

    /** Open Facebook itself, through the bridge (resolved
     *  package when known, the spoken name otherwise — the
     *  bridge's own label resolution is the fallback). */
    fun openApp(act: NovaMainActivity) {
        try {
            val b = NovaBridgeHost.bridge
            val pkg = if (b != null) NovaFacebook.resolvedPackage(b) else null
            val r = b?.openApp(pkg ?: APP_NAME) ?: ""
            if (!r.startsWith("OK")) {
                NovaChat.surfaceNote("Facebook could not be opened from here — open it from your app drawer.")
            }
        } catch (e: Exception) {
            NovaChat.surfaceNote("Facebook could not be opened from here — open it from your app drawer.")
        }
    }

    /** Fire the generic connector setup card for this door
     *  (the platform's NovaConnectorCard, by connector id;
     *  the card renders this door's standing state from
     *  [CARD_SPEC] through the platform's spec table). */
    fun postSetupCard() {
        NovaConnectorCard.postCard("facebook")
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
        connectorId = "facebook",
        title = "Facebook",
        subtitle = "Nova drives Facebook in its own app — no API key, no password, nothing to paste",
        steps = listOf(
            "Install/open Facebook and sign in yourself — Nova never types passwords",
            "Turn on Nova's accessibility service",
            "Nova verifies the road live"
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { act, _ ->
            when {
                doorState() == "CONNECTED" -> NovaConnectorCard.markConnected()
                !NovaFacebook.appInstalled() ->
                    NovaConnectorCard.markFailed("Facebook is not installed — install it, sign in yourself there, then tap Connect again.")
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
            NovaFacebook.appInstalled()
        } catch (e: Exception) {
            false
        }
        val acc = accessibilityOn()
        NovaScreens.section(act, inner, "Status")
        NovaScreens.bodyText(act, inner, statusText())
        NovaScreens.section(act, inner, "How this road works")
        NovaScreens.mutedText(
            act, inner,
            "Facebook's API publishes to Pages only — posting to a personal profile through an API was removed in 2018 and does not exist — and even the Page road needs a Meta app that has passed App Review, a creator-side step this build does not hold. So this build ships the road that covers your actual Facebook: Nova drives the Facebook app itself, with her accessibility hands — she opens it, reads what is on screen, and taps and types there, exactly as she already drives Messenger. There is no key and nothing to paste: the connection is the app, signed in, plus her hands turned on. The API leg for Pages you admin is not built in this build; it activates only where an account qualifies, behind approvals this build does not hold, and this door will say so until it does."
        )
        NovaScreens.section(act, inner, "The limits, plainly")
        NovaScreens.mutedText(
            act, inner,
            "Foreground only: every read and post happens with Facebook open on screen — there are no background reads and no sync. Visible only: Nova sees what a screen shows — paged, ranked and cut off by the app itself. The feed she reads is a sample of what the app chose to show, never your whole feed, and there are no complete exports and no analytics. If Facebook is signed out or asks for an identity check, that is a stop: sign in yourself (Nova never types passwords or codes), then she picks up from there. She works at a human pace, one thing at a time — no bulk posting, liking or commenting. Reactions are Like only: the other reactions need a long-press this road does not claim."
        )
        NovaScreens.section(act, inner, "Set up")
        if (!acc) {
            NovaScreens.secondaryButton(act, inner, "Open accessibility settings") {
                openAccessibilitySettings(act)
            }
        }
        if (installed) {
            NovaScreens.secondaryButton(act, inner, "Open Facebook") {
                openApp(act)
            }
        }
        NovaScreens.secondaryButton(act, inner, "Set up in chat") {
            postSetupCard()
            act.show("chat")
        }
    }
}
