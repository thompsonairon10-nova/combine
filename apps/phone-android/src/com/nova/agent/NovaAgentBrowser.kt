package com.nova.agent

import java.security.MessageDigest
import org.json.JSONObject

/**
 * NovaAgentBrowser — the agent-browser strengthening of the
 * shipped Slot 65 browser job.
 *
 * Slot 65 already read a page as accessibility fields and
 * resolved each planned action from a fresh read. What it did
 * not have was a page model that could survive the page moving:
 * its field identity carried bounds, its job record carried no
 * tab or transfer state, and an action had no pre-flight fresh
 * read dedicated to detecting a mutation between planning and
 * touching. This file supplies that model without replacing
 * the shipped engine or weakening D1/D2:
 *
 * - ELEMENTS. A [Page] is derived from one shipped
 *   [NovaBrowserJob.Read]. Every [Element] receives a stable
 *   semantic key built from its view id when the browser
 *   exposes one, otherwise from role + label + hint + reserved
 *   kind, with an ordinal only among otherwise-identical
 *   elements. Bounds and snapshot indexes are deliberately
 *   absent from the key: inserting a banner or moving a field
 *   does not make it a different element.
 * - TABS. Browser tabs are accessibility facts, not an Android
 *   browser API. Tab-shaped elements are modelled explicitly,
 *   including the selected one and the new-tab control; a tab
 *   switch is therefore an element action on a named tab, and
 *   the active tab is checkpointed in the job record.
 * - RECOVERY. [recovery] compares the page the planner saw
 *   with a fresh pre-action page. If the named element still
 *   stands, the job re-resolves and acts on the fresh field.
 *   If it vanished but the page is recognisably the same task
 *   surface, the job replans instead of touching stale bounds.
 *   If the surface is no longer recognisable, it names a wall.
 * - TRANSFERS. Downloads and uploads are explicit job state,
 *   not side effects inferred from a tap. A [TransferPort]
 *   verifies a download by name and, when supplied, byte count
 *   and SHA-256 at the place the job expects it; an upload is
 *   complete only when the chosen file's name lands back on
 *   the page. The port is a seam so the host fixture exercises
 *   the whole contract with a real file on disk.
 * - CHECKPOINT. [Checkpoint] is persisted inside
 *   BrowserJobRecord: page, active tab, last element/action,
 *   recovery count and transfer outcomes. A long job can
 *   therefore be inspected and resumed from named state rather
 *   than from the step number alone.
 *
 * This file contains no order road. Purchases still travel
 * NovaBrowserJob's staged Commit and NovaBrowserApproval
 * exactly as shipped; element taps on purchases controls are
 * refused by the engine before a hand moves.
 */
object NovaAgentBrowser {

    data class Element(
        val key: String,
        val snapshotIdx: Int,
        val role: String,
        val label: String,
        val hint: String,
        val text: String,
        val editable: Boolean,
        val clickable: Boolean,
        val checked: Boolean?,
        val selected: Boolean?,
        val enabled: Boolean,
        val focused: Boolean,
        val reserved: String,
        val viewId: String,
        val field: NovaAutoRun.FieldLine
    ) {
        fun words(): List<String> = listOf(label, text, hint).filter { it.isNotBlank() }
        val isTab: Boolean get() = role == "tab"
    }

    data class Tab(
        val key: String,
        val title: String,
        val active: Boolean,
        val element: Element
    )

