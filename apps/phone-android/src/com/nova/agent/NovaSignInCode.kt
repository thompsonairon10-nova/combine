package com.nova.agent

import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * NovaSignInCode — THE SIGN-IN CODE (build 94, owner orders
 * 2026-11-28 06:32–06:36 EST): an account is its email +
 * phone number pair, and the sign-in code GOES TO THE EMAIL
 * — his settled word after the texting question ("Well it
 * will send a code to the email"). No SMS machinery exists
 * or is built: the code rides her standing mail road
 * (the former mail send seam — removed with the mail service;
 * the sign-in send now refuses honestly) to the
 * pair's email address.
 *
 * THE BOOK: outstanding codes live in ONE JSONObject, keyed
 * by the pair key (NovaLoginLogic's identity forms), each
 * entry {hash, expiresAt, attempts} — the code's HASH only
 * (SHA-256 hex), never the code itself. The production book
 * is persisted through NovaAccounts' vault accessors (the
 * same encrypted vault as the account registry), so a code
 * is never written in plaintext anywhere. Codes are secrets
 * in the small: no code value is ever logged, journalled,
 * or printed by this file, by its callers, or by fixtures.
 *
 * THE LIFECYCLE (plain, standard): 6 digits; 10 minutes to
 * live; single-use (a verified code is consumed); 5 wrong
 * attempts exhaust it (a fresh code must be asked for);
 * asking for a new code replaces the old one outright.
 */
object NovaSignInCode {

    const val CODE_DIGITS: Int = 6
    const val TTL_MS: Long = 10 * 60 * 1000L
    const val MAX_ATTEMPTS: Int = 5

    /** The pair key a code is issued under: the registry's
     *  own identity forms, so the code door and the account
     *  door can never disagree about which pair a code
     *  belongs to. */
    fun pairKey(email: String, phone: String): String =
        NovaLoginLogic.normalizeEmail(email) + "|" + NovaLoginLogic.normalizePhone(phone)

    /** A fresh 6-digit code. The value leaves this function
     *  exactly once — into the outgoing email — and is
     *  never stored or logged anywhere. */
    fun newCode(random: SecureRandom = SecureRandom()): String {
        val sb = StringBuilder(CODE_DIGITS)
        repeat(CODE_DIGITS) { sb.append(random.nextInt(10)) }
        return sb.toString()
    }

    /** The only form a code is ever kept in: SHA-256 hex. */
    fun hashOf(code: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(code.trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun freshBook(): JSONObject = JSONObject().put("version", 1).put("codes", JSONObject())

    private fun codes(book: JSONObject): JSONObject =
        book.optJSONObject("codes") ?: JSONObject().also { book.put("codes", it) }

    /**
     * Issue a code under [pairKey]: any earlier code for the
     * pair dies here (replaced, not stacked). The entry
     * holds the hash, the expiry, and a zeroed attempt
     * counter — nothing else.
     */
    fun issue(book: JSONObject, pairKey: String, code: String, now: Long) {
        codes(book).put(
            pairKey,
            JSONObject()
                .put("hash", hashOf(code))
                .put("expiresAt", now + TTL_MS)
                .put("attempts", 0)
        )
    }

    /** Drop a pair's outstanding code (a send that failed,
     *  a sign-in completed by another road). */
    fun revoke(book: JSONObject, pairKey: String) {
        codes(book).remove(pairKey)
    }

    enum class Verdict { OK, WRONG, EXPIRED, EXHAUSTED, NONE }

    /**
     * One verification attempt. OK consumes the code
     * (single-use: the entry is removed before returning).
     * A wrong code spends one attempt; the fifth wrong
     * attempt exhausts the code (entry removed, EXHAUSTED).
     * An expired code is removed and reads EXPIRED. No
     * entry reads NONE. The book is mutated in place; the
     * caller persists it after every call.
     */
    fun verify(book: JSONObject, pairKey: String, code: String, now: Long): Verdict {
        val all = codes(book)
        val entry = all.optJSONObject(pairKey) ?: return Verdict.NONE
        if (now > entry.optLong("expiresAt", 0L)) {
            all.remove(pairKey)
            return Verdict.EXPIRED
        }
        val attempts = entry.optInt("attempts", 0)
        if (attempts >= MAX_ATTEMPTS) {
            all.remove(pairKey)
            return Verdict.EXHAUSTED
        }
        val got = hashOf(code)
        val want = entry.optString("hash", "")
        val match = want.isNotEmpty() &&
            MessageDigest.isEqual(got.toByteArray(Charsets.UTF_8), want.toByteArray(Charsets.UTF_8))
        return if (match) {
            all.remove(pairKey)
            Verdict.OK
        } else {
            val spent = attempts + 1
            if (spent >= MAX_ATTEMPTS) {
                all.remove(pairKey)
                Verdict.EXHAUSTED
            } else {
                entry.put("attempts", spent)
                Verdict.WRONG
            }
        }
    }

    /** Attempts left on a pair's outstanding code, or -1
     *  when none stands (the surface's "try again" line
     *  reads this; it never sees the code or its hash). */
    fun attemptsLeft(book: JSONObject, pairKey: String, now: Long): Int {
        val entry = codes(book).optJSONObject(pairKey) ?: return -1
        if (now > entry.optLong("expiresAt", 0L)) return -1
        return (MAX_ATTEMPTS - entry.optInt("attempts", 0)).coerceAtLeast(0)
    }
}

// ------------------------------------------------------------------
// Production book: the encrypted vault (NovaAccounts'
// accessors — the registry's own vault), one value, loaded
// and saved whole per operation, exactly the registry's
// discipline. Fail-closed like the registry: an unreadable
// book reads as an empty one, never as a bypass.
// ------------------------------------------------------------------
object NovaSignInCodes {
    private const val BOOK_KEY = "nova.signin.codes.v1"

    private fun load(): JSONObject {
        val raw = NovaAccounts.vaultGet(BOOK_KEY)
        if (raw.isNullOrEmpty()) return NovaSignInCode.freshBook()
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            NovaSignInCode.freshBook()
        }
    }

    private fun save(book: JSONObject) {
        NovaAccounts.vaultPut(BOOK_KEY, book.toString())
    }

    /** Issue + persist; returns the pair key the code
     *  stands under. The code value itself is the caller's
     *  to put in the email and nowhere else. */
    fun issue(email: String, phone: String, code: String): String {
        val key = NovaSignInCode.pairKey(email, phone)
        val book = load()
        NovaSignInCode.issue(book, key, code, System.currentTimeMillis())
        save(book)
        return key
    }

    fun revoke(email: String, phone: String) {
        val book = load()
        NovaSignInCode.revoke(book, NovaSignInCode.pairKey(email, phone))
        save(book)
    }

    fun verify(email: String, phone: String, code: String): NovaSignInCode.Verdict {
        val book = load()
        val v = NovaSignInCode.verify(
            book, NovaSignInCode.pairKey(email, phone), code, System.currentTimeMillis()
        )
        save(book)
        return v
    }

    fun attemptsLeft(email: String, phone: String): Int =
        NovaSignInCode.attemptsLeft(
            load(), NovaSignInCode.pairKey(email, phone), System.currentTimeMillis()
        )
}
