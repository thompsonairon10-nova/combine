package com.nova.agent

/**
 * NovaBrowserVerify — post-submit verification, ported from
 * the model of record (model/post_submit_verifier.py,
 * SLOT-65-SPEC §4 / INPUT-post-submit-verification.md).
 *
 * After a commit tap, the job does NOT trust the tap. It
 * watches the resulting state and returns one of three
 * verdicts:
 *
 * - CONFIRMED — an order/confirmation id was captured, or the
 *   flow demonstrably left the checkout state (context/step
 *   changed) with a confirmation surface showing.
 * - FAILED_NOT_CONFIRMED — an explicit failure surface
 *   (decline, invalid field, out of stock, session expired)
 *   or a clean return to a stable non-confirmation state.
 * - INDETERMINATE_TIMEOUT — the submit may or may not have
 *   landed (spinner forever, stalled network, ambiguous
 *   page). A read-only order-history reconciliation is
 *   attempted before the verdict settles.
 *
 * The invariant the whole class exists to protect:
 * **allowAutoRetry is false in EVERY outcome.** After an
 * ambiguous submit, re-submitting can double-charge or
 * double-order; the job never retries a commit on its own —
 * it reports and a human decides. Pure and host-pinned by
 * Slot65BrowserFixture.
 */
object NovaBrowserVerify {

    enum class Status { CONFIRMED, FAILED_NOT_CONFIRMED, INDETERMINATE_TIMEOUT }

    data class Decision(
        val status: Status,
        val orderId: String?,
        val confirmationMethod: String?,
        val allowAutoRetry: Boolean,
        val requiresHumanReview: Boolean,
        val reason: String
    )

    /** A read-only look at his order history (the connector /
     *  account-page road). Returns the matching order id when
     *  the order demonstrably landed, null when it did not or
     *  cannot be told. Null probe = no reconciliation road. */
    fun interface OrderHistoryProbe {
        fun findOrder(merchantOrPortal: String, totalText: String): String?
    }

    // SO-3 (vc160 freeze, 2026-11-24; parent sign-off in
    // ~/workspace/nova-slot65/SIGN-OFFS.md): the first pattern's
    // capture must contain a digit — an "Order confirmed"
    // heading ahead of the id line otherwise captures the word
    // "confirmed" as the id. Applied here and in the model of
    // record (model/post_submit_verifier.py) together.
    private val ORDER_ID_PATTERNS: List<Regex> = listOf(
        Regex("""(?i)\border\s*(?:id|number|#|no\.?)?\s*[:#]?\s*(?=[A-Z0-9\-]*[0-9])([A-Z0-9][A-Z0-9\-]{5,})"""),
        Regex("""(?i)\bconfirmation\s*(?:id|number|#|code)?\s*[:#]?\s*([A-Z0-9][A-Z0-9\-]{5,})"""),
        Regex("""(?i)\bconf(?:irmation)?\s*#\s*([A-Z0-9][A-Z0-9\-]{5,})""")
    )

    private val CONFIRMATION_TEXT: List<Regex> = listOf(
        Regex("""(?i)order\s+(?:is\s+)?confirmed"""),
        Regex("""(?i)thank you for your order"""),
        Regex("""(?i)order\s+placed"""),
        Regex("""(?i)payment\s+successful"""),
        Regex("""(?i)booking\s+confirmed""")
    )

    private val FAILURE_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)payment\s+(?:was\s+)?declined""") to "payment_declined",
        Regex("""(?i)card\s+(?:was\s+)?declined""") to "payment_declined",
        Regex("""(?i)insufficient funds""") to "payment_declined",
        Regex("""(?i)invalid (?:card|cvv|expiration)""") to "invalid_payment_field",
        Regex("""(?i)out of stock""") to "out_of_stock",
        Regex("""(?i)unable to process""") to "processing_failed",
        Regex("""(?i)session expired""") to "session_expired"
    )

    /** The first order/confirmation id visible in the given
     *  texts, or null. */
    fun extractOrderId(texts: List<String>): String? {
        for (pattern in ORDER_ID_PATTERNS) {
            for (text in texts) {
                val m = pattern.find(text) ?: continue
                return m.groupValues[1]
            }
        }
        return null
    }

    /** The failure kind on an explicit failure surface, or
     *  null when no known failure phrase shows. */
    fun explicitFailure(banners: List<String>, flatText: String): String? {
        val haystacks = banners + listOf(flatText)
        for ((pattern, kind) in FAILURE_PATTERNS) {
            if (haystacks.any { pattern.containsMatchIn(it) }) return kind
        }
        return null
    }

    private fun hasConfirmationText(flatText: String): Boolean =
        CONFIRMATION_TEXT.any { it.containsMatchIn(flatText) }

    /** A confirmation phrase is showing (the engine's watch
     *  loop polls this so a confirmed submit settles early
     *  instead of riding out the full watch window). */
    fun confirmationTextPresent(flatText: String): Boolean = hasConfirmationText(flatText)

    /**
     * Decide the post-submit verdict from the observed end
     * state. [leftCheckoutState] is the engine's three-signal
     * judgement that the flow moved on from the checkout
     * (container/step transition); [stalled] marks a submit
     * that never resolved within its watch window (spinner /
     * timeout / ambiguous page).
     */
    fun verify(
        merchantOrPortal: String,
        totalText: String,
        banners: List<String>,
        flatText: String,
        leftCheckoutState: Boolean,
        stalled: Boolean,
        probe: OrderHistoryProbe? = null
    ): Decision {
        val failure = explicitFailure(banners, flatText)
        if (failure != null) {
            return Decision(
                Status.FAILED_NOT_CONFIRMED, null, null,
                allowAutoRetry = false, requiresHumanReview = false,
                reason = "explicit failure surface: $failure"
            )
        }
        val orderId = extractOrderId(banners + listOf(flatText))
        if (orderId != null) {
            return Decision(
                Status.CONFIRMED, orderId, "order_id_on_page",
                allowAutoRetry = false, requiresHumanReview = false,
                reason = "confirmation id captured from the post-submit surface"
            )
        }
        if (hasConfirmationText(flatText) && leftCheckoutState) {
            return Decision(
                Status.CONFIRMED, null, "state_transition",
                allowAutoRetry = false, requiresHumanReview = false,
                reason = "flow left the checkout state onto a confirmation surface"
            )
        }
        if (stalled) {
            // Ambiguous: reconcile read-only before settling.
            val found = try {
                probe?.findOrder(merchantOrPortal, totalText)
            } catch (e: Exception) {
                null
            }
            if (found != null) {
                return Decision(
                    Status.CONFIRMED, found, "order_history_reconciliation",
                    allowAutoRetry = false, requiresHumanReview = false,
                    reason = "submit stalled on-page but the order is present in order history"
                )
            }
            return Decision(
                Status.INDETERMINATE_TIMEOUT, null, null,
                allowAutoRetry = false, requiresHumanReview = true,
                reason = "submission outcome could not be determined; auto-retry is forbidden (double-charge risk)"
            )
        }
        return Decision(
            Status.FAILED_NOT_CONFIRMED, null, null,
            allowAutoRetry = false, requiresHumanReview = false,
            reason = "no confirmation signal and no explicit failure; treated as not confirmed"
        )
    }
}
