package com.nova.agent

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executor
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * NovaLogin — the multi-account user login (owner orders
 * 2026-11-16 04:31 / 04:33 EST, fences F-L + F-M).
 *
 * Accounts live ON THIS PHONE ONLY. There is no Nova account
 * server, no sync, and no account follows the owner to another
 * phone — every surface this file renders says so plainly.
 *
 * Three layers:
 *  - [NovaPinCrypto]: salted PBKDF2 PIN hashing (pure JVM).
 *  - [NovaLoginLogic]: the pure account/gate logic over a
 *    registry JSONObject (pure JVM + java.io, host-fixture
 *    proven by tests/fixtures/LoginFixture.kt).
 *  - [NovaAccounts]: the production registry, persisted as ONE
 *    encrypted value in SecureKeyStore — the native vault whose
 *    values are NovaKeyVault "enc1:" AES-256-GCM tokens under
 *    the Android Keystore key (the vault of record; see
 *    SecureKeyStore.java). If the vault cannot be constructed,
 *    login fails CLOSED with an honest message — the registry
 *    is never written in plaintext.
 *
 * THE SEAL: each account's data lives in its OWN NovaStore
 * file (nova_store/accounts/<id>/nova_state_v1.json — see
 * NovaStore.initForAccount). Chats, memories, goals, ideas,
 * provider keys (settings.*Key enc1: tokens), settings, the
 * link secret and pairing ledgers, and model picks are all
 * fields of that per-account store, so a signed-in account's
 * NovaStore root physically contains only its own file's
 * bytes. The registry (names, emails, salted PIN hashes) is
 * the only shared structure, and it holds no account data.
 */

// ------------------------------------------------------------------
// PIN crypto: PBKDF2-HmacSHA256, per-account random salt.
// The PIN itself is never stored, logged, or journalled — only
// (salt, iterations, derived hash) in the encrypted registry.
// ------------------------------------------------------------------
object NovaPinCrypto {
    const val ITERATIONS = 50_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    fun newSalt(): ByteArray {
        val s = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(s)
        return s
    }

    fun hash(pin: String, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    /** Constant-time verify of a candidate PIN against a record. */
    fun verify(pin: String, saltB64: String, hashB64: String, iterations: Int): Boolean {
        if (pin.isEmpty() || saltB64.isEmpty() || hashB64.isEmpty()) return false
        val salt = try { Base64.getDecoder().decode(saltB64) } catch (e: Exception) { return false }
        val want = try { Base64.getDecoder().decode(hashB64) } catch (e: Exception) { return false }
        val got = hash(pin, salt, iterations)
        return MessageDigest.isEqual(got, want)
    }

    fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
}

// ------------------------------------------------------------------
// Pure account / gate logic over the registry JSONObject.
// Registry shape:
// { version:1, legacyAdoptedBy:"", session:"",
//   accounts:[ {id,name,email,phone,avatarColor,salt,pinHash,iterations,
//               biometric,createdAt,failCount,lastFailAt} ] }
// (phone joined the record in build 94 — the pair; absent
// on pre-94 records, which is the migration leg's input.)
// ------------------------------------------------------------------
object NovaLoginLogic {

    enum class Gate { CREATE_FIRST, PICKER, UNLOCKED }

    /** Avatar tile colours (ARGB) an account can wear; the tile
     *  shows the account name's initial. A photo icon is ALSO
     *  offered (Appearance build, owner 2026-11-24 13:51 EST):
     *  the create screen's circle is itself the upload door —
     *  a tap opens the system photo pick, the picked photo is
     *  held as the form's pending icon and lands on the new
     *  account at creation (NovaUserIcon, the same stored icon
     *  his account tiles and his messages read). The earlier
     *  "no photo at the gate" note is superseded by that order:
     *  the pick rides the activity's own result road, which
     *  exists before any face does. */
    val AVATAR_COLORS = listOf(
        0xFF426FD1.toInt(), // per-account identity colour — the avatar palette is identity colours, not a theme token (#426FD1 is no longer the primary token blue)
        0xFF0A1B3D.toInt(), // Nova navy (NovaTheme light tile)
        0xFF2F7D4F.toInt(), // green
        0xFF5E7A7C.toInt(), // teal
        0xFF7A4E8C.toInt(), // plum
        0xFFA97114.toInt(), // amber
        0xFF4A5568.toInt(), // slate
        0xFFB03A5B.toInt(), // rose
        0xFF000000.toInt(), // black — appended 2026-11-26 (owner: "black and white added to the rest of the colors I have"). APPEND-ONLY, here and forever: picks are stored on account records as palette indexes (avatarColor / hisFontColor / novaBubbleColor / novaFontColor), so the eight shipped entries never move and every saved pick keeps naming the same colour.
        0xFFFFFFFF.toInt()  // white — appended 2026-11-26, same order
    )

    /** A palette swatch's edge (2026-11-26, the black +
     *  white append): the stroke colour and width a swatch
     *  dot is drawn with, or null for no stroke. The eight
     *  shipped colours keep the shipped form exactly — the
     *  selection ring (the caller's [ring] colour at 2dp) on
     *  the picked dot, no edge on the rest. The two appended
     *  neutrals would vanish into the card behind them (a
     *  black dot on the dark card, a white dot on the light
     *  card), so they always carry an edge in the opposite
     *  readable ink (NovaUserIconLogic's pair): 1dp standing,
     *  the 2dp ring when picked — the ring in that same
     *  opposite ink, so it stays visible on a white swatch
     *  in both themes (the theme's text ink is white in the
     *  dark theme and would disappear on white). */
    fun swatchEdge(fill: Int, picked: Boolean, ring: Int): Pair<Int, Float>? {
        // The appended neutrals stand at indexes 8 and 9,
        // append-only forever (see AVATAR_COLORS).
        // vc223 §APPEARANCE-PICK: the picked width is 3.5f —
        // the shipped 2f ring read as part of the dot's own
        // edge on the owner's phone, so the selection never
        // showed; the picked dot now carries the heavy ring
        // AND the check the pickers draw over it (the
        // NovaSettingsLook dot rows), and the ring moves
        // with the pick because every pick repaints the page.
        val neutral = fill == AVATAR_COLORS[8] || fill == AVATAR_COLORS[9]
        if (!neutral) return if (picked) ring to 3.5f else null
        val edge = if (fill == AVATAR_COLORS[8]) NovaUserIconLogic.INK_LIGHT else NovaUserIconLogic.INK_DARK
        return edge to if (picked) 3.5f else 1f
    }

    /** The ink a letter glyph wears on a tile of [fill]
     *  (2026-11-26, the black + white append): [standing]
     *  — the caller's shipped ink — for the eight shipped
     *  colours, whose tiles render exactly as shipped. For
     *  the two appended neutrals the readable ink serves
     *  (NovaUserIconLogic.inkOn): a white tile cannot
     *  carry a white letter, and a black tile takes the
     *  light ink. Every letter-on-his-colour site (his
     *  icon, his profile tile, the picker tile, the
     *  create preview) resolves through here. */
    fun glyphInk(fill: Int, standing: Int): Int =
        if (fill == AVATAR_COLORS[8] || fill == AVATAR_COLORS[9]) NovaUserIconLogic.inkOn(fill) else standing

    /** A palette row's holder edge (dp): 40dp at the
     *  shipped eight (eight holders = 320dp, inside the
     *  gate's 340dp box); 34dp once the palette outgrows
     *  eight, so ten holders (340dp) still fit the box and
     *  the Appearance cards. The dot itself stays 30dp. */
    fun swatchHolderDp(): Int = if (AVATAR_COLORS.size <= 8) 40 else 34

    fun freshRegistry(): JSONObject = JSONObject()
        .put("version", 1)
        .put("legacyAdoptedBy", "")
        .put("session", "")
        .put("accounts", JSONArray())

    fun accounts(reg: JSONObject): JSONArray =
        reg.optJSONArray("accounts") ?: JSONArray().also { reg.put("accounts", it) }

    fun account(reg: JSONObject, id: String): JSONObject? {
        val arr = accounts(reg)
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            if (a.optString("id") == id) return a
        }
        return null
    }

    fun sessionId(reg: JSONObject): String = reg.optString("session", "")

    /** The gate decision — the ONLY states the face can open in. */
    fun gate(reg: JSONObject): Gate {
        val arr = accounts(reg)
        if (arr.length() == 0) return Gate.CREATE_FIRST
        val s = sessionId(reg)
        return if (s.isNotEmpty() && account(reg, s) != null) Gate.UNLOCKED else Gate.PICKER
    }

    fun validPinFormat(pin: String): Boolean = pin.length in 4..6 && pin.all { it.isDigit() }

    fun validEmail(email: String): Boolean {
        val e = email.trim()
        return e.contains("@") && e.contains(".") && e.length >= 5 && !e.contains(" ")
    }

    // ---------- the pair (build 94, owner orders 2026-11-28
    // 06:32–06:35 EST): an account IS its email + phone number
    // pair. The same pair brings the same account back; a new
    // pair is a fresh account, nothing tied to any other. The
    // registry record carries the pair as `email` + `phone`
    // (phone absent/empty on accounts created before the pair
    // — the migration leg in [resolvePair] binds the number
    // such an account's owner enters at his next sign-in).

