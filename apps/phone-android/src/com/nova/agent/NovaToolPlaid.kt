package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * NovaToolPlaid — vc118-B Track C2: the plaid tool over the
 * Plaid door (NovaSettingsPlaid). One operation-enum tool,
 * in the NovaMail / NovaMessenger mould: schema builders +
 * the run function + pure parsers/formatters.
 *
 * THE SURFACE (Track E §2.5, design §5.2): exactly 20
 * operations — 13 reads and 7 session/refresh actions — and
 * ZERO money movement. Plaid here reads accounts and moves
 * NO money: no operation in [OP_TABLE] can pay, move or
 * send money anywhere, and the fixture pins that absence
 * over the table itself.
 *
 * THE WIRE: every call is a POST to https://<env>.plaid.com
 * (the env from the saved record; the door's plaidUrl is the
 * only URL builder, so an unvalidated env never reaches a
 * URL) with the PLAID-CLIENT-ID / PLAID-SECRET headers, and
 * the Item's access_token in the body where the operation
 * is Item-scoped. The credentials are the user's OWN Plaid
 * developer credentials, read only through the door, so the
 * vault slot name lives in exactly one file (the door's).
 *
 * HOSTED LINK — THE COMPLETION VERDICT (evidence:
 * plaid.com/docs/link/hosted-link, read 2026-11-20):
 * link_start mints a link_token with a hosted_link object
 * and returns the hosted_link_url for the user to open.
 * Plaid's docs are explicit that in Hosted Link "there is
 * no frontend integration required (or possible)": the
 * public_token does NOT arrive on the
 * hosted_link.completion_redirect_uri (that redirect only
 * brings the user back — it carries no token). Plaid
 * delivers the public_token via the SESSION_FINISHED
 * webhook (which needs an https endpoint this phone cannot
 * be) AND via /link/token/get, which returns the finished
 * session's public_token for six hours after completion.
 * The phone-honest leg is therefore: link_start stores the
 * link_token on the door; link_exchange with no
 * public_token argument calls /link/token/get with that
 * stored token, reads the token(s) from
 * results.item_add_results, and exchanges them. A
 * public_token the user pastes directly is also accepted.
 * No completion leg is invented beyond what Plaid
 * documents.
 *
 * THE OPENING SEAM, NAMED HONESTLY: the tool layer has no
 * Activity, so link_start RETURNS the hosted_link_url and
 * the next-step text; presenting/opening the URL is the
 * chat surface's job (an ACTION_VIEW needs an Activity the
 * tool layer does not hold).
 *
 * DISCIPLINE: not CONNECTED → the platform not-connected
 * refusal naming the connect path, with ZERO network (the
 * check precedes every call). Errors surface Plaid's
 * error_code / error_message plainly and are never retried
 * blind. Results are capped and every cut is named.
 * item_remove is the one gated operation
 * (NovaGate.awaitApproval under "messages", BEFORE the
 * call); the refresh actions are read-side and ungated.
 */
object NovaToolPlaid {

    const val RESULT_CAP = 6_000
    const val LIST_CAP = 25
    const val SYNC_PAGE_CAP = 5

    /** One operation of the surface. [gateCap] is non-null
     *  for exactly one operation (item_remove). */
    data class OpSpec(
        val name: String,
        val endpoint: String,
        val read: Boolean,
        val itemScoped: Boolean,
        val gateCap: String? = null
    )

