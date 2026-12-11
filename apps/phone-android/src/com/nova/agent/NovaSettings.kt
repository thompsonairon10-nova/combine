package com.nova.agent

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import java.io.File

/**
 * NovaSettings — the Settings shell (vc80 / v15.4.3, charter
 * item 11): an index of categories, each category on its own
 * page, Back returning to the index.
 *
 * Contract with NovaMainActivity.show():
 *  - route "settings" renders [index] (top title "Settings");
 *  - route "setpage" with arg = a category key renders [page]
 *    (top title [pageTitle]).
 * Both routes are ordinary pushed screens (never root screens):
 * the generic show()/goBack() stack in NovaMainActivity gives
 * Back-from-a-page -> the index and Back-from-the-index -> the
 * screen the door was tapped on, with no Settings-specific
 * stack code here. A page re-renders itself through the
 * [refresh] lambda its caller passes (in the activity that is
 * a re-show of the same route + key, which is stack-neutral).
 *
 * [inner] is the page column to render into: the activity
 * wraps screenBox in NovaScreens2.scrollBox and passes the
 * resulting column, exactly the NovaSettings2.renderMemories
 * (act, inner, refresh) idiom the Her Memory card already uses.
 *
 * Categories of record (charter item 11), in index order:
 * Permissions, Wallet, Secure credentials, Notifications,
 * Appearance, Providers API, Email. This file owns the
 * shell plus the Permissions and Notifications pages; the
 * other pages live in their own track objects and are called
 * by the exact names below:
 *  - NovaSettingsLook.appearancePage      (Appearance)
 *  - NovaSettingsWallet.walletPage        (Wallet)
 *  - NovaSettingsWallet.credentialsPage   (Secure credentials)
 *  - NovaSettingsEmail.emailPage          (Email)
 *  - NovaSettingsPicker.pickerPage        (Providers API —
 *    vc118-A: the baked-keys picker page replacing the removed
 *    API-keys page in the same "keys" real estate)
 *  - NovaSettingsVoices.voicesPage        (Voices — build 94:
 *    the ElevenLabs free shelf's own page, with a sample on
 *    every voice; the category joins the index after "keys"
 *    — it stood after "voice" till build 31 §TABS-OUT removed
 *    the Voice and Avatar category and its page whole)
 *  - NovaSettingsMemory.memoryPage        (Memory — vc90
 *    Change 5: the owner's hand controls over the one
 *    memories[] store — add / edit / delete / save — as
 *    Settings' own page; the category joins the index last)
 *
 * Look: the standard look of record only — NovaTheme tokens
 * and NovaScreens/NovaUi helpers, flat fills, no glass, no
 * gradients, no new drawables. The deleted ic_set_* icon set
 * is NOT restored: index rows try an existing line/step
 * drawable and fall back to a text glyph when it is absent
 * (NovaUi.lineIcon returns null, never crashes).
 */
object NovaSettings {

    /** One index category: route key, label, one-line sub,
     *  an existing drawable name (may be absent -> glyph), and
     *  the fallback text glyph. */
    data class Category(
        val key: String,
        val label: String,
        val sub: String,
        val iconName: String,
        val glyph: String
    )

    val CATEGORIES: List<Category> = listOf(
        Category("permissions", "Permissions", "What she asks before she acts", "ic_step_shield", "🛡"),
        Category("blockers", "Blockers", "See blocker events; they stay out of chat", "ic_step_shield", "▣"),
        Category("wallet", "Wallet", "Stripe, Link and Shop Pay", "ic_step_package", "▦"),
        Category("credentials", "Secure credentials", "Website usernames and passwords, stored encrypted", "ic_step_file", "🔑"),
        Category("notifications", "Notifications", "When she may post a notification", "ic_step_spark", "🔔"),
        Category("appearance", "Appearance", "Your icon and colour, theme, her picture size", "ic_step_eye", "◐"),
        Category("keys", "Providers API", "Keys are built in — the sections, the models, the local brain", "ic_step_terminal", "⚿"),
        // BUILD 31 §TABS-OUT (owner's 👍 on the preview,
        // 2026-12-02 20:49 EST): the "voice" category (Voice
        // and Avatar) is REMOVED — its Category entry stood
        // here, after "keys". Its page is
        // deleted whole with its file, and the setpage arm +
        // pageTitle branch below are out with it. Her voice
        // machinery is untouched (Bella the default,
        // ElevenLabs speaking, Whisper hearing all stand) —
        // only the settings door goes.
        // BUILD 94 (owner order 2026-11-28): the ElevenLabs
        // free shelf in its OWN page, the Voices tab — every
        // voice with a sample to hear first, a tap on the
        // voice switches her to it. It joins the index right
        // after "keys" (after "voice" till build 31); the
        // shelf leaves Voice and Avatar entire
        // (NovaSettingsVoices carries the page).
        Category("voices", "Voices", "Her ElevenLabs voices — hear one, pick one", "ic_line_mic", "🎙"),
        // BUILD 94 (owner, 2026-11-28): the Logs tab — his
        // journal, watchdog log and snapshot logs in their
        // own tab. It stands where Memory/Rollback stood;
        // those two rows are OUT of this list by his word
        // (the Cabinet loses nothing — its home and its
        // routes stand untouched), and the Email row is out
        // too: AgentMail's section lives on the Connectors
        // page now (NovaSettingsMore.connectorsPage).
        Category("logs", "Logs", "Her journal, watchdog log and snapshot logs", "ic_step_file", "▤"),
        // vc92 Lane H (P-17, 2026-11-19, owner "fix everything"): the remaining
        // categories of the owner's 2026-11-16 Settings spec join the index,
        // each with a REAL page in NovaSettingsMore (no dead category).
        Category("connectors", "Connectors", "Her connector catalogue and its doors", "ic_step_package", "⚭"),
        Category("devices", "Devices", "This phone, read live", "ic_step_terminal", "▣"),
        // vc102: the Connection page (NovaSettingsLink) — her
        // connection to the owner's computer over Tailscale.
        // Category count 21 -> 22 is a chartered pre-freeze
        // gate correction (the fixtures lane holds the pins).
        Category("link", "Connection", "Her connection to your computer, over Tailscale", "ic_step_terminal", "⇄"),
        Category("datacontrols", "Data controls", "Export your data; where each control lives", "ic_step_file", "⇩"),
        Category("report", "Report an issue", "Start an issue report in your mail app", "ic_step_mail", "✉"),
        Category("help", "Help & support", "How Nova works, in plain words", "ic_step_spark", "?"),
        // BUILD 31 §TABS-OUT (same order): the "legal"
        // category (Legal info) is REMOVED — its Category
        // entry stood here, after "help". Its page body in
        // NovaSettingsMore is out with it, and the setpage arm +
        // pageTitle branch below. Nothing routed through the
        // page (no first-run consent, no inbound link — grep
        // of record at the freeze); the legal document asset
        // itself is untouched.
        Category("account", "Your account", "The account signed in on this phone", "ic_step_file", "◉"),
        Category("homescreen", "Add to home screen", "Pin Nova's shortcut to your home screen", "ic_step_package", "⌂"),
        Category("applock", "App lock", "Ask for your PIN when Nova opens", "ic_step_shield", "⚿"),
        Category("logout", "Log out", "Sign this account out on this phone", "ic_step_clock", "⏻")
    )

    /** Spelling aliases that land on a category of record.
     *  Deliberately NOT here: the vc72 "keys" -> "credentials"
     *  alias — in vc80 those are two different categories
     *  (Secure credentials vs Providers API). */
    private val ALIASES: Map<String, String> = mapOf(
        "approvals" to "permissions",
        "secure" to "credentials",
        "provider" to "keys",
        "providers" to "keys",
        "api" to "keys",
        "apikeys" to "keys",
        "memories" to "memory",
        "restore" to "rollback",
        // BUILD 94: the old Logs & snapshots route lands on
        // the Logs tab it became.
        "archive" to "logs"
    )

    fun resolveKey(key: String): String = ALIASES[key.trim().lowercase()] ?: key.trim().lowercase()

    /** The top-bar title for a category page (the activity's
     *  setpage branch reads this; unknown keys read "Settings"). */
    fun pageTitle(key: String): String = when (resolveKey(key)) {
        "permissions" -> "Permissions"
        "blockers" -> "Blockers"
        "knowledge" -> "Knowledge"
        "wallet" -> "Wallet"
        "credentials" -> "Secure credentials"
        "notifications" -> "Notifications"
        "appearance" -> "Appearance"
        "keys" -> "Providers API"
        "email" -> "Email"
        "voices" -> "Voices"
        "memory" -> "Memory"
        "rollback" -> "Rollback"
        // THE CABINET BUILD: titles for the cabinet home (the
        // logo's door) and the Check-ins page — branches only,
        // no CATEGORIES entries, per the archive precedent.
        "cabinet" -> "Cabinet"
        "engineworkshop" -> "Engine Workshop"
        "checkins" -> "Check-ins"
        // BUILD 94: the Logs tab's title (the old "archive"
        // key resolves here through the alias above).
        "logs" -> "Logs"
        "connectors" -> "Connectors"
        "devices" -> "Devices"
        "link" -> "Connection"
        "datacontrols" -> "Data controls"
        "report" -> "Report an issue"
        "help" -> "Help & support"
        "account" -> "Your account"
        "homescreen" -> "Add to home screen"
        "applock" -> "App lock"
        "logout" -> "Log out"
        else -> "Settings"
    }

    // ---------- BUILD 94 dropdown sections ----------
    //
    // The Permissions page's long lists (owner, 2026-11-28:
    // "These needs to become a drop down") render as dropdown
    // sections: a header row — title, count, chevron — with
    // the list folded away until he taps. The open set is a
    // VIEW state only: it lives in this object, is never
    // written to the store, and [resetDropdownState] (called
    // from the Settings index) re-collapses everything each
    // time he comes into Settings, so a page always opens
    // collapsed; in-page refreshes keep the state he left.

    private var openDropdowns: Set<String> = emptySet()

    fun resetDropdownState() {
        openDropdowns = emptySet()
    }

