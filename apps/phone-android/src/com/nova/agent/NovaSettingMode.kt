package com.nova.agent

import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.concurrent.atomic.AtomicBoolean

/** Shared by the two already-approved settings entry points. No arbitrary shell input. */
internal object NovaSettingMode {
    private const val KEY = "phoneSettingsLive"
    private val busy = AtomicBoolean()

    @Synchronized fun savedLive(): Boolean = try {
        val root = NovaStore.root()
        if (!root.has(KEY)) setSavedLive(NovaPhoneHands.savedLive())
        root.optBoolean(KEY, true)
    } catch (_: Exception) { true }

    @Synchronized fun setSavedLive(live: Boolean) {
        NovaStore.root().put(KEY, live)
        NovaStore.saveSoon()
    }

    fun change(b: NovaBridge, kind: String, on: Boolean, words: String?, stopped: () -> Boolean): String {
        if (!busy.compareAndSet(false, true)) return "BLOCKED: A phone setting change is still running."
        try {
            val live = NovaPhoneHands.resolveManner(savedLive(), words) == NovaPhoneHands.Manner.LIVE
            val display = NovaPhoneTools.settingDisplayName(kind)
            val target = if (on) "on" else "off"
            val ctx = NovaChat.appCtx
            fun state() = JSONObject(b.phoneState()).optString(NovaPhoneTools.phoneStateKeyFor(kind), "unknown")
            fun stop() = stopped() || Thread.currentThread().isInterrupted
            if (stop()) return "BLOCKED: Stopped before changing $display."
            val before = state()
            if (before == target) return "OK: $display is already $target."
            if (before !in setOf("on", "off")) return "BLOCKED: Android reports $display as $before. No change sent."
            if (stop()) return "BLOCKED: Stopped before changing $display."
            if (live) {
                if (kind == "dnd") return "BLOCKED: Do Not Disturb requires Direct mode and Android policy access."
                val aliases = PhoneControlSpec.synonymsFor(kind) ?: return "BLOCKED: Unsupported setting."
                if (!NovaAdbUi.openQuickSettings(ctx)) return "BLOCKED: Could not open Quick Settings."
                Thread.sleep(700)
                if (stop()) return "BLOCKED: Stopped before tapping."
                val xml = NovaAdbUi.dump(ctx) ?: return "BLOCKED: Quick Settings could not be read."
                val point = tile(Xml.newPullParser(), xml, aliases)
                    ?: return "BLOCKED: No unique enabled $display tile in Quick Settings. No tap sent."
                if (state() != before || stop()) return "BLOCKED: Stopped or state changed before the tap."
                NovaAdbUi.tapVisibleTile(ctx, point.first, point.second)
            } else {
                when (kind) {
                    "bluetooth" -> {
                        val result = NovaBluetoothAdapter.flip(on)
                        if (result.kind == NovaBluetoothAdapter.FlipKind.GRANT_MISSING)
                            return "BLOCKED: " + (result.line ?: "Bluetooth permission required.")
                    }
                    "airplane", "location" -> {
                        if (!NovaSecureSettings.held()) return "BLOCKED: " + NovaSecureSettingsCore.walkthroughOffer(kind, on)
                        NovaSecureSettings.flip(kind, on)
                    }
                    "dnd" -> return b.setDnd(on)
                    "wifi", "data", "nfc" -> NovaAdbUi.setRadio(ctx, kind, on)
                    else -> return "BLOCKED: $display needs Live mode. No change sent."
                }
            }
            // The command may have landed even if its transport disappeared. Poll only.
            for (delay in listOf(0L, 300L, 700L, 1200L, 1800L)) {
                if (stop()) break
                if (delay > 0) Thread.sleep(delay)
                if (stop()) break
                if (state() == target) return "OK: Android reports $display is $target (${if (live) "Live" else "Direct"})."
            }
            return "BLOCKED: Could not verify $display $target. No action was repeated."
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return "BLOCKED: Interrupted. Check the setting before trying again."
        } catch (_: Exception) {
            return "BLOCKED: Android could not confirm this setting. Check its state before trying again."
        } finally { busy.set(false) }
    }

    private fun normalized(value: String) = value.trim().lowercase().replace('‑', '-').replace('‐', '-')
    private val rectangle = Regex("""\[(\d+),(\d+)]\[(\d+),(\d+)]""")

    // Match whole System UI labels, never text from a notification or an app underneath.
    fun tile(parser: XmlPullParser, xml: String, aliases: Array<String>): Pair<Int, Int>? {
        val labels = aliases.map(::normalized).toSet()
        val stack = mutableListOf<Pair<Int, Int>?>()
        val tiles = mutableListOf<Boolean>()
        val matches = mutableSetOf<Pair<Int, Int>>()
        parser.setInput(StringReader(xml))
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.name != "node") continue
            if (parser.eventType == XmlPullParser.END_TAG) { stack.removeAt(stack.lastIndex); tiles.removeAt(tiles.lastIndex); continue }
            if (parser.eventType != XmlPullParser.START_TAG) continue
            fun attr(key: String) = parser.getAttributeValue(null, key).orEmpty()
            val visible = attr("package") == "com.android.systemui" && attr("enabled") == "true" &&
                attr("visible-to-user") != "false"
            val point = when {
                !visible -> null
                attr("clickable") != "true" -> stack.lastOrNull()
                else -> rectangle.matchEntire(attr("bounds"))?.destructured?.let { (a,b,c,d) ->
                    val x = a.toInt(); val y = b.toInt()
                    if (c.toInt() <= x || d.toInt() <= y) null
                    else (x + (c.toInt()-x)/2) to (y + (d.toInt()-y)/2)
                }
            }
            stack.add(point)
            val id = attr("resource-id").substringAfterLast('/')
            val cls = attr("class")
            val inTile = visible && (tiles.lastOrNull() == true || id.contains("tile", true) ||
                cls.endsWith("Switch") || cls.contains("QSTile"))
            tiles.add(inTile)
            if (point == null || !inTile) continue
            val desc = attr("content-desc").split(',').map(::normalized)
            if (normalized(attr("text")) in labels || desc.first() in labels ||
                (desc.first() in setOf("on", "off") && desc.getOrNull(1) in labels)) matches.add(point)
        }
        return matches.singleOrNull()
    }
}
