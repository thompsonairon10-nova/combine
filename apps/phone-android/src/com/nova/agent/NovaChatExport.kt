package com.nova.agent

import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * NovaChatExport — vc88 Change 12 (owner order 2026-11-18
 * 14:33 EST, amended 14:36 + 14:37 + 14:39 EST): the "Open"
 * menu on the chat page. The header's Open button (wired in
 * NovaMainActivity.buildFace, header-right) opens a dropdown
 * card under the header with EXACTLY three rows:
 *  - Share    -> NovaScreens.shareCurrentChat (the shipped door)
 *  - Download -> a format-choice step (PDF / Text (.txt) /
 *                Markdown (.md) / Word (.docx) / Documents);
 *                PDF/Text/Markdown/Word save to the phone's
 *                Downloads folder, Documents saves into the
 *                phone's Documents folder (as a Markdown
 *                document file — the transcript rendering,
 *                .md extension)
 *  - the standing SOUL.md row remains the user's editable
 *    document door; it is separate from the removed bundled
 *    soul prompt asset.
 *
 * READ-MESSAGES LANE (owner order 2026-11-27 02:37 EST,
 * form his from his screenshot 02:39 EST: "i need a speaker
 * icon inside the share tab speak all her messages out
 * loud"): the menu gains a FOURTH row — the speaker row,
 * "Speak her messages" (ic_line_speaker). Tapping it
 * speaks all her messages in the open conversation aloud,
 * in order, through the ElevenLabs road (NovaMessageRead
 * owns the behaviour); while a reading runs the row reads
 * "Stop speaking" and tapping it stops the reading. The
 * three vc88 rows are untouched.
 *
 * Exports are key-hiding scanned exactly like shares
 * (NovaSecrets.scan) — a pasted key never leaves in an export
 * either. Saving mirrors NovaAttach.publishViaMediaStore's
 * IS_PENDING dance on API 29+ (MediaStore.Files collection,
 * so the Documents folder is reachable with the same dance);
 * below 29 it writes the public directory directly and
 * honestly refuses without the storage permission, in
 * NovaAttach's wording.
 *
 * The pure seams (targetFor / mimeFor / formatLabel /
 * exportFileName / transcriptText / wrapText / xmlEscape /
 * docxBytes) carry NO Android calls, so the host fixture
 * (Vc88OpenMenuFixture) executes them directly.
 */
object NovaChatExport {

    // ---------- pure seams (no Android calls) ----------

    /** The five Download choices, in menu order. */
    val FORMAT_CHOICES: List<String> = listOf("PDF", "Text", "Markdown", "Word", "Documents")

    /** The menu label for one choice (the owner's exact
     *  choice wording: PDF, Text (.txt), Markdown (.md),
     *  Word (.docx), Documents). */
    fun formatLabel(choice: String): String = when (choice) {
        "PDF" -> "PDF"
        "Text" -> "Text (.txt)"
        "Markdown" -> "Markdown (.md)"
        "Word" -> "Word (.docx)"
        "Documents" -> "Documents"
        else -> choice
    }

    /** choice -> (file extension, directory constant name).
     *  PDF/Text/Markdown/Word land in "Downloads"; the
     *  Documents choice lands in "Documents" and renders as
     *  Markdown (a .md document file). */
    fun targetFor(choice: String): Pair<String, String> = when (choice) {
        "PDF" -> ".pdf" to "Downloads"
        "Text" -> ".txt" to "Downloads"
        "Markdown" -> ".md" to "Downloads"
        "Word" -> ".docx" to "Downloads"
        "Documents" -> ".md" to "Documents"
        else -> ".txt" to "Downloads"
    }

    /** The MIME type for one exported extension. */
    fun mimeFor(extension: String): String = when (extension) {
        ".pdf" -> "application/pdf"
        ".txt" -> "text/plain"
        ".md" -> "text/markdown"
        ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else -> "application/octet-stream"
    }

    /** A filesystem-safe base name from a chat title. */
    fun safeBaseName(title: String): String {
        val cleaned = title.trim().map { c ->
            if (c.isLetterOrDigit() || c == '-' || c == '_' || c == ' ') c else '_'
        }.joinToString("").trim().trim('_')
        return cleaned.ifEmpty { "Chat" }
    }

    /** The exported file's full name for a chat title + choice. */
    fun exportFileName(title: String, choice: String): String =
        safeBaseName(title) + targetFor(choice).first

    /**
     * The transcript text — the SAME shape NovaScreens.shareChat
     * composes (title line, then "You:" / "Nova:" blocks),
     * key-hiding scanned (NovaSecrets.scan) before it leaves.
     * [messages] is (kind, text) pairs in chat order.
     */
    fun transcriptText(title: String, messages: List<Pair<String, String>>): String {
        val t = title.ifEmpty { "Chat" }
        val sb = StringBuilder()
        sb.append(t).append(" — Nova chat\n\n")
        for ((kind, text) in messages) {
            if (text.isEmpty()) continue
            when (kind) {
                "user" -> sb.append("You: ").append(text).append("\n\n")
                "nova" -> sb.append("Nova: ").append(text).append("\n\n")
            }
        }
        return NovaSecrets.scan(sb.toString()).redacted
    }

    /** The transcript for one stored chat object. */
    fun transcriptFor(chat: JSONObject): String {
        val title = chat.optString("title", "Chat").ifEmpty { "Chat" }
        val msgs = chat.optJSONArray("messages") ?: JSONArray()
        val pairs = mutableListOf<Pair<String, String>>()
        for (j in 0 until msgs.length()) {
            val m = msgs.optJSONObject(j) ?: continue
            // vc216 §STEPS-INFORMATION (§3.3.3): the render
            // gate's text element — an unsplit record never
            // exports / speaks its options markup raw.
            val gateText = if (NovaChat.isHerWordsKind(m.optString("kind"))) {
                NovaChat.displayTextFor(m.optString("text", "")).first
            } else {
                m.optString("text", "")
            }
            pairs.add(m.optString("kind") to gateText)
        }
        return transcriptText(title, pairs)
    }

    /** Word-wrap plain text to [width] columns, preserving
     *  blank lines (the PDF renderer's line source). */
    fun wrapText(text: String, width: Int): List<String> {
        val out = mutableListOf<String>()
        for (raw in text.split("\n")) {
            if (raw.isEmpty()) {
                out.add("")
                continue
            }
            var line = raw
            while (line.length > width) {
                var cut = line.lastIndexOf(' ', width)
                if (cut <= 0) cut = width
                out.add(line.substring(0, cut).trimEnd())
                line = line.substring(cut).trimStart()
            }
            out.add(line)
        }
        return out
    }

    /** XML-escape one line for the DOCX renderer. */
    fun xmlEscape(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * A minimal valid DOCX (OOXML zip) carrying the transcript:
     * [Content_Types].xml, _rels/.rels and word/document.xml
     * with one <w:p> per transcript line, XML-escaped. Pure —
     * java.util.zip only — so the fixture host-runs it.
     */
    fun docxBytes(transcript: String): ByteArray {
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""
        val body = StringBuilder()
        body.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        body.append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
        for (line in transcript.split("\n")) {
            if (line.isEmpty()) {
                body.append("<w:p/>")
            } else {
                body.append("<w:p><w:r><w:t xml:space=\"preserve\">")
                    .append(xmlEscape(line))
                    .append("</w:t></w:r></w:p>")
            }
        }
        body.append("</w:body></w:document>")
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("[Content_Types].xml"))
            zip.write(contentTypes.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("_rels/.rels"))
            zip.write(rels.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(body.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return baos.toByteArray()
    }

    // ---------- PDF renderer (Android) ----------

    /** The transcript as a simple paginated PDF: wrapped text,
     *  one Paint, ~56 lines per page (612x792 page, 36pt
     *  margins, 13pt line height). */
    fun renderPdf(transcript: String): ByteArray {
        val linesPerPage = 56
        val lines = wrapText(transcript, 92)
        val doc = PdfDocument()
        val paint = Paint()
        paint.textSize = 11f
        paint.typeface = Typeface.DEFAULT
        paint.color = Color.BLACK
        val pages = if (lines.isEmpty()) listOf(emptyList<String>()) else lines.chunked(linesPerPage)
        for ((i, pageLines) in pages.withIndex()) {
            val info = PdfDocument.PageInfo.Builder(612, 792, i + 1).create()
            val page = doc.startPage(info)
            var y = 48f
            for (line in pageLines) {
                page.canvas.drawText(line, 36f, y, paint)
                y += 13f
            }
            doc.finishPage(page)
        }
        val baos = ByteArrayOutputStream()
        doc.writeTo(baos)
        doc.close()
        return baos.toByteArray()
    }

    /** The exported bytes for one choice (renderer dispatch by
     *  the target extension: PDF and Word render; Text,
     *  Markdown and Documents are the transcript string). */
    fun renderBytes(choice: String, transcript: String): ByteArray =
        when (targetFor(choice).first) {
            ".pdf" -> renderPdf(transcript)
            ".docx" -> docxBytes(transcript)
            else -> transcript.toByteArray(Charsets.UTF_8)
        }

    // ---------- save (MediaStore, API 29+; public dir below) ----------

    /**
     * Save [bytes] as [name] into the public [dirName] folder
     * ("Downloads" or "Documents"). Returns a human locator
     * (the MediaStore uri on 29+, the file path below it).
     * Mirrors NovaAttach.publishViaMediaStore's IS_PENDING
     * dance; the pre-29 leg refuses honestly, in NovaAttach's
     * wording, without the storage permission.
     */
    fun saveBytes(act: NovaMainActivity, bytes: ByteArray, name: String, mime: String, dirName: String): String {
        val relPath = if (dirName == "Documents") Environment.DIRECTORY_DOCUMENTS else Environment.DIRECTORY_DOWNLOADS
        if (Build.VERSION.SDK_INT >= 29) {
            val cr = act.contentResolver
            val cv = ContentValues()
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime)
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val collection = MediaStore.Files.getContentUri("external")
            val uri = cr.insert(collection, cv)
                ?: throw java.io.IOException("Android's media store refused the file")
            try {
                val out = cr.openOutputStream(uri)
                    ?: throw java.io.IOException("no output stream for the media store entry")
                out.use { o ->
                    o.write(bytes)
                    o.flush()
                }
                val done = ContentValues()
                done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                cr.update(uri, done, null, null)
                return uri.toString()
            } catch (e: Exception) {
                try {
                    cr.delete(uri, null, null)
                } catch (ignored: Exception) {
                }
                throw java.io.IOException(e.message)
            }
        }
        @Suppress("DEPRECATION")
        if (act.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw java.io.IOException(
                "On this Android version, saving to $dirName needs the storage " +
                    "permission, which Nova does not have — nothing was published."
            )
        }
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(relPath)
            ?: throw java.io.IOException("This device has no $dirName folder.")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, name)
        FileOutputStream(file).use { o ->
            o.write(bytes)
            o.flush()
        }
        return file.absolutePath
    }

    /** Export the active chat in [choice] format and say, in
     *  the chat, where it landed (NovaChat.surfaceNote). */
    fun exportChat(act: NovaMainActivity, choice: String) {
        try {
            val chat = NovaChat.activeChat()
            val title = chat.optString("title", "Chat").ifEmpty { "Chat" }
            val transcript = transcriptFor(chat)
            val (ext, dirName) = targetFor(choice)
            val name = exportFileName(title, choice)
            val bytes = renderBytes(choice, transcript)
            saveBytes(act, bytes, name, mimeFor(ext), dirName)
            NovaChat.surfaceNote("Saved this chat as $name — it's in your $dirName folder.")
        } catch (e: Exception) {
            NovaChat.surfaceNote("Saving that export hit a problem: ${e.message}")
        }
    }

    // ---------- Branch ----------

    /**
     * Fork the current conversation into a NEW side chat
     * carrying ONLY the active chat's LAST message — the
     * most recent message in the thread, whichever side
     * sent it (deep-copied, as recorded) — under a new id,
     * titled "<original> (branch)". The whole history is
     * NOT copied: the branch starts from that one message
     * (vc94 Order 11 as corrected, owner 2026-11-19 07:49
     * EST: "it branches off to a new chat ..so it will
     * bring over the last message over" — the earlier
     * full-history copy is superseded). The original is
     * untouched; the branch becomes the active chat
     * (NovaChat.switchChat — the primitives' own
     * store-save idiom), so it appears in the panel's SIDE
     * CHATS list. An empty source branches to an empty new
     * chat. Returns the branch chat.
     */
    fun branchChat(): JSONObject {
        val orig = NovaChat.activeChat()
        val origTitle = orig.optString("title", "Chat").ifEmpty { "Chat" }
        val srcMsgs = orig.optJSONArray("messages")
        val carried = JSONArray()
        if (srcMsgs != null && srcMsgs.length() > 0) {
            val last = srcMsgs.optJSONObject(srcMsgs.length() - 1)
            if (last != null) carried.put(JSONObject(last.toString()))
        }
        val branch = JSONObject()
            .put("id", novaNewId())
            .put("title", "$origTitle (branch)")
            .put("messages", carried)
            .put("createdAt", System.currentTimeMillis())
        NovaChat.chats().put(branch)
        NovaChat.switchChat(branch.getString("id"))
        return branch
    }

    /**
     * Branch carrying the last TWO messages (memory build
     * 52, owner's delete flows, 2026-11-22 20:38 EST): the
     * delete-this-session flow seeds his next conversation
     * from the session's last two messages, in order, deep
     * copies as recorded — the same construction as
     * [branchChat] (whose last-ONE width is vc94's pinned
     * law and is NOT changed by this build), at the width
     * his delete flow names. Fewer than two messages carries
     * what there is; an empty chat branches empty. The
     * branch becomes the active chat. Returns the branch.
     */
    fun branchLastTwo(): JSONObject {
        val orig = NovaChat.activeChat()
        val origTitle = orig.optString("title", "Chat").ifEmpty { "Chat" }
        val srcMsgs = orig.optJSONArray("messages")
        val carried = JSONArray()
        if (srcMsgs != null && srcMsgs.length() > 0) {
            val from = maxOf(0, srcMsgs.length() - 2)
            for (i in from until srcMsgs.length()) {
                val m = srcMsgs.optJSONObject(i) ?: continue
                carried.put(JSONObject(m.toString()))
            }
        }
        val branch = JSONObject()
            .put("id", novaNewId())
            .put("title", "$origTitle (branch)")
            .put("messages", carried)
            .put("createdAt", System.currentTimeMillis())
        NovaChat.chats().put(branch)
        NovaChat.switchChat(branch.getString("id"))
        return branch
    }

    /** Branch and say so in the (new, active) branch chat —
     *  the note lands in the branch only; the original chat
     *  keeps exactly the messages it had.
     *  DOOR NOTE (owner rider 2026-11-21): the Open menu's
     *  Branch row — this function's only UI door — is removed
     *  by the rider and replaced with the SOUL.md row. The
     *  branch machinery stands as-is, door-less: no tap in
     *  the app reaches it after the rider. Recorded in the
     *  loop lane's fence as a named consequence. */
    fun branchAndNote() {
        try {
            val branch = branchChat()
            NovaChat.surfaceNote(
                "Branched this chat as \"${branch.optString("title")}\" — you're in the branch now. The original chat is untouched."
            )
        } catch (e: Exception) {
            NovaChat.surfaceNote("Branching this chat hit a problem: ${e.message}")
        }
    }

    // ---------- the Open menu UI ----------

    private var openMenuScrim: View? = null
    private var openMenuCard: LinearLayout? = null


    fun closeOpenMenu() {
        openMenuCard?.let { (it.parent as? ViewGroup)?.removeView(it) }
        openMenuScrim?.let { (it.parent as? ViewGroup)?.removeView(it) }
        openMenuCard = null
        openMenuScrim = null
    }

    /**
     * The Open dropdown: a scrim + card under the header, in
     * the openPanel / DP-16 chat-menu idiom — a full-screen
     * scrim whose tap dismisses, and a card anchored top-right
     * under the header. Tapping Open again closes it.
     */
    fun showOpenMenu(act: NovaMainActivity) {
        if (openMenuCard != null) {
            closeOpenMenu()
            return
        }
        val host = act.faceRoot()
        val scrim = View(act)
        // vc99: the soft scrim token (was a fixed argb literal).
        scrim.setBackgroundColor(NovaTheme.scrimSoft())
        scrim.setOnClickListener { closeOpenMenu() }
        host.addView(
            scrim,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.flatCard(act, 18)
        card.setPadding(NovaUi.dp(act, 6), NovaUi.dp(act, 6), NovaUi.dp(act, 6), NovaUi.dp(act, 6))
        // The card consumes its own taps (the openPanel drawer
        // idiom) — only the scrim outside it dismisses.
        card.isClickable = true
        buildOpenMenuRows(act, card)
        val cardLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        cardLp.gravity = Gravity.TOP or Gravity.END
        cardLp.topMargin = act.sysTopInsetPx() + NovaUi.dp(act, 52)
        cardLp.rightMargin = NovaUi.dp(act, 12)
        host.addView(card, cardLp)
        openMenuScrim = scrim
        openMenuCard = card
    }

    /** The menu's rows: Share, Group, Download,
     *  and the speaker row (read-messages lane, owner order
     *  2026-11-27 02:39 EST, from his screenshot of this
     *  menu: a speaker icon inside this tab, speaking all
     *  her messages out loud). The speaker row's label is the
     *  reading's state at menu build: "Speak her messages"
     *  at rest, "Stop speaking" while a reading runs — the
     *  one row toggles, through NovaMessageRead.toggle.
     *  vc212 §TALK: a TALK-BACK row stands directly under
     *  the speaker row, on the same surface — its label is
     *  the mode's state at menu build ("Talk-back: Off" /
     *  "Talk-back: On — tap to stop"), and its tap toggles
     *  the mode through NovaMessageRead.toggleTalkBack. No
     *  new settings page: the mode rides the speaker
     *  control's own surface, as ordered. */
    private fun buildOpenMenuRows(act: NovaMainActivity, card: LinearLayout) {
        menuRow(act, card, "ic_line_share", "⤴", "Share") {
            closeOpenMenu()
            NovaScreens.shareCurrentChat(act)
        }
        // vc213 §ICONS (owner orders 2026-12-01 10:01-10:02
        // EST: "The icons group and message needs to go
        // inside the shared icon" + "With the speaker."):
        // the Group row — the header's Group tab, moved
        // inside this menu; its tap is the tab's own toggle
        // (the group sheet opens/closes exactly as before).
        menuRow(act, card, "ic_tab_chat_filled", "👥", "Group") {
            closeOpenMenu()
            act.toggleGroupPanelDoor()
        }
        // BUILD 31 §PC-MESSAGE-OUT (owner, 2026-12-02
        // 21:10 EST: "Delete the pc message"): the Message
        // row that stood here — the PC message
        // conversation's door — is OUT, with the
        // conversation's whole surface (the panel, the
        // /sister door, the thread machinery). The Group
        // row above stands; her PC link (the Tailscale
        // pairing, the Connection-page door, NovaLink)
        // is untouched by the cut.
        menuRow(act, card, "ic_line_download", "↓", "Download") {
            showFormatChoices(act, card)
        }
        menuRow(act, card, "ic_line_heart", "♥", "SOUL.md") {
            closeOpenMenu()
            act.show("mddocs", "SOUL.md")
        }
        menuRow(act, card, "ic_line_speaker", "🔊", NovaMessageRead.menuLabel(NovaMessageRead.speaking)) {
            closeOpenMenu()
            NovaMessageRead.toggle(act)
        }
        menuRow(act, card, "ic_line_speaker", "🔊", NovaMessageRead.talkBackLabel(NovaMessageRead.talkBackOn())) {
            closeOpenMenu()
            NovaMessageRead.toggleTalkBack(act)
        }
    }

    /** The Download format-choice step: the card's content is
     *  swapped in place to the five format choices, with a
     *  Back row returning to the three menu rows. */
    private fun showFormatChoices(act: NovaMainActivity, card: LinearLayout) {
        card.removeAllViews()
        val head = NovaUi.text(act, "Download as", 13f, NovaTheme.chatInk())
        head.setPadding(NovaUi.dp(act, 10), NovaUi.dp(act, 6), NovaUi.dp(act, 16), NovaUi.dp(act, 2))
        card.addView(head)
        for (choice in FORMAT_CHOICES) {
            val iconName = if (choice == "Documents") "ic_step_folder" else "ic_line_download"
            menuRow(act, card, iconName, "↓", formatLabel(choice)) {
                closeOpenMenu()
                exportChat(act, choice)
            }
        }
        menuRow(act, card, "ic_line_chevron_left", "‹", "Back") {
            card.removeAllViews()
            buildOpenMenuRows(act, card)
        }
    }

    /** One menu row (the DP-16 chat-menu row idiom): line icon
     *  + label, full-row tap. */
    private fun menuRow(
        act: NovaMainActivity,
        card: LinearLayout,
        iconName: String,
        glyph: String,
        label: String,
        onTap: () -> Unit
    ) {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 10), NovaUi.dp(act, 10), NovaUi.dp(act, 16), NovaUi.dp(act, 10))
        r.contentDescription = label
        val icon = NovaUi.lineIcon(act, iconName, 18, NovaTheme.chatInk())
        if (icon != null) {
            val ilp = LinearLayout.LayoutParams(NovaUi.dp(act, 18), NovaUi.dp(act, 18))
            ilp.rightMargin = NovaUi.dp(act, 10)
            r.addView(icon, ilp)
        } else {
            val g = NovaUi.text(act, glyph, 15f, NovaTheme.chatInk())
            g.setPadding(0, 0, NovaUi.dp(act, 10), 0)
            r.addView(g)
        }
        r.addView(NovaUi.text(act, label, 15f, NovaTheme.chatInk()))
        r.setOnClickListener { onTap() }
        card.addView(r)
    }
}