    /** The toggle, pure: tapping a closed section opens it,
     *  tapping an open one closes it; other sections stand. */
    fun dropdownToggled(open: Set<String>, id: String): Set<String> =
        if (id in open) open - id else open + id

    /** The header line, pure: title, count, and the chevron
     *  pointing the way the tap will move it. */
    fun dropdownHeaderLine(title: String, count: Int, open: Boolean): String =
        "$title · $count ${if (open) "▾" else "▸"}"

    fun dropdownIsOpen(id: String): Boolean = id in openDropdowns

    /**
     * Render one dropdown section's card + header into
     * [inner]; returns the card to fill when the section is
     * open, or null when it stands collapsed (the caller then
     * renders none of the list — the rows inside keep their
     * existing content and behaviour, unchanged, when open).
     */
    private fun dropdownSection(
        act: NovaMainActivity, inner: LinearLayout,
        id: String, title: String, count: Int,
        refresh: () -> Unit
    ): LinearLayout? {
        val card = NovaScreens.v14Card(act, inner)
        val open = dropdownIsOpen(id)
        val head = LinearLayout(act)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val lt = NovaUi.text(act, dropdownHeaderLine(title, count, open), 15f, act.theme.text)
        head.addView(lt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.setOnClickListener {
            openDropdowns = dropdownToggled(openDropdowns, id)
            refresh()
        }
        card.addView(head)
        return if (open) card else null
    }

    // ---------- index ----------

    fun index(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        // BUILD 94: entering Settings fresh re-collapses the
        // Permissions dropdowns — they open collapsed every
        // time a page is entered from here.
        resetDropdownState()
        NovaScreens.mutedText(
            act, inner,
            "Every category has its own page. Tap one to open it — Back returns here."
        )
        // vc130 (the approved whole-Settings form): every
        // category is its OWN card — icon tile, label, sub,
        // its live state pill where the page's own state has
        // an honest reader, and the chevron. One card per
        // row replaces the single shared card with hairlines.
        for (cat in CATEGORIES) {
            indexRowCard(act, inner, cat.label, cat.sub, cat.iconName, cat.glyph, cat.key)
        }
    }

    /**
     * vc130: one index row as its own card — a 38dp icon
     * tile (panel ground, radius 10), label + sub, the
     * state pill for [key] when one honestly exists
     * ([indexPill]), and the chevron; the whole card is the
     * tap. Also the form of the archive row NovaMainActivity
     * appends (through [archiveIndexRow] below), so the
     * appended row and the categories wear one shape.
     */
    fun indexRowCard(
        act: NovaMainActivity, parent: LinearLayout,
        label: String, sub: String, iconName: String, glyph: String,
        key: String
    ) {
        // A3-18: the Log out row wears the danger ink the
        // owner's Settings spec of record names ("Log out in
        // red") — label and chevron; every other row keeps the
        // standard text/muted inks.
        val isLogout = key == "logout"
        val labelInk = if (isLogout) NovaTheme.danger() else act.theme.text
        val chevInk = if (isLogout) NovaTheme.danger() else act.theme.muted
        val card = NovaScreens.v14Card(act, parent)
        // v14Card pads 16 all round; the index card's own
        // padding is tighter (the approved form's ~13px).
        card.setPadding(
            NovaUi.dp(act, 13), NovaUi.dp(act, 12),
            NovaUi.dp(act, 13), NovaUi.dp(act, 12)
        )
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        // The icon tile: 38dp, radius 10, panel ground.
        val tile = LinearLayout(act)
        tile.orientation = LinearLayout.HORIZONTAL
        tile.gravity = Gravity.CENTER
        tile.background = NovaUi.flatPanel(act, 10)
        val icon = NovaUi.lineIcon(act, iconName, 20, act.theme.text)
        if (icon != null) {
            tile.addView(icon, LinearLayout.LayoutParams(NovaUi.dp(act, 20), NovaUi.dp(act, 20)))
        } else {
            tile.addView(NovaUi.text(act, glyph, 16f, act.theme.text))
        }
        val tileLp = LinearLayout.LayoutParams(NovaUi.dp(act, 38), NovaUi.dp(act, 38))
        tileLp.rightMargin = NovaUi.dp(act, 12)
        r.addView(tile, tileLp)
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        val t = NovaUi.text(act, label, 15f, labelInk)
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        texts.addView(t)
        if (sub.isNotEmpty()) {
            val s = NovaUi.text(act, sub, 12.5f, act.theme.muted)
            s.maxLines = 2
            s.ellipsize = android.text.TextUtils.TruncateAt.END
            texts.addView(s)
        }
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val pill = try {
            indexPill(act, key)
        } catch (e: Exception) {
            null
        }
        if (pill != null) {
            val pv = NovaScreens.pillView(act, pill.first, pill.second)
            val plp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            plp.rightMargin = NovaUi.dp(act, 8)
            r.addView(pv, plp)
        }
        val chev = NovaUi.lineIcon(act, "ic_line_chevron_right", 18, chevInk)
        if (chev != null) {
            r.addView(chev, LinearLayout.LayoutParams(NovaUi.dp(act, 18), NovaUi.dp(act, 18)))
        } else {
            r.addView(NovaUi.text(act, "›", 19f, chevInk))
        }
        card.addView(r)
        card.setOnClickListener { act.show("setpage", key) }
    }

    /** The archive (Logs & snapshots) row, appended by
     *  NovaMainActivity in the same card form as the
     *  categories (vc130 — it was a plain row beside the old
     *  shared card; the approved form has no plain rows). */
    fun archiveIndexRow(act: NovaMainActivity, parent: LinearLayout) {
        indexRowCard(
            act, parent,
            "Logs & snapshots",
            "Her error journal and saved snapshots — export or restore",
            "ic_step_file", "▤",
            "archive"
        )
    }

    /**
     * THE CABINET BUILD: the Check-ins door, appended in
     * NovaMainActivity's settings branch the same way the
     * archive door is — deliberately NOT a CATEGORIES entry,
     * so the category censuses stand untouched. The Check-ins
     * controls lived on the old memory page; when memory went
     * home to the cabinet they needed a door of their own,
     * because they are preferences, not records.
     */
    fun checkinsIndexRow(act: NovaMainActivity, parent: LinearLayout) {
        indexRowCard(
            act, parent,
            "Check-ins",
            "When she checks on you — on/off, how often, stand-down",
            "ic_step_clock", "◔",
            "checkins"
        )
    }

    /**
     * vc130: the index state pill for one category — text +
     * tone, or null when the row honestly carries none.
     * Every value is read from the page's OWN state holder
     * (the design's honest-source rule): a pill is never
     * computed from a second, divergent read, and rows
     * whose state has no cheap honest reader (Data
     * controls, Help & support, Legal info, Devices,
     * Report an issue, Your account, Add to home screen,
     * Log out — and Connectors on this base, whose
     * catalogue has no honest aggregate yet) carry no pill
     * at all rather than a decorative one.
     */
    fun indexPill(act: android.app.Activity, key: String): Pair<String, NovaScreens.PillTone>? = when (key) {
        "permissions" -> {
            var free = 0
            var ask = 0
            var never = 0
            for ((cap, _) in NovaGate.CAPS) {
                if (cap == "purchases") continue
                when (NovaGate.mode(cap)) {
                    "free" -> free++
                    "never" -> never++
                    else -> ask++
                }
            }
            val parts = mutableListOf<String>()
            if (free > 0) parts.add("$free FREE")
            if (ask > 0) parts.add("$ask ASK")
            if (never > 0) parts.add("$never NEVER")
            parts.add("1 LOCKED")
            parts.joinToString(" · ") to NovaScreens.PillTone.INFO
        }
        "blockers" -> {
            val count = NovaBlockerLog.entries().size
            "$count ON FILE" to if (count > 0) NovaScreens.PillTone.INFO else NovaScreens.PillTone.OFF
        }
        "wallet" -> {
            val n = NovaSettingsWallet.keySavedCount()
            "$n OF 4 KEYS SAVED" to if (n > 0) NovaScreens.PillTone.INFO else NovaScreens.PillTone.OFF
        }
        "credentials" -> {
            // A NON-mutating length read — the page's own
            // accessor backfills ids and saves, which an
            // index render must never do.
            val n = NovaStore.store().optJSONArray("logins")?.length() ?: 0
            if (n == 0) "EMPTY" to NovaScreens.PillTone.OFF
            else "$n SAVED" to NovaScreens.PillTone.ON
        }
        "notifications" -> {
            val on = NovaStore.settings().optBoolean("notifications", true)
            when {
                !on -> "OFF" to NovaScreens.PillTone.OFF
                notificationsBlocked(act) -> "BLOCKED BY ANDROID" to NovaScreens.PillTone.WARN
                else -> "ON" to NovaScreens.PillTone.ON
            }
        }
        "appearance" -> {
            val cur = NovaStore.settings().optString("theme", "dark")
            val word = when (cur) {
                "light", "white" -> "LIGHT"
                "system" -> "SYSTEM"
                else -> "DARK"
            }
            word to NovaScreens.PillTone.INFO
        }
        "keys" -> {
            NovaBrains.barLabels(act).second.uppercase() to NovaScreens.PillTone.ON
        }
        "email" -> when (NovaSettingsEmail.doorState()) {
            "CONNECTED" -> "CONNECTED" to NovaScreens.PillTone.ON
            "KEY_SAVED" -> "KEY SAVED" to NovaScreens.PillTone.INFO
            else -> "NOT CONNECTED" to NovaScreens.PillTone.OFF
        }
        // vc208 (audit fix 4): the "assistant" pill arm stood
        // here — indexPill is only ever called for CATEGORIES
        // keys and "assistant" is not one (the category was
        // removed in vc206), so the arm was unreachable. Out.
        // The B4 seams it read (assistantState and family)
        // stand — they serve the Notifications door.
        "voice" -> {
            val name = NovaStore.settings().optString("voiceName", "")
            if (name.isNotEmpty()) name.uppercase() to NovaScreens.PillTone.INFO
            else "PHONE DEFAULT" to NovaScreens.PillTone.OFF
        }
        "memory" -> {
            val n = NovaStore.store().optJSONArray("memories")?.length() ?: 0
            if (n == 0) "EMPTY" to NovaScreens.PillTone.OFF
            else "$n SAVED" to NovaScreens.PillTone.ON
        }
        "rollback" -> {
            // The count rides the snapshots machinery's OWN
            // listing (NovaStore.snapshots — the Rollback
            // page's reader), never a second enumeration.
            val n = NovaStore.snapshots(act).size
            "$n SAVES" to NovaScreens.PillTone.INFO
        }
        "link" -> when {
            NovaLink.isConnected() -> "CONNECTED" to NovaScreens.PillTone.ON
            NovaLink.paired() -> "PAIRED" to NovaScreens.PillTone.INFO
            else -> "NOT PAIRED" to NovaScreens.PillTone.OFF
        }
        "applock" -> {
            val on = NovaAppLock.enabled(act.filesDir, NovaAccounts.sessionId())
            if (on) "ON" to NovaScreens.PillTone.ON else "OFF" to NovaScreens.PillTone.OFF
        }
        "archive" -> {
            val n = NovaStore.snapshots(act).size
            "$n SAVES" to NovaScreens.PillTone.INFO
        }
        else -> null
    }

    /**
     * Whether Android itself blocks Nova's notifications
     * right now — the Notifications page's own read, factored
     * out so the page and the index pill can never disagree.
     * vc107 (target 28): at target <= 32 the POST_NOTIFICATIONS
     * runtime regime does not apply — the honest read is the
     * platform's own notification state.
     */
    fun notificationsBlocked(act: android.app.Activity): Boolean {
        val granted = if (act.applicationInfo.targetSdkVersion <= 32) {
            try {
                (act.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).areNotificationsEnabled()
            } catch (e: Exception) {
                false
            }
        } else if (Build.VERSION.SDK_INT < 33) {
            true
        } else {
            try {
                act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } catch (e: Exception) {
                false
            }
        }
        return !granted
    }

    // ---------- dispatcher ----------

    fun page(act: NovaMainActivity, inner: LinearLayout, key: String, refresh: () -> Unit) {
        when (resolveKey(key)) {
            "permissions" -> permissionsPage(act, inner, refresh)
            "blockers" -> blockersPage(act, inner, refresh)
            "notifications" -> notificationsPage(act, inner, refresh)
            "appearance" -> NovaSettingsLook.appearancePage(act, inner, refresh)
            "wallet" -> NovaSettingsWallet.walletPage(act, inner, refresh)
            "credentials" -> NovaSettingsWallet.credentialsPage(act, inner, refresh)
            // BUILD 94: AgentMail's section moved to the
            // Connectors page — the old Email route lands on
            // its new home, never on a dead page.
            "email" -> NovaSettingsMore.connectorsPage(act, inner, refresh)
            "keys" -> NovaSettingsPicker.pickerPage(act, inner, refresh)
            "voices" -> NovaSettingsVoices.voicesPage(act, inner, refresh)
            // THE CABINET BUILD (owner, 2026-11-24: everything
            // in one place): the cabinet home is the ONE records
            // surface, behind her logo. The "memory" and
            // "rollback" routes open THAT home at the matching
            // section — there is no second memory home and no
            // separate rollback surface any more. (The Check-ins
            // controls that shared the old memory page are
            // preferences, not records: they stand on their own
            // page, the "checkins" route below.)
            "cabinet" -> NovaCabinetPage.cabinetPage(act, inner, "", refresh)
            "engineworkshop" -> NovaEngineWorkshopPage.page(act, inner, refresh)
            "memory" -> NovaCabinetPage.cabinetPage(act, inner, "memory", refresh)
            "knowledge" -> NovaCabinetPage.cabinetPage(act, inner, "knowledge", refresh)
            "rollback" -> NovaCabinetPage.cabinetPage(act, inner, "rollback", refresh)
            "checkins" -> NovaSettingsMemory.checkinsPage(act, inner, refresh)
            // BUILD 94: the Logs tab — the journal and the
            // snapshot logs (NovaScreens.archivePage's body,
            // unchanged) plus the watchdog log section, in
            // one tab of their own. The old "archive" key
            // resolves here through the alias.
            "logs" -> logsPage(act, inner, refresh)
            "connectors" -> NovaSettingsMore.connectorsPage(act, inner, refresh)
            "devices" -> NovaSettingsMore.devicesPage(act, inner, refresh)
            "link" -> NovaSettingsLink.linkPage(act, inner, refresh)
            "datacontrols" -> NovaSettingsMore.dataControlsPage(act, inner, refresh)
            "report" -> NovaSettingsMore.reportPage(act, inner, refresh)
            "help" -> NovaSettingsMore.helpPage(act, inner, refresh)
            "account" -> NovaSettingsMore.accountPage(act, inner, refresh)
            "homescreen" -> NovaSettingsMore.homeScreenPage(act, inner, refresh)
            "applock" -> NovaSettingsMore.appLockPage(act, inner, refresh)
            "logout" -> NovaSettingsMore.logoutPage(act, inner, refresh)
            else -> {
                NovaScreens.bodyText(act, inner, "That settings page is not here.")
                NovaScreens.secondaryButton(act, inner, "Back to Settings") {
                    // A3-29: the back verb, not a forward
                    // navigation — show("settings") would push
                    // this dead page onto the stack, and Back
                    // from the index would land on it again.
                    act.goBack()
                }
            }
        }
    }

    /** Dedicated, log-only home for blocker events. Entries
     *  remain newest first and can be deleted without changing
     *  the blocker mechanics or the underlying outcome. */
    fun blockersPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(
            act, inner,
            "Blocker events are recorded here and never narrated in chat. Deleting an entry removes only its log record."
        )
        val entries = try { NovaBlockerLog.entries() } catch (e: Exception) { emptyList() }
        if (entries.isEmpty()) {
            NovaScreens.mutedText(act, inner, "No blocker events are on file.")
            return
        }
        NovaScreens.mutedText(act, inner, "${entries.size} on file — newest first.")
        for (index in entries.indices.reversed()) {
            val entry = entries[index]
            val card = NovaScreens.v14Card(act, inner)
            NovaScreens.bodyText(act, card, entry.line.ifBlank { entry.detail.ifBlank { entry.action } }, 13.5f)
            NovaScreens.mutedText(act, card, "${NovaArchive.stampLine(entry.ts)} · ${entry.blockerName} · ${entry.road}")
            NovaScreens.secondaryButton(act, card, "Delete") {
                NovaBlockerLog.deleteAt(index)
                refresh()
            }
        }
    }