    /** THE operation table — the census of record (13 read /
     *  7 action). The fixture counts this table and scans
     *  every name + endpoint in it for money-movement words. */
    val OP_TABLE: List<OpSpec> = listOf(
        // ---- reads (13) ----
        OpSpec("accounts", "/accounts/get", read = true, itemScoped = true),
        OpSpec("balances", "/accounts/balance/get", read = true, itemScoped = true),
        OpSpec("transactions_sync", "/transactions/sync", read = true, itemScoped = true),
        OpSpec("transactions_get", "/transactions/get", read = true, itemScoped = true),
        OpSpec("recurring", "/transactions/recurring/get", read = true, itemScoped = true),
        OpSpec("auth", "/auth/get", read = true, itemScoped = true),
        OpSpec("identity", "/identity/get", read = true, itemScoped = true),
        OpSpec("liabilities", "/liabilities/get", read = true, itemScoped = true),
        OpSpec("investments_holdings", "/investments/holdings/get", read = true, itemScoped = true),
        OpSpec("investments_transactions", "/investments/transactions/get", read = true, itemScoped = true),
        OpSpec("statements_list", "/statements/list", read = true, itemScoped = true),
        OpSpec("item", "/item/get", read = true, itemScoped = true),
        OpSpec("institutions_search", "/institutions/search", read = true, itemScoped = false),
        // ---- actions (7): sessions, refreshes, Item management ----
        OpSpec("link_start", "/link/token/create", read = false, itemScoped = false),
        OpSpec("link_exchange", "/item/public_token/exchange", read = false, itemScoped = false),
        OpSpec("transactions_refresh", "/transactions/refresh", read = false, itemScoped = true),
        OpSpec("investments_refresh", "/investments/refresh", read = false, itemScoped = true),
        OpSpec("statements_refresh", "/statements/refresh", read = false, itemScoped = true),
        OpSpec("webhook_update", "/item/webhook/update", read = false, itemScoped = true),
        OpSpec("item_remove", "/item/remove", read = false, itemScoped = true, gateCap = "messages")
    )

    fun opSpec(name: String): OpSpec? = OP_TABLE.firstOrNull { it.name == name }

    val READ_OPS: List<String> = OP_TABLE.filter { it.read }.map { it.name }
    val ACTION_OPS: List<String> = OP_TABLE.filter { !it.read }.map { it.name }

    const val PLAID_DESC =
        "Plaid — Finance, through your OWN Plaid developer account connected on the Plaid door. Plaid here reads accounts and moves NO money. operation is one of: accounts, balances, transactions_sync, transactions_get, recurring, auth, identity, liabilities, investments_holdings, investments_transactions, statements_list, item, institutions_search (reads), link_start, link_exchange, transactions_refresh, investments_refresh, statements_refresh, webhook_update, item_remove (actions). Item-scoped operations take an optional item (an item_id or institution name from a previous result; the first linked bank is the default). link_start returns a hosted link URL to open; after the bank flow finishes, link_exchange finishes the connection. item_remove asks first and removes the bank at Plaid."

    // ================= schema builders (NovaMail idiom) =================

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    private fun opEnumOa(): JSONObject {
        val e = JSONArray()
        for (op in OP_TABLE) e.put(op.name)
        return JSONObject().put("type", "string").put("description", "The operation to run.").put("enum", e)
    }

    private fun opEnumG(): JSONObject {
        val e = JSONArray()
        for (op in OP_TABLE) e.put(op.name)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    fun toolOaPlaid(): JSONObject = oaTool(
        "plaid", PLAID_DESC,
        JSONObject()
            .put("operation", opEnumOa())
            .put("item", strOa("Item-scoped operations: an item_id or institution name; default is the first linked bank."))
            .put("query", strOa("institutions_search: the institution name to look up."))
            .put("public_token", strOa("link_exchange: optional — omit it and Nova retrieves the finished Hosted Link session's token itself."))
            .put("webhook", strOa("webhook_update: the new webhook URL for the Item."))
            .put("start_date", strOa("transactions_get / investments_transactions: first date, yyyy-MM-dd. Default 30 days ago."))
            .put("end_date", strOa("transactions_get / investments_transactions: last date, yyyy-MM-dd. Default today.")),
        listOf("operation")
    )

    fun toolGPlaid(): JSONObject = gTool(
        "plaid", PLAID_DESC,
        JSONObject()
            .put("operation", opEnumG())
            .put("item", strG())
            .put("query", strG())
            .put("public_token", strG())
            .put("webhook", strG())
            .put("start_date", strG())
            .put("end_date", strG()),
        listOf("operation")
    )

    // ================= pure helpers =================

    /** A result text at the cap, or cut at the cap with the
     *  cut named. Pure. */
    fun capResult(text: String): String =
        if (text.length > RESULT_CAP)
            text.substring(0, RESULT_CAP) + "\n[… result cut at 6,000 of ${text.length} chars — the rest is not in this result]"
        else text

    /** The link_start request body, exactly the task-pinned
     *  shape (Hosted Link: the hosted_link object is what
     *  makes the response carry a hosted_link_url). Pure. */
    fun buildLinkTokenBody(clientUserId: String): JSONObject = JSONObject()
        .put("client_name", "Nova")
        .put("language", "en")
        .put("country_codes", JSONArray().put("US"))
        .put("user", JSONObject().put("client_user_id", clientUserId))
        .put("products", JSONArray().put("transactions"))
        .put("android_package_name", "com.nova.agent")
        .put("hosted_link", JSONObject())

    data class LinkStartResult(val ok: Boolean, val hostedLinkUrl: String, val linkToken: String, val reason: String)

    /** A /link/token/create response. Pure. */
    fun parseLinkStart(code: Int, body: String): LinkStartResult {
        if (code !in 200..299) return LinkStartResult(false, "", "", NovaSettingsPlaid.plaidErrorText(code, body))
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return LinkStartResult(false, "", "", "Plaid answered, but the link response could not be read.")
        }
        val url = root.optString("hosted_link_url", "")
        val token = root.optString("link_token", "")
        if (url.isEmpty()) {
            return LinkStartResult(false, "", token, "Plaid answered, but the response carried no hosted_link_url.")
        }
        return LinkStartResult(true, url, token, "")
    }

