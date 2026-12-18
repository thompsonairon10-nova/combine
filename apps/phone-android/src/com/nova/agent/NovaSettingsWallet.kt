package com.nova.agent

import android.text.InputType
import android.view.ViewGroup
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaSettingsWallet — vc80 (charter 11b + 11c): the two
 * Settings pages T1's NovaSettings dispatch routes to here.
 *
 *  - [walletPage] — WALLET: four encrypted credential slots.
 *    A saved value is not a provider connection and does not
 *    enable payments in this build; the UI labels it KEY SAVED.
 *  - [credentialsPage] — SECURE CREDENTIALS: his website
 *    usernames + passwords, on the dormant machinery the S2
 *    survey found: the top-level `logins` array in NovaStore
 *    (seeded empty by ensureTopLevelDefaults, never read
 *    until now) + NovaVault.encryptValue/decryptValue for
 *    the password field. Record shape:
 *    {id, site, url, user, pass: "enc1:…", ts} — the password
 *    is stored ONLY as an enc1: token; a value that cannot
 *    be encrypted is never written (fail closed, the vault's
 *    own rule). Passwords are never journalled, never put
 *    in chat, never logged: journal lines name the site only.
 *
 * The payment slots are encrypted credential storage only. This build has no registered provider OAuth clients and no payment operation; the settings page labels stored values KEY SAVED, never CONNECTED. */
object NovaSettingsWallet {

    // ---------- Wallet ----------

    private data class Door(
        val slot: String,
        val name: String,
        val captureArg: String,
        val note: String
    )

    private val DOORS = listOf(
        Door("stripe", "Stripe", "stripe", "A Stripe key can be saved encrypted, but no Nova payment operation uses it in this build."),
        Door("link", "Link", "link", "Link credentials are not usable by a Nova action in this build."),
        Door("shoppay", "Shop Pay", "shop pay", "Shop Pay credentials are not usable by a Nova action in this build."),
        Door("paypal", "PayPal", "paypal", "PayPal credentials are not usable by a Nova action in this build.")
    )

    /** A saved value is not provider authentication or payment capability. */
    private fun keySaved(slot: String): Boolean = NovaVault.plainKey(slot).isNotEmpty()

    /** Settings index badge: count saved credentials, not connected services. */
    fun keySavedCount(): Int = DOORS.count { keySaved(it.slot) }