    // ---------- Logs tab (BUILD 94) ----------

    /** The record families listed by the Logs index, in page order. */
    val LOGS_SECTIONS: List<String> = listOf(
        "error-journal", "activity", "actions", "watchdog", "blockers",
        "agent-permissions", "law-changes", "audit", "memory-index",
        "knowledge-index", "vault-files", "snapshots"
    )

    /**
     * The Logs page is the directory for retained records.
     * It reads each log from its existing store, groups the
     * families by section, and shows newest entries first.
     * archivePage keeps its existing error-journal export,
     * snapshot details, restore and export controls. The
     * Blockers page remains as a focused view of that same
     * blocker log; this index adds it without duplicating its
     * storage. No log data is moved or merged.
     */
    fun logsPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(
            act, inner,
            "One index for her records. Each section reads its own log in place; the newest entries appear first, and saved snapshots keep their own details, restore and export actions."
        )
        NovaScreens.archivePage(act, inner, refresh)

        val root = try { NovaStore.store() } catch (e: Exception) { null }
        val activity = try {
            val arr = NovaJournal.entries()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } catch (e: Exception) { emptyList() }
        renderJsonLogSection(act, inner, "Activity journal", activity) { e ->
            listOf(e.optString("text"), e.optString("kind"), e.optString("stage"))
                .filter { it.isNotBlank() }.distinct().joinToString(" · ")
        }
        val actions = try {
            val arr = NovaJournal.actions()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } catch (e: Exception) { emptyList() }
        renderJsonLogSection(act, inner, "Action history", actions) { e ->
            listOf(e.optString("text"), e.optString("status"))
                .filter { it.isNotBlank() }.joinToString(" · ")
        }

        NovaScreens.section(act, inner, "Watchdog log")
        val entries = try {
            NovaWatchdogLog.entries()
        } catch (e: Exception) {
            emptyList()
        }
        if (entries.isEmpty()) {
            NovaScreens.mutedText(act, inner, "Nothing in the watchdog log yet.")
        } else {
            NovaScreens.mutedText(act, inner, "${entries.size} on file — newest first. Deleting removes only the record.")
            for ((index, e) in entries.withIndex().reversed()) {
                NovaScreens.bodyText(act, inner, e.line, 13.5f)
                NovaScreens.mutedText(act, inner, "${NovaArchive.stampLine(e.ts)} · ${e.kind}")
                NovaScreens.secondaryButton(act, inner, "Delete") {
                    NovaWatchdogLog.deleteAt(index)
                    refresh()
                }
            }
        }

        NovaScreens.section(act, inner, "Blocker log")
        val blockers = try { NovaBlockerLog.entries() } catch (e: Exception) { emptyList() }
        if (blockers.isEmpty()) {
            NovaScreens.mutedText(act, inner, "No blocker events are on file.")
        } else {
            NovaScreens.mutedText(act, inner, "${blockers.size} on file — newest first.")
            for ((index, e) in blockers.withIndex().reversed()) {
                NovaScreens.bodyText(act, inner, e.line.ifBlank { e.detail.ifBlank { e.action } }, 13.5f)
                NovaScreens.mutedText(act, inner, "${NovaArchive.stampLine(e.ts)} · ${e.blockerName} · ${e.road}")
                NovaScreens.secondaryButton(act, inner, "Delete") {
                    NovaBlockerLog.deleteAt(index)
                    refresh()
                }
            }
            NovaScreens.secondaryButton(act, inner, "Open Blockers") { act.show("setpage", "blockers") }
        }

        val agentPerms = try {
            root?.let { NovaAgentPerms.logEntries(it) } ?: emptyList()
        } catch (e: Exception) { emptyList() }
        renderJsonLogSection(act, inner, "Agent permissions", agentPerms) { e ->
            NovaAgentPerms.logLine(e)
        }