    data class Page(
        val key: String,
        val title: String,
        val surface: String,
        val elements: List<Element>,
        val tabs: List<Tab>,
        val newTab: Element?
    ) {
        fun element(keyOrName: String): Element? =
            NovaAgentBrowser.resolve(this, keyOrName).let {
                if (it is Resolution.Found) it.element else null
            }

        fun summary(): String {
            val sb = StringBuilder()
            sb.append("Page: ").append(title.ifBlank { surface }).append('\n')
            if (tabs.isNotEmpty()) {
                sb.append("Tabs: ").append(
                    tabs.joinToString(" | ") { t -> (if (t.active) "*" else "") + t.title }
                ).append('\n')
            }
            for (e in elements) {
                sb.append('[').append(e.key).append("] ").append(e.role)
                val shown = e.label.ifBlank { e.text }.ifBlank { e.hint }
                if (shown.isNotBlank()) sb.append(" \"").append(shown.take(80)).append('"')
                if (e.text.isNotBlank() && e.text != shown && e.reserved == "none") {
                    sb.append(" text=\"").append(e.text.take(80)).append('"')
                }
                if (e.editable) sb.append(" [editable]")
                if (e.clickable) sb.append(" [tap]")
                if (e.selected == true) sb.append(" [selected]")
                if (!e.enabled) sb.append(" [disabled]")
                if (e.reserved != "none") sb.append(" [protected]")
                sb.append('\n')
            }
            return sb.toString()
        }
    }

    sealed class Resolution {
        data class Found(val element: Element) : Resolution()
        data class Ambiguous(val name: String, val candidates: List<Element>) : Resolution()
        data class Missing(val name: String) : Resolution()
    }

    fun resolve(page: Page, keyOrName: String): Resolution {
        val wanted = keyOrName.trim()
        if (wanted.isEmpty()) return Resolution.Missing(keyOrName)
        page.elements.firstOrNull { it.key == wanted }?.let { return Resolution.Found(it) }
        val n = normalize(wanted)
        val exact = page.elements.filter { e -> e.words().any { normalize(it) == n } }
        if (exact.size == 1) return Resolution.Found(exact[0])
        if (exact.size > 1) return Resolution.Ambiguous(keyOrName, exact)
        val partial = page.elements.filter { e -> e.words().any { normalize(it).contains(n) } }
        return when {
            partial.size == 1 -> Resolution.Found(partial[0])
            partial.size > 1 -> Resolution.Ambiguous(keyOrName, partial)
            else -> Resolution.Missing(keyOrName)
        }
    }

    fun pageOf(read: NovaBrowserJob.Read): Page {
        val counts = LinkedHashMap<String, Int>()
        val elements = read.fields.map { f ->
            val base = semanticBase(f)
            val ordinal = (counts[base] ?: 0) + 1
            counts[base] = ordinal
            val key = if ((counts[base] ?: 0) > 1 || read.fields.count { semanticBase(it) == base } > 1) {
                "$base#$ordinal"
            } else {
                base
            }
            Element(
                key = key,
                snapshotIdx = f.idx,
                role = roleOf(f),
                label = f.label,
                hint = f.hint,
                text = if (f.reserved == "none") f.text else "",
                editable = f.editable,
                clickable = f.clickable,
                checked = f.checked,
                selected = f.selected,
                enabled = f.enabled,
                focused = f.focused,
                reserved = f.reserved,
                viewId = f.viewId,
                field = f
            )
        }
        val tabs = elements.filter { it.isTab }.map { e ->
            Tab(
                key = e.key,
                title = e.label.ifBlank { e.text }.ifBlank { e.hint }.ifBlank { "Untitled tab" },
                active = e.selected == true,
                element = e
            )
        }
        val newTab = elements.firstOrNull { e ->
            e.clickable && e.words().any { normalize(it) == "new tab" }
        }
        val title = read.fields.firstOrNull { !it.editable && it.text.isNotBlank() }?.text?.trim()
            ?: read.fields.firstOrNull { !it.editable && it.label.isNotBlank() }?.label?.trim()
            ?: read.surface
        return Page(
            key = pageKey(read, elements),
            title = title,
            surface = read.surface,
            elements = elements,
            tabs = tabs,
            newTab = newTab
        )
    }

    private fun roleOf(f: NovaAutoRun.FieldLine): String {
        val cls = f.cls.substringAfterLast('.').lowercase()
        return when {
            cls.contains("tab") && !cls.contains("table") -> "tab"
            f.editable -> "field"
            cls.contains("button") -> "button"
            cls.contains("checkbox") -> "checkbox"
            cls.contains("switch") -> "switch"
            cls.contains("image") -> "image"
            f.clickable -> "control"
            else -> "text"
        }
    }

