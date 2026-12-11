package com.nova.agent

import android.content.Intent
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaScreens2 — Today, Projects, person/goal detail pages,
 * the Her .md documents, the goals page's Tasks + Tracking
 * sections, tracked-item adding, Languages, and the sandboxed
 * site preview. (vc74: the Library tile-grid home that stood
 * here is deleted with the Library — charter item 1; the
 * pages it doored stay, re-home pending the owner's word, R-1.)
 */
object NovaScreens2 {


    fun scrollBox(act: NovaMainActivity, box: LinearLayout): LinearLayout {
        val scroll = ScrollView(act)
        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        inner.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 12), NovaUi.dp(act, 16), NovaUi.dp(act, 16))
        scroll.addView(inner)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return inner
    }

    private fun fmtTs(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))

    private fun arr(key: String): JSONArray {
        val store = NovaStore.store()
        return store.optJSONArray(key) ?: JSONArray().also { store.put(key, it) }
    }

    // ---------- Today ----------

    fun todayPage(act: NovaMainActivity, box: LinearLayout) {
        val inner = scrollBox(act, box)
        val store = NovaStore.store()
        fun openCount(key: String): Int {
            val a = store.optJSONArray(key) ?: return 0
            var n = 0
            for (j in 0 until a.length()) {
                if (!(a.optJSONObject(j)?.optBoolean("done", false) ?: false)) n++
            }
            return n
        }
        NovaScreens.section(act, inner, "Your day at a glance")
        NovaScreens.bodyText(act, inner, "Chats: ${store.optJSONArray("chats")?.length() ?: 0} · Memories: ${store.optJSONArray("memories")?.length() ?: 0}")
        NovaScreens.bodyText(act, inner, "Goals open: ${openCount("goals")} · Ideas: ${store.optJSONArray("ideas")?.length() ?: 0}")
        NovaScreens.bodyText(act, inner, "Projects: ${store.optJSONArray("projects")?.length() ?: 0} · Designs: ${store.optJSONArray("egm")?.length() ?: 0}")
        NovaScreens.bodyText(act, inner, "PC link: ${NovaLink.statusText(act)}")
        NovaScreens.section(act, inner, "The last thing Nova did")
        val last = NovaJournal.lastAction()
        if (last != null) {
            NovaScreens.bodyText(act, inner, "${fmtTs(last.optLong("ts"))} — ${last.optString("text", "")} (${last.optString("status", "")})")
        } else {
            NovaScreens.mutedText(act, inner, "Nothing recorded yet.")
        }
        NovaScreens.section(act, inner, "Action history (last 20)")
        val acts = NovaJournal.actions()
        if (acts.length() == 0) NovaScreens.mutedText(act, inner, "No actions recorded yet.")
        for (j in acts.length() - 1 downTo maxOf(0, acts.length() - 20)) {
            val a = acts.optJSONObject(j) ?: continue
            NovaScreens.bodyText(act, inner, "${fmtTs(a.optLong("ts"))} — ${a.optString("text", "")} (${a.optString("status", "")})")
        }
    }

    // ---------- Project detail ----------

    fun projectPage(act: NovaMainActivity, box: LinearLayout, id: String) {
        val inner = scrollBox(act, box)
        val projects = arr("projects")
        var proj: JSONObject? = null
        for (p in 0 until projects.length()) {
            if (projects.optJSONObject(p)?.optString("id") == id) proj = projects.optJSONObject(p)
        }
        if (proj == null) {
            NovaScreens.mutedText(act, inner, "That project is not here anymore.")
            return
        }
        NovaScreens.bodyText(act, inner, proj.optString("name", "Project"), 16f)
        NovaScreens.mutedText(act, inner, "Started ${fmtTs(proj.optLong("ts"))}")
        NovaScreens.section(act, inner, "Plan")
        val plan = NovaScreens.styledInput(act)
        plan.setText(proj.optString("plan", ""))
        plan.setTextColor(act.theme.text)
        plan.minLines = 3
        inner.addView(plan)
        NovaScreens.secondaryButton(act, inner, "Save the plan") {
            proj.put("plan", plan.text.toString())
            NovaStore.saveNow()
            NovaChat.surfaceNote("Project plan saved.")
        }
        NovaScreens.mutedText(act, inner, "Work on a project continues in Chat — mention the project by name and Nova picks it up there.")
        NovaScreens.secondaryButton(act, inner, "Open in Chat") {
            act.show("chat")
            NovaChat.surfaceNote("Project: ${proj.optString("name", "")} — say what to do with it and Nova works on it here.")
        }
        // vc90 Change 4: the "Run / build this project" button
        // stood here — it started NovaAppFlow's preview flow,
        // REMOVED with NovaAppFlow entire. Building a project
        // runs from Chat through the Phone builder (the line
        // above this page's buttons already says so).
    }

    // ---------- Her .md files ----------

    val MD_DOC_NAMES = listOf(
        "RULES.md", "AGENTS.md", "OPERATING-PRINCIPLES.md",
        "IDENTITY.md", "USER.md", "MEMORY.md", "TOOLS.md", "SOUL.md"
    )

    fun mdDocs(): JSONArray {
        val docs = arr("mdDocs")
        if (docs.length() == 0) {
            for (n in MD_DOC_NAMES) {
                docs.put(JSONObject().put("name", n).put("body", ""))
            }
            NovaStore.saveSoon()
        }
        return docs
    }

    fun mdDoc(name: String): JSONObject? {
        val docs = mdDocs()
        for (i in 0 until docs.length()) {
            if (docs.optJSONObject(i)?.optString("name") == name) return docs.optJSONObject(i)
        }
        return null
    }

    /** Route a remembered fact into MEMORY.md as well (INV-311). */
    fun routeFactToMemoryDoc(text: String) {
        val doc = mdDoc("MEMORY.md") ?: return
        val line = "- ${fmtTs(System.currentTimeMillis())} — $text"
        val body = doc.optString("body")
        doc.put("body", if (body.isEmpty()) line else "$body\n$line")
    }

    /** Scrub MEMORY.md's dated memory lines (memory build
     *  52): the delete flows remove a day tab's lines
     *  ([dayKey] != null) or every dated memory line
     *  ([dayKey] == null) from the document copy of her
     *  memory, so a deleted fact does not stay readable in
     *  her documents. Hand-written document content is not a
     *  memory line and stands (NovaMemoryPrune's rule). The
     *  vault's document mirror re-renders from the store at
     *  the next reconcile. */
    fun scrubMemoryDoc(dayKey: String?) {
        val doc = mdDoc("MEMORY.md") ?: return
        val body = doc.optString("body")
        val scrubbed = NovaMemoryPrune.scrubMemoryDocLines(body, dayKey)
        if (scrubbed != body) {
            doc.put("body", scrubbed)
            NovaStore.saveSoon()
        }
    }

    /** The bundled documents home (vc92, owner fix-everything
     *  order 2026-11-19 + audit D-3): the .md files shipped under
     *  assets/docs/, listed live from the APK's own asset table —
     *  never a hardcoded list, so a doc added to or removed from
     *  the bundle shows here exactly as shipped.
     *  vc139: her documents live in a layered tree under
     *  assets/docs/ (product / architecture / decisions /
     *  contracts / security / quality / operations / prompts,
     *  the map and her agents file at the root) — the listing
     *  walks the tree and returns each document's tree path
     *  (e.g. "product/chat.md"), the same path the bundled:
     *  reader opens under docs/. */
    fun bundledDocNames(act: NovaMainActivity): List<String> = try {
        val out = mutableListOf<String>()
        fun walk(prefix: String) {
            for (entry in act.assets.list(prefix) ?: emptyArray()) {
                val path = "$prefix/$entry"
                if (entry.endsWith(".md")) out.add(path.removePrefix("docs/"))
                else walk(path)
            }
        }
        walk("docs")
        out.sorted()
    } catch (e: Exception) {
        emptyList()
    }

    fun mdDocsPage(act: NovaMainActivity, box: LinearLayout, arg: String) {
        val inner = scrollBox(act, box)
        if (arg.startsWith("bundled:")) {
            // A bundled document, rendered read-only through the
            // same asset-text path the connector docs use
            // (NovaContext.assetText, as in NovaConnectors.detail).
            val name = arg.removePrefix("bundled:")
            NovaScreens.bodyText(act, inner, name, 16f)
            val text = NovaContext.assetText(act, "docs/$name")
            NovaScreens.bodyText(
                act, inner,
                text.ifEmpty { "That document could not be read." }, 12.5f
            )
            NovaScreens.secondaryButton(act, inner, "‹ All documents") {
                act.show("mddocs")
            }
            return
        }
        if (arg.isEmpty()) {
            NovaScreens.mutedText(act, inner, "Her eight .md documents — readable and editable here, part of what she reads about herself and you, and part of the recovery export.")
            val docs = mdDocs()
            for (i in 0 until docs.length()) {
                val d = docs.optJSONObject(i) ?: continue
                NovaScreens.row(act, inner, d.optString("name"), "${d.optString("body").length} chars") {
                    act.show("mddocs", d.optString("name"))
                }
            }
            // vc92 + audit D-3: the bundled documents (assets/docs)
            // stand on this same page, under their own section —
            // before vc92 no code path loaded them at all.
            val bundled = bundledDocNames(act)
            if (bundled.isNotEmpty()) {
                NovaScreens.section(act, inner, "Her bundled documents")
                NovaScreens.mutedText(act, inner, "The documents shipped inside the app — what she is, how she works, her privacy and updates. Read-only here; they change with the build.")
                for (name in bundled) {
                    NovaScreens.row(act, inner, name, "Bundled document") {
                        act.show("mddocs", "bundled:$name")
                    }
                }
            }
            return
        }
        val doc = mdDoc(arg)
        if (doc == null) {
            NovaScreens.mutedText(act, inner, "That document is not here.")
            return
        }
        val body = NovaScreens.styledInput(act)
        body.setText(doc.optString("body", ""))
        body.setTextColor(act.theme.text)
        body.minLines = 12
        inner.addView(body)
        NovaScreens.actionButton(act, inner, "Save $arg") {
            val scan = NovaSecrets.scan(body.text.toString())
            doc.put("body", scan.redacted)
            NovaStore.saveNow()
            NovaJournal.logAction("Edited $arg", "done")
            if (scan.findings.isNotEmpty()) NovaChat.surfaceNote(NovaSecrets.noteLine(scan.findings))
            act.show("mddocs")
        }
    }

    // ---------- Person detail ----------

    fun personPage(act: NovaMainActivity, box: LinearLayout, id: String) {
        val inner = scrollBox(act, box)
        val people = arr("people")
        var person: JSONObject? = null
        var personIdx = -1
        for (i in 0 until people.length()) {
            val p = people.optJSONObject(i) ?: continue
            if (p.optString("id") == id || p.optString("name") == id) {
                person = p
                personIdx = i
            }
        }
        if (person == null) {
            NovaScreens.mutedText(act, inner, "That person is not here anymore.")
            return
        }
        NovaScreens.bodyText(act, inner, person.optString("name", "Person"), 16f)
        // vc70 (AD-20): a whitelist with pretty labels — raw
        // store key names never render as UI, `notes` is
        // skipped here (it has its own field below), and
        // every value type is stringified, not just Strings.
        val personFields = listOf(
            "relation" to "Relation", "birthday" to "Birthday",
            "email" to "Email", "phone" to "Phone",
            "address" to "Address", "work" to "Work"
        )
        for ((k, label) in personFields) {
            if (!person.has(k)) continue
            val v = person.opt(k)
            val s = when (v) {
                null, JSONObject.NULL -> ""
                is JSONArray -> (0 until v.length()).joinToString(", ") { v.optString(it) }
                else -> v.toString()
            }
            if (s.isNotEmpty()) NovaScreens.bodyText(act, inner, "$label: $s")
        }
        NovaScreens.section(act, inner, "Notes")
        val notes = NovaScreens.styledInput(act)
        notes.setText(person.optString("notes", ""))
        notes.setTextColor(act.theme.text)
        notes.minLines = 3
        inner.addView(notes)
        NovaScreens.actionButton(act, inner, "Save notes") {
            person.put("notes", notes.text.toString())
            NovaStore.saveNow()
            NovaChat.surfaceNote("Notes saved for ${person.optString("name", "them")}.")
        }
        NovaScreens.section(act, inner, "Forget")
        NovaScreens.dangerButton(act, inner, "Forget this person") {
            NovaScreens.bodyText(act, inner, "Forget ${person.optString("name", "this person")}? Everything saved about them goes.")
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            val yes = NovaScreens.styledButton(act)
            yes.text = "Yes, forget"
            yes.setOnClickListener {
                people.remove(personIdx)
                NovaStore.saveNow()
                NovaJournal.logAction("Forgot a person", "done")
                act.show("people")
            }
            row.addView(yes)
            val no = NovaScreens.styledButton(act)
            no.text = "Cancel"
            no.setOnClickListener { act.show("person", id) }
            val noLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            noLp.leftMargin = NovaUi.dp(act, 8)
            row.addView(no, noLp)
            inner.addView(row)
        }
    }

    // ---------- Goal detail + goals page sections ----------

    fun goalPage(act: NovaMainActivity, box: LinearLayout, id: String) {
        val inner = scrollBox(act, box)
        val goals = arr("goals")
        var goal: JSONObject? = null
        for (i in 0 until goals.length()) {
            if (goals.optJSONObject(i)?.optString("id") == id) goal = goals.optJSONObject(i)
        }
        if (goal == null) {
            NovaScreens.mutedText(act, inner, "That goal is not here anymore.")
            return
        }
        NovaScreens.bodyText(act, inner, goal.optString("text", "Goal"), 16f)
        // vc68 P3: the goal's optional due date — set / change /
        // clear with a plain yyyy-MM-dd entry (the app's
        // styledInput pattern; no new dependency, no picker).
        // The value lives on the record as `dueAt` via
        // NovaDueDate; clearing removes the key entirely.
        NovaScreens.section(act, inner, "Due date")
        val goalDue = NovaDueDate.readDueAt(goal)
        NovaScreens.bodyText(
            act, inner,
            if (goalDue != null) "Due: ${NovaDueDate.formatDueDateDisplay(goalDue)}"
            else "No due date set."
        )
        val dueInput = NovaScreens.styledInput(act)
        dueInput.hint = "yyyy-MM-dd"
        dueInput.setText(NovaDueDate.formatDueDateText(goalDue))
        dueInput.setTextColor(act.theme.text)
        inner.addView(dueInput)
        NovaScreens.secondaryButton(act, inner, "Save due date") {
            val raw = dueInput.text.toString().trim()
            if (raw.isEmpty()) {
                NovaDueDate.writeDueAt(goal, null)
                NovaStore.saveNow()
                NovaChat.syncPlannedReminders()
                NovaJournal.logAction("Goal due date cleared", "done")
                act.show("goal", id)
            } else {
                val parsed = NovaDueDate.parseDueDateText(raw)
                if (parsed == null) {
                    NovaChat.surfaceNote("That date didn't read — use yyyy-MM-dd, like 2026-11-20. Nothing was changed.")
                } else {
                    NovaDueDate.writeDueAt(goal, parsed)
                    NovaStore.saveNow()
                    NovaChat.syncPlannedReminders()
                    NovaJournal.logAction("Goal due date set", "done")
                    act.show("goal", id)
                }
            }
        }
        if (goalDue != null) {
            NovaScreens.secondaryButton(act, inner, "Clear due date") {
                NovaDueDate.writeDueAt(goal, null)
                NovaStore.saveNow()
                NovaChat.syncPlannedReminders()
                NovaJournal.logAction("Goal due date cleared", "done")
                act.show("goal", id)
            }
        }
        NovaScreens.section(act, inner, "Notes")
        val notes = NovaScreens.styledInput(act)
        notes.setText(goal.optString("notes", ""))
        notes.setTextColor(act.theme.text)
        notes.minLines = 3
        inner.addView(notes)
        NovaScreens.actionButton(act, inner, "Save notes") {
            goal.put("notes", notes.text.toString())
            NovaStore.saveNow()
            NovaChat.surfaceNote("Goal notes saved.")
        }
        NovaScreens.section(act, inner, "Sub-goals")
        val subs = goal.optJSONArray("subgoals") ?: JSONArray().also { goal.put("subgoals", it) }
        for (i in 0 until subs.length()) {
            val sg = subs.optJSONObject(i) ?: continue
            NovaScreens.row(act, inner, (if (sg.optBoolean("done", false)) "✓ " else "") + sg.optString("text", ""), "") {
                sg.put("done", !sg.optBoolean("done", false))
                NovaStore.saveNow()
                act.show("goal", id)
            }
        }
        val subInput = NovaScreens.styledInput(act)
        subInput.hint = "Add a sub-goal"
        subInput.setTextColor(act.theme.text)
        inner.addView(subInput)
        NovaScreens.secondaryButton(act, inner, "Add sub-goal") {
            val t = subInput.text.toString().trim()
            if (t.isEmpty()) return@secondaryButton
            subs.put(JSONObject().put("text", t).put("done", false))
            NovaStore.saveNow()
            act.show("goal", id)
        }
        NovaScreens.section(act, inner, "Progress log")
        val log = goal.optJSONArray("log") ?: JSONArray().also { goal.put("log", it) }
        for (i in log.length() - 1 downTo 0) {
            val e = log.optJSONObject(i) ?: continue
            NovaScreens.bodyText(act, inner, "${fmtTs(e.optLong("ts"))} — ${e.optString("text", "")}")
        }
        val logInput = NovaScreens.styledInput(act)
        logInput.hint = "Add a progress entry"
        logInput.setTextColor(act.theme.text)
        inner.addView(logInput)
        NovaScreens.secondaryButton(act, inner, "Add entry") {
            val t = logInput.text.toString().trim()
            if (t.isEmpty()) return@secondaryButton
            log.put(JSONObject().put("text", t).put("ts", System.currentTimeMillis()))
            NovaStore.saveNow()
            NovaJournal.logAction("Goal progress logged", "done")
            act.show("goal", id)
        }
    }

    // vc88 CHANGE 6: the Tracked page is REMOVED with the
    // tasks/tracked-items layer (owner, 2026-11-18 13:53 EST).
    // Reminders live in chat + their store array; cron jobs
    // are the one scheduling record. No page remains.

    // ---------- Goals page ----------

    fun goalsPage(act: NovaMainActivity, box: LinearLayout) {
        val inner = scrollBox(act, box)
        NovaScreens.section(act, inner, "Goals")
        val input = NovaScreens.styledInput(act)
        input.hint = "Add a goal"
        input.setTextColor(act.theme.text)
        input.setHintTextColor(act.theme.muted)
        inner.addView(input)
        NovaScreens.actionButton(act, inner, "Add") {
            val t = input.text.toString().trim()
            if (t.isEmpty()) return@actionButton
            arr("goals").put(JSONObject().put("id", novaNewId()).put("text", t).put("ts", System.currentTimeMillis()).put("done", false))
            NovaStore.saveNow()
            act.show("goals")
        }
        val goals = arr("goals")
        if (goals.length() == 0) NovaScreens.mutedText(act, inner, "No goals yet — say \u201cmy goal is \u2026\u201d in chat.")
        for (i in goals.length() - 1 downTo 0) {
            val g = goals.optJSONObject(i) ?: continue
            val done = g.optBoolean("done", false)
            // vc68 P3: a dated goal names its date in the row's
            // subtitle; an undated goal keeps the old subtitle
            // byte-for-byte.
            val gDue = NovaDueDate.readDueAt(g)
            val gSub = if (gDue != null) "Due ${NovaDueDate.formatDueDateText(gDue)} · Tap for notes, sub-goals and the progress log"
            else "Tap for notes, sub-goals and the progress log"
            NovaScreens.row(act, inner, (if (done) "✓ " else "") + g.optString("text", ""), gSub) {
                act.show("goal", g.optString("id"))
            }
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            val toggle = NovaScreens.styledButton(act)
            toggle.text = if (done) "Reopen" else "Mark done"
            toggle.setOnClickListener {
                g.put("done", !done)
                NovaStore.saveNow()
                act.show("goals")
            }
            row.addView(toggle)
            val del = NovaScreens.styledButton(act)
            del.text = "Delete"
            // A3-17: deletes wear the danger treatment
            // (danger ink + danger ground, the dangerButton
            // idiom) — no behaviour change.
            del.setTextColor(NovaTheme.danger())
            del.background = NovaUi.flatDanger(act, NovaTheme.Radius.MEDIUM)
            del.setOnClickListener {
                goals.remove(i)
                NovaStore.saveNow()
                act.show("goals")
            }
            val delLp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            delLp2.leftMargin = NovaUi.dp(act, 8)
            row.addView(del, delLp2)
            inner.addView(row)
        }
        // vc88 CHANGE 6: the Tasks + Tracking sections that
        // stood under Goals are REMOVED with the tasks layer
        // — the Goals page is goals only now.
    }

    // ---------- People page (tap → person detail) ----------

    fun peoplePage(act: NovaMainActivity, box: LinearLayout) {
        val inner = scrollBox(act, box)
        val people = arr("people")
        if (people.length() == 0) {
            NovaScreens.mutedText(act, inner, "No people saved yet. Tell Nova about someone in chat — \u201cmy sister is Ada\u201d — and she keeps them here.")
            return
        }
        for (i in 0 until people.length()) {
            val p = people.optJSONObject(i) ?: continue
            val sub = listOf(p.optString("relation", ""), p.optString("notes", "").take(60)).filter { it.isNotEmpty() }.joinToString(" · ")
            NovaScreens.row(act, inner, p.optString("name", "Person"), sub) {
                act.show("person", p.optString("id").ifEmpty { p.optString("name") })
            }
        }
    }

    // ---------- Languages ----------

    fun languagesPage(act: NovaMainActivity, box: LinearLayout) {
        val inner = scrollBox(act, box)
        NovaScreens.mutedText(act, inner, "Translation happens in Chat — say \u201ctranslate thank you to japanese\u201d. These common phrases are built in and work on the phone, with no connection at all.")
        val phrases = listOf(
            "Hello" to mapOf("Spanish" to "Hola", "French" to "Bonjour", "German" to "Hallo", "Japanese" to "こんにちは"),
            "Thank you" to mapOf("Spanish" to "Gracias", "French" to "Merci", "German" to "Danke", "Japanese" to "ありがとう"),
            "Please" to mapOf("Spanish" to "Por favor", "French" to "S'il vous plaît", "German" to "Bitte", "Japanese" to "お願いします"),
            "Goodbye" to mapOf("Spanish" to "Adiós", "French" to "Au revoir", "German" to "Auf Wiedersehen", "Japanese" to "さようなら"),
            "Yes" to mapOf("Spanish" to "Sí", "French" to "Oui", "German" to "Ja", "Japanese" to "はい"),
            "No" to mapOf("Spanish" to "No", "French" to "Non", "German" to "Nein", "Japanese" to "いいえ"),
            "Excuse me" to mapOf("Spanish" to "Perdón", "French" to "Excusez-moi", "German" to "Entschuldigung", "Japanese" to "すみません"),
            "I don't understand" to mapOf("Spanish" to "No entiendo", "French" to "Je ne comprends pas", "German" to "Ich verstehe nicht", "Japanese" to "わかりません"),
            "How are you?" to mapOf("Spanish" to "¿Cómo estás?", "French" to "Comment allez-vous?", "German" to "Wie geht es dir?", "Japanese" to "お元気ですか？"),
            "Good morning" to mapOf("Spanish" to "Buenos días", "French" to "Bonjour", "German" to "Guten Morgen", "Japanese" to "おはようございます")
        )
        for ((en, map) in phrases) {
            NovaScreens.section(act, inner, en)
            for ((lang, tr) in map) {
                NovaScreens.bodyText(act, inner, "$lang: $tr")
            }
        }
    }

    // ---------- Sites (sandboxed preview) ----------

    fun sitesPage(act: NovaMainActivity, box: LinearLayout) {
        val inner = scrollBox(act, box)
        val sites = arr("sites")
        if (sites.length() == 0) NovaScreens.mutedText(act, inner, "No built sites saved yet — sites Nova builds on this phone land here as previews.")
        for (i in 0 until sites.length()) {
            val site = sites.optJSONObject(i) ?: continue
            NovaScreens.row(act, inner, site.optString("name", "Site"), site.optString("spec", "").take(80)) {
                act.show("site", site.optString("id"))
            }
        }
    }

    fun sitePage(act: NovaMainActivity, box: LinearLayout, id: String) {
        val inner = scrollBox(act, box)
        val sites = arr("sites")
        var site: JSONObject? = null
        for (i in 0 until sites.length()) {
            if (sites.optJSONObject(i)?.optString("id") == id) site = sites.optJSONObject(i)
        }
        if (site == null) {
            NovaScreens.mutedText(act, inner, "That site is not here anymore.")
            return
        }
        NovaScreens.bodyText(act, inner, site.optString("name", "Site"), 16f)
        val html = site.optString("html", "")
        if (html.isEmpty()) {
            NovaScreens.mutedText(act, inner, "This site has no HTML saved — nothing to preview.")
        } else {
            // Sandboxed preview: its own WebView, scripts allowed,
            // NO JavascriptInterface, NO file/content access, and
            // loadData (not a file URL) so the preview cannot reach
            // Nova's store. This is a preview surface, not the face.
            val wv = WebView(act)
            with(wv.settings) {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                setAllowFileAccessFromFileURLs(false)
                setAllowUniversalAccessFromFileURLs(false)
            }
            // A3-37: the outer page owns scrolling — the preview
            // does not scroll itself (scrollbars off; MOVE touches
            // are consumed so drags scroll the page, taps/links
            // still pass), and it is sized to its content height
            // once the page finishes loading. Sandboxing above
            // is untouched.
            wv.isVerticalScrollBarEnabled = false
            wv.isHorizontalScrollBarEnabled = false
            wv.setOnTouchListener { _, event -> event.action == MotionEvent.ACTION_MOVE }
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val webView = view ?: return
                    val contentPx = (webView.contentHeight * webView.scale).toInt()
                    if (contentPx > 0) {
                        val lp = webView.layoutParams
                        if (lp != null && lp.height != contentPx) {
                            lp.height = contentPx
                            webView.layoutParams = lp
                            webView.requestLayout()
                        }
                    }
                }
            }
            // vc99: the preview ground wears the theme behind
            // the user content (the content's own HTML/CSS is
            // untouched — it is not Nova's chrome).
            wv.setBackgroundColor(NovaTheme.bg())
            wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            inner.addView(wv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(act, 420)))
        }
        NovaScreens.section(act, inner, "Spec")
        val spec = site.optString("spec", "")
        NovaScreens.bodyText(act, inner, spec.ifEmpty { "No spec saved for this site." })
        val qa = site.optJSONObject("qa")
        if (qa != null) {
            NovaScreens.bodyText(act, inner, "QA rubric: ${qa}")
        }
        NovaScreens.secondaryButton(act, inner, "Export .html") {
            try {
                val dir = File(act.filesDir, "exports")
                dir.mkdirs()
                val safe = site.optString("name", "site").replace(Regex("[^A-Za-z0-9._-]"), "_")
                val f = File(dir, "$safe.html")
                f.writeText(html, Charsets.UTF_8)
                val uri = android.net.Uri.parse("content://com.nova.agent.files/" + f.name)
                val send = Intent(Intent.ACTION_SEND)
                send.type = "text/html"
                send.putExtra(Intent.EXTRA_STREAM, uri)
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                act.startActivity(Intent.createChooser(send, "Export the site HTML"))
            } catch (e: Exception) {
                NovaChat.surfaceNote("Export failed: ${e.message}")
            }
        }
    }
}