        val lawChanges = try {
            root?.let { NovaLawsRegistry.logEntries(it) } ?: emptyList()
        } catch (e: Exception) { emptyList() }
        renderJsonLogSection(act, inner, "Law changes", lawChanges) { e ->
            listOf(e.optString("action"), e.optString("lawId"), e.optString("by"))
                .filter { it.isNotBlank() }.joinToString(" · ")
        }

        val storeDir = NovaStore.currentFile()?.parentFile
        NovaScreens.section(act, inner, "Audit segments")
        val auditFiles = try {
            storeDir?.let { NovaArchive.auditDir(it).listFiles { f -> f.isFile && f.name.matches(Regex("audit-\\d{4}\\.jsonl")) } }
                ?.sortedByDescending { it.name }
                ?: emptyList()
        } catch (e: Exception) { emptyList() }
        if (auditFiles.isEmpty()) {
            NovaScreens.mutedText(act, inner, "No audit segments are on file.")
        } else {
            NovaScreens.mutedText(act, inner, "${auditFiles.size} retained segments — newest first.")
            for (file in auditFiles) {
                NovaScreens.bodyText(act, inner, file.name, 13.5f)
                NovaScreens.mutedText(act, inner, "${NovaArchive.stampLine(file.lastModified())} · ${NovaArchive.sizeLine(file.length())}")
            }
        }

        NovaScreens.section(act, inner, "Memory index")
        val cabinetIndex = try {
            if (storeDir != null) NovaCabinetHome.buildIndex(storeDir, root ?: NovaStore.store()) else null
        } catch (e: Exception) { null }
        val cabinetNodes = cabinetIndex?.let { NovaCabinetHome.nodesOf(it) } ?: emptyList()
        val memories = NovaCabinetHome.newestFirst(cabinetNodes.filter { it.section == "memory" })
        NovaScreens.mutedText(act, inner, "${memories.size} memory records — newest first. The Cabinet remains their source of truth.")
        for (node in memories) {
            NovaScreens.bodyText(act, inner, node.l0, 13.5f)
            NovaScreens.mutedText(act, inner, listOfNotNull(
                node.l2.takeIf { it.startsWith("vault:") }?.removePrefix("vault:"),
                NovaCabinetHome.stampLine(node.created).takeIf { it.isNotEmpty() }
            ).joinToString(" · "))
        }
        NovaScreens.secondaryButton(act, inner, "Open Memory in Cabinet") { act.show("setpage", "memory") }

        NovaScreens.section(act, inner, "Knowledge index")
        val knowledge = NovaCabinetHome.newestFirst(cabinetNodes.filter { it.section == "knowledge" })
        NovaScreens.mutedText(act, inner, "${knowledge.size} knowledge notes — newest first. Notes stay in the vault and are indexed by the Cabinet.")
        for (node in knowledge) {
            NovaScreens.bodyText(act, inner, node.l0, 13.5f)
            NovaScreens.mutedText(act, inner, "${node.l2.removePrefix("vault:")} · ${NovaCabinetHome.stampLine(node.created)}")
        }
        NovaScreens.secondaryButton(act, inner, "Open Knowledge in Cabinet") { act.show("setpage", "knowledge") }