    private fun semanticBase(f: NovaAutoRun.FieldLine): String {
        val role = roleOf(f)
        val idPart = if (f.viewId.isNotBlank()) {
            "id:" + normalize(f.viewId.substringAfterLast('/'))
        } else {
            val words = listOf(f.label, f.hint)
                .map { normalize(it) }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(":")
            if (words.isNotBlank()) words else normalize(f.text).take(48)
        }
        val reserved = if (f.reserved == "none") "" else ":protected-" + normalize(f.reserved)
        return (role + ":" + idPart + reserved).trim(':')
    }

    private fun pageKey(read: NovaBrowserJob.Read, elements: List<Element>): String {
        val sb = StringBuilder(read.surface).append('\n')
        for (e in elements.sortedBy { it.key }) {
            sb.append(e.key)
            if (!e.editable && e.reserved == "none") sb.append('=').append(normalize(e.text))
            sb.append('\n')
        }
        return sha256(sb.toString()).take(24)
    }

    data class PageDiff(
        val added: Set<String>,
        val removed: Set<String>,
        val changed: Set<String>,
        val overlap: Double
    )

    fun diff(before: Page, after: Page): PageDiff {
        val b = before.elements.associateBy { it.key }
        val a = after.elements.associateBy { it.key }
        val common = b.keys.intersect(a.keys)
        val changed = common.filter { k ->
            val x = b[k]!!
            val y = a[k]!!
            x.text != y.text || x.selected != y.selected || x.checked != y.checked || x.enabled != y.enabled
        }.toSet()
        val union = b.keys.union(a.keys)
        return PageDiff(
            added = a.keys - b.keys,
            removed = b.keys - a.keys,
            changed = changed,
            overlap = if (union.isEmpty()) 1.0 else common.size.toDouble() / union.size.toDouble()
        )
    }

    enum class RecoveryDecision { NO_CHANGE, RE_RESOLVE, REPLAN, WALL }

    data class Recovery(
        val decision: RecoveryDecision,
        val reason: String,
        val diff: PageDiff,
        val target: Element?
    )

    /**
     * The page-changed-under-her decision. A surviving target
     * is always re-resolved from the fresh page; a vanished
     * target on a recognisable surface is a replan, never a
     * blind tap; an unrecognisable surface is a wall.
     */
    fun recovery(before: Page, after: Page, targetKeyOrName: String): Recovery {
        val d = diff(before, after)
        val target = after.element(targetKeyOrName)
        return when {
            before.key == after.key && target != null -> Recovery(
                RecoveryDecision.NO_CHANGE, "the page did not change before the action", d, target
            )
            target != null -> Recovery(
                RecoveryDecision.RE_RESOLVE,
                "the page changed, but \"${target.key}\" still stands and was re-resolved from the fresh read",
                d, target
            )
            d.overlap >= 0.35 -> Recovery(
                RecoveryDecision.REPLAN,
                "the page changed and the named element is gone, but the task surface is still recognisable — replan from the fresh read",
                d, null
            )
            else -> Recovery(
                RecoveryDecision.WALL,
                "the page changed beyond recognition and the named element is gone — no stale action was taken",
                d, null
            )
        }
    }

    // ------------------------------------------------------------------
    // Transfers
    // ------------------------------------------------------------------

    enum class TransferKind { DOWNLOAD, UPLOAD }
    enum class TransferState { NOT_STARTED, IN_PROGRESS, COMPLETE, FAILED, UNKNOWN }

    data class TransferExpectation(
        val kind: TransferKind,
        val displayName: String,
        val expectedBytes: Long? = null,
        val expectedSha256: String? = null
    )

    data class TransferObservation(
        val state: TransferState,
        val displayName: String = "",
        val bytes: Long? = null,
        val sha256: String? = null,
        val detail: String = ""
    )

    interface TransferPort {
        fun observe(expectation: TransferExpectation): TransferObservation
        fun chooseUpload(displayName: String): Boolean
    }

    object NoTransferPort : TransferPort {
        override fun observe(expectation: TransferExpectation): TransferObservation =
            TransferObservation(
                TransferState.UNKNOWN,
                expectation.displayName,
                detail = "no transfer verifier is bound on this road"
            )