    /**
     * The public_token(s) a finished Hosted Link session
     * left behind, from a /link/token/get response: the
     * documented results.item_add_results shape first (the
     * shape Plaid recommends — it supports multi-Item
     * sessions), the older on_success shape as fallback.
     * Empty when the session has not finished successfully.
     * Pure.
     */
    fun parseLinkTokenGet(code: Int, body: String): List<String> {
        if (code !in 200..299) return emptyList()
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return emptyList()
        }
        val out = mutableListOf<String>()
        val sessions = root.optJSONArray("link_sessions") ?: return emptyList()
        for (i in 0 until sessions.length()) {
            val s = sessions.optJSONObject(i) ?: continue
            val results = s.optJSONObject("results")
            val adds = results?.optJSONArray("item_add_results")
            if (adds != null) {
                for (j in 0 until adds.length()) {
                    val t = adds.optJSONObject(j)?.optString("public_token", "") ?: ""
                    if (t.isNotEmpty() && t !in out) out.add(t)
                }
            }
            if (out.isEmpty()) {
                val t = s.optJSONObject("on_success")?.optString("public_token", "") ?: ""
                if (t.isNotEmpty() && t !in out) out.add(t)
            }
        }
        return out
    }

    data class ExchangeResult(val ok: Boolean, val accessToken: String, val itemId: String, val reason: String)

    /** An /item/public_token/exchange response. Pure. */
    fun parseExchange(code: Int, body: String): ExchangeResult {
        if (code !in 200..299) return ExchangeResult(false, "", "", NovaSettingsPlaid.plaidErrorText(code, body))
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return ExchangeResult(false, "", "", "Plaid answered, but the exchange response could not be read.")
        }
        val at = root.optString("access_token", "")
        val item = root.optString("item_id", "")
        if (at.isEmpty() || item.isEmpty()) {
            return ExchangeResult(false, "", "", "Plaid answered, but the exchange named no access_token / item_id.")
        }
        return ExchangeResult(true, at, item, "")
    }

    data class SyncPage(
        val added: List<String>, val modifiedCount: Int, val removedCount: Int,
        val nextCursor: String, val hasMore: Boolean
    )

    /** One /transactions/sync page: the added transactions
     *  as one-line summaries, the modified/removed COUNTS
     *  (their bodies are not the story), and the cursor
     *  machinery. Pure. */
    fun parseSyncPage(code: Int, body: String): SyncPage? {
        if (code !in 200..299) return null
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return null
        }
        val added = mutableListOf<String>()
        val arr = root.optJSONArray("added")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val name = t.optString("name", "").ifEmpty { t.optString("merchant_name", "") }
                val amount = if (t.has("amount")) t.opt("amount").toString() else ""
                val date = t.optString("date", "")
                added.add(listOf(date, name, amount).filter { it.isNotEmpty() }.joinToString(" · "))
            }
        }
        return SyncPage(
            added,
            root.optJSONArray("modified")?.length() ?: 0,
            root.optJSONArray("removed")?.length() ?: 0,
            root.optString("next_cursor", ""),
            root.optBoolean("has_more", false)
        )
    }

    /** The default date range for the ranged reads: the
     *  last 30 days ending today. Pure over its input. */
    fun defaultRange(today: LocalDate): Pair<String, String> {
        val fmt = DateTimeFormatter.ISO_LOCAL_DATE
        return today.minusDays(30).format(fmt) to today.format(fmt)
    }

    // ================= transport + preconditions =================

    /** One Plaid call through the platform transport, with
     *  the door's credential headers. */
    /** LD-2: the quarantine expectation every Plaid reply is
     *  examined under (NovaQuarantine): any JSON shape, with
     *  the record lists its contracts name record-checked. */
    private fun plaidSpec(): NovaQuarantine.Spec = NovaQuarantine.Spec(
        NovaQuarantine.Expect.ANY,
        wrapperKeys = listOf(
            "accounts", "transactions", "institutions", "added", "modified",
            "holdings", "securities", "inflow_streams", "outflow_streams"
        ),
        subjectKeys = listOf(
            "account_id", "transaction_id", "institution_id", "item_id",
            "security_id", "stream_id", "name"
        )
    )

    private fun callPlaid(record: NovaSettingsPlaid.PlaidRecord, path: String, body: JSONObject): Pair<Int, String> {
        val (code, resp) = ConnectorHttp.postJson(
            NovaSettingsPlaid.plaidUrl(record.env, path),
            body.toString(),
            null,
            NovaSettingsPlaid.plaidHeaders(record)
        )
        if (code !in 200..299) return code to resp
        // LD-2: the 2xx body is examined at the quarantine
        // seam before any parser or formatter believes it;
        // downstream receives the CLEANED body. A payload-level
        // refusal throws NovaQuarantine.Refusal, caught once in
        // runPlaidTool.
        val clean = NovaQuarantine.inspectLive(
            "plaid", "plaid$path", "Plaid request failed", "Plaid",
            resp, plaidSpec()
        )
        return code to clean
    }

    private fun reached(e: Exception): String =
        "Plaid could not be reached: ${e.message ?: e.javaClass.simpleName}"

    /** Pick the Item an operation runs against: an explicit
     *  item arg (item_id or institution name), else the
     *  first linked bank. Null when no bank is linked or the
     *  named one is not. */
    private fun selectItem(record: NovaSettingsPlaid.PlaidRecord, args: JSONObject): NovaSettingsPlaid.PlaidItem? {
        if (record.items.isEmpty()) return null
        val want = args.optString("item", "").trim()
        if (want.isEmpty()) return record.items[0]
        return record.items.firstOrNull { it.itemId == want || it.institution.equals(want, ignoreCase = true) }
    }

    private fun noItemResult(args: JSONObject): String {
        val want = args.optString("item", "").trim()
        return if (want.isEmpty())
            "Plaid: no bank is linked yet — run link_start, open the hosted link, finish at the bank, then link_exchange."
        else
            "Plaid: no linked bank matches \"$want\" — the linked banks are named in the Plaid door's status."
    }

    /** Gate-first helper (item_remove only): null on ALLOW,
     *  or the exact refusal result on any other verdict. */
    private fun gateOrRefusal(label: String): String? {
        val verdict = try {
            NovaGate.awaitApproval("messages", label)
        } catch (e: Exception) {
            NovaGate.Verdict.GATE_ERROR
        }
        return if (verdict == NovaGate.Verdict.ALLOW) null
        else "Plaid: the bank was NOT removed — ${NovaGate.refusalText(verdict, "Sending messages & email")}."
    }

    // ================= formatters (pure) =================

    /** Accounts-shaped responses (accounts / balances share
     *  the accounts array): name, mask, type and the
     *  balances Plaid named. Pure. */
    fun formatAccounts(body: String): String {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return capResult(body)
        }
        val arr = root.optJSONArray("accounts") ?: return capResult(body)
        val sb = StringBuilder("Accounts (${arr.length()}):")
        val n = minOf(arr.length(), LIST_CAP)
        for (i in 0 until n) {
            val a = arr.optJSONObject(i) ?: continue
            sb.append("\n").append(i + 1).append(". ").append(a.optString("name", "").ifEmpty { "(unnamed account)" })
            val mask = a.optString("mask", "")
            if (mask.isNotEmpty()) sb.append(" ····").append(mask)
            val type = a.optString("type", "")
            val subtype = a.optString("subtype", "")
            if (type.isNotEmpty()) sb.append(" — ").append(type).append(if (subtype.isNotEmpty()) " / $subtype" else "")
            val bal = a.optJSONObject("balances")
            if (bal != null) {
                val cur = bal.opt("current")
                val avail = bal.opt("available")
                val iso = bal.optString("iso_currency_code", "")
                if (cur != null && cur != JSONObject.NULL) sb.append("\n    balance: ").append(cur.toString()).append(if (iso.isNotEmpty()) " $iso" else "")
                if (avail != null && avail != JSONObject.NULL) sb.append(" · available: ").append(avail.toString())
            }
            sb.append("\n    account_id: ").append(a.optString("account_id", ""))
        }
        if (arr.length() > LIST_CAP) sb.append("\n[… ${arr.length() - LIST_CAP} more account(s) not listed — the cut is named, not silent]")
        return capResult(sb.toString())
    }

    /** Institutions search results: name + id per hit. Pure. */
    fun formatInstitutions(body: String): String {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return capResult(body)
        }
        val arr = root.optJSONArray("institutions") ?: return capResult(body)
        if (arr.length() == 0) return "Institutions: no matches."
        val sb = StringBuilder("Institutions (${arr.length()}):")
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            sb.append("\n").append(i + 1).append(". ").append(o.optString("name", "").ifEmpty { "(unnamed)" })
                .append(" — ").append(o.optString("institution_id", ""))
        }
        return capResult(sb.toString())
    }

    /** The generic read formatter for the structured reads
     *  without a bespoke shape above: each top-level array is
     *  summarised by count with a capped excerpt of its
     *  first entries; scalars are named. Nothing is silently
     *  dropped — the excerpt's cut is the cap marker. Pure. */
    fun formatGeneric(opName: String, body: String): String {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return capResult(body)
        }
        val sb = StringBuilder("$opName — Plaid answered:")
        val keys = root.keys()
        var any = false
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "request_id") continue
            any = true
            val v = root.opt(k)
            when (v) {
                is JSONArray -> {
                    sb.append("\n$k: ${v.length()} item(s)")
                    val n = minOf(v.length(), 5)
                    for (i in 0 until n) {
                        sb.append("\n  - ").append(capLine(v.opt(i).toString()))
                    }
                    if (v.length() > n) sb.append("\n  [… ${v.length() - n} more in $k, not listed]")
                }
                is JSONObject -> sb.append("\n$k: ").append(capLine(v.toString()))
                else -> sb.append("\n$k: ").append(v.toString())
            }
        }
        if (!any) sb.append("\n(no data fields named)")
        return capResult(sb.toString())
    }

    private fun capLine(s: String): String =
        if (s.length > 400) s.substring(0, 400) + "…" else s

    // ================= the run function =================

    fun runPlaidTool(args: JSONObject): String {
        val opName = args.optString("operation", "").trim()
        val spec = opSpec(opName)
            ?: return "Unknown plaid operation — use one of: ${OP_TABLE.joinToString(", ") { it.name }}."
        // The truth rule, tool-side: not CONNECTED → the
        // refusal naming the connect path, ZERO network.
        if (NovaSettingsPlaid.doorState() != "CONNECTED") {
            return NovaConnectorTools.notConnectedRefusal("plaid")
        }
        val record = NovaSettingsPlaid.savedRecord()
            ?: return NovaConnectorTools.notConnectedRefusal("plaid")
        // LD-2: a quarantine refusal from any leg lands here
        // once, as the call's result.
        return try {
            when (spec.name) {
                "link_start" -> runLinkStart(record)
                "link_exchange" -> runLinkExchange(record, args)
                "institutions_search" -> runInstitutionsSearch(record, args)
                "transactions_sync" -> runTransactionsSync(record, args)
                "item_remove" -> runItemRemove(record, args)
                else -> runItemOp(record, spec, args)
            }
        } catch (r: NovaQuarantine.Refusal) {
            r.line
        }
    }

    /**
     * vc137 (fallback audit #12): the dead-Item-token
     * suffix for an Item call's failure — when Plaid names
     * the Item's sign-in as the problem, the verified flag
     * is cleared (the Zoom door's shape, via
     * NovaSettingsPlaid.clearVerifiedForRelogin) and the
     * result tells him to reconnect, instead of the door
     * claiming Connected while every Item read fails.
     * Empty for every other failure.
     */
    private fun reloginSuffix(code: Int, resp: String): String {
        if (!NovaSettingsPlaid.itemLoginRequired(code, resp)) return ""
        NovaSettingsPlaid.clearVerifiedForRelogin()
        return " Plaid is asking for that bank's sign-in again, so the connection is marked not verified — reconnect Plaid from its door in Settings and link the bank again."
    }

    /** Every Item-scoped operation except sync / remove,
     *  which carry their own machinery. */
    private fun runItemOp(record: NovaSettingsPlaid.PlaidRecord, spec: OpSpec, args: JSONObject): String {
        val item = selectItem(record, args) ?: return noItemResult(args)
        val body = JSONObject().put("access_token", item.accessToken)
        when (spec.name) {
            "transactions_get", "investments_transactions" -> {
                val (defStart, defEnd) = defaultRange(LocalDate.now())
                body.put("start_date", args.optString("start_date", "").ifEmpty { defStart })
                body.put("end_date", args.optString("end_date", "").ifEmpty { defEnd })
            }
            "webhook_update" -> {
                val hook = args.optString("webhook", "").trim()
                if (hook.isEmpty()) return "Plaid webhook_update failed: no webhook URL was given."
                body.put("webhook", hook)
            }
        }
        val (code, resp) = try {
            callPlaid(record, spec.endpoint, body)
        } catch (e: Exception) {
            return "Plaid ${spec.name} failed — ${reached(e)}."
        }
        if (code !in 200..299) {
            return "Plaid ${spec.name} failed — ${NovaSettingsPlaid.plaidErrorText(code, resp)}.${reloginSuffix(code, resp)}"
        }
        return when (spec.name) {
            "accounts", "balances" -> formatAccounts(resp)
            "transactions_refresh", "investments_refresh", "statements_refresh" ->
                "Plaid ${spec.name}: refresh requested for ${item.institution.ifEmpty { item.itemId }} — fresh data lands on the next read."
            "webhook_update" ->
                "Plaid webhook_update: the webhook for ${item.institution.ifEmpty { item.itemId }} was updated."
            else -> formatGeneric(spec.name, resp)
        }
    }

    private fun runInstitutionsSearch(record: NovaSettingsPlaid.PlaidRecord, args: JSONObject): String {
        val query = args.optString("query", "").trim()
        if (query.isEmpty()) return "Plaid institutions_search failed: no query given — name the institution to look up."
        val body = JSONObject()
            .put("query", query)
            .put("country_codes", JSONArray().put("US"))
        val (code, resp) = try {
            callPlaid(record, "/institutions/search", body)
        } catch (e: Exception) {
            return "Plaid institutions_search failed — ${reached(e)}."
        }
        if (code !in 200..299) {
            return "Plaid institutions_search failed — ${NovaSettingsPlaid.plaidErrorText(code, resp)}."
        }
        return formatInstitutions(resp)
    }

    private fun runTransactionsSync(record: NovaSettingsPlaid.PlaidRecord, args: JSONObject): String {
        val item = selectItem(record, args) ?: return noItemResult(args)
        var cursor = item.cursor
        val addedAll = mutableListOf<String>()
        var modified = 0
        var removed = 0
        var pages = 0
        while (true) {
            val body = JSONObject().put("access_token", item.accessToken)
            if (cursor.isNotEmpty()) body.put("cursor", cursor)
            val (code, resp) = try {
                callPlaid(record, "/transactions/sync", body)
            } catch (e: Exception) {
                return "Plaid transactions_sync failed — ${reached(e)}. The cursor was NOT advanced, so nothing is skipped next time."
            }
            if (code !in 200..299) {
                return "Plaid transactions_sync failed — ${NovaSettingsPlaid.plaidErrorText(code, resp)}.${reloginSuffix(code, resp)} The cursor was NOT advanced, so nothing is skipped next time."
            }
            val page = parseSyncPage(code, resp)
                ?: return "Plaid transactions_sync failed — the response could not be read. The cursor was NOT advanced."
            pages++
            addedAll.addAll(page.added)
            modified += page.modifiedCount
            removed += page.removedCount
            cursor = page.nextCursor
            if (!page.hasMore) break
            if (pages >= SYNC_PAGE_CAP) {
                // More pages remain: the cursor is NOT
                // advanced past unseen data — the next sync
                // resumes from the stored cursor.
                return "Plaid transactions_sync for ${item.institution.ifEmpty { item.itemId }}: read $pages page(s) — ${addedAll.size} added, $modified modified, $removed removed so far — but more pages remain, so the cursor was NOT advanced; run transactions_sync again to continue."
            }
        }
        // Success only: the cursor advances, persisted in
        // the record beside the Item it belongs to.
        if (cursor.isNotEmpty() && cursor != item.cursor) {
            NovaSettingsPlaid.saveRecord(NovaSettingsPlaid.updateItemCursor(record, item.itemId, cursor))
        }
        val sb = StringBuilder(
            "Transactions for ${item.institution.ifEmpty { item.itemId }} — sync complete: ${addedAll.size} added, $modified modified, $removed removed."
        )
        val n = minOf(addedAll.size, LIST_CAP)
        for (i in 0 until n) sb.append("\n").append(i + 1).append(". ").append(addedAll[i])
        if (addedAll.size > LIST_CAP) sb.append("\n[… ${addedAll.size - LIST_CAP} more added transaction(s) not listed — the cut is named, not silent]")
        return capResult(sb.toString())
    }

    private fun runLinkStart(record: NovaSettingsPlaid.PlaidRecord): String {
        val (code, resp) = try {
            callPlaid(record, "/link/token/create", buildLinkTokenBody(NovaSettingsPlaid.plaidClientUserId()))
        } catch (e: Exception) {
            return "Plaid link_start failed — ${reached(e)}."
        }
        val parsed = parseLinkStart(code, resp)
        if (!parsed.ok) return "Plaid link_start failed — ${parsed.reason}."
        if (parsed.linkToken.isNotEmpty()) NovaSettingsPlaid.setPendingLinkToken(parsed.linkToken)
        return "Plaid link started. Open this hosted link and finish at your bank:\n${parsed.hostedLinkUrl}\n" +
            "The link is good for about 30 minutes. When the bank flow finishes, run the plaid tool's link_exchange operation (no token needed — Nova retrieves the finished session's public token from Plaid itself, which Plaid keeps available for six hours). Plaid's completion redirect cannot carry the token back to this phone, so that retrieval is the step that finishes the connection — nothing is connected until link_exchange succeeds."
    }

    private fun runLinkExchange(record: NovaSettingsPlaid.PlaidRecord, args: JSONObject): String {
        var publicTokens = listOf(args.optString("public_token", "").trim()).filter { it.isNotEmpty() }
        if (publicTokens.isEmpty()) {
            // The documented Hosted Link retrieval leg:
            // /link/token/get over the stored link_token.
            val linkToken = NovaSettingsPlaid.pendingLinkToken()
            if (linkToken.isEmpty()) {
                return "Plaid link_exchange failed: no public_token was given and no link_start session is outstanding — run link_start first, finish at the bank, then link_exchange."
            }
            val (code, resp) = try {
                callPlaid(record, "/link/token/get", JSONObject().put("link_token", linkToken))
            } catch (e: Exception) {
                return "Plaid link_exchange failed — ${reached(e)}."
            }
            if (code !in 200..299) {
                return "Plaid link_exchange failed — ${NovaSettingsPlaid.plaidErrorText(code, resp)}."
            }
            publicTokens = parseLinkTokenGet(code, resp)
            if (publicTokens.isEmpty()) {
                return "Plaid link_exchange: the Hosted Link session has not finished yet (Plaid named no public token for it). Finish the bank flow from the link_start URL, then run link_exchange again — Plaid keeps the finished session's token available for six hours."
            }
        }
        var current = record
        val connected = mutableListOf<String>()
        for (token in publicTokens) {
            val (code, resp) = try {
                callPlaid(current, "/item/public_token/exchange", JSONObject().put("public_token", token))
            } catch (e: Exception) {
                return "Plaid link_exchange failed — ${reached(e)}."
            }
            val ex = parseExchange(code, resp)
            if (!ex.ok) return "Plaid link_exchange failed — ${ex.reason}."
            val instName = resolveInstitutionName(current, ex.accessToken, ex.itemId)
            current = NovaSettingsPlaid.addItem(
                current,
                NovaSettingsPlaid.PlaidItem(ex.accessToken, ex.itemId, instName)
            )
            if (!NovaSettingsPlaid.saveRecord(current)) {
                return "Plaid link_exchange: the bank exchanged, but its Item could not be saved on this phone — it is NOT recorded as linked."
            }
            connected.add(instName.ifEmpty { ex.itemId })
        }
        NovaSettingsPlaid.setPendingLinkToken("")
        return "Bank connected via Plaid: ${connected.joinToString(", ")}. Its accounts are readable now — try the plaid tool's accounts operation."
    }

    /** The institution name for a fresh Item, from Plaid's
     *  own responses: /item/get names the institution_id,
     *  /institutions/get_by_id names the institution. Any
     *  failure falls back to the item_id — a name is never
     *  invented. */
    private fun resolveInstitutionName(record: NovaSettingsPlaid.PlaidRecord, accessToken: String, itemId: String): String {
        try {
            val (code, resp) = callPlaid(record, "/item/get", JSONObject().put("access_token", accessToken))
            if (code !in 200..299) return ""
            val itemObj = JSONObject(resp).optJSONObject("item") ?: return ""
            val instId = itemObj.optString("institution_id", "")
            if (instId.isEmpty()) return ""
            val (code2, resp2) = callPlaid(
                record, "/institutions/get_by_id",
                JSONObject().put("institution_id", instId).put("country_codes", JSONArray().put("US"))
            )
            if (code2 !in 200..299) return ""
            return JSONObject(resp2).optJSONObject("institution")?.optString("name", "") ?: ""
        } catch (e: Exception) {
            return ""
        }
    }

    private fun runItemRemove(record: NovaSettingsPlaid.PlaidRecord, args: JSONObject): String {
        val item = selectItem(record, args) ?: return noItemResult(args)
        val name = item.institution.ifEmpty { item.itemId }
        // The gate comes FIRST — before any HTTP (the mail
        // send shape): removing a bank at Plaid is an
        // outward act, approved under "messages".
        gateOrRefusal("Remove this bank connection at Plaid")?.let { return it }
        // LD-4: the prior-state packet — the item's state is
        // read back (/item/get, this tool's own read) and filed
        // before the remove fires. No prior-state read, no
        // remove.
        val prior = try {
            val (pCode, pBody) = callPlaid(record, "/item/get", JSONObject().put("access_token", item.accessToken))
            NovaPackets.PriorRead(pBody, pCode)
        } catch (e: Exception) {
            null
        }
        val begin = NovaPackets.beginConnectorWrite(
            NovaPackets.loadedStoreDir(), "plaid", "item_remove",
            "Remove this bank connection at Plaid ($name)", prior, inverseFor("item_remove"), compensatingFor("item_remove")
        )
        if (begin is NovaPackets.Begin.Failed) {
            return "Plaid item_remove not done — the bank's prior state could not be read and filed first, so nothing was removed."
        }
        val packetGuard = (begin as? NovaPackets.Begin.Ready)?.guard
        if (packetGuard != null && !NovaPackets.writeAllowed(packetGuard)) {
            NovaPackets.settleConnectorWrite(packetGuard, fired = false, ok = false, resultText = null)
            return "Plaid item_remove not done — the prior-state packet could not be verified, so nothing was removed."
        }
        val (code, resp) = try {
            callPlaid(record, "/item/remove", JSONObject().put("access_token", item.accessToken))
        } catch (e: Exception) {
            if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = false, resultText = null)
            return "Plaid item_remove failed — ${reached(e)}. The bank is still linked."
        }
        if (code !in 200..299) {
            if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = false, resultText = null)
            return "Plaid item_remove failed — ${NovaSettingsPlaid.plaidErrorText(code, resp)}. The bank is still linked."
        }
        NovaSettingsPlaid.saveRecord(NovaSettingsPlaid.removeItem(record, item.itemId))
        val out = "Plaid: $name was removed at Plaid and from this phone. Its data is no longer readable here."
        if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = true, resultText = out)
        return out
    }

    /** LD-4: item_remove has no inverse — a removed item's
     *  access token is dead at Plaid. */
    fun inverseFor(op: String): String? = null

    /** LD-4: the road back for item_remove. */
    fun compensatingFor(op: String): String? = when (op) {
        "item_remove" ->
            "re-link the bank through Plaid Link (link_start, then link_exchange) — the removed item cannot be restored; the packet's prior state names the institution and item that stood"
        else -> null
    }
}