    /** Email identity form: trimmed, lowercased. The stored
     *  record keeps the typed form; matching rides this. */
    fun normalizeEmail(email: String): String = email.trim().lowercase()

    /** Phone identity form: digits only (a leading + and any
     *  spacing/punctuation are presentation, not identity). */
    fun normalizePhone(phone: String): String = phone.filter { it.isDigit() }

    /** A phone number that can stand in a pair: 7–15 digits
     *  after normalization (national through full
     *  international length). */
    fun validPhone(phone: String): Boolean = normalizePhone(phone).length in 7..15

    /** The account carrying this email (identity form), or
     *  null — emails are unique across the registry: one
     *  email, one account, by the pair law. */
    fun accountByEmail(reg: JSONObject, email: String): JSONObject? {
        val want = normalizeEmail(email)
        if (want.isEmpty()) return null
        val arr = accounts(reg)
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            if (normalizeEmail(a.optString("email", "")) == want) return a
        }
        return null
    }

    /** How an entered (email, phone) pair stands against the
     *  registry — the sign-in code door's whole decision. */
    enum class PairStand { EXACT, MIGRATION, MISMATCH, NEW }

    /**
     * Resolve an entered pair:
     *  - EXACT — an account carries this email AND this
     *    number: the pair is that account.
     *  - MIGRATION — an account carries this email and NO
     *    number yet (created before the pair): the entered
     *    number binds to it at this sign-in.
     *  - MISMATCH — an account carries this email and a
     *    DIFFERENT number: the pair is not that account, and
     *    no fresh account may take its email.
     *  - NEW — no account carries this email: a fresh pair.
     */
    fun resolvePair(reg: JSONObject, email: String, phone: String): PairStand {
        val a = accountByEmail(reg, email) ?: return PairStand.NEW
        val held = normalizePhone(a.optString("phone", ""))
        if (held.isEmpty()) return PairStand.MIGRATION
        return if (held == normalizePhone(phone)) PairStand.EXACT else PairStand.MISMATCH
    }

    /** Bind a number to an account record (the migration
     *  leg's write, at the sign-in the number was entered).
     *  Refuses a malformed number and an account that
     *  already carries a different one — a bound pair never
     *  silently rebinds. */
    fun bindPhone(reg: JSONObject, id: String, phone: String): Boolean {
        val a = account(reg, id) ?: return false
        if (!validPhone(phone)) return false
        val held = normalizePhone(a.optString("phone", ""))
        if (held.isNotEmpty() && held != normalizePhone(phone)) return false
        a.put("phone", normalizePhone(phone))
        return true
    }

    /**
     * Create an account record on the registry. Returns the new
     * account, or null when the inputs do not pass (blank name,
     * malformed email, bad PIN format). Does NOT sign in —
     * session handling is the caller's explicit step.
     */
    fun createAccount(
        reg: JSONObject, name: String, email: String, pin: String,
        avatarColor: Int, biometric: Boolean, now: Long, idSuffix: String,
        phone: String = ""
    ): JSONObject? {
        val n = name.trim()
        if (n.isEmpty() || !validEmail(email) || !validPinFormat(pin)) return null
        // The pair (build 94): a number offered at creation
        // must be a real one, and an email already standing
        // on the registry is never duplicated — one email,
        // one account.
        if (phone.isNotEmpty() && !validPhone(phone)) return null
        if (accountByEmail(reg, email) != null) return null
        val salt = NovaPinCrypto.newSalt()
        val acct = JSONObject()
            .put("id", "acct" + now.toString(36) + idSuffix)
            .put("name", n)
            .put("email", email.trim())
            .put("phone", normalizePhone(phone))
            .put("avatarColor", avatarColor.coerceIn(0, AVATAR_COLORS.size - 1))
            .put("salt", NovaPinCrypto.b64(salt))
            .put("pinHash", NovaPinCrypto.b64(NovaPinCrypto.hash(pin, salt)))
            .put("iterations", NovaPinCrypto.ITERATIONS)
            .put("biometric", biometric)
            .put("createdAt", now)
            .put("failCount", 0)
            .put("lastFailAt", 0L)
        accounts(reg).put(acct)
        return acct
    }

    /**
     * Wrong-PIN backoff: attempts 1–2 are free; from the 3rd
     * consecutive failure the wait doubles — 5 s, 10 s, 20 s,
     * 40 s, capped at 60 s. There is NO permanent lockout: the
     * correct PIN always opens the account once the current
     * wait (never more than 60 s) has passed.
     */
    fun backoffRemainingMs(failCount: Int, lastFailAt: Long, now: Long): Long {
        if (failCount < 3 || lastFailAt <= 0L) return 0L
        val steps = minOf(failCount - 3, 4) // 5s,10s,20s,40s, then cap
        val window = minOf(60_000L, 5_000L shl steps)
        val left = window - (now - lastFailAt)
        return if (left > 0) left else 0L
    }

    data class Attempt(val ok: Boolean, val waitMs: Long, val reason: String)

    /**
     * One PIN attempt against an account. Mutates the record's
     * fail counters (never the PIN). A correct PIN during a
     * backoff window waits the window out (max 60 s) — stated
     * on the surface, never a brick.
     */
    fun attemptPin(reg: JSONObject, id: String, pin: String, now: Long): Attempt {
        val a = account(reg, id) ?: return Attempt(false, 0, "That account is not on this phone.")
        val wait = backoffRemainingMs(a.optInt("failCount", 0), a.optLong("lastFailAt", 0L), now)
        if (wait > 0) return Attempt(false, wait, "Too many wrong tries — wait ${wait / 1000 + 1} seconds and try again.")
        val ok = NovaPinCrypto.verify(
            pin, a.optString("salt", ""), a.optString("pinHash", ""),
            a.optInt("iterations", NovaPinCrypto.ITERATIONS)
        )
        return if (ok) {
            a.put("failCount", 0)
            a.put("lastFailAt", 0L)
            Attempt(true, 0, "")
        } else {
            a.put("failCount", a.optInt("failCount", 0) + 1)
            a.put("lastFailAt", now)
            Attempt(false, 0, "That PIN does not match this account.")
        }
    }

    /** Sign in: session := id. Only ever called after the
     *  account's own gate (PIN or biometric) has passed. */
    fun signIn(reg: JSONObject, id: String) {
        if (account(reg, id) != null) reg.put("session", id)
    }

    fun signOut(reg: JSONObject) {
        reg.put("session", "")
    }

    /**
     * The switcher rule: switching to a DIFFERENT account clears
     * the current session and returns the target id as the
     * pending gate — the target's own PIN/biometric must still
     * pass before signIn is called for it. Switching to the
     * account already signed in is a no-op (null).
     */
    fun beginSwitch(reg: JSONObject, targetId: String): String? {
        if (account(reg, targetId) == null) return null
        if (sessionId(reg) == targetId) return null
        signOut(reg)
        return targetId
    }

    /** Profile edit: writes the SAME registry record the login,
     *  picker, panel row and Her page read — honoured everywhere
     *  on next render/load. Blank name / malformed email refuse. */
    fun updateProfile(reg: JSONObject, id: String, name: String, email: String, avatarColor: Int): Boolean {
        val a = account(reg, id) ?: return false
        val n = name.trim()
        if (n.isEmpty() || !validEmail(email)) return false
        a.put("name", n)
        a.put("email", email.trim())
        a.put("avatarColor", avatarColor.coerceIn(0, AVATAR_COLORS.size - 1))
        return true
    }

    /** PIN change: the current PIN must verify first. */
    fun changePin(reg: JSONObject, id: String, currentPin: String, newPin: String): Boolean {
        val a = account(reg, id) ?: return false
        if (!validPinFormat(newPin)) return false
        val ok = NovaPinCrypto.verify(
            currentPin, a.optString("salt", ""), a.optString("pinHash", ""),
            a.optInt("iterations", NovaPinCrypto.ITERATIONS)
        )
        if (!ok) return false
        val salt = NovaPinCrypto.newSalt()
        a.put("salt", NovaPinCrypto.b64(salt))
        a.put("pinHash", NovaPinCrypto.b64(NovaPinCrypto.hash(newPin, salt)))
        a.put("iterations", NovaPinCrypto.ITERATIONS)
        a.put("failCount", 0)
        a.put("lastFailAt", 0L)
        return true
    }

    fun setBiometric(reg: JSONObject, id: String, enabled: Boolean) {
        account(reg, id)?.put("biometric", enabled)
    }

    /** Appearance colour pick (the Appearance build): the
     *  same palette as account creation, written to
     *  the SAME `avatarColor` field every surface reads —
     *  a pick here and a pick at creation are one pick.
     *  Coerced into the palette, as at creation. */
    fun setAvatarColor(reg: JSONObject, id: String, avatarColor: Int): Boolean {
        val a = account(reg, id) ?: return false
        a.put("avatarColor", avatarColor.coerceIn(0, AVATAR_COLORS.size - 1))
        return true
    }

    /** Message-colours write (owner orders 2026-11-26
     *  06:43–06:44 EST): one of the bubble-colour picks
     *  (NovaBubbleColourLogic's KEY_* fields) on the same
     *  account record the colour pick above rides. A
     *  palette index is coerced into the palette, as at
     *  creation; a negative index CLEARS the pick — the
     *  field is removed, so "no pick" is the record's
     *  absence, exactly the state a fresh record stands
     *  in (the Appearance card's Automatic dot writes
     *  this clear). */
    fun setBubblePick(reg: JSONObject, id: String, key: String, idx: Int): Boolean {
        val a = account(reg, id) ?: return false
        if (idx < 0) a.remove(key)
        else a.put(key, idx.coerceIn(0, AVATAR_COLORS.size - 1))
        return true
    }

    fun initialOf(name: String): String =
        name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"

    fun avatarColorOf(acct: JSONObject): Int =
        AVATAR_COLORS[acct.optInt("avatarColor", 0).coerceIn(0, AVATAR_COLORS.size - 1)]

    /**
     * Biometric offer rule (STRUCTURAL — the harness cannot run
     * a real fingerprint; see LoginFixture): the prompt is
     * offered only on API 29+ (BiometricManager), only when the
     * manager reports BIOMETRIC_SUCCESS (0), and only when the
     * account's own enrolment flag is on. Otherwise the button
     * hides and the PIN remains — never an error state.
     */
    fun biometricOffered(sdkInt: Int, managerCode: Int, accountFlag: Boolean): Boolean =
        sdkInt >= 29 && managerCode == 0 && accountFlag

    /**
     * MIGRATION / ADOPTION (F-M guard): the vc56-lineage store
     * file (nova_store/nova_state_v1.json) becomes the FIRST
     * account's store. The file is MOVED — not copied — into the
     * account's partition, so after adoption no legacy file
     * remains for any later account (or any legacy-path reader)
     * to see. Returns true only when a move actually happened:
     * never when the account already has a store, never when
     * there is no legacy file, and the registry's
     * legacyAdoptedBy flag (set by the caller) makes it one-shot
     * even if a legacy file later reappears.
     */
    fun adoptLegacyStore(filesDir: File, accountId: String): Boolean {
        val legacy = File(File(filesDir, NovaStore.STORE_DIR), NovaStore.STORE_FILE)
        if (!legacy.exists()) return false
        val dest = NovaStore.accountFile(filesDir, accountId)
        if (dest.exists()) return false
        dest.parentFile?.mkdirs()
        if (legacy.renameTo(dest)) return true
        // Cross-volume / odd-filesystem fallback: copy, verify
        // the length, then delete the original — the move
        // semantics (legacy gone) are the invariant.
        return try {
            legacy.copyTo(dest, overwrite = false)
            if (dest.length() == legacy.length()) {
                legacy.delete()
                true
            } else {
                dest.delete()
                false
            }
        } catch (e: Exception) {
            false
        }
    }
}