        override fun chooseUpload(displayName: String): Boolean = false
    }

    fun transferVerified(
        expectation: TransferExpectation,
        observation: TransferObservation
    ): Boolean {
        if (observation.state != TransferState.COMPLETE) return false
        if (!observation.displayName.equals(expectation.displayName, ignoreCase = true)) return false
        if (expectation.expectedBytes != null && observation.bytes != expectation.expectedBytes) return false
        if (expectation.expectedSha256 != null &&
            !observation.sha256.equals(expectation.expectedSha256, ignoreCase = true)
        ) return false
        return true
    }

    fun downloadSignalOnPage(page: Page, displayName: String): Boolean {
        val flat = page.elements.joinToString("\n") { (it.label + " " + it.text).lowercase() }
        val name = displayName.lowercase()
        return flat.contains("download complete") || flat.contains("download finished") ||
            (flat.contains(name) && (flat.contains("downloaded") || flat.contains("saved")))
    }

    fun uploadLanded(page: Page, displayName: String): Boolean =
        page.elements.any { e ->
            e.label.contains(displayName, ignoreCase = true) ||
                e.text.contains(displayName, ignoreCase = true) ||
                e.hint.contains(displayName, ignoreCase = true)
        }

    // ------------------------------------------------------------------
    // Durable long-job checkpoint
    // ------------------------------------------------------------------

    data class Checkpoint(
        var pageKey: String = "",
        var pageTitle: String = "",
        var activeTabTitle: String = "",
        var lastElementKey: String = "",
        var lastAction: String = "",
        var recoveryCount: Int = 0,
        var downloadName: String = "",
        var downloadState: String = "",
        var uploadName: String = "",
        var uploadState: String = ""
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("pageKey", pageKey)
            .put("pageTitle", pageTitle)
            .put("activeTabTitle", activeTabTitle)
            .put("lastElementKey", lastElementKey)
            .put("lastAction", lastAction)
            .put("recoveryCount", recoveryCount)
            .put("downloadName", downloadName)
            .put("downloadState", downloadState)
            .put("uploadName", uploadName)
            .put("uploadState", uploadState)

        companion object {
            fun fromJson(o: JSONObject?): Checkpoint {
                if (o == null) return Checkpoint()
                return Checkpoint(
                    pageKey = o.optString("pageKey", ""),
                    pageTitle = o.optString("pageTitle", ""),
                    activeTabTitle = o.optString("activeTabTitle", ""),
                    lastElementKey = o.optString("lastElementKey", ""),
                    lastAction = o.optString("lastAction", ""),
                    recoveryCount = o.optInt("recoveryCount", 0),
                    downloadName = o.optString("downloadName", ""),
                    downloadState = o.optString("downloadState", ""),
                    uploadName = o.optString("uploadName", ""),
                    uploadState = o.optString("uploadState", "")
                )
            }
        }
    }

    /** The close control for a named tab, when the browser's
     *  accessibility tree exposes one. A control explicitly
     *  naming the tab wins; a sole generic close-tab control
     *  is the only fallback (never one of several guesses). */
    fun closeControlFor(page: Page, tabTitle: String): Element? {
        val closes = page.elements.filter { e ->
            e.clickable && e.words().any { w ->
                val n = normalize(w)
                n == "close tab" || n.startsWith("close ") && n.contains(normalize(tabTitle))
            }
        }
        return closes.firstOrNull { e ->
            e.words().any { normalize(it).contains(normalize(tabTitle)) }
        } ?: closes.singleOrNull()
    }

    fun checkpointFor(page: Page, previous: Checkpoint): Checkpoint {
        previous.pageKey = page.key
        previous.pageTitle = page.title
        previous.activeTabTitle = page.tabs.firstOrNull { it.active }?.title ?: previous.activeTabTitle
        return previous
    }

    fun normalize(s: String): String = s.lowercase()
        .replace(Regex("[^a-z0-9]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun sha256(text: String): String = sha256(text.toByteArray(Charsets.UTF_8))

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
