package com.nova.agent

import android.content.Intent
import android.widget.LinearLayout

/**
 * NovaSettingsMessenger — vc118-B (Track C6): the Messenger
 * connector's registration door. REGISTRATION ONLY — the
 * machinery already ships (NovaMessenger, vc86: conversations,
 * thread reads, the notification-record unread leg, and
 * gate-first sends verified on screen, all driven through
 * NovaAccessibilityService + the existing NovaBridge methods).
 * This door is that shipped tool's front: its state, its
 * explanation, its setup buttons. No new tool is built here
 * (the name `messenger_api` stays reserved, unused), and no
 * machinery is duplicated.
 *
 *  - SLOT-LESS. There is no personal-Messenger API at all —
 *    the Messenger Platform is Page/business messaging behind
 *    a developer-run webhook server Nova does not have — and
 *    the driving road needs no credential, so this door holds
 *    NO vault slot and NO credential.
 *  - [doorState] is a TWO-STATE truth over live machinery —
 *    CONNECTED when the driving road is live (Messenger is
 *    installed AND Nova's accessibility service is on),
 *    NOT_CONNECTED otherwise. The tri-state collapses
 *    honestly: there is no KEY_SAVED for a credential that
 *    does not exist, so NovaConnectorDoor.doorState (the
 *    credential-shaped scaffold derivation) is NOT used here.
 *    The live read is fail-safe: any exception reads
 *    NOT_CONNECTED. App presence is the shipped pre-flight's
 *    own check: the bridge's appInstalled NOTFOUND test on
 *    NovaMessenger's shipped package constant,
 *    com.facebook.orca.
 *
 * The limits in [page] are part of the shipped surface
 * (Track E §6.6): foreground only, visible only, no
 * analytics, a login wall is a stop.
 */
object NovaSettingsMessenger {

    const val APP_NAME = "Messenger"

    // ---------- the two-state truth (pure seam, fixture-pinned) ----------

    /** CONNECTED exactly when the driving road is live: the
     *  app installed AND accessibility on. Pure — the live
     *  wrapper passes the two facts. */
    fun doorState(appInstalled: Boolean, accessibilityOn: Boolean): String =
        if (appInstalled && accessibilityOn) "CONNECTED" else "NOT_CONNECTED"

    /** The honest status line for the two facts, pure. */
    fun statusLine(appInstalled: Boolean, accessibilityOn: Boolean): String = when {
        appInstalled && accessibilityOn -> "Connected — Nova drives Messenger in its own app"
        !appInstalled -> "Not connected — Messenger is not installed"
        else -> "Not connected — accessibility is off; the setup card turns it on"
    }

    // ---------- live state (fail-safe: any exception → NOT_CONNECTED) ----------

    private fun accessibilityOn(): Boolean = try {
        NovaAccessibilityService.isEnabled()
    } catch (e: Exception) {
        false
    }

    /** Messenger's presence, through the shipped pre-flight's
     *  own idiom: the bridge's appInstalled NOTFOUND check on
     *  the shipped package constant. Fail-safe false. */
    fun appInstalled(): Boolean = try {
        val b = NovaBridgeHost.bridge ?: return false
        !(b.appInstalled(NovaMessenger.MESSENGER_PACKAGE) ?: "").startsWith("NOTFOUND")
    } catch (e: Exception) {
        false
    }

    fun doorState(): String = try {
        doorState(appInstalled(), accessibilityOn())
    } catch (e: Exception) {
        "NOT_CONNECTED"
    }

    fun statusText(): String = try {
        statusLine(appInstalled(), accessibilityOn())
    } catch (e: Exception) {
        "Not connected — Messenger is not installed"
    }

    fun isConnected(): Boolean = doorState() == "CONNECTED"

    /** The shipped machinery's working state, in one line for
     *  the page: bridge up or not, beside the door's own two
     *  facts — the front reads the machinery, never a stored
     *  claim about it. */
    fun machineryLine(): String {
        val bridgeUp = try {
            NovaBridgeHost.bridge != null
        } catch (e: Exception) {
            false
        }
        return if (bridgeUp) {
            "The Messenger tool is live on this phone: its conversations, thread and send legs ride the accessibility service above; its unread leg reads the phone's captured notification record (which proves a notification arrived — not that a message is unread inside Messenger)."
        } else {
            "The Messenger tool is built in, but the phone bridge is not up right now — its legs report that honestly until Nova is fully open."
        }
    }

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

    /** Open Messenger itself, through the bridge, by its
     *  shipped package constant. */
    fun openApp(act: NovaMainActivity) {
        try {
            val r = NovaBridgeHost.bridge?.openApp(NovaMessenger.MESSENGER_PACKAGE) ?: ""
            if (!r.startsWith("OK")) {
                NovaChat.surfaceNote("Messenger could not be opened from here — open it from your app drawer.")
            }
        } catch (e: Exception) {
            NovaChat.surfaceNote("Messenger could not be opened from here — open it from your app drawer.")
        }
    }

    /** Fire the generic connector setup card for this door
     *  (the platform's NovaConnectorCard, by connector id;
     *  the card renders this door's standing state from
     *  [CARD_SPEC] through the platform's spec table). */
    fun postSetupCard() {
        NovaConnectorCard.postCard("messenger")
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
        connectorId = "messenger",
        title = "Messenger",
        subtitle = "Nova drives Messenger in its own app — no API key, no password, nothing to paste",
        steps = listOf(
            "Install/open Messenger and sign in yourself — Nova never types passwords",
            "Turn on Nova's accessibility service",
            "Nova verifies the road live"
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { act, _ ->
            when {
                doorState() == "CONNECTED" -> NovaConnectorCard.markConnected()
                !appInstalled() ->
                    NovaConnectorCard.markFailed("Messenger is not installed — install it, sign in yourself there, then tap Connect again.")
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
        val installed = appInstalled()
        val acc = accessibilityOn()
        NovaScreens.section(act, inner, "Status")
        NovaScreens.bodyText(act, inner, statusText())
        NovaScreens.mutedText(act, inner, machineryLine())
        NovaScreens.section(act, inner, "How this road works")
        NovaScreens.mutedText(
            act, inner,
            "There is no API for a personal Messenger account — the Messenger Platform is businesses messaging customers through a Page, behind a server Nova does not have. The working road is the one already built into Nova: she drives the Messenger app itself with her accessibility hands. She reads your conversation list and threads from the screen, and a send asks first under your Calls & texts approval, then is claimed only when the sent message is seen on screen afterwards. There is no key and nothing to paste: the connection is the app, signed in, plus her hands turned on. This door is that tool's front — the tool itself already ships."
        )
        NovaScreens.section(act, inner, "The limits, plainly")
        NovaScreens.mutedText(
            act, inner,
            "Foreground only: reads and sends happen with Messenger open on screen — there are no background reads and no sync. Visible only: she reads what a screen shows, with a bounded number of scrolls for older messages — no complete history export and no analytics. The unread view is the phone's captured notification record, not a read of Messenger itself. If Messenger is signed out or asks for an identity check, that is a stop: sign in yourself (Nova never types passwords or codes), then she picks up from there. Sends happen one at a time, at a human pace."
        )
        NovaScreens.section(act, inner, "Set up")
        if (!acc) {
            NovaScreens.secondaryButton(act, inner, "Open accessibility settings") {
                openAccessibilitySettings(act)
            }
        }
        if (installed) {
            NovaScreens.secondaryButton(act, inner, "Open Messenger") {
                openApp(act)
            }
        }
        NovaScreens.secondaryButton(act, inner, "Set up in chat") {
            postSetupCard()
            act.show("chat")
        }
    }
}