// ------------------------------------------------------------------
// Production registry: SecureKeyStore-backed (NovaKeyVault
// "enc1:" tokens in nova_vault_prefs). Fail-closed when the
// vault is unavailable — no plaintext registry fallback exists.
// ------------------------------------------------------------------
object NovaAccounts {
    private const val REGISTRY_KEY = "nova.accounts.registry.v1"

    @Volatile private var kv: SecureKeyStore? = null
    @Volatile var vaultUnavailable: Boolean = false
        private set
    @Volatile private var registry: JSONObject? = null

    /** His app files dir, captured at init — the icon copy
     *  lives in his account's store directory under it
     *  (NovaUserIconLogic.accountDir). */
    @Volatile private var appFilesDir: java.io.File? = null

    fun init(ctx: android.content.Context) {
        appFilesDir = ctx.applicationContext.filesDir
        if (registry != null) return
        kv = try {
            SecureKeyStore(ctx.applicationContext)
        } catch (e: Exception) {
            vaultUnavailable = true
            null
        }
        registry = load()
    }

    private fun load(): JSONObject {
        val store = kv ?: return NovaLoginLogic.freshRegistry()
        val raw = try {
            store.get(REGISTRY_KEY)
        } catch (e: Exception) {
            null
        }
        if (raw.isNullOrEmpty()) return NovaLoginLogic.freshRegistry()
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            NovaLoginLogic.freshRegistry()
        }
    }

    @Synchronized
    fun save() {
        val store = kv ?: return
        val reg = registry ?: return
        try {
            store.put(REGISTRY_KEY, reg.toString())
        } catch (e: Exception) {
            // A failed vault write leaves the in-memory registry
            // authoritative for this session; the next save
            // retries. Never falls back to plaintext.
        }
    }

    fun reg(): JSONObject = registry ?: NovaLoginLogic.freshRegistry().also { registry = it }

    fun gate(): NovaLoginLogic.Gate = NovaLoginLogic.gate(reg())

    fun accounts(): List<JSONObject> {
        val arr = NovaLoginLogic.accounts(reg())
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    fun sessionAccount(): JSONObject? {
        val id = NovaLoginLogic.sessionId(reg())
        return if (id.isEmpty()) null else NovaLoginLogic.account(reg(), id)
    }

    fun sessionId(): String = NovaLoginLogic.sessionId(reg())

    /**
     * ADOPTION (F-M guard), shared by both creation doors: the
     * very first account — and only the first — adopts the
     * lineage legacy store. The move itself is
     * NovaLoginLogic.adoptLegacyStore; this marks the registry
     * one-shot flag under that first account in EVERY outcome
     * (moved, no legacy file, or move failed), so a legacy file
     * can never be adopted by a later account. On a failed move
     * the file stays at the legacy path, unread by any account
     * store — named in close-login.md.
     */
    private fun adoptIfFirst(filesDir: File, reg: JSONObject, acct: JSONObject) {
        val isFirst = NovaLoginLogic.accounts(reg).length() <= 1
        if (!isFirst || reg.optString("legacyAdoptedBy", "").isNotEmpty()) return
        NovaLoginLogic.adoptLegacyStore(filesDir, acct.optString("id"))
        reg.put("legacyAdoptedBy", acct.optString("id"))
    }

    /**
     * Create an account and sign it in (Muse's way: creating
     * lands you inside). ADOPTION: see [adoptIfFirst] — it must
     * run BEFORE NovaStore loads this account's file.
     */
    fun createAccount(
        filesDir: File, name: String, email: String, pin: String,
        avatarColor: Int, biometric: Boolean, phone: String = ""
    ): JSONObject? {
        val reg = reg()
        val suffix = NovaPinCrypto.b64(NovaPinCrypto.newSalt()).filter { it.isLetterOrDigit() }.take(6)
        val acct = NovaLoginLogic.createAccount(
            reg, name, email, pin, avatarColor, biometric,
            System.currentTimeMillis(), suffix, phone
        ) ?: return null
        adoptIfFirst(filesDir, reg, acct)
        NovaLoginLogic.signIn(reg, acct.optString("id"))
        save()
        NovaJournal.logAction("Account created on this phone", "done")
        return acct
    }

    // ---------- Generic vault accessors ----------
    // Shared SecureKeyStore access for other systems' own keys
    // (e.g. the Workspace connect leg's pending-flow entry) —
    // values live in the SAME encrypted vault as the registry,
    // never in an account store file, never in plaintext.

    fun vaultPut(key: String, value: String) {
        try {
            kv?.put(key, value)
        } catch (e: Exception) {
        }
    }

    fun vaultGet(key: String): String? = try {
        kv?.get(key)
    } catch (e: Exception) {
        null
    }

    fun vaultRemove(key: String) {
        try {
            kv?.remove(key)
        } catch (e: Exception) {
        }
    }

    /** The pair resolution, for the sign-in code door. */
    fun resolvePair(email: String, phone: String): NovaLoginLogic.PairStand =
        NovaLoginLogic.resolvePair(reg(), email, phone)

    fun accountByEmail(email: String): JSONObject? =
        NovaLoginLogic.accountByEmail(reg(), email)

    /** The migration leg's bind: the number entered at a
     *  numberless account's sign-in becomes its pair's
     *  number, persisted + journalled like every account
     *  write. */
    fun bindPhone(id: String, phone: String): Boolean {
        val ok = NovaLoginLogic.bindPhone(reg(), id, phone)
        if (ok) {
            save()
            NovaJournal.logAction("Phone number bound to the account at sign-in", "done")
        }
        return ok
    }

    /** Code sign-in success (NovaSignInCode verified the
     *  code): the session opens for the pair's account —
     *  the same write the PIN road makes. */
    fun signInWithCode(id: String) {
        NovaLoginLogic.signIn(reg(), id)
        save()
        NovaJournal.logAction("Signed in with an email code", "done")
    }

    fun attemptPin(id: String, pin: String): NovaLoginLogic.Attempt {
        val r = NovaLoginLogic.attemptPin(reg(), id, pin, System.currentTimeMillis())
        if (r.ok) {
            NovaLoginLogic.signIn(reg(), id)
            NovaJournal.logAction("Signed in", "done")
        }
        save()
        return r
    }

    /** Biometric success at the framework prompt: the prompt
     *  itself was the gate; this only records the session. */
    fun signInBiometric(id: String) {
        NovaLoginLogic.signIn(reg(), id)
        save()
        NovaJournal.logAction("Signed in with fingerprint", "done")
    }

    fun signOut() {
        NovaLoginLogic.signOut(reg())
        save()
        NovaJournal.logAction("Signed out", "done")
    }

    fun beginSwitch(targetId: String): String? {
        val t = NovaLoginLogic.beginSwitch(reg(), targetId)
        if (t != null) save()
        return t
    }

    fun updateProfile(id: String, name: String, email: String, avatarColor: Int): Boolean {
        val ok = NovaLoginLogic.updateProfile(reg(), id, name, email, avatarColor)
        if (ok) {
            save()
            NovaJournal.logAction("Profile edited", "done")
        }
        return ok
    }

    fun changePin(id: String, currentPin: String, newPin: String): Boolean {
        val ok = NovaLoginLogic.changePin(reg(), id, currentPin, newPin)
        if (ok) {
            save()
            NovaJournal.logAction("Account PIN changed", "done")
        }
        return ok
    }

    fun setBiometric(id: String, enabled: Boolean) {
        NovaLoginLogic.setBiometric(reg(), id, enabled)
        save()
    }

    // ---------- His icon (Appearance build) ----------
    // The registry record is the one source of truth; the
    // photo copy + file discipline live in NovaUserIcon.
    // These wrappers persist and journal, like every other
    // account write above.

    /** The Appearance colour pick, on the signed-in
     *  account. One field — account and messages change
     *  together because both read it. */
    fun setAvatarColor(id: String, avatarColor: Int): Boolean {
        val ok = NovaLoginLogic.setAvatarColor(reg(), id, avatarColor)
        if (ok) {
            save()
            NovaJournal.logAction("Your colour changed", "done")
        }
        return ok
    }

    /** The message-colours picks (owner orders 2026-11-26
     *  06:43–06:44 EST), on the signed-in account — the
     *  same persist-and-journal discipline as the colour
     *  pick above. A negative index clears the pick back
     *  to automatic / the theme default. */
    fun setNovaBubbleColor(id: String, idx: Int): Boolean {
        val ok = NovaLoginLogic.setBubblePick(reg(), id, NovaBubbleColourLogic.KEY_HER_BG, idx)
        if (ok) {
            save()
            NovaJournal.logAction(
                if (idx < 0) "Nova's message colour back to the theme" else "Nova's message colour changed",
                "done"
            )
        }
        return ok
    }

    fun setHisFontColor(id: String, idx: Int): Boolean {
        val ok = NovaLoginLogic.setBubblePick(reg(), id, NovaBubbleColourLogic.KEY_HIS_FONT, idx)
        if (ok) {
            save()
            NovaJournal.logAction(
                if (idx < 0) "Your text colour back to automatic" else "Your text colour changed",
                "done"
            )
        }
        return ok
    }

    fun setNovaFontColor(id: String, idx: Int): Boolean {
        val ok = NovaLoginLogic.setBubblePick(reg(), id, NovaBubbleColourLogic.KEY_HER_FONT, idx)
        if (ok) {
            save()
            NovaJournal.logAction(
                if (idx < 0) "Nova's text colour back to automatic" else "Nova's text colour changed",
                "done"
            )
        }
        return ok
    }

    /** Copy a picked photo in as the signed-in account's
     *  icon (NovaUserIcon.applyPhoto does the crop/copy;
     *  the record field names the copy). */
    fun setIconPhoto(src: android.graphics.Bitmap): Boolean {
        val acct = sessionAccount() ?: return false
        val dir = appFilesDir ?: return false
        if (!NovaUserIcon.applyPhoto(dir, acct, src)) return false
        save()
        NovaJournal.logAction("Your photo set as your icon", "done")
        return true
    }

    /** The remove door: the copy is deleted, the field
     *  cleared — letter + colour stand again everywhere.
     *  Only the removal itself is journalled; nothing of
     *  the photo is kept. */
    fun removeIconPhoto(): Boolean {
        val acct = sessionAccount() ?: return false
        val dir = appFilesDir ?: return false
        if (!NovaUserIcon.removePhoto(dir, acct)) return false
        save()
        NovaJournal.logAction("Your photo icon removed", "done")
        return true
    }
}

