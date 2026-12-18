package com.nova.agent

import android.content.Context
import org.xmlpull.v1.XmlPullParser
import android.util.Xml
import java.io.StringReader

/** Shared read and action road for a paired ADB client in Nova Linux. */
object NovaAdbUi {
    private fun run(ctx: Context, command: String): String? {
        if (NovaLinux.currentState(ctx) != NovaLinuxCore.BuilderState.READY) return null
        val id = "adb-ui-" + novaNewId()
        if (NovaLinux.submitTermCommand(ctx, command, NovaLinux.homePath(ctx), id) <= 0) return null
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(250)
            when (NovaLinux.pollTerm(ctx, id).state) {
                NovaLinuxCore.TermState.OK -> return NovaLinux.readTermLogTail(ctx, id, 500)
                NovaLinuxCore.TermState.FAILED, NovaLinuxCore.TermState.KILLED -> return null
                else -> Unit
            }
        }
        return null
    }

    private fun adb(args: String): String = "\"\$APK_TOOLS_HOME/bin/adb\" $args"

    fun connected(ctx: Context): Boolean = run(ctx, adb("get-state"))?.lineSequence()?.any { it.trim() == "device" } == true

    fun foregroundPackage(ctx: Context): String? {
        val output = run(ctx, adb("shell dumpsys window windows")) ?: return null
        val focus = output.lineSequence().firstOrNull { it.contains("mCurrentFocus") || it.contains("mFocusedApp") } ?: return null
        return Regex("([a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+)/").find(focus)?.groupValues?.get(1)
    }

    fun dump(ctx: Context): String? {
        val raw = run(ctx, adb("shell uiautomator dump /sdcard/nova-window.xml >/dev/null") + " && " +
            adb("shell cat /sdcard/nova-window.xml")) ?: return null
        return raw.substringAfter("<?xml", "").takeIf { it.isNotEmpty() }?.let { "<?xml$it" }
    }

    fun readStructured(ctx: Context): String? {
        val xml = dump(ctx) ?: return null
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val lines = mutableListOf<String>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && lines.size < 120) {
            if (event == XmlPullParser.START_TAG && parser.name == "node") {
                val cls = parser.getAttributeValue(null, "class") ?: "View"
                val text = parser.getAttributeValue(null, "text") ?: ""
                val desc = parser.getAttributeValue(null, "content-desc") ?: ""
                val bounds = parser.getAttributeValue(null, "bounds") ?: "[0,0][0,0]"
                val nums = Regex("\\d+").findAll(bounds).map { it.value }.take(4).toList()
                if (nums.size == 4) {
                    val label = desc.ifEmpty { text }.replace("\\", "\\\\").replace("\"", "\\\"").take(100)
                    val value = text.replace("\\", "\\\\").replace("\"", "\\\"").take(100)
                    val editable = cls.contains("EditText")
                    val password = parser.getAttributeValue(null, "password") == "true"
                    val clickable = parser.getAttributeValue(null, "clickable") == "true"
                    val checked = parser.getAttributeValue(null, "checked") == "true"
                    val selected = parser.getAttributeValue(null, "selected") == "true"
                    val enabled = parser.getAttributeValue(null, "enabled") != "false"
                    val focused = parser.getAttributeValue(null, "focused") == "true"
                    val id = (parser.getAttributeValue(null, "resource-id") ?: "").replace("\"", "\\\"")
                    lines.add("FIELD idx=${lines.size} class=${cls.substringAfterLast('.')} editable=${if (editable) 1 else 0} clickable=${if (clickable) 1 else 0} reserved=${if (password) "credential" else "none"} label=\"$label\" hint=\"\" text=\"${if (password) "" else value}\" checked=${if (checked) 1 else 0} selected=${if (selected) 1 else 0} enabled=${if (enabled) 1 else 0} focused=${if (focused) 1 else 0} id=\"$id\" bounds=${nums.joinToString(",")}")
                }
            }
            event = parser.next()
        }
        return lines.joinToString("\n")
    }

    fun tap(ctx: Context, x: Int, y: Int): Boolean = run(ctx, adb("shell input tap $x $y")) != null
    fun swipe(ctx: Context, x1: Int, y1: Int, x2: Int, y2: Int, ms: Int = 350): Boolean =
        run(ctx, adb("shell input swipe $x1 $y1 $x2 $y2 $ms")) != null
    fun key(ctx: Context, code: Int): Boolean = run(ctx, adb("shell input keyevent $code")) != null

    fun typeText(ctx: Context, label: String, text: String): String {
        if (text.isEmpty()) return "BLOCKED: No text to type."
        if (label.isNotBlank()) {
            val focus = clickText(ctx, label)
            if (!focus.startsWith("OK")) return focus
        }
        val encoded = text.replace(" ", "%s")
        val result = run(ctx, adb("shell input text " + NovaLinuxCore.shellQuote(encoded)))
        return if (result != null) "OK: Text entered through ADB; verify it on screen." else "BLOCKED: ADB typing failed."
    }

    fun clickText(ctx: Context, needle: String, exact: Boolean = false): String {
        if (needle.isBlank()) return "BLOCKED: No target text."
        val xml = dump(ctx) ?: return "BLOCKED: ADB could not read the current screen."
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val matches = mutableListOf<Pair<Int, Int>>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "node") {
                val words = listOf(parser.getAttributeValue(null, "text") ?: "",
                    parser.getAttributeValue(null, "content-desc") ?: "")
                if (words.any { if (exact) it.equals(needle, true) else it.contains(needle, true) }) {
                    val bounds = parser.getAttributeValue(null, "bounds") ?: ""
                    val nums = Regex("\\d+").findAll(bounds).map { it.value.toInt() }.take(4).toList()
                    if (nums.size == 4) matches.add((nums[0] + nums[2]) / 2 to (nums[1] + nums[3]) / 2)
                }
            }
            event = parser.next()
        }
        if (matches.isEmpty()) return "NOTFOUND: No visible target matches $needle."
        if (matches.distinct().size != 1) return "AMBIGUOUS: More than one visible target matches $needle."
        val (x, y) = matches.first()
        return if (tap(ctx, x, y)) "OK: Tapped $needle." else "BLOCKED: ADB tap failed."
    }
}
