package com.nova.agent

import android.content.Intent
import android.widget.LinearLayout

/**
 * NovaSettingsTikTok — vc206 (Section C): the TikTok
 * connector's registration door. A STATE door in one small
 * file, in the AgentMail pattern's shape but NOT its kind —
 * the Instagram door's form (NovaSettingsInstagram), for the
 * same reason:
 *
 *  - SLOT-LESS. TikTok's road on this phone is Nova driving
 *    the TikTok app itself — there is no honest owner-token
 *    API road for a personal account (TikTok's developer
 *    API serves registered third-party apps acting for
 *    their own users through a confidential-client flow,
 *    not a token its owner can hand his own assistant), so
 *    this door holds NO vault slot and NO credential, and
 *    no API door is faked for it.
 *  - No TikTok driver is shipped. App presence and the
 *    accessibility toggle do not count as a connection.
 *  - App presence resolves through the bridge's NOTFOUND
 *    presence check on the canonical package id
 *    (com.zhiliaoapp.musically; the regional build
 *    com.ss.android.ugc.trill is accepted too).
 */
object NovaSettingsTikTok {

    const val APP_NAME = "TikTok"
    const val PACKAGE = "com.zhiliaoapp.musically"
    const val PACKAGE_ALT = "com.ss.android.ugc.trill"

    // ---------- the two-state truth (pure seam, fixture-pinned) ----------

    @Suppress("UNUSED_PARAMETER")
    fun doorState(appInstalled: Boolean, accessibilityOn: Boolean): String = "NOT_CONNECTED"

    @Suppress("UNUSED_PARAMETER")
    fun statusLine(appInstalled: Boolean, accessibilityOn: Boolean): String = when {
        !appInstalled -> "Not connected — TikTok is not installed"
        else -> "Not connected — this build has no TikTok driver; app installation and accessibility alone do not connect it"
    }

    // ---------- live state (fail-safe: any exception → NOT_CONNECTED) ----------

    private fun accessibilityOn(): Boolean = try {
        NovaAccessibilityService.isEnabled()
    } catch (e: Exception) {
        false
    }

    fun appInstalled(): Boolean = try {
        val b = NovaBridgeHost.bridge ?: return false
        !(b.appInstalled(PACKAGE) ?: "").startsWith("NOTFOUND") ||
            !(b.appInstalled(PACKAGE_ALT) ?: "").startsWith("NOTFOUND")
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
        "Not connected — TikTok is not installed"
    }

    fun isConnected(): Boolean = doorState() == "CONNECTED"

    // ---------- the page ----------

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "TikTok has no connected driver in this build. Installing TikTok or enabling accessibility does not give Nova a working TikTok action route; this page will stay Not connected until one is implemented."
        )
        NovaScreens.section(act, inner, "Status")
        NovaScreens.bodyText(act, inner, statusText())
        if (!appInstalled()) {
            NovaScreens.secondaryButton(act, inner, "Open TikTok in the store") {
                try {
                    act.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$PACKAGE")))
                } catch (e: Exception) {
                    NovaChat.surfaceNote("The store would not open just now.")
                }
            }
        }
    }

    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = "tiktok",
        title = "TikTok",
        subtitle = "No TikTok driver is available in this build",
        steps = listOf(
            "TikTok installed on this phone",
            "A TikTok driver is not shipped",
            "No connection is available"
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { _, _ ->
            if (isConnected()) NovaConnectorCard.markConnected("TikTok — driven in its app")
            else NovaConnectorCard.markFailed(statusText())
        }
    )
}