// ------------------------------------------------------------------
// Biometric route: framework classes only (API 28+
// BiometricPrompt, API 29+ BiometricManager) — no androidx
// dependency enters the build. The prompt gates a session
// unlock only; no key material is created or unwrapped.
// ------------------------------------------------------------------
object NovaBiometric {
    /** BiometricManager.BIOMETRIC_SUCCESS == 0; -1 / other =
     *  unavailable or not enrolled (the button hides). */
    fun managerCode(act: Activity): Int {
        if (Build.VERSION.SDK_INT < 29) return -1
        return try {
            // Framework route: the manager is a system service
            // (androidx's BiometricManager.from() is NOT used —
            // no new dependency enters the build).
            val mgr = act.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
            @Suppress("DEPRECATION")
            mgr?.canAuthenticate() ?: -1
        } catch (e: Exception) {
            -1
        }
    }

    fun offered(act: Activity, acct: JSONObject): Boolean =
        NovaLoginLogic.biometricOffered(
            Build.VERSION.SDK_INT, managerCode(act), acct.optBoolean("biometric", false)
        )

    fun prompt(act: Activity, acct: JSONObject, onSuccess: () -> Unit, onFail: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 28) {
            onFail("Fingerprint unlock needs Android 9 or newer on this phone — use your PIN.")
            return
        }
        try {
            val executor: Executor = act.mainExecutor
            val prompt = android.hardware.biometrics.BiometricPrompt.Builder(act)
                .setTitle("Unlock Nova")
                .setSubtitle(acct.optString("name", ""))
                .setDescription("Use your fingerprint to sign in to this account on this phone.")
                .setNegativeButton(
                    "Use PIN", executor,
                    android.content.DialogInterface.OnClickListener { _, _ -> onFail("") }
                )
                .build()
            prompt.authenticate(
                android.os.CancellationSignal(), executor,
                object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        // Cancellation (incl. the "Use PIN"
                        // negative button, which the framework
                        // reports as USER_CANCELED) is not an
                        // error to report; other errors are said
                        // plainly and the PIN path stays open.
                        if (errorCode != android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                            errorCode != android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        ) {
                            onFail("Fingerprint did not work: ${errString ?: "try your PIN."}")
                        } else {
                            onFail("")
                        }
                    }
                }
            )
        } catch (e: Exception) {
            onFail("Fingerprint is not available on this phone — use your PIN.")
        }
    }
}

// ------------------------------------------------------------------
// The gate UI: picker / sign-in / create, in the approved
// Muse look (NovaTheme tokens + NovaUi furniture). Rendered
// as the activity's ONLY content while signed out — no face,
// no tabs, no drawer exist behind it.
// ------------------------------------------------------------------
object NovaLoginUi {

    private var mode: String = "picker" // picker | signin | create | code
    private var targetId: String = ""

    /** Build 94 (the pair): the create form's prefill, set
     *  by the code door when an entered pair turns out NEW —
     *  a fresh account starts at creation, carrying the pair
     *  its owner just typed. Cleared when the create form
     *  renders it and on every successful creation. */
    private var prefillEmail: String = ""
    private var prefillPhone: String = ""

    /** Appearance build: the create form's pending icon — a
     *  photo he picked by tapping the create screen's circle
     *  before the account exists. Held here (never written to
     *  disk in this state), applied to the new account by
     *  renderCreate's create leg the moment the account is
     *  created and signed in, and cleared on create, on
     *  leaving the create form, and whenever the gate renders
     *  a non-create mode. */
    private var pendingIcon: android.graphics.Bitmap? = null

    /** The activity's avatar-pick result hands the decoded
     *  photo here when no session account exists yet (the
     *  creation case); the caller re-renders the gate so the
     *  create form's circle shows it. */
    fun setPendingIcon(bmp: android.graphics.Bitmap) {
        pendingIcon = bmp
    }

    // ---------- DP-23 (V14 FACE): the lock-screen form ----------
    // v14 ground truth (index.html #lockscreen + .btn/.setin):
    // black ground, centred box; 64dp disc #26262B with a white
    // "N" 26sp/700; "Nova is locked" 22sp/700; the PIN field
    // centred at 22sp with wide letter-spacing on a #1C1C1E
    // field; error #FF453A; Unlock a full-width #0A84FF pill.
    // The gate is ALWAYS this dark form (the lock screen has no
    // light variant in v14), so these are literals, not theme
    // tokens — the signed-out gate also runs with the theme
    // flag reset to Light. Picker/create surfaces take the same
    // input/button forms (fields #1C1C1E, stroke #26262B class,
    // primaries #0A84FF). MACHINERY NOTE (DP-23): v14's lock
    // screen is single-account; the native gate is multi-
    // account, so renderSignIn adds a machinery-preserving
    // "Switch account" row under the Unlock pill whenever more
    // than one account exists (same picker render the old
    // "‹ All accounts" button drove — no new door).
    // vc70 LAYOUT-C AD-1 + P-3: the gate is NOT in the owner's
    // chartered stay-dark set (Terminal + Monitor only), so it
    // ships THEME-FOLLOWING: every LOCK_* name is now a live
    // read of the mode's NovaTheme token, exactly as the sweep
    // maps them. The LOCK_* names are KEPT as the single flip
    // point — a future stay-dark charter for the gate is a
    // one-block change here (point the reads at the stay-dark
    // token family) and nowhere else. (The owner's
    // stay-dark-vs-theme answer is still pending — see the
    // LAYOUT-C track NOTES ledger.)
    private val LOCK_TEXT: Int get() = NovaTheme.text()
    private val LOCK_MUTED: Int get() = NovaTheme.muted()
    private val LOCK_PRIMARY: Int get() = NovaTheme.primary()
    private val LOCK_ERR: Int get() = NovaTheme.danger()
    private val LOCK_FIELD: Int get() = NovaTheme.inputBg()
    private val LOCK_FIELD_STROKE: Int get() = NovaTheme.hairline()
    private val LOCK_CARD_STROKE: Int get() = NovaTheme.hairline()
    private val LOCK_ALT: Int get() = NovaTheme.secondaryFill()