        NovaScreens.section(act, inner, "Vault files index")
        val vaultFiles = try { storeDir?.let { indexedVaultMarkdown(it) } ?: emptyList() }
        catch (e: Exception) { emptyList() }
        if (vaultFiles.isEmpty()) {
            NovaScreens.mutedText(act, inner, "No Markdown files are on file in the vault.")
        } else {
            NovaScreens.mutedText(act, inner, "${vaultFiles.size} Markdown files — newest changed first. The index shows paths and sizes; files remain in their existing vault folders.")
            for (file in vaultFiles) {
                val relative = try {
                    file.relativeTo(NovaMemoryVault.rootDir(storeDir!!)).path.replace(File.separatorChar, '/')
                } catch (e: Exception) { file.name }
                NovaScreens.bodyText(act, inner, relative, 13.5f)
                NovaScreens.mutedText(act, inner, "${NovaArchive.stampLine(file.lastModified())} · ${NovaArchive.sizeLine(file.length())}")
            }
        }
        NovaScreens.secondaryButton(act, inner, "Open Cabinet") { act.show("setpage", "cabinet") }
    }

    /** Enumerate Markdown files inside Nova's vault only. Canonical
     *  containment prevents a linked directory from indexing files
     *  outside the account's vault. */
    private fun indexedVaultMarkdown(storeDir: File): List<File> {
        val vault = NovaMemoryVault.rootDir(storeDir)
        if (!vault.isDirectory) return emptyList()
        val base = vault.canonicalFile
        val prefix = base.path + File.separator
        val out = mutableListOf<File>()
        fun visit(dir: File, depth: Int) {
            if (depth > 20) return
            val canonical = try { dir.canonicalFile } catch (e: Exception) { return }
            if (canonical != base && !canonical.path.startsWith(prefix)) return
            val children = try { dir.listFiles() } catch (e: Exception) { null } ?: return
            for (child in children) {
                if (child.isDirectory) visit(child, depth + 1)
                else if (child.isFile && child.extension.equals("md", ignoreCase = true)) out.add(child)
            }
        }
        visit(base, 0)
        return out.sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.name.lowercase() })
    }

    /** Render one existing JSON-backed log without changing its store. */
    private fun renderJsonLogSection(
        act: NovaMainActivity,
        inner: LinearLayout,
        title: String,
        entries: List<org.json.JSONObject>,
        lineFor: (org.json.JSONObject) -> String
    ) {
        NovaScreens.section(act, inner, title)
        if (entries.isEmpty()) {
            NovaScreens.mutedText(act, inner, "Nothing in this log yet.")
            return
        }
        val newest = entries.sortedByDescending { it.optLong("ts", 0L) }
        NovaScreens.mutedText(act, inner, "${newest.size} on file — newest first.")
        for (entry in newest) {
            val line = lineFor(entry).ifBlank { "Recorded event" }
            NovaScreens.bodyText(act, inner, line, 13.5f)
            NovaScreens.mutedText(act, inner, NovaArchive.stampLine(entry.optLong("ts", 0L)))
        }
    }

    // ---------- Set as default assistant page (vc88 Change 13) ----------

    /** The assistant role's standing state, pure: "held"
     *  (Nova is the default assistant), "available" (this
     *  Android can grant the role and Nova does not hold it),
     *  "unsupported" (below API 29 — RoleManager arrived in
     *  Android 10 — or the role is not available on this
     *  device). Host-testable; the page below is a thin render
     *  over it. */
    fun assistantState(sdkInt: Int, roleAvailable: Boolean, roleHeld: Boolean): String = when {
        sdkInt < 29 -> "unsupported"
        roleHeld -> "held"
        roleAvailable -> "available"
        else -> "unsupported"
    }

    /** Where the page's primary button goes, pure: the
     *  RoleManager request intent only when the role can be
     *  requested; Android's default-apps settings otherwise
     *  (already held — to change it — or unsupported). */
    fun assistantTapRoute(state: String): String = when (state) {
        "available" -> "role-intent"
        else -> "default-apps-settings"
    }

    // vc206 (owner order 2026-11-30 06:29 EST): the "Set as
    // default assistant" PAGE stood here — REMOVED whole with
    // its Settings category (the census is 21 now). Her
    // manifest assistant SERVICE (NovaVoiceInteractionService)
    // stands untouched: machinery, not a tab. The pure seams
    // above (assistantState / assistantTapRoute) and
    // assistantStateNow / fireAssistantDoor /
    // openDefaultAppsSettings below SURVIVE — they serve the
    // Notifications page's default-assistant door (B4).

    /**
     * THE GRANT DOOR (live-switches build, 2026-11-26 —
     * corrected build v2 under the owner's correction of
     * record, 2026-11-26 20:01 EST): "Her hands
     * (accessibility)" on the Permissions page — a grant
     * door, not a preference, standing as its OWN thing
     * beside the two manner switches (which stay two, one
     * per road, exactly as he built them). It carries her
     * words for what the grant is, a pill + sentence read
     * LIVE from the system state
     * (NovaPhoneHands.handsState() — the direct-doors
     * supplement's three honest positions: connected,
     * switched-on-but-not-connected, and off), and the
     * button that opens Android's Accessibility Settings.
     * The switch itself ("Nova hands and eyes") is the
     * owner's tap, because Android reserves that grant to
     * him for every app, and she never grants herself
     * anything: this door writes NO setting of any kind —
     * not a manner, not a flag — and never displays a state
     * the system doesn't hold (guardrails G1 + G2). The
     * card stood inside the Assistant page's hands section
     * until this build; a grant lives with the permissions,
     * so it stands here only, now.
     */
    private fun handsGrantCard(act: NovaMainActivity, inner: LinearLayout) {
        // THE STATE READ (direct-doors supplement, 2026-11-23 —
        // defect (a) of the loud road): this card used to read
        // the service's instance-only isEnabled flag — this
        // process's static instance alone — so with the owner's
        // switch ON but the service unbound after an update,
        // the card reported OFF (the 49/50 misread). The card
        // reads NovaPhoneHands.handsState() — the live system
        // state in three honest positions: connected,
        // switched-on-but-not-connected, and off.
        val handsState = try {
            NovaPhoneHands.handsState()
        } catch (e: Exception) {
            NovaPhoneHands.HandsState.OFF
        }
        val card = NovaScreens.v14Card(act, inner)
        cardHeadWithPill(
            act, card, "Her hands (accessibility)",
            when (handsState) {
                NovaPhoneHands.HandsState.CONNECTED -> "ON" to NovaScreens.PillTone.ON
                NovaPhoneHands.HandsState.ENABLED_UNBOUND -> "ON — NOT CONNECTED" to NovaScreens.PillTone.WARN
                NovaPhoneHands.HandsState.OFF -> "OFF" to NovaScreens.PillTone.OFF
            }
        )
        NovaScreens.bodyText(
            act, card,
            "Lets Nova tap, type, swipe and read screens on this phone through Android's accessibility service. Android's own page opens from here; the grant is your tap."
        )
        NovaScreens.bodyText(
            act, card,
            when (handsState) {
                NovaPhoneHands.HandsState.CONNECTED ->
                    "Nova hands and eyes is on — she can tap, type, swipe and read this phone's screens, and flip its settings, when you ask her to."
                NovaPhoneHands.HandsState.ENABLED_UNBOUND ->
                    "Nova hands and eyes is switched ON but not connected — the service itself isn't running right now (it may have stopped, or Android hasn't reconnected it since an update), so she can't tap yet. The button below opens Android's Accessibility Settings; one off-and-on of the switch reconnects her, and that tap is yours."
                NovaPhoneHands.HandsState.OFF ->
                    "Nova hands and eyes is off — she can't touch this phone's screens or flip its settings yet. The button opens Android's Accessibility Settings; the switch there is yours to tap, because Android keeps that grant for you. She will never turn it on for herself."
            }
        )
        NovaScreens.secondaryButton(act, card, "Open accessibility settings") {
            try {
                act.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Exception) {
                NovaChat.surfaceNote("Could not open Accessibility Settings: ${e.message}")
            }
        }
    }

    /**
     * PHONE HANDS (2026-11-21; manner form per the owner's
     * rider 2026-11-22 05:36 EST, landed at this build's
     * freeze): this section joins the existing Assistant page
     * rather than adding a category (the Settings category
     * census is pinned). It carries her rooted permission and
     * her helper, below.
     *
     * LIVE-SWITCHES BUILD (2026-11-26, corrected build v2
     * under the owner's correction of record, 20:01 EST):
     * the "Her hands" grant card moved to the Permissions
     * page as the one grant door ("Her hands
     * (accessibility)", see [handsGrantCard]) — a grant
     * lives with the permissions. The manner switch STANDS
     * here, as it did: the phone-hands road's own switch
     * ("Show her work live", NovaPhoneHands.savedLive), one
     * of the owner's TWO manner switches — the self-drive
     * road's manner is its own switch on its own key, and
     * neither rules the other (his two-switch design of
     * record; the merge proposed earlier this day is out,
     * permanently). The first-drive card in the chat writes
     * this same setting when it asks.
     */
    // vc206: handsSection stood here — the manner card +
    // the rooted-permission and helper sections it carried
    // below it. Its only caller was the removed assistant
    // page, so it goes with that page (B2 + B3). The "Show
    // her work live" manner switch stands untouched on the
    // Permissions page, which carries its own switchRow over
    // the same NovaPhoneHands.savedLive key — one switch,
    // its standing surface unmoved.

    /** Android's Default apps settings door (the fallback
     *  NovaBridge.openDefaultAssistantSettings mirrors:
     *  Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS). */
    /** vc206 (B4): returns whether the door opened. The
     *  failure NOTE is the caller's (fireAssistantDoor names
     *  a double failure once, in chat) — this leg itself
     *  stays silent so the failure is named exactly once. */
    private fun openDefaultAppsSettings(act: NovaMainActivity): Boolean {
        return try {
            act.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            true
        } catch (e: Exception) {
            false
        }
    }

    // ---------- shared radio-row idiom ----------
    //
    // vc130: this file's private radioRow is RETIRED — the
    // Permissions and Notifications pages now ride the ONE
    // shared builder (NovaScreens.radioRow), so the Settings
    // surfaces can never grow divergent radio idioms again.

    /** One intro-card word row: the word as a pill + its
     *  meaning in plain text (the Permissions intro card). */
    private fun wordRow(
        act: NovaMainActivity, parent: LinearLayout,
        word: String, tone: NovaScreens.PillTone, meaning: String
    ) {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(0, NovaUi.dp(act, 5), 0, NovaUi.dp(act, 5))
        r.addView(NovaScreens.pillView(act, word, tone))
        val tv = NovaUi.text(act, meaning, 12.5f, act.theme.muted)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.leftMargin = NovaUi.dp(act, 10)
        r.addView(tv, lp)
        parent.addView(r)
    }

    /** The plain-words label for one gate mode (charter 11a:
     *  the words themselves carry the meaning). */
    private fun modeLabel(mode: String): String = when (mode) {
        "free" -> "Free — she acts without asking"
        "ask" -> "Ask first — she asks before acting"
        "never" -> "Never — she won't do it"
        "always" -> "Always ask — she asks before acting"
        else -> mode
    }

    // ---------- Permissions page (charter 11a) ----------

    // Blocker events have a dedicated log-only home in the
    // Blockers settings page above. The Permissions page
    // keeps no narration controls; legacy preferences cannot
    // route blocker notices into chat.

    fun permissionsPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(
            act, inner,
            "These settings say when Nova may act on her own and when she must stop and ask you first."
        )
        // vc130 (the approved Permissions form): the live
        // counter in the header — the standing counts, read
        // from NovaGate at render, so the header and the
        // cards below can never disagree.
        var free = 0
        var ask = 0
        var never = 0
        // BUILD 31 §GATES-TO-PERMISSIONS: purchases reads
        // locked only while his money-lock switch stands
        // (NovaGate.moneyLockStanding); stood down by him,
        // purchases counts and renders like every other
        // capability — the header and the card below read
        // the same standing, so they can never disagree.
        val moneyLocked = NovaGate.moneyLockStanding()
        for ((cap, _) in NovaGate.CAPS) {
            if (cap == "purchases" && moneyLocked) continue
            when (NovaGate.mode(cap)) {
                "free" -> free++
                "never" -> never++
                else -> ask++
            }
        }
        NovaScreens.mutedText(
            act, inner,
            "Right now: $free free · $ask ask first · $never never" +
                if (moneyLocked) " · 1 locked" else ""
        )
        // The intro card: the three words as pills, each with
        // its meaning (the shipped sentences, verbatim).
        val intro = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, intro, "What the words mean", 15f)
        wordRow(act, intro, "FREE", NovaScreens.PillTone.ON, "Free — she acts without asking.")
        wordRow(act, intro, "ASK FIRST", NovaScreens.PillTone.WARN, "Ask first — she asks before acting, and does nothing until you answer.")
        wordRow(act, intro, "NEVER", NovaScreens.PillTone.NEVER, "Never — she won't do it at all.")
        NovaScreens.section(act, inner, "Approvals")
        for ((cap, label) in NovaGate.CAPS) {
            val current = NovaGate.mode(cap)
            // The locked Purchases card wears the amber care
            // border (the approved form) — while the money
            // lock stands (§GATES-TO-PERMISSIONS: the branch
            // keys on NovaGate.moneyLockStanding, read at
            // the page head). Stood down, Purchases is the
            // standard card with the standard three options.
            val card = if (cap == "purchases" && moneyLocked) NovaScreens.warnCard(act, inner) else NovaScreens.v14Card(act, inner)
            // The card head: the capability's name + its
            // CURRENT setting as a pill.
            val head = LinearLayout(act)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL
            val lt = NovaUi.text(act, label, 15f, act.theme.text)
            head.addView(lt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val (pillText, pillTone) = when {
                cap == "purchases" && moneyLocked -> "LOCKED" to NovaScreens.PillTone.WARN
                current == "free" -> "FREE" to NovaScreens.PillTone.ON
                current == "never" -> "NEVER" to NovaScreens.PillTone.NEVER
                else -> "ASK FIRST" to NovaScreens.PillTone.WARN
            }
            head.addView(NovaScreens.pillView(act, pillText, pillTone))
            card.addView(head)
            when {
                cap == "purchases" && moneyLocked -> {
                    // NovaGate locks purchases to 'always'
                    // while the money lock stands: it can
                    // never be free or never (enforced in
                    // NovaGate.setMode/mode, not just here).
                    // The lock's own switch stands in Her
                    // gates, at this page's end.
                    NovaScreens.radioRow(act, card, modeLabel("always") + " (locked)", "", "", checked = true, enabled = false) {}
                    NovaScreens.mutedText(
                        act, card,
                        "Purchases are locked to Always ask while the money lock stands — its switch is in Her gates, at the end of this page."
                    )
                }
                // vc88 (owner order 2026-11-18 14:03 EST,
                // Change 8): Calls & texts takes the standard
                // three options like every other category —
                // Free / Ask first / Never. The former special
                // case (ask/never only, with the "can never be
                // Free" note) is removed by that order.
                else -> {
                    for (opt in listOf("free", "ask", "never")) {
                        NovaScreens.radioRow(act, card, modeLabel(opt), "", "", checked = current == opt, enabled = true) {
                            NovaGate.setMode(cap, opt)
                            refresh()
                        }
                    }
                }
            }
        }
        // vc88 REMOVAL (owner order 2026-11-18 13:48 EST, from
        // his screenshot of this page): the whole "Manage"
        // section — heading, explanatory text, and the three
        // door buttons (Connectors / Scheduled tasks & tracked
        // items / Android app permissions) — is REMOVED from
        // this page. The Connectors page and Android's
        // permission flow continue to exist in their own
        // places. (The button's third destination needs no
        // such note: the scheduled-tasks/tracked-items surface
        // itself was removed app-wide by Change 6 the same
        // day — jobs are managed in chat, reminders in chat.)
        // The approval controls above are untouched.
        // OWNER RIDER (2026-11-22 17:51 EST, sharpening
        // freeze): "I want to be able to change it switch
        // back and forth in the settings as a permission" —
        // the QUIET / LIVE drive manner stands HERE, on the
        // Permissions page with her other permissions, as a
        // switch he can flip any time.
        // LIVE-SWITCHES BUILD (2026-11-26, corrected build
        // v2 under the owner's correction of record, 20:01
        // EST): this section now carries the whole
        // live/headless + grant story in one place, THREE
        // cards, each its own thing (his two-switch design
        // of record — "It should be two different things"):
        //  1. the phone-hands manner switch ("Show her work
        //     live", NovaPhoneHands.savedLive — the same key
        //     the first-drive card writes and the Assistant
        //     page's switch mirrors, so a flip anywhere is
        //     the value every hands surface shows and the
        //     very next hands job follows; it rules THIS
        //     road only — the old text's claim on the whole
        //     manner is dead);
        //  2. the self-drive manner switch ("Drive her app
        //     live", NovaSelfDrive.savedLive on its OWN key)
        //     — moved here off the Voice page at this build;
        //     it rules her driving her own app and nothing
        //     else, and no flip of either manner switch ever
        //     writes the other's key (guardrail G2);
        //  3. the grant door ("Her hands (accessibility)",
        //     see handsGrantCard) — a grant, not a manner:
        //     it reads the live system state and writes
        //     nothing at all (guardrail G1).
        NovaScreens.section(act, inner, "On your phone")
        val mannerCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, mannerCard, "How she works on your phone", 15f)
        NovaScreens.switchRow(
            act, mannerCard,
            "Show her work live",
            "On — Live: she performs the work on the real screen, step by step, where you can watch — even when a quieter road exists. Off — Quiet: the shortest honest road, and one line in chat says it's done. This switch rules this road only — her work on your phone; flip it any time, the next job follows it.",
            NovaPhoneHands.savedLive()
        ) { on ->
            NovaPhoneHands.setSavedLive(on)
            refresh()
        }
        val driveCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, driveCard, "Driving her own app", 15f)
        NovaScreens.switchRow(
            act, driveCard,
            "Drive her app live",
            "On — Live: when she drives her own app, you watch every tap on screen. Off — Headless: she drives without showing it and reports what she did. This switch rules this road only. Saying \u201cshow me\u201d or \u201cjust do it\u201d in an ask changes that drive only — this switch stays where you left it.",
            NovaSelfDrive.savedLive()
        ) { on ->
            NovaSelfDrive.setSavedLive(on)
            refresh()
        }
        handsGrantCard(act, inner)
        // HER ROOTED PERMISSION — RESTORED (vc210 amendment,
        // owner's order 2026-11-30 15:58 EST: "Add it back"):
        // the section below is the form that last stood in
        // vc205 (byte-identical there to vc203), inside
        // handsSection on the Assistant page; vc206 removed
        // that page and the section with it (the removal note
        // stands above, where handsSection was). It stands
        // here, on the Permissions page, beside the hands
        // grant card — the home the build-116 strings named
        // (Settings › Permissions › "Her rooted permission").
        // One power, two doors: this section and the chat
        // door ("show me the grant") both read the same core
        // (NovaSecureSettings.held + NovaSecureSettingsCore),
        // so the surfaces can never disagree. The block that
        // follows is the vc205 form, verbatim.
        // THE ROOTED PERMISSION (direct-doors lane, 2026-11-23;
        // scope narrowed by the owner's word the same morning —
        // the one piece, nothing else with it): her
        // WRITE_SECURE_SETTINGS grant, named live on the
        // Permissions page where her other deep permissions
        // stand. The state is read at render from the system
        // itself (NovaSecureSettings.held — a declaration is not
        // a grant), and the walkthrough below the state sentence
        // is the core's one text — the same words the chat door
        // ("show me the grant") presents, so the surfaces can
        // never disagree.
        NovaScreens.section(act, inner, "Her rooted permission")
        val grantCard = NovaScreens.v14Card(act, inner)
        val grantHeld = try {
            NovaSecureSettings.held()
        } catch (t: Throwable) {
            false
        }
        cardHeadWithPill(
            act, grantCard, "Settings write (rooted)",
            if (grantHeld) NovaSecureSettingsCore.settingsPill(true) to NovaScreens.PillTone.ON
            else NovaSecureSettingsCore.settingsPill(false) to NovaScreens.PillTone.WARN
        )
        NovaScreens.bodyText(act, grantCard, NovaSecureSettingsCore.settingsSentence(grantHeld))
        NovaScreens.bodyText(act, grantCard, "How it lands on her", 15f)
        for (step in NovaSecureSettingsCore.WALKTHROUGH_STEPS) {
            NovaScreens.mutedText(act, grantCard, step)
        }
        // BLUETOOTH'S ADAPTER ROAD (direct-doors supplement,
        // 2026-11-23): the same card names Bluetooth's road
        // state, read live at render — the adapter road stands
        // beside the rooted permission here because this card
        // is where her direct doors are named. Ready, the line
        // says so; grant missing, the line says that and the
        // button carries her in-app ask (his one tap on the
        // system prompt that follows).
        val btRoad = try {
            NovaBluetoothAdapter.road()
        } catch (t: Throwable) {
            NovaBluetoothAdapterCore.Road.GRANT_NEEDED
        }
        NovaScreens.bodyText(act, grantCard, "Bluetooth's direct road", 15f)
        NovaScreens.bodyText(act, grantCard, NovaBluetoothAdapterCore.settingsRoadLine(btRoad))
        if (btRoad == NovaBluetoothAdapterCore.Road.GRANT_NEEDED) {
            NovaScreens.secondaryButton(act, grantCard, NovaBluetoothAdapterCore.SETTINGS_ASK_LABEL) {
                NovaBluetoothAdapter.askGrant()
                refresh()
            }
        }
        // §SHELL-PERMISSION (BUILD 31; owner's tap, 2026-12-02
        // 23:18 EST: "Yes — Shell permission door in 31"): the
        // standing grant for her launching and running shell
        // SCRIPT FILES through her Linux — the full-path launch
        // road (the apk-build.sh road she proved on device).
        // It stands here, immediately after Her rooted
        // permission, in his hand alone. Default ON — exactly
        // how she ships today, so nothing he already has
        // breaks; stood down, a script launch is refused and
        // the refusal is named in the chat/steps (NovaLinux
        // surfaces NovaGateSwitchesCore.SHELL_REFUSAL_LINE),
        // never silent, never a fake run. Her built-in Linux
        // steps (the terminal road) are NOT under this switch.
        NovaScreens.section(act, inner, "Shell permission")
        val shellCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, shellCard, "Running shell scripts", 15f)
        NovaScreens.switchRow(
            act, shellCard,
            "Shell permission",
            "On — she may launch and run shell script files through her Linux (the build roads). Off — a script launch is refused, the refusal is named where it lands, and nothing runs. Her own built-in Linux steps are not under this switch.",
            NovaGateSwitches.standing(NovaGateSwitchesCore.SHELL_SCRIPTS)
        ) { on ->
            NovaGateSwitches.setStanding(NovaGateSwitchesCore.SHELL_SCRIPTS, on)
            refresh()
        }
        // Blocker narration is fixed to log-only; the dedicated
        // Blockers page is the home for these records.
        NovaScreens.section(act, inner, "Blocker narration")
        val blockerMasterCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, blockerMasterCard, "Log only", 15f)
        NovaScreens.mutedText(act, blockerMasterCard, "Blocker events are saved in Settings › Blockers. They do not appear in chat.")
        autoReplySection(act, inner, refresh)
        // AGENT PERMISSIONS (the owner's build, 2026-11-25):
        // the Agents section and the Master law book card are
        // ADDED at this page's end — every section above
        // stands untouched, in its shipped form.
        NovaSettingsAgents.agentsSection(act, inner, refresh)
        // BUILD 94 (owner, 2026-11-28): the Check-ins controls
        // live in the Permissions tab now — the same page body
        // the Check-ins page renders (NovaSettingsMemory.
        // checkinsPage), standing at this page's end; its old
        // appended Settings door is gone.
        NovaSettingsMemory.checkinsPage(act, inner, refresh)
        // §GATES-TO-PERMISSIONS (BUILD 31; owner's orders,
        // 2026-12-02 23:19 EST: "Any thing that has gates
        // refusal make it like the rest in permissions" +
        // "And add it to permissions"): the gates census
        // stands at this page's end — see gatesSection.
        gatesSection(act, inner, refresh)
    }

    // ---------- Her gates (BUILD 31 §GATES-TO-PERMISSIONS):
    // every gate / refusal mechanism in her source, named on
    // this page like the rest of her permissions. The gates
    // with a real governing seam stand as switch cards in his
    // hand — ON: the gate stands (refuses exactly as it does
    // today); OFF: the gate stands down at the seam the
    // census names. Every default is today's behaviour, so
    // nothing silently changes when this build lands. The
    // gates with no seam a switch could honestly govern
    // stand in the records card, NAMED, with NO switch — a
    // switch with nothing behind it would be a fake switch.
    // The full census table rides in the build's freeze
    // report; this section is its on-device face.
    // ----------

    private fun gatesSection(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.section(act, inner, "Her gates")
        NovaScreens.bodyText(
            act, inner,
            "Every gate and refusal in her source, named here with the rest of her permissions. On — the gate stands and refuses as it does today. Off — the gate stands down. Every switch ships standing, so nothing changes until you flip one."
        )
        val moneyCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, moneyCard, "Money", 15f)
        NovaScreens.switchRow(
            act, moneyCard,
            "Money lock",
            "On — purchases are locked to Always ask: they can never be Free or Never, and the Purchases card above renders locked. Off — purchases take a mode like every other capability, set on its card above.",
            NovaGateSwitches.standing(NovaGateSwitchesCore.MONEY_LOCK)
        ) { on ->
            NovaGateSwitches.setStanding(NovaGateSwitchesCore.MONEY_LOCK, on)
            refresh()
        }
        val swarmCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, swarmCard, "Her workers", 15f)
        NovaScreens.switchRow(
            act, swarmCard,
            "Swarm gate",
            NovaSwarmGate.statusText(),
            NovaSwarmGate.gateEnabled()
        ) { on ->
            NovaSwarmGate.setGateEnabled(on)
            refresh()
        }
        // THE RECORDS CARD — census-only entries: named,
        // what each refuses, and NO switch (the no-fake-
        // switches rule: no seam, no switch).
        val recordsCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, recordsCard, "Named, with no switch", 15f)
        NovaScreens.bodyText(
            act, recordsCard,
            "Account lock — her app opens only for the account's PIN or fingerprint. It stands as it ships; no switch governs it."
        )
        NovaScreens.bodyText(
            act, recordsCard,
            "Promotion gate — a candidate build is promoted only when its device proofs stand. It keeps its own record; no switch governs it."
        )
        NovaScreens.bodyText(
            act, recordsCard,
            "Blocker family — the walls that stop a step cold and write the event to Settings › Blockers. Blocker events stay out of chat; the walls themselves carry no switch."
        )
        NovaScreens.bodyText(
            act, recordsCard,
            "Law-book PIN — the master law book opens by its PIN and nothing else. The PIN is the door; no switch governs it."
        )
        NovaScreens.bodyText(
            act, recordsCard,
            "Approvals — the capability modes at the top of this page (Free / Ask first / Never, and the purchases lock). They are governed on their own cards, not by a second switch here."
        )
        NovaScreens.bodyText(
            act, recordsCard,
            "App lock — the lock her app itself opens behind. It stands as it ships; no switch governs it."
        )
        NovaScreens.bodyText(
            act, recordsCard,
            "Watchdog — his own machinery, standing watch over her runs as he built it. It is named here in the census; no switch governs it."
        )
    }

    // ---------- Autonomous reply (owner orders, 2026-11-23
    // 07:11–07:14 EST): a section INSIDE Permissions — master
    // switch (default OFF), app + people allowlists, the
    // never-without-him list, his writing-pattern corrections,
    // and the sent journal. The journal shown here is READ from
    // her memory vault's autoreply notes (the vault is the
    // record of truth; this page re-reads on every render, so a
    // vault-side edit or deletion governs what shows). The same
    // rules object is editable from chat — one store, two doors.
    // ----------

    private fun autoReplySection(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val rules = NovaAutoReply.loadRules()
        NovaScreens.section(act, inner, "Autonomous reply")
        NovaScreens.bodyText(
            act, inner,
            "When a notification arrives from an app or a person you name here, Nova replies on her own — she reads it, writes the reply in your writing pattern, sends it, and asks nothing first. You can also stop or change this from inside chat, at any time, effective immediately."
        )
        val masterCard = NovaScreens.v14Card(act, inner)
        cardHeadWithPill(
            act, masterCard, "Autonomous reply",
            if (rules.masterOn) "ON" to NovaScreens.PillTone.ON else "OFF" to NovaScreens.PillTone.OFF
        )
        NovaScreens.switchRow(
            act, masterCard,
            "Reply on her own",
            "Off — she never replies on her own (the default). On — only under the rules below: nobody outside them is ever answered, and your never list always waits for your word.",
            rules.masterOn
        ) { on ->
            NovaAutoReply.saveRules(rules.copy(masterOn = on))
            refresh()
        }
        // Apps: named rows with their workability, read live.
        // BUILD 94: a dropdown section — the card stands
        // collapsed (header + count) until he taps it open;
        // everything inside is the shipped content, unchanged.
        val appsCard = dropdownSection(act, inner, "autoreply-apps", "Apps she may answer in", rules.apps.size, refresh)
        if (appsCard != null) {
        if (rules.apps.isEmpty()) {
            NovaScreens.mutedText(act, appsCard, "No apps named yet — nothing can be answered until you name one.")
        }
        for (pkg in rules.apps) {
            val label = try {
                val pm = act.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (e: Exception) {
                pkg
            }
            val w = NovaAutoReplyCore.workability(NovaAutoReply.seenCanReply(pkg), NovaAutoReply.isLaunchablePublic(act, pkg))
            val tone = when (w) {
                NovaAutoReplyCore.Workability.UNWORKABLE -> NovaScreens.PillTone.NEVER
                NovaAutoReplyCore.Workability.UNKNOWN -> NovaScreens.PillTone.WARN
                else -> NovaScreens.PillTone.ON
            }
            val head = LinearLayout(act)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL
            val lt = NovaUi.text(act, label, 14.5f, act.theme.text)
            head.addView(lt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(NovaScreens.pillView(act, w.name.replace('_', ' '), tone))
            appsCard.addView(head)
            NovaScreens.mutedText(act, appsCard, NovaAutoReplyCore.workabilityLine(w, label))
            NovaScreens.secondaryButton(act, appsCard, "Remove $label") {
                NovaAutoReply.saveRules(NovaAutoReply.loadRules().copy(apps = NovaAutoReply.loadRules().apps - pkg))
                refresh()
            }
        }
        val appInput = NovaScreens.styledInput(act)
        appInput.hint = "App package to allow (e.g. com.example.chat)"
        appsCard.addView(appInput)
        NovaScreens.actionButton(act, appsCard, "Add app by package") {
            val p = appInput.text.toString().trim()
            if (p.isNotEmpty()) {
                val cur = NovaAutoReply.loadRules()
                NovaAutoReply.saveRules(cur.copy(apps = (cur.apps + p).distinct()))
            }
            refresh()
        }
        NovaScreens.mutedText(act, appsCard, "Installed apps you can add with one tap:")
        for ((label, pkg) in NovaAutoReply.installedApps(act).take(40)) {
            if (pkg in rules.apps) continue
            NovaScreens.secondaryButton(act, appsCard, "Add $label") {
                val cur = NovaAutoReply.loadRules()
                NovaAutoReply.saveRules(cur.copy(apps = (cur.apps + pkg).distinct()))
                refresh()
            }
        }
        }
        // People: named rows + add (typed line; his contacts are
        // the picker's source where the permission stands — the
        // typed line is the same name a contact would give).
        // BUILD 94: a dropdown section, like Apps above.
        val peopleCard = dropdownSection(act, inner, "autoreply-people", "People she may answer", rules.people.size, refresh)
        if (peopleCard != null) {
        if (rules.people.isEmpty()) {
            NovaScreens.mutedText(act, peopleCard, "No people named yet.")
        }
        for (person in rules.people) {
            NovaScreens.bodyText(act, peopleCard, person, 14.5f)
            NovaScreens.secondaryButton(act, peopleCard, "Remove $person") {
                val cur = NovaAutoReply.loadRules()
                NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(cur, NovaAutoReplyCore.ChatCommand.RemovePerson(person)))
                refresh()
            }
        }
        val personInput = NovaScreens.styledInput(act)
        personInput.hint = "Person's name, as it appears in notifications"
        peopleCard.addView(personInput)
        NovaScreens.actionButton(act, peopleCard, "Add person") {
            val p = personInput.text.toString().trim()
            if (p.isNotEmpty()) {
                val cur = NovaAutoReply.loadRules()
                NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(cur, NovaAutoReplyCore.ChatCommand.AddPerson(p)))
            }
            refresh()
        }
        if (act.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            NovaScreens.mutedText(act, peopleCard, "From your contacts — tap to add:")
            try {
                val cur2 = act.contentResolver.query(
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
                    null, null,
                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
                )
                val names = mutableListOf<String>()
                cur2?.use {
                    val idx = it.getColumnIndex(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    while (it.moveToNext() && names.size < 40) {
                        val nm = if (idx >= 0) it.getString(idx)?.trim() ?: "" else ""
                        if (nm.isNotEmpty() && nm !in names && nm !in rules.people) names.add(nm)
                    }
                }
                for (nm in names) {
                    NovaScreens.secondaryButton(act, peopleCard, "Add $nm") {
                        val cur = NovaAutoReply.loadRules()
                        NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(cur, NovaAutoReplyCore.ChatCommand.AddPerson(nm)))
                        refresh()
                    }
                }
            } catch (e: Exception) {
                NovaScreens.mutedText(act, peopleCard, "Contacts could not be read here — the typed line above names the same person.")
            }
        } else {
            NovaScreens.mutedText(act, peopleCard, "Contacts permission is not granted, so the picker can't list your contacts — the typed line above names the same person a contact would.")
        }
        }
        // Never-without-him list, as plain lines.
        // BUILD 94: a dropdown section, like Apps above.
        val neverCard = dropdownSection(act, inner, "autoreply-never", "Never without you", rules.neverLines.size, refresh)
        if (neverCard != null) {
        NovaScreens.mutedText(act, neverCard, "Plain lines — a notification matching any of them (a person, a topic like money, a kind of ask) is never answered by her. It waits for your word, and the journal in your vault shows it held.")
        for (line in rules.neverLines) {
            NovaScreens.bodyText(act, neverCard, line, 14.5f)
            NovaScreens.secondaryButton(act, neverCard, "Remove “$line”") {
                val cur = NovaAutoReply.loadRules()
                NovaAutoReply.saveRules(cur.copy(neverLines = cur.neverLines - line))
                refresh()
            }
        }
        val neverInput = NovaScreens.styledInput(act)
        neverInput.hint = "Add a never line (e.g. money)"
        neverCard.addView(neverInput)
        NovaScreens.actionButton(act, neverCard, "Add never line") {
            val p = neverInput.text.toString().trim()
            if (p.isNotEmpty()) {
                val cur = NovaAutoReply.loadRules()
                NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(cur, NovaAutoReplyCore.ChatCommand.AddNever(p)))
            }
            refresh()
        }
        }
        // His writing-pattern corrections + the voice bound.
        val styleCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, styleCard, "Your writing pattern", 15f)
        NovaScreens.mutedText(act, styleCard, "She learns how you write from your messages and from what you tell her, and mirrors that pattern in these replies. Your corrections below win over anything she infers; the living profile is a note in your memory vault (autoreply-writing-pattern) that you can read and correct there too.")
        for (noteLine in rules.styleNotes) {
            NovaScreens.bodyText(act, styleCard, noteLine, 14.5f)
            NovaScreens.secondaryButton(act, styleCard, "Remove “$noteLine”") {
                val cur = NovaAutoReply.loadRules()
                NovaAutoReply.saveRules(cur.copy(styleNotes = cur.styleNotes - noteLine))
                refresh()
            }
        }
        val styleInput = NovaScreens.styledInput(act)
        styleInput.hint = "A correction, in your words (e.g. keep replies under 10 words)"
        styleCard.addView(styleInput)
        NovaScreens.actionButton(act, styleCard, "Add correction") {
            val p = styleInput.text.toString().trim()
            if (p.isNotEmpty()) {
                val cur = NovaAutoReply.loadRules()
                NovaAutoReply.saveRules(NovaAutoReplyCore.applyCommand(cur, NovaAutoReplyCore.ChatCommand.AddStyleNote(p)))
            }
            refresh()
        }
        NovaScreens.switchRow(
            act, styleCard,
            "Speak sent replies in her voice",
            "On — a reply she sent may also be spoken aloud, in HER voice. A copy of your voice is not part of this — never built, never recorded.",
            rules.speakSent
        ) { on ->
            NovaAutoReply.saveRules(NovaAutoReply.loadRules().copy(speakSent = on))
            refresh()
        }
        // vc206 (owner order 2026-11-30 06:32 EST): the
        // "Journal — what she has sent" card stood here at the
        // end of this section — REMOVED from the Permissions
        // page by his word. NovaAutoReply's vault filing is
        // untouched: the record of what she has sent lives in
        // the vault, as it always did underneath this card.
    }

    // ---------- Notifications page (charter 11d) ----------

    fun notificationsPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val on = try {
            NovaStore.settings().optBoolean("notifications", true)
        } catch (e: Exception) {
            true
        }
        NovaScreens.bodyText(
            act, inner,
            "Her notifications show only when you are NOT in the app. While you are looking at Nova, she does not post a notification on top of it — her reply is right there in the chat."
        )
        // vc130 (the approved Notifications form): three
        // cards — Allow (her switch, with its pill), Android
        // permission (amber while Android blocks her), and
        // other-apps access. State is read live at render;
        // the Android read is the shared [notificationsBlocked]
        // the index pill also reads.
        val allowCard = NovaScreens.v14Card(act, inner)
        cardHeadWithPill(
            act, allowCard, "Allow notifications",
            if (on) "ON" to NovaScreens.PillTone.ON else "OFF" to NovaScreens.PillTone.OFF
        )
        NovaScreens.radioRow(act, allowCard, "On — Nova may post notifications", "", "", checked = on, enabled = true) {
            setNotificationsOn(true, refresh)
        }
        NovaScreens.radioRow(act, allowCard, "Off — Nova posts no notifications", "", "", checked = !on, enabled = true) {
            setNotificationsOn(false, refresh)
        }
        val permGranted = !notificationsBlocked(act)
        val androidCard = if (permGranted) NovaScreens.v14Card(act, inner) else NovaScreens.warnCard(act, inner)
        cardHeadWithPill(
            act, androidCard, "Android permission",
            if (permGranted) "ON" to NovaScreens.PillTone.ON else "BLOCKED" to NovaScreens.PillTone.WARN
        )
        NovaScreens.mutedText(
            act, androidCard,
            if (permGranted) {
                "Android allows Nova to post notifications."
            } else {
                "Android is not allowing Nova to post notifications right now, so nothing can show even with the switch above on."
            }
        )
        if (!permGranted && act.applicationInfo.targetSdkVersion >= 33 && Build.VERSION.SDK_INT >= 33) {
            NovaScreens.actionButton(act, androidCard, "Allow notifications in Android") {
                try {
                    act.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1002)
                } catch (e: Exception) {
                    NovaChat.surfaceNote("Could not ask Android for the notification permission: ${e.message}")
                }
            }
        }
        NovaScreens.secondaryButton(act, androidCard, "Open system notification settings") {
            openSystemNotificationSettings(act)
        }
        val accessCard = NovaScreens.v14Card(act, inner)
        val listenerGranted = try {
            NovaNotificationListener.accessGrantedNow(act)
        } catch (e: Exception) {
            false
        }
        cardHeadWithPill(
            act, accessCard, "Notifications from other apps",
            if (listenerGranted) "ON" to NovaScreens.PillTone.ON else "OFF" to NovaScreens.PillTone.OFF
        )
        NovaScreens.bodyText(
            act, accessCard,
            try {
                NovaNotificationListener.accessStatusText(listenerGranted)
            } catch (e: Exception) {
                if (listenerGranted) "Notification access is on." else "Notification access is NOT granted."
            }
        )
        NovaScreens.secondaryButton(act, accessCard, "Open notification access settings") {
            try {
                act.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (e: Exception) {
                NovaChat.surfaceNote("Could not open notification access settings: ${e.message}")
            }
        }
        NovaScreens.secondaryButton(act, accessCard, "Open captured notifications") {
            act.show("notifinbox")
        }
        val smsGranted = try {
            act.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) { false }
        val smsCard = if (smsGranted) NovaScreens.v14Card(act, inner) else NovaScreens.warnCard(act, inner)
        cardHeadWithPill(
            act, smsCard, "SMS inbox monitoring",
            if (smsGranted) "ON" to NovaScreens.PillTone.ON else "BLOCKED" to NovaScreens.PillTone.WARN
        )
        NovaScreens.bodyText(
            act, smsCard,
            if (smsGranted) {
                "Nova can capture new incoming SMS messages into the signed-in account's captured inbox, even when the messaging app does not post a notification."
            } else {
                "Android has not granted SMS receive permission, so Nova cannot capture incoming texts. Grant it here to enable monitoring."
            }
        )
        if (!smsGranted) {
            NovaScreens.actionButton(act, smsCard, "Allow SMS inbox monitoring") {
                try {
                    act.requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS), 1003)
                } catch (e: Exception) {
                    NovaChat.surfaceNote("Could not ask Android for SMS receive permission: ${e.message}")
                }
            }
            NovaScreens.secondaryButton(act, smsCard, "Open Nova's app permissions") {
                try {
                    act.startActivity(Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${act.packageName}")
                    ))
                } catch (e: Exception) {
                    NovaChat.surfaceNote("Could not open Nova's app permissions: ${e.message}")
                }
            }
        }
        // BUILD 94 (owner, 2026-11-28): the Set default
        // assistant door stands in the Notifications tab, by
        // his word. The door rides the assistant page's own
        // road (fireAssistantDoor): Android's own role dialog
        // when the role can be requested, Android's
        // default-apps settings otherwise — Nova can never
        // grant herself the role from here either.
        val assistantCard = NovaScreens.v14Card(act, inner)
        val aState = assistantStateNow(act)
        cardHeadWithPill(
            act, assistantCard, "Default assistant",
            when (aState) {
                "held" -> "DEFAULT" to NovaScreens.PillTone.ON
                "available" -> "NOT SET" to NovaScreens.PillTone.WARN
                else -> "NOT AVAILABLE" to NovaScreens.PillTone.OFF
            }
        )
        NovaScreens.bodyText(
            act, assistantCard,
            "The default assistant is the one Android itself brings up. Set Nova as yours, or change the pick, in Android's own picker."
        )
        NovaScreens.actionButton(
            act, assistantCard,
            if (aState == "held") "Change in Android's picker" else "Set default assistant"
        ) {
            fireAssistantDoor(act)
        }
    }

    /** The assistant role's standing state, read live — the
     *  same read the assistant page renders from (a failed
     *  read derives from (false, false), never as held). */
    private fun assistantStateNow(act: NovaMainActivity): String {
        val sdk = Build.VERSION.SDK_INT
        var roleAvailable = false
        var roleHeld = false
        if (sdk >= 29) {
            try {
                val rm = act.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                if (rm != null) {
                    roleAvailable = rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                    roleHeld = roleAvailable && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
                }
            } catch (e: Exception) {
                // honest derivation from (false, false)
            }
        }
        return assistantState(sdk, roleAvailable, roleHeld)
    }

    /** The assistant door's tap road, shared by the
     *  Notifications door (BUILD 94): the RoleManager request
     *  intent — Android's own default-assistant picker dialog
     *  — when the role can be requested (assistantTapRoute),
     *  and Android's default-apps settings
     *  (ACTION_MANAGE_DEFAULT_APPS_SETTINGS) otherwise or on
     *  any failure. The RoleManager road is the one that
     *  resolves on this device class: the app targets SDK 28
     *  but the device runs Android 10+ (the role arrived in
     *  API 29), and the manifest already declares her
     *  voice-interaction service, so the role exists to ask
     *  for; the settings action is the standing fallback. */
    private fun fireAssistantDoor(act: NovaMainActivity) {
        when (assistantTapRoute(assistantStateNow(act))) {
            "role-intent" -> {
                var fired = false
                try {
                    val rm = act.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                    val intent = rm?.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
                    if (intent != null) {
                        act.startActivityForResult(intent, NovaMainActivity.ASSISTANT_ROLE_REQUEST)
                        fired = true
                    }
                } catch (e: Exception) {
                    fired = false
                }
                if (!fired && !openDefaultAppsSettings(act)) {
                    NovaChat.surfaceNote("The default-assistant door did not open: Android refused the role request and the default-apps settings would not open either. Nothing was changed.")
                }
            }
            else -> {
                if (!openDefaultAppsSettings(act)) {
                    NovaChat.surfaceNote("The default-assistant door did not open: Android's default-apps settings would not open. Nothing was changed.")
                }
            }
        }
    }

    /** A card head row: the card's title + its state pill at
     *  the right (the walked pages' card idiom, vc130). */
    private fun cardHeadWithPill(
        act: NovaMainActivity, card: LinearLayout,
        title: String, pill: Pair<String, NovaScreens.PillTone>
    ) {
        val head = LinearLayout(act)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val lt = NovaUi.text(act, title, 15f, act.theme.text)
        head.addView(lt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(NovaScreens.pillView(act, pill.first, pill.second))
        card.addView(head)
    }

    /** The one write on the Notifications page: the existing
     *  settings.notifications store key (default true), which
     *  NovaNotify reads live at post time. */
    private fun setNotificationsOn(on: Boolean, refresh: () -> Unit) {
        try {
            NovaStore.settings().put("notifications", on)
            NovaStore.saveNow()
            NovaJournal.logAction(if (on) "Notifications turned on" else "Notifications turned off", "done")
        } catch (e: Exception) {
            // The re-render below still shows the stored value,
            // so a failed write never displays as a success.
        }
        refresh()
    }

    /** Door to this app's page in Android's notification
     *  settings, with the app-details page as the fallback
     *  (the NovaConnectors idiom for system doors). */
    private fun openSystemNotificationSettings(act: NovaMainActivity) {
        try {
            val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            intent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, act.packageName)
            act.startActivity(intent)
            return
        } catch (e: Exception) {
            // fall through to the app-details door
        }
        try {
            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            intent.data = Uri.parse("package:${act.packageName}")
            act.startActivity(intent)
        } catch (e: Exception) {
            NovaChat.surfaceNote("Could not open system notification settings: ${e.message}")
        }
    }
}