    fun walletPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "These encrypted slots can hold credentials, but they are not live service connections: this build has no payment or checkout operation that uses them. Provider sign-in cannot return credentials without a registered OAuth client. A saved key is labeled KEY SAVED, never CONNECTED."
        )
        // vc130 (the approved Wallet form): each door is its
        // own card — name + status pill in the head, the
        // state line, the note, and the door's buttons inside
        // the card. The truth line above the cards stands
        // verbatim: no payment can be charged from the phone
        // in this build.
        for (door in DOORS) {
            val isKeySaved = keySaved(door.slot)
            val card = NovaScreens.v14Card(act, inner)
            val head = LinearLayout(act)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = android.view.Gravity.CENTER_VERTICAL
            val lt = NovaUi.text(act, door.name, 15f, act.theme.text)
            head.addView(lt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(
                NovaScreens.pillView(
                    act,
                    if (isKeySaved) "KEY SAVED" else "NOT CONNECTED",
                    if (isKeySaved) NovaScreens.PillTone.INFO else NovaScreens.PillTone.OFF
                )
            )
            card.addView(head)
            NovaScreens.bodyText(
                act, card,
                if (isKeySaved) "Key saved encrypted (••••${NovaVault.keyLast4(door.slot)}). No active service or payment operation uses it in this build."
                else "Not connected."
            )
            NovaScreens.mutedText(act, card, door.note)
            if (isKeySaved) {
                NovaScreens.dangerButton(act, card, "Remove saved ${door.name} key") {
                    NovaVault.removeKey(door.slot)
                    NovaJournal.logAction("Wallet key removed (${door.name}) — the saved credential was removed", "done")
                    refresh()
                }
                NovaScreens.secondaryButton(act, card, "Replace with a key entered securely") {
                    NovaChatDoors.beginKeyCapture(door.captureArg)
                    act.show("chat")
                }
            } else {
                NovaScreens.mutedText(act, card, "Provider sign-in is not configured in this build; it cannot return a credential here.")
                NovaScreens.secondaryButton(act, card, "Enter a key securely instead") {
                    // The chat secure capture asks in chat and
                    // stores this slot's value encrypted.
                    NovaChatDoors.beginKeyCapture(door.captureArg)
                    act.show("chat")
                }
            }
        }
    }

    // ---------- Secure credentials ----------

    // Inline-control state (the renderMemories G14 idiom):
    // held on the object across refresh() re-renders, keyed
    // by the record's id, never its render index; the editor
    // / confirm draws DURING the render directly under its
    // row.
    private var credEditingId: String = ""
    private var credArmedDeleteId: String = ""
    private var credShownIds: MutableSet<String> = mutableSetOf()
    private var credStatus: String = ""

    /** A3-27 (definition half): re-mask every revealed
     *  credential. Lane B1 calls this from show() whenever
     *  navigation lands somewhere other than the credentials
     *  page, so a password shown on one visit never renders
     *  in plain text on the next. */
    fun clearCredShown() {
        credShownIds.clear()
    }

    /** The logins array, with ids backfilled: records are
     *  keyed by id everywhere below, so a record that somehow
     *  has none gets one here (and the store is saved once). */
    private fun logins(): JSONArray {
        val arr = NovaStore.store().optJSONArray("logins")
            ?: JSONArray().also { NovaStore.store().put("logins", it) }
        var changed = false
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            if (rec.optString("id", "").isEmpty()) {
                rec.put("id", novaNewId())
                changed = true
            }
        }
        if (changed) NovaStore.saveNow()
        return arr
    }

    private fun findLogin(arr: JSONArray, id: String): JSONObject? {
        for (j in 0 until arr.length()) {
            val cand = arr.optJSONObject(j) ?: continue
            if (cand.optString("id", "") == id) return cand
        }
        return null
    }

    fun credentialsPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        // vc130 (the approved credentials form): the intro
        // is a card, each login is a card, and the add form
        // is a card — content and handlers unchanged.
        val introCard = NovaScreens.v14Card(act, inner)
        NovaScreens.mutedText(
            act, introCard,
            "Your website logins, kept encrypted on this phone and shown masked — tap Show to reveal one. In Agent Browser, Nova can offer a saved login only when the live address bar proves the exact saved site; you approve each use in chat. Passwords are never sent to the model, chat transcript, or journal."
        )
        if (credStatus.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, credStatus)
        }
        val arr = logins()
        if (arr.length() == 0) {
            NovaScreens.mutedText(act, inner, "No logins saved yet. Add the first one below.")
        }
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            val id = rec.optString("id", "")
            val site = rec.optString("site", "")
            val url = rec.optString("url", "")
            val user = rec.optString("user", "")
            val passToken = rec.optString("pass", "")
            val card = NovaScreens.v14Card(act, inner)
            NovaScreens.bodyText(act, card, site.ifEmpty { "(no site name)" }, 15f)
            if (url.isNotEmpty()) NovaScreens.mutedText(act, card, url)
            NovaScreens.bodyText(act, card, "Username: ${if (user.isNotEmpty()) user else "—"}")
            val shown = id.isNotEmpty() && credShownIds.contains(id)
            if (shown) {
                val plain = NovaVault.decryptValue(passToken)
                NovaScreens.bodyText(
                    act, inner,
                    "Password: ${if (plain.isNotEmpty()) plain else "(saved encrypted — it cannot be read back right now)"}"
                )
            } else {
                NovaScreens.bodyText(act, card, "Password: ••••••••")
            }
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            val showBtn = NovaScreens.styledButton(act)
            showBtn.text = if (shown) "Hide" else "Show"
            showBtn.setOnClickListener {
                if (id.isNotEmpty()) {
                    if (shown) credShownIds.remove(id) else credShownIds.add(id)
                    NovaActivityLedger.record("login-view", JSONObject().put("site", site)
                        .put("action", if (shown) "hide" else "reveal"))
                    refresh()
                }
            }
            row.addView(showBtn)
            val editBtn = NovaScreens.styledButton(act)
            editBtn.text = "Edit"
            editBtn.setOnClickListener {
                NovaActivityLedger.record("login-view", JSONObject().put("site", site).put("action", "edit-open"))
                credEditingId = id
                credArmedDeleteId = ""
                refresh()
            }
            row.addView(editBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            val delBtn = NovaScreens.styledButton(act)
            delBtn.text = "Delete"
            delBtn.setOnClickListener {
                credArmedDeleteId = id
                credEditingId = ""
                refresh()
            }
            row.addView(delBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            card.addView(row)
            if (id.isNotEmpty() && credEditingId == id) {
                val siteIn = NovaScreens.styledInput(act)
                siteIn.hint = "Site name"
                siteIn.setText(site)
                siteIn.setTextColor(act.theme.text)
                card.addView(siteIn)
                val urlIn = NovaScreens.styledInput(act)
                urlIn.hint = "URL (optional)"
                urlIn.setText(url)
                urlIn.setTextColor(act.theme.text)
                card.addView(urlIn)
                val userIn = NovaScreens.styledInput(act)
                userIn.hint = "Username"
                userIn.setText(user)
                userIn.setTextColor(act.theme.text)
                card.addView(userIn)
                val passIn = NovaScreens.styledInput(act)
                passIn.hint = "New password (leave blank to keep the saved one)"
                passIn.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                passIn.setTextColor(act.theme.text)
                card.addView(passIn)
                val editRow = LinearLayout(act)
                editRow.orientation = LinearLayout.HORIZONTAL
                val save = NovaScreens.styledButton(act)
                save.text = "Save login"
                save.setOnClickListener {
                    val newSite = siteIn.text.toString().trim()
                    if (newSite.isEmpty()) {
                        credStatus = "A site name is needed — nothing was changed."
                        refresh()
                        return@setOnClickListener
                    }
                    val target = findLogin(logins(), id) ?: return@setOnClickListener
                    val newPass = passIn.text.toString()
                    if (newPass.isNotEmpty()) {
                        val enc = NovaVault.encryptValue(newPass)
                        if (enc == null) {
                            credStatus = "That password could not be encrypted, so NOTHING was changed — the saved login is exactly as it was."
                            refresh()
                            return@setOnClickListener
                        }
                        target.put("pass", enc)
                    }
                    target.put("site", newSite)
                    target.put("url", urlIn.text.toString().trim())
                    target.put("user", userIn.text.toString().trim())
                    NovaStore.saveNow()
                    NovaJournal.logAction("Edited a saved login ($newSite)", "done")
                    credStatus = "Saved — the login for $newSite was updated."
                    credEditingId = ""
                    refresh()
                }
                editRow.addView(save)
                val cancelEdit = NovaScreens.styledButton(act)
                cancelEdit.text = "Cancel"
                cancelEdit.setOnClickListener {
                    credEditingId = ""
                    refresh()
                }
                editRow.addView(cancelEdit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                card.addView(editRow)
            }
            if (id.isNotEmpty() && credArmedDeleteId == id) {
                NovaScreens.bodyText(act, card, "Delete the login for $site? This cannot be undone from here.")
                val confirmRow = LinearLayout(act)
                confirmRow.orientation = LinearLayout.HORIZONTAL
                val yes = NovaScreens.styledButton(act)
                yes.text = "Yes, delete"
                yes.setOnClickListener {
                    val a = logins()
                    var idx = -1
                    for (j in 0 until a.length()) {
                        if (a.optJSONObject(j)?.optString("id", "") == credArmedDeleteId) { idx = j; break }
                    }
                    if (idx >= 0) a.remove(idx)
                    NovaStore.saveNow()
                    NovaJournal.logAction("Deleted a saved login ($site)", "done")
                    credStatus = "Deleted — the login for $site was removed."
                    credArmedDeleteId = ""
                    credShownIds.remove(id)
                    refresh()
                }
                confirmRow.addView(yes)
                val no = NovaScreens.styledButton(act)
                no.text = "Cancel"
                no.setOnClickListener {
                    credArmedDeleteId = ""
                    refresh()
                }
                confirmRow.addView(no, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                card.addView(confirmRow)
            }
        }
        val addCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, addCard, "Add a login", 15f)
        val siteIn = NovaScreens.styledInput(act)
        siteIn.hint = "Site name (e.g. GitHub)"
        siteIn.setTextColor(act.theme.text)
        siteIn.setHintTextColor(act.theme.muted)
        addCard.addView(siteIn)
        val urlIn = NovaScreens.styledInput(act)
        urlIn.hint = "URL (optional, e.g. https://github.com/login)"
        urlIn.setTextColor(act.theme.text)
        urlIn.setHintTextColor(act.theme.muted)
        addCard.addView(urlIn)
        val userIn = NovaScreens.styledInput(act)
        userIn.hint = "Username"
        userIn.setTextColor(act.theme.text)
        userIn.setHintTextColor(act.theme.muted)
        addCard.addView(userIn)
        val passIn = NovaScreens.styledInput(act)
        passIn.hint = "Password"
        passIn.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        passIn.setTextColor(act.theme.text)
        passIn.setHintTextColor(act.theme.muted)
        addCard.addView(passIn)
        NovaScreens.actionButton(act, addCard, "Save login") {
            val site = siteIn.text.toString().trim()
            val user = userIn.text.toString().trim()
            val pass = passIn.text.toString()
            if (site.isEmpty() || pass.isEmpty()) {
                credStatus = "A site name and a password are both needed — nothing was saved."
                refresh()
                return@actionButton
            }
            val enc = NovaVault.encryptValue(pass)
            if (enc == null) {
                credStatus = "That password could not be encrypted, so it was NOT saved. Nothing was written."
                refresh()
                return@actionButton
            }
            val a = logins()
            a.put(
                JSONObject()
                    .put("id", novaNewId())
                    .put("site", site)
                    .put("url", urlIn.text.toString().trim())
                    .put("user", user)
                    .put("pass", enc)
                    .put("ts", System.currentTimeMillis())
            )
            NovaStore.saveNow()
            NovaJournal.logAction("Saved a login ($site)", "done")
            credStatus = "Saved — the login for $site is in the encrypted store."
            refresh()
        }
    }
}