    /** vc70 LAYOUT-C P-2 + AD-2: the gate's head mark is the
     *  real cleared logo artwork at 64dp — transparent, no
     *  disc, no substitute letter (the old hand-lettered "N"
     *  disc is deleted; the logo law forbids a redrawn mark).
     *  NovaUi.logoTile is the helper this file can reach with
     *  no new dependency: NovaLogin already builds on NovaUi
     *  throughout and never references NovaScreens. */
    private fun lockDisc(act: android.app.Activity): View {
        return NovaUi.logoTile(act, 64, 0)
    }

    /** A v14 gate input: #1C1C1E field, hairline stroke,
     *  radius 16, 12dp padding, theme ink on the theme ground. */
    private fun lockInput(act: android.app.Activity, hint: String): EditText {
        val e = EditText(act)
        e.hint = hint
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        e.setTextColor(LOCK_TEXT)
        e.setHintTextColor(LOCK_MUTED)
        e.isSingleLine = true
        e.background = NovaUi.flatInput(act, 16)
        val pad = NovaUi.dp(act, 12)
        e.setPadding(pad, pad, pad, pad)
        return e
    }

    /** The lock PIN field: centred, 22sp, wide letter-spacing
     *  (v14 #lock-pin letter-spacing:8px at 22px ≈ 0.36em).
     *  FIX-E (G2-N2): max length 6 — v14's maxlength="6" and
     *  the machinery's own cap (NovaLoginLogic.validPinFormat
     *  accepts 4..6 digits), not an invented number. */
    private fun lockPinInput(act: android.app.Activity): EditText {
        val e = lockInput(act, "PIN")
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22f)
        e.gravity = Gravity.CENTER
        e.letterSpacing = 0.36f
        e.filters = arrayOf(InputFilter.LengthFilter(6))
        return e
    }

    /** The primary pill: NovaUi.flatPrimary's fill
     *  (NovaTheme.primary) worn with the theme's own
     *  onPrimary ink, radius 999 — the pairing every other
     *  primary surface in the app uses. APPEARANCE FIX
     *  (owner report 2026-11-24: "I cant see the word
     *  create"): this builder hardcoded Color.WHITE for the
     *  label — a pre-vc99 leftover. Since vc99 the dark
     *  primary is #ECEEF0 (near-white), so in Dark mode the
     *  pill rendered WHITE TEXT ON A WHITE PILL and the
     *  "Create account" / "Unlock" label was invisible.
     *  NovaTheme.onPrimary() is mode-following precisely so
     *  this pairing can never invert again (dark ink on the
     *  light dark-mode fill, white on the charcoal light-
     *  mode fill — both >14:1, see NovaTheme's header). */
    private fun lockPrimary(act: android.app.Activity, label: String, onClick: () -> Unit): Button {
        val b = Button(act)
        b.text = label
        b.isAllCaps = false
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15.5f)
        b.setTextColor(NovaTheme.onPrimary())
        b.background = NovaUi.flatPrimary(act, 999)
        b.setOnClickListener { onClick() }
        return b
    }

    /** The v14 alt pill (.btn.alt): #3A3A3F, light ink. */
    private fun lockAlt(act: android.app.Activity, label: String, onClick: () -> Unit): Button {
        val b = Button(act)
        b.text = label
        b.isAllCaps = false
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15.5f)
        b.setTextColor(LOCK_TEXT)
        b.background = NovaUi.flatPanel(act, 999)
        b.setOnClickListener { onClick() }
        return b
    }

    fun show(act: android.app.Activity, onSignedIn: () -> Unit) {
        if (NovaAccounts.vaultUnavailable) {
            renderVaultDown(act, onSignedIn)
            return
        }
        mode = when {
            NovaAccounts.accounts().isEmpty() -> "create"
            targetId.isNotEmpty() && NovaAccounts.accounts().any { it.optString("id") == targetId } -> "signin"
            else -> "picker"
        }
        render(act, onSignedIn)
    }



    private fun shell(act: android.app.Activity): Pair<ScrollView, LinearLayout> {
        // DP-23: the gate ground is v14's lock-screen black in
        // every mode. The shell no longer carries the logo mark
        // + name header (the F-W header form): each gate surface
        // now opens with the lock form's own head — the 64dp
        // "N" disc on sign-in, the same disc over the picker /
        // create titles — per the DP-23 ruling. Account tiles
        // below keep each ACCOUNT's own avatar, as before.
        val scroll = ScrollView(act)
        // vc70 LAYOUT-C AD-1: the gate ground follows the theme
        // (was a hardcoded black in both modes).
        scroll.background = NovaUi.spaceGround(act, false)
        // FIX-E geometry (G2-N2): v14 #lockscreen is a centred
        // flex box (align-items:center; justify-content:center;
        // padding:24px) and .lock-box is width:min(92vw,340px).
        // The shell is therefore a full-viewport outer column
        // that CENTRES its one child both ways, and the child
        // handed to the renderers (the "box") is capped at
        // min(92% of the screen width, 340dp). Renderers keep
        // adding MATCH_PARENT-width rows — they now measure
        // against the capped box, not the full screen. Taller-
        // than-viewport content (the create form) still scrolls:
        // fillViewport only stretches the outer column to at
        // least the viewport height.
        scroll.isFillViewport = true
        val outer = LinearLayout(act)
        outer.orientation = LinearLayout.VERTICAL
        outer.gravity = Gravity.CENTER
        outer.setPadding(NovaUi.dp(act, 24), NovaUi.dp(act, 24), NovaUi.dp(act, 24), NovaUi.dp(act, 24))
        // F1 (vc66, owner A16 screenshots, 2026-11-17): the gate
        // REPLACES the activity's content view (every renderer
        // below ends in act.setContentView(scroll)), so the face
        // root's insets listener — and with it the whole F3/F1
        // chrome flow — is detached while the gate shows, and
        // nothing padded this shell at all: on a tall gate form
        // (create account) the last controls could sit under
        // the navigation bar, and the first under the status
        // bar. The shell therefore carries its OWN insets
        // listener: top/bottom padding become the designed
        // 24dp GROWN by the system insets through the same
        // NovaInsets decision the face uses (max, never a sum —
        // the IME inset already covers the nav strip). The
        // values are seeded from the activity's captured insets
        // so a gate built after the face's first dispatch is
        // padded correctly even before this listener fires.
        // Insets are returned unconsumed, as on the face root.
        val basePad = NovaUi.dp(act, 24)
        fun padGate(sysTop: Int, sysBottom: Int, imeBottom: Int) {
            outer.setPadding(
                basePad,
                NovaInsets.bottomPadding(sysTop, 0, basePad),
                basePad,
                NovaInsets.bottomPadding(sysBottom, imeBottom, basePad)
            )
        }
        padGate((act as? NovaMainActivity)?.sysTopInsetPx() ?: 0, (act as? NovaMainActivity)?.sysBottomInsetPx() ?: 0, (act as? NovaMainActivity)?.imeBottomPx() ?: 0)
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val sb = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
                padGate(sb.top, if (act.applicationInfo.targetSdkVersion >= 35) sb.bottom else 0, ime.bottom)
            } else {
                @Suppress("DEPRECATION")
                padGate(insets.systemWindowInsetTop, if (act.applicationInfo.targetSdkVersion >= 35) insets.systemWindowInsetBottom else 0, 0)
            }
            insets
        }
        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        inner.gravity = Gravity.CENTER_HORIZONTAL
        val boxWidth = minOf(
            (act.resources.displayMetrics.widthPixels * 0.92f).toInt(),
            NovaUi.dp(act, 340)
        )
        outer.addView(inner, LinearLayout.LayoutParams(boxWidth, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.addView(outer, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return scroll to inner
    }

    private fun honestyLine(act: android.app.Activity, inner: LinearLayout) {
        val tv = NovaUi.text(
            act,
            "Accounts live on this phone only, in Nova's encrypted vault. " +
                "There is no Nova account server — an account does not follow you to another phone.",
            12.5f, LOCK_MUTED
        )
        tv.gravity = Gravity.CENTER
        tv.setPadding(0, NovaUi.dp(act, 12), 0, NovaUi.dp(act, 8))
        inner.addView(tv)
    }

    private fun avatarView(act: android.app.Activity, acct: JSONObject, sizeDp: Int): View {
        // Appearance build: when he has set a photo icon it
        // stands here too — the picker tile is the account,
        // and the account is what his messages wear (one
        // icon, one source: NovaUserIcon). No photo → the
        // standing letter + colour tile, unchanged.
        NovaUserIcon.photoViewOrNull(act, acct, sizeDp)?.let { return it }
        val tv = NovaUi.text(
            act, NovaLoginLogic.initialOf(acct.optString("name", "")),
            if (sizeDp >= 52) 22f else 16f,
            NovaLoginLogic.glyphInk(NovaLoginLogic.avatarColorOf(acct), Color.WHITE), bold = true
        )
        tv.gravity = Gravity.CENTER
        tv.background = NovaUi.circle(act, NovaLoginLogic.avatarColorOf(acct))
        tv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, sizeDp), NovaUi.dp(act, sizeDp))
        return tv
    }

    private fun shake(v: View) {
        // A4-13: amplitudes are density-scaled dp, not raw pixels.
        val amp = NovaUi.dp(v.context, 8).toFloat()
        val anim = android.view.animation.TranslateAnimation(-amp, amp, 0f, 0f)
        anim.duration = 60
        anim.repeatCount = 3
        anim.repeatMode = android.view.animation.Animation.REVERSE
        v.startAnimation(anim)
    }

    private fun render(act: android.app.Activity, onSignedIn: () -> Unit) {
        // A pending creation icon belongs to the create form
        // alone; any other mode rendering drops it.
        if (mode != "create") pendingIcon = null
        when (mode) {
            "create" -> renderCreate(act, onSignedIn)
            "signin" -> renderSignIn(act, onSignedIn)
            "code" -> renderCodeSignIn(act, onSignedIn)
            else -> renderPicker(act, onSignedIn)
        }
    }

    private fun renderVaultDown(act: android.app.Activity, onSignedIn: () -> Unit) {
        val (scroll, inner) = shell(act)
        val msg = NovaUi.text(
            act,
            "Nova's encrypted vault is not available on this phone, so sign-in cannot open. " +
                "Your accounts and data are untouched — try restarting Nova; if this keeps happening, the phone's key store needs attention.",
            14f, LOCK_TEXT
        )
        msg.gravity = Gravity.CENTER
        inner.addView(msg)
        // A3-23: not a dead end — Try again re-runs the gate
        // (the vault check re-evaluates in show()).
        val retry = lockPrimary(act, "Try again") {
            show(act, onSignedIn)
        }
        val retryLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        retryLp.topMargin = NovaUi.dp(act, 16)
        inner.addView(retry, retryLp)
        act.setContentView(scroll)
    }

    private fun renderPicker(act: android.app.Activity, onSignedIn: () -> Unit) {
        val (scroll, inner) = shell(act)
        // DP-23: the picker keeps its machinery and takes the
        // lock form's head (disc + 22sp/700 title) and rows
        // (#1C1C1E cards, #26262B stroke, radius 16).
        inner.addView(lockDisc(act))
        val head = NovaUi.text(act, "Choose an account", 22f, LOCK_TEXT, bold = true)
        head.gravity = Gravity.CENTER
        head.setPadding(0, NovaUi.dp(act, 16), 0, 0)
        inner.addView(head)
        honestyLine(act, inner)
        for (acct in NovaAccounts.accounts()) {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = NovaUi.flatInput(act, 16)
            row.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 12), NovaUi.dp(act, 16), NovaUi.dp(act, 12))
            val rowLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            rowLp.topMargin = NovaUi.dp(act, 12)
            row.addView(avatarView(act, acct, 44))
            val texts = LinearLayout(act)
            texts.orientation = LinearLayout.VERTICAL
            texts.addView(NovaUi.text(act, acct.optString("name", ""), 15.5f, LOCK_TEXT, bold = true))
            texts.addView(NovaUi.text(act, acct.optString("email", ""), 13f, LOCK_MUTED))
            val textsLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            textsLp.leftMargin = NovaUi.dp(act, 12)
            row.addView(texts, textsLp)
            val id = acct.optString("id")
            row.setOnClickListener {
                targetId = id
                mode = "signin"
                render(act, onSignedIn)
            }
            inner.addView(row, rowLp)
        }
        val create = lockAlt(act, "Create account") {
            mode = "create"
            render(act, onSignedIn)
        }
        val createLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        createLp.topMargin = NovaUi.dp(act, 16)
        inner.addView(create, createLp)
        // Build 94 (the pair): the email-code door — an
        // account is its email + phone number, and the code
        // goes to the email. Same lock form, its own render.
        val codeDoor = lockAlt(act, "Sign in with an email code") {
            mode = "code"
            render(act, onSignedIn)
        }
        val codeLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        codeLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(codeDoor, codeLp)
        act.setContentView(scroll)
    }

    /**
     * THE EMAIL-CODE SIGN-IN (build 94, owner orders
     * 2026-11-28 06:32–06:36 EST): email + phone number
     * fields; "Email me the code" resolves the pair
     * (NovaLoginLogic.resolvePair) —
     *  - EXACT / MIGRATION: a 6-digit code is issued
     *    (NovaSignInCodes — hash only, 10 minutes,
     *    single-use, 5 attempts) and sent to the pair's
     *    email through her standing mail road
     *    (NovaMail.sendMessage). The target account's own
     *    store is loaded for the send (the NovaCron
     *    pattern: initForAccount by id), so the code rides
     *    that account's own mail connection — no other
     *    account's road is touched. A refused send revokes
     *    the code and names the refusal on this form.
     *  - MIGRATION completes at the successful verify: the
     *    entered number binds to the numberless account
     *    (NovaAccounts.bindPhone), its data whole.
     *  - MISMATCH: refused plainly — that email's account
     *    carries a different number.
     *  - NEW: no code is sent; a fresh account starts at
     *    creation, and this form hands the pair it holds
     *    to the create form as its prefill.
     * The code's value appears ONLY in the outgoing email
     * — never on this surface, never in a log.
     */
    private fun renderCodeSignIn(act: android.app.Activity, onSignedIn: () -> Unit) {
        val (scroll, inner) = shell(act)
        inner.addView(lockDisc(act))
        val head = NovaUi.text(act, "Sign in with a code", 22f, LOCK_TEXT, bold = true)
        head.gravity = Gravity.CENTER
        head.setPadding(0, NovaUi.dp(act, 16), 0, 0)
        inner.addView(head)
        val sub = NovaUi.text(act, "Your email and phone number together are your account. The code goes to the email.", 14.5f, LOCK_MUTED)
        sub.gravity = Gravity.CENTER
        sub.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        inner.addView(sub)
        honestyLine(act, inner)
        val email = lockInput(act, "Email")
        email.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val emailLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        emailLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(email, emailLp)
        val phone = lockInput(act, "Phone number")
        phone.inputType = android.text.InputType.TYPE_CLASS_PHONE
        val phoneLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        phoneLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(phone, phoneLp)
        val status = NovaUi.text(act, "", 14f, LOCK_ERR)
        status.gravity = Gravity.CENTER
        status.minHeight = NovaUi.dp(act, 20)
        status.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        inner.addView(status)
        var sending = false
        val send = lockPrimary(act, "Email me the code") {
            val em = email.text.toString()
            val ph = phone.text.toString()
            when {
                sending -> {}
                !NovaLoginLogic.validEmail(em) -> status.text = "That email does not look complete — check it and try again."
                !NovaLoginLogic.validPhone(ph) -> status.text = "That phone number does not look complete — it stands with the email as your account."
                else -> {
                    val stand = NovaAccounts.resolvePair(em, ph)
                    when (stand) {
                        NovaLoginLogic.PairStand.MISMATCH ->
                            status.text = "That email's account carries a different phone number — the pair does not match. Nothing was sent."
                        NovaLoginLogic.PairStand.NEW ->
                            status.text = "That email and number are a new pair — a fresh account starts at creation, below."
                        else -> {
                            val target = NovaAccounts.accountByEmail(em)
                            if (target == null) {
                                status.text = "That account is not on this phone. Nothing was sent."
                            } else {
                                sending = true
                                status.text = "Sending the code…"
                                val code = NovaSignInCode.newCode()
                                NovaSignInCodes.issue(em, ph, code)
                                val targetIdForSend = target.optString("id")
                                Thread {
                                    try {
                                        NovaStore.initForAccount(act.filesDir, targetIdForSend)
                                    } catch (e: Exception) {
                                        // BUILD 95: a failed account
                                        // load before the code send is
                                        // journalled, never swallowed —
                                        // the send below would otherwise
                                        // ride the wrong mail connection
                                        // in silence.
                                        try {
                                            NovaJournal.write(
                                                "account", "sign-in-store-load-failed",
                                                "The target account's store could not be loaded before the sign-in code send: ${e.message ?: e.javaClass.simpleName}"
                                            )
                                        } catch (e2: Exception) {
                                        }
                                    }
                                    val r = try {
                                        NovaMail.sendMessage(
                                            NovaLoginLogic.normalizeEmail(em),
                                            "Your Nova sign-in code",
                                            "Your Nova sign-in code is $code\n\nIt lasts 10 minutes and works once. If you did not ask for it, ignore this email — nothing has changed on your phone."
                                        )
                                    } catch (e: Exception) {
                                        NovaMail.SendMessageResult.Refused("Email not sent — the mail road failed: ${e.message ?: e.javaClass.simpleName}")
                                    }
                                    act.runOnUiThread {
                                        sending = false
                                        when (r) {
                                            is NovaMail.SendMessageResult.Ok ->
                                                status.text = "Code sent — check that email, then type the code below. It lasts 10 minutes."
                                            is NovaMail.SendMessageResult.Refused -> {
                                                NovaSignInCodes.revoke(em, ph)
                                                // BUILD 95: the code email
                                                // that didn't go out records
                                                // its hit on the mail road's
                                                // own blocker.
                                                NovaBlockerLog.programHit(
                                                    "mail-not-sent", "sign-in code mail", r.text,
                                                    "send the sign-in code", "the email did not go out"
                                                )
                                                status.text = r.text
                                            }
                                        }
                                    }
                                }.start()
                            }
                        }
                    }
                }
            }
        }
        val sendLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sendLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(send, sendLp)
        val code = lockInput(act, "Code from the email")
        code.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        code.filters = arrayOf(InputFilter.LengthFilter(6))
        val codeLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        codeLp.topMargin = NovaUi.dp(act, 16)
        inner.addView(code, codeLp)
        val signIn = lockPrimary(act, "Sign in with the code") {
            val em = email.text.toString()
            val ph = phone.text.toString()
            val entered = code.text.toString().trim()
            when {
                !NovaLoginLogic.validEmail(em) || !NovaLoginLogic.validPhone(ph) ->
                    status.text = "Enter the same email and phone number the code was sent for."
                entered.length != NovaSignInCode.CODE_DIGITS ->
                    status.text = "The code is ${NovaSignInCode.CODE_DIGITS} digits — check the email and type it whole."
                else -> {
                    val target = NovaAccounts.accountByEmail(em)
                    if (target == null) {
                        status.text = "That account is not on this phone."
                    } else {
                        when (NovaSignInCodes.verify(em, ph, entered)) {
                            NovaSignInCode.Verdict.OK -> {
                                val id = target.optString("id")
                                if (NovaAccounts.resolvePair(em, ph) == NovaLoginLogic.PairStand.MIGRATION) {
                                    NovaAccounts.bindPhone(id, ph)
                                }
                                NovaAccounts.signInWithCode(id)
                                targetId = ""
                                onSignedIn()
                            }
                            NovaSignInCode.Verdict.WRONG -> {
                                val left = NovaSignInCodes.attemptsLeft(em, ph)
                                status.text = "That code does not match — ${if (left > 0) "$left tries left." else "ask for a new code."}"
                                shake(code)
                            }
                            NovaSignInCode.Verdict.EXPIRED ->
                                status.text = "That code has expired — ask for a new one above."
                            NovaSignInCode.Verdict.EXHAUSTED ->
                                status.text = "Too many wrong tries — that code is spent. Ask for a new one above."
                            NovaSignInCode.Verdict.NONE ->
                                status.text = "No code stands for that pair — ask for one above first."
                        }
                    }
                }
            }
        }
        val signInLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        signInLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(signIn, signInLp)
        val create = lockAlt(act, "Create a fresh account") {
            prefillEmail = email.text.toString().trim()
            prefillPhone = phone.text.toString().trim()
            mode = "create"
            render(act, onSignedIn)
        }
        val createLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        createLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(create, createLp)
        val back = lockAlt(act, "‹ All accounts") {
            mode = "picker"
            render(act, onSignedIn)
        }
        val backLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        backLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(back, backLp)
        act.setContentView(scroll)
    }

    private fun renderSignIn(act: android.app.Activity, onSignedIn: () -> Unit) {
        val acct = NovaAccounts.accounts().firstOrNull { it.optString("id") == targetId }
        if (acct == null) {
            mode = "picker"
            render(act, onSignedIn)
            return
        }
        val (scroll, inner) = shell(act)
        // DP-23: the sign-in surface IS v14's lock screen —
        // disc, "Nova is locked", the PIN line, centred PIN
        // field, #FF453A error, #0A84FF Unlock pill. The
        // account's name · email line stays under the subtitle
        // (multi-account context the single-account v14 form
        // does not carry), and the honesty line stays.
        inner.addView(lockDisc(act))
        val welcome = NovaUi.text(act, "Nova is locked", 22f, LOCK_TEXT, bold = true)
        welcome.gravity = Gravity.CENTER
        welcome.setPadding(0, NovaUi.dp(act, 16), 0, 0)
        inner.addView(welcome)
        val sub = NovaUi.text(act, "Enter your PIN to continue.", 14.5f, LOCK_MUTED)
        sub.gravity = Gravity.CENTER
        sub.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        inner.addView(sub)
        val who = NovaUi.text(act, "${acct.optString("name", "")} · ${acct.optString("email", "")}", 13.5f, LOCK_MUTED)
        who.gravity = Gravity.CENTER
        inner.addView(who)
        honestyLine(act, inner)
        val pin = lockPinInput(act)
        pin.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        inner.addView(pin, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val status = NovaUi.text(act, "", 14f, LOCK_ERR)
        status.gravity = Gravity.CENTER
        // FIX-E (G2-N2): v14 #lock-err{min-height:20px} — the
        // empty error line reserves its height so the Unlock
        // pill does not jump when an error appears.
        status.minHeight = NovaUi.dp(act, 20)
        status.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        inner.addView(status)
        val unlock = lockPrimary(act, "Unlock") {
            val r = NovaAccounts.attemptPin(acct.optString("id"), pin.text.toString().trim())
            if (r.ok) {
                targetId = ""
                onSignedIn()
            } else {
                status.text = r.reason
                shake(pin)
                pin.setText("")
            }
        }
        val unlockLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        unlockLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(unlock, unlockLp)
        // DP-23 MACHINERY NOTE: the switch-account row — v14's
        // lock screen is single-account, so the multi-account
        // door rides as a plain row directly under the Unlock
        // pill, only when more than one account exists. It
        // drives the SAME picker render the old "‹ All
        // accounts" button drove; no machinery changes.
        if (NovaAccounts.accounts().size > 1) {
            val switchRow = NovaUi.text(act, "Switch account", 14.5f, LOCK_PRIMARY, bold = true)
            switchRow.gravity = Gravity.CENTER
            switchRow.setPadding(0, NovaUi.dp(act, 12), 0, NovaUi.dp(act, 4))
            switchRow.setOnClickListener {
                mode = "picker"
                render(act, onSignedIn)
            }
            inner.addView(switchRow)
        }
        if (NovaBiometric.offered(act, acct)) {
            // Biometric keeps its placement (after Unlock) and
            // behaviour; only its paint takes the lock form.
            val bio = lockAlt(act, "Use fingerprint") {
                NovaBiometric.prompt(act, acct,
                    onSuccess = {
                        NovaAccounts.signInBiometric(acct.optString("id"))
                        targetId = ""
                        onSignedIn()
                    },
                    onFail = { msg -> if (msg.isNotEmpty()) status.text = msg }
                )
            }
            val bioLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            bioLp.topMargin = NovaUi.dp(act, 12)
            inner.addView(bio, bioLp)
        } else if (acct.optBoolean("biometric", false)) {
            val note = NovaUi.text(act, "Fingerprint is not available or not enrolled on this phone — your PIN still opens Nova.", 12.5f, LOCK_MUTED)
            note.gravity = Gravity.CENTER
            note.setPadding(0, NovaUi.dp(act, 8), 0, 0)
            inner.addView(note)
        }
        act.setContentView(scroll)
    }

    private fun renderCreate(act: android.app.Activity, onSignedIn: () -> Unit) {
        val (scroll, inner) = shell(act)
        val first = NovaAccounts.accounts().isEmpty()
        // DP-23: same lock-form head as the picker (disc +
        // 22sp/700 title); the form below takes v14 inputs.
        inner.addView(lockDisc(act))
        val head = NovaUi.text(act, if (first) "Create your account" else "Create account", 22f, LOCK_TEXT, bold = true)
        head.gravity = Gravity.CENTER
        head.setPadding(0, NovaUi.dp(act, 16), 0, 0)
        inner.addView(head)
        honestyLine(act, inner)
        var colorIdx = 0
        // Avatar preview + colour choices. The circle IS the
        // upload door (owner, 2026-11-24 13:51 EST: "it
        // becomes the first letter of your name at first, or
        // u can upload it in the beginning... if u want to
        // change it just tap the icon and u can upload one"):
        // the letter on his colour is the default; a tap on
        // the circle opens the photo pick, and a picked photo
        // stands in the circle in the letter's place (held as
        // the form's pending icon until the account exists).
        // The preview letter's standing ink, bound once
        // (2026-11-26): the dot tap below re-reads it
        // through the glyph-ink seam on every pick.
        val previewInk = Color.WHITE
        val preview = NovaUi.text(act, "?", 22f, previewInk, bold = true)
        preview.gravity = Gravity.CENTER
        preview.background = NovaUi.circle(act, NovaLoginLogic.AVATAR_COLORS[0])
        val photoView = android.widget.ImageView(act)
        photoView.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        photoView.contentDescription = "Your photo"
        photoView.visibility = View.GONE
        val avatarBox = android.widget.FrameLayout(act)
        val avatarFill = android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        avatarBox.addView(preview, avatarFill)
        avatarBox.addView(photoView, avatarFill)
        avatarBox.setOnClickListener {
            val main = act as? NovaMainActivity
            if (main != null) main.startAvatarIconPick() else try {
                act.startActivityForResult(
                    android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                        .setType("image/*")
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        .putExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, true),
                    NovaMainActivity.AVATAR_PICK_REQUEST)
            } catch (e: Exception) { }
        }
        inner.addView(avatarBox, LinearLayout.LayoutParams(NovaUi.dp(act, 64), NovaUi.dp(act, 64)))
        val avatarCaption = NovaUi.text(act, "", 12.5f, LOCK_MUTED)
        avatarCaption.gravity = Gravity.CENTER
        avatarCaption.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        inner.addView(avatarCaption)
        val avatarRemove = NovaUi.text(act, "Remove photo", 12.5f, LOCK_ERR)
        avatarRemove.gravity = Gravity.CENTER
        avatarRemove.setPadding(0, NovaUi.dp(act, 4), 0, 0)
        avatarRemove.visibility = View.GONE
        inner.addView(avatarRemove)
        fun paintAvatar() {
            val bmp = pendingIcon
            if (bmp != null) {
                photoView.setImageBitmap(NovaUserIcon.circleBitmap(bmp))
                photoView.visibility = View.VISIBLE
                preview.visibility = View.GONE
                avatarCaption.text = "Your photo — tap the circle to change it. Your colour still backs your letter."
                avatarRemove.visibility = View.VISIBLE
            } else {
                photoView.visibility = View.GONE
                preview.visibility = View.VISIBLE
                avatarCaption.text = "Tap the circle to add your photo — or keep your letter."
                avatarRemove.visibility = View.GONE
            }
        }
        avatarRemove.setOnClickListener {
            pendingIcon = null
            paintAvatar()
        }
        paintAvatar()
        val name = lockInput(act, "Your name")
        name.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val nameLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        nameLp.topMargin = NovaUi.dp(act, 16)
        inner.addView(name, nameLp)
        name.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                preview.text = NovaLoginLogic.initialOf(s?.toString() ?: "")
            }
        })
        val colorsRow = LinearLayout(act)
        colorsRow.orientation = LinearLayout.HORIZONTAL
        colorsRow.gravity = Gravity.CENTER
        colorsRow.setPadding(0, NovaUi.dp(act, 12), 0, 0)
        // UI S-5 fix: the selection ring must MOVE with the pick
        // — keep every dot view and, on any tap, re-apply EVERY
        // dot's background (ring on the picked dot, none on the
        // rest). Before, only the preview was repainted and the
        // ring stayed on dot 0 forever.
        val dots = mutableListOf<View>()
        fun paintDots() {
            for ((di, dc) in NovaLoginLogic.AVATAR_COLORS.withIndex()) {
                // 2026-11-26: the edge comes from
                // NovaLoginLogic.swatchEdge — the shipped
                // ring form for the eight, an always-on
                // opposite-ink edge for black and white.
                val edge = NovaLoginLogic.swatchEdge(dc, di == colorIdx, LOCK_TEXT)
                dots[di].background = NovaUi.circle(act, dc, edge?.first, edge?.second ?: 2f)
            }
        }
        for ((idx, color) in NovaLoginLogic.AVATAR_COLORS.withIndex()) {
            // vc70 LAYOUT-C AD-3: the HIT AREA is 40x40dp; the
            // visible dot stays 30dp, centred in its holder. The
            // holder carries no side margins — eight 40dp
            // holders are 320dp, inside the gate's 340dp box.
            // 2026-11-26: the holder edge now comes from
            // NovaLoginLogic.swatchHolderDp() — still 40dp at
            // eight colours, 34dp at ten, so the appended
            // black and white holders fit the same box.
            val dot = View(act)
            val holder = android.widget.FrameLayout(act)
            val dotLp = android.widget.FrameLayout.LayoutParams(NovaUi.dp(act, 30), NovaUi.dp(act, 30))
            dotLp.gravity = Gravity.CENTER
            holder.addView(dot, dotLp)
            holder.setOnClickListener {
                colorIdx = idx
                preview.background = NovaUi.circle(act, color)
                // 2026-11-26: the preview's letter follows
                // the pick through the glyph-ink seam, so a
                // white pick never carries a white letter.
                preview.setTextColor(NovaLoginLogic.glyphInk(color, previewInk))
                paintDots()
            }
            dots.add(dot)
            colorsRow.addView(holder, LinearLayout.LayoutParams(NovaUi.dp(act, NovaLoginLogic.swatchHolderDp()), NovaUi.dp(act, NovaLoginLogic.swatchHolderDp())))
        }
        paintDots()
        inner.addView(colorsRow)
        val email = lockInput(act, "Email")
        email.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        if (prefillEmail.isNotEmpty()) email.setText(prefillEmail)
        val emailLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        emailLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(email, emailLp)
        // Build 94 (the pair): the number stands with the
        // email as the account. Offered at creation (the
        // code door's prefill lands here); an account
        // created without one binds the number its owner
        // enters at his next code sign-in (the migration
        // leg), never silently.
        val phone = lockInput(act, "Phone number (with your email, your account)")
        phone.inputType = android.text.InputType.TYPE_CLASS_PHONE
        if (prefillPhone.isNotEmpty()) phone.setText(prefillPhone)
        val phoneLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        phoneLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(phone, phoneLp)
        prefillEmail = ""
        prefillPhone = ""
        val pin = lockInput(act, "Set a PIN (4–6 digits)")
        pin.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        // A3-21: same 6-digit cap as the sign-in lockPinInput.
        pin.filters = arrayOf(InputFilter.LengthFilter(6))
        val pinLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        pinLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(pin, pinLp)
        val pin2 = lockInput(act, "PIN again")
        pin2.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        pin2.filters = arrayOf(InputFilter.LengthFilter(6))
        val pin2Lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        pin2Lp.topMargin = NovaUi.dp(act, 12)
        inner.addView(pin2, pin2Lp)
        val bioAvailable = NovaBiometric.managerCode(act) == 0
        var bioCheck: CheckBox? = null
        if (bioAvailable) {
            val cb = CheckBox(act)
            cb.text = "Use fingerprint to unlock this account"
            cb.setTextColor(LOCK_TEXT)
            cb.buttonTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(LOCK_PRIMARY, LOCK_MUTED)) // DP-23: lock-form tint (platform tint struck, F-T1 family)
            cb.isChecked = true
            inner.addView(cb)
            bioCheck = cb
        }
        val status = NovaUi.text(act, "", 14f, LOCK_ERR)
        status.gravity = Gravity.CENTER
        // A3-21: reserve the error line's height (as renderSignIn
        // does) so the Create button does not jump on first error.
        status.minHeight = NovaUi.dp(act, 20)
        status.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        inner.addView(status)
        val create = lockPrimary(act, "Create account") {
            val p1 = pin.text.toString().trim()
            val p2 = pin2.text.toString().trim()
            when {
                name.text.toString().trim().isEmpty() -> status.text = "Add your name — it is how Nova knows this account."
                !NovaLoginLogic.validEmail(email.text.toString()) -> status.text = "That email does not look complete — check it and try again."
                phone.text.toString().trim().isNotEmpty() && !NovaLoginLogic.validPhone(phone.text.toString()) -> status.text = "That phone number does not look complete — it stands with the email as your account."
                NovaLoginLogic.accountByEmail(NovaAccounts.reg(), email.text.toString()) != null -> status.text = "That email already has its account on this phone — sign in to it instead. Nothing was created."
                !NovaLoginLogic.validPinFormat(p1) -> status.text = "The PIN must be 4–6 digits."
                p1 != p2 -> status.text = "The two PINs do not match — nothing was created."
                else -> {
                    val acct = NovaAccounts.createAccount(
                        act.filesDir, name.text.toString(), email.text.toString(),
                        p1, colorIdx, bioCheck?.isChecked ?: false,
                        phone.text.toString()
                    )
                    if (acct == null) {
                        status.text = "That account could not be created — check the details above."
                    } else {
                        // The creation upload lands: the form's
                        // pending photo becomes the new account's
                        // stored icon — the same record his
                        // account tiles and his messages read.
                        pendingIcon?.let { NovaAccounts.setIconPhoto(it) }
                        pendingIcon = null
                        targetId = ""
                        onSignedIn()
                    }
                }
            }
        }
        val createLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        createLp.topMargin = NovaUi.dp(act, 16)
        inner.addView(create, createLp)
        if (!first) {
            val back = lockAlt(act, "‹ All accounts") {
                mode = "picker"
                render(act, onSignedIn)
            }
            val backLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            backLp.topMargin = NovaUi.dp(act, 12)
            inner.addView(back, backLp)
        }
        act.setContentView(scroll)
    }
}
