package com.nova.agent

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaBrowserApproval — the pre-checkout approval gate as a
 * pure state machine, ported from the model of record
 * (model/pre_checkout_approval_gate.py, SLOT-65-SPEC §4 /
 * INPUT-approval-gate-binding.md). Its one job: make a yes
 * bind to the EXACT checkout it was given for.
 *
 * - The checkout is fingerprinted over VISIBLE state only:
 *   line items, total, destination, and a MASKED payment
 *   summary (•••• + last4, or "stored"). A full card number
 *   never enters the fingerprint — [fingerprint] rejects one
 *   by construction (Luhn-valid 13–19 digit sequences throw).
 * - His approval issues an HMAC single-use token bound to
 *   that fingerprint. [consume] is called BEFORE the commit
 *   side effect and burns the token either way: drift
 *   (anything visible changed after approval), expiry
 *   (15 minutes), replay, or a wrong token all void the yes
 *   and the flow must stop and re-ask. "He approved A" can
 *   never execute B.
 *
 * The class is Android-free and host-pinned by
 * Slot65BrowserFixture (drift, replay, expiry). The HMAC key
 * is injected: the fixture passes a fictional one; the live
 * job derives it from a per-install secret kept in her own
 * store (NovaBrowserJob) — the token's job is replay/drift
 * binding inside her own runtime, and the key never leaves
 * the device.
 */
object NovaBrowserApproval {

    const val TTL_MS: Long = 15 * 60 * 1000L

    enum class Status { PENDING, APPROVED, CONSUMED, EXPIRED, DRIFT_ABORTED, REJECTED }

    enum class ConsumeVerdict {
        CONSUMED,          // the yes stood and the token is burned; the side effect may fire exactly once
        INVALID_TOKEN,
        ALREADY_CONSUMED,
        EXPIRED,
        NOT_APPROVED,
        REJECTED,
        STATE_DRIFT        // the live checkout no longer matches what he approved
    }

    /** One line item as it appeared on the checkout screen. */
    data class Item(val name: String, val quantity: Int, val amountText: String)

    /**
     * Canonical-JSON SHA-256 fingerprint of a checkout's
     * visible state. Keys are emitted in a fixed order and
     * item order is the screen's order — the same checkout
     * always fingerprints identically, any visible change
     * (price, quantity, destination, payment choice) changes
     * the hash. [paymentSummary] must already be masked; a
     * Luhn-valid card-number-shaped value throws.
     */
    fun fingerprint(
        items: List<Item>,
        totalText: String,
        destination: String,
        paymentSummary: String
    ): String {
        val panLike = Regex("""\d[\d -]{11,21}\d""").find(paymentSummary)
        if (panLike != null && luhnValid(panLike.value.replace(Regex("""[\s-]"""), ""))) {
            throw IllegalArgumentException(
                "payment summary must be masked (last4 only); refusing to fingerprint a full card number"
            )
        }
        val itemsJson = JSONArray()
        for (it in items) {
            itemsJson.put(
                JSONObject()
                    .put("amount", it.amountText)
                    .put("name", it.name)
                    .put("quantity", it.quantity)
            )
        }
        val canonical = JSONObject()
            .put("destination", destination)
            .put("items", itemsJson)
            .put("payment", JSONObject().put("summary", paymentSummary))
            .put("total", totalText)
            .toString()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return "sha256:" + digest.joinToString("") { "%02x".format(it) }
    }

    private fun luhnValid(digits: String): Boolean {
        if (digits.length !in 13..19 || digits.any { !it.isDigit() }) return false
        var total = 0
        var alt = false
        for (i in digits.length - 1 downTo 0) {
            var d = digits[i] - '0'
            if (alt) {
                d *= 2
                if (d > 9) d -= 9
            }
            total += d
            alt = !alt
        }
        return total % 10 == 0
    }

    private fun hmacHex(key: ByteArray, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** A live approval request. [token] is set by [approve]
     *  and is the only credential the commit may present. */
    class Request(
        val requestId: String,
        val jobId: String,
        val stateHash: String,
        val createdAtMs: Long,
        val expiresAtMs: Long,
        var status: Status = Status.PENDING,
        var token: String? = null
    )

    /** Open a request for the checkout as fingerprinted. */
    fun create(
        requestId: String, jobId: String, stateHash: String, nowMs: Long,
        ttlMs: Long = TTL_MS
    ): Request = Request(requestId, jobId, stateHash, nowMs, nowMs + ttlMs)

    /** His yes: bind a single-use token to the approved
     *  fingerprint. Fails closed on expiry or a hash mismatch
     *  (the checkout moved between staging and his answer). */
    fun approve(req: Request, key: ByteArray, approvedHash: String, nowMs: Long): String? {
        if (req.status != Status.PENDING) return null
        if (nowMs > req.expiresAtMs) {
            req.status = Status.EXPIRED
            return null
        }
        if (approvedHash != req.stateHash) return null
        req.status = Status.APPROVED
        val token = "tok_" + hmacHex(key, "${req.requestId}:${req.stateHash}:${req.expiresAtMs}")
        req.token = token
        return token
    }

    /** His no. */
    fun reject(req: Request) {
        if (req.status == Status.PENDING) req.status = Status.REJECTED
    }

    /**
     * Burn-check the token against the LIVE checkout's
     * fingerprint, immediately before the commit side effect.
     * Any non-CONSUMED verdict means the side effect must not
     * fire; drift additionally voids the approval (the flow
     * re-asks against the new state or stops).
     */
    fun consume(req: Request, presentedToken: String?, liveHash: String, nowMs: Long): ConsumeVerdict {
        if (req.status == Status.CONSUMED) return ConsumeVerdict.ALREADY_CONSUMED
        if (req.status == Status.REJECTED) return ConsumeVerdict.REJECTED
        if (req.status != Status.APPROVED) return ConsumeVerdict.NOT_APPROVED
        if (nowMs > req.expiresAtMs) {
            req.status = Status.EXPIRED
            return ConsumeVerdict.EXPIRED
        }
        val expected = req.token
        if (presentedToken == null || expected == null ||
            !MessageDigest.isEqual(
                presentedToken.toByteArray(Charsets.UTF_8),
                expected.toByteArray(Charsets.UTF_8)
            )
        ) {
            return ConsumeVerdict.INVALID_TOKEN
        }
        if (liveHash != req.stateHash) {
            req.status = Status.DRIFT_ABORTED
            return ConsumeVerdict.STATE_DRIFT
        }
        req.status = Status.CONSUMED
        return ConsumeVerdict.CONSUMED
    }
}
