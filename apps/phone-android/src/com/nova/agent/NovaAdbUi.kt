package com.nova.agent

import android.content.Context
import org.xmlpull.v1.XmlPullParser
import android.util.Xml
import java.io.StringReader

/** Shared read and action road for a paired ADB client in Nova Linux. */
object NovaAdbUi {
    // Run inside Nova Linux. Never pair, change adbd settings or replay an action.
    // Accept only this handset's IPv4 advertisements. Never dial a LAN peer.
    private fun localIps(): String = try {
        val ips = mutableSetOf("127.0.0.1")
        for (net in java.net.NetworkInterface.getNetworkInterfaces()) {
            for (ip in net.inetAddresses) {
                if (ip is java.net.Inet4Address) ip.hostAddress?.let { ips.add(it) }
            }
        }
        ips.joinToString(" ")
    } catch (_: Exception) { "127.0.0.1" }

    // Select once per job. Every command in the job uses this same endpoint.
    internal fun selectPhone(retry: Boolean, statusOnly: Boolean): String = """
        rows=${'$'}(adb devices) || exit 1
        ips="${localIps()}"
        targets=${'$'}(printf '%s\n' "${'$'}rows" | awk -v ips="${'$'}ips" 'NR>1 && split(${'$'}1,a,":")==2 && a[2] ~ /^[0-9]+${'$'}/ && index(" " ips " "," " a[1] " ") && ${'$'}2=="device" {print ${'$'}1}')
        if printf '%s\n' "${'$'}targets" | grep -qxF '127.0.0.1:5555'; then
            targets=127.0.0.1:5555
        fi
        case "${'$'}targets" in
          "") ;;
          *[!0-9.:]*) ${if (statusOnly) "echo NOVA_MULTIPLE; exit 0" else "exit 1"} ;;
          *) target="${'$'}targets" ;;
        esac
        nova_adb_ready() {
            state=${'$'}(timeout 2 adb -s "${'$'}target" get-state 2>/dev/null) && [ "${'$'}state" = device ]
        }
        if [ -z "${'$'}targets" ] || ! nova_adb_ready; then
            ${if (retry) "true" else "false"} || exit 1
            printf '%s\n' "${'$'}rows" | awk -v ips="${'$'}ips" 'split(${'$'}1,a,":")==2 && index(" " ips " "," " a[1] " ") && ${'$'}2=="unauthorized" {exit 1}' || exit 1
            target=127.0.0.1:5555
            if ! (timeout 3 adb connect "${'$'}target" >/dev/null 2>&1 &&
                nova_adb_ready); then
                ports=${'$'}(timeout 3 adb mdns services 2>/dev/null | awk -v localips="${'$'}ips" '
                        ${'$'}2 ~ /^_adb-tls-connect[.]_tcp[.]?${'$'}/ && split(${'$'}3,a,":")==2 &&
                        index(" " localips " ", " " a[1] " ") && a[2] ~ /^[0-9]+${'$'}/ &&
                        a[2]>=1024 && a[2]<=65535 { print a[2] }' | sort -u)
                case "${'$'}ports" in
                  "") exit 1 ;;
                  *[!0-9]*) ${if (statusOnly) "echo NOVA_MULTIPLE; exit 0" else "exit 1"} ;;
                  *) target="127.0.0.1:${'$'}ports" ;;
                esac
                timeout 3 adb connect "${'$'}target" >/dev/null 2>&1 || exit 1
                nova_adb_ready || exit 1
            fi
        fi
    """.trimIndent()

    // Scope automatic selection to phone ADB commands.
    // Never replay a command after it has been dispatched.
    // The local 5555 listener also appears as emulator-5554, so a bare
    // `adb shell` must still target this handset.
    internal fun phoneShell(command: String): String {
        val line = command.trim()
        if (!Regex("""\badb\b""").containsMatchIn(command)) return command
        if (Regex("""adb[ \t]+(?:shell|exec-out|get-state)(?:[ \t]+[^\r\n;&|`$<>]*)?""").matches(line)) {
            val args = line.removePrefix("adb").trimStart()
            return "(\n" + selectPhone(true, false) + "\n" + "adb -s \"\$target\" $args\n)"
        }
        return bindPhone(command)
    }

    // Select this phone when it is already reachable, then run the original
    // command with ANDROID_SERIAL set. A failed selection leaves the command
    // unchanged so discovery and connect can still report the real blocker.
    private fun bindPhone(command: String): String = """
        (
          __nova_target=""
          __nova_file="${'$'}{TMPDIR:-/tmp}/nova-adb-target-${'$'}${'$'}"
          if (
        ${selectPhone(true, false)}
            printf '%s' "${'$'}target" > "${'$'}__nova_file"
          ); then
            __nova_target=${'$'}(cat "${'$'}__nova_file")
          fi
          rm -f "${'$'}__nova_file"
          if [ -n "${'$'}__nova_target" ]; then
            export ANDROID_SERIAL="${'$'}__nova_target"
          fi
        $command
        )
    """.trimIndent()

    // Only an explicit confirmation in the header may start a repair.
    private val repairing = java.util.concurrent.atomic.AtomicBoolean(false)
    fun repairOnce(ctx: Context) {
        if (!repairing.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        kotlin.concurrent.thread(isDaemon = true, name = "NovaAdbManualRepair") {
            try { restoreListener(app) }
            catch (_: Exception) { android.util.Log.w("NovaAdb", "Manual repair failed") }
            finally { repairing.set(false) }
        }
    }

    // A timeout or policy error is not evidence of a closed listener.
    private fun listener(): Int = try {
        java.net.Socket().use {
            it.connect(java.net.InetSocketAddress("127.0.0.1", 5555), 750)
        }
        1
    } catch (e: java.net.ConnectException) {
        if (e.message.orEmpty().contains("refused", true)) -1 else 0
    } catch (_: java.io.IOException) { 0 }

    private fun restoreListener(ctx: Context) {
        if (listener() != -1) return
        Thread.sleep(1200)
        if (listener() != -1) return
        val script = selectPhone(false, false) + "\n" + """
            case "${'$'}target" in
              127.0.0.1:5555) exit 1 ;;
              127.0.0.1:*) ;;
              *) exit 1 ;;
            esac
            timeout 4 adb -s "${'$'}target" tcpip 5555 >/dev/null 2>&1 || exit 1
        """.trimIndent()
        execute(ctx, script)
        for (delay in listOf(1000L, 2500L)) {
            Thread.sleep(delay)
            if (listener() == 1) {
                val check = execute(ctx, """
                    timeout 4 adb connect 127.0.0.1:5555 >/dev/null 2>&1 || exit 1
                    adb -s 127.0.0.1:5555 get-state
                """.trimIndent())
                if (check?.lineSequence()?.any { it.trim() == "device" } == true) {
                    return
                }
            }
        }
        android.util.Log.w("NovaAdb", "Port 5555 recovery unverified.")
    }

    private val checking = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var lastCheck = -60000L

    fun reconnectAsync(ctx: Context, forceCheck: Boolean = false) {
        if (!checking.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        kotlin.concurrent.thread(isDaemon = true, name = "NovaAdbReconnect") {
            try {
                val now = android.os.SystemClock.elapsedRealtime()
                if ((forceCheck || now - lastCheck >= 60000L) &&
                    NovaLinux.currentState(app) == NovaLinuxCore.BuilderState.READY) {
                    lastCheck = now
                    // Retry transport only. Never restart adbd or replay an action.
                    for (delay in listOf(0L, 5000L, 15000L)) {
                        if (delay > 0) Thread.sleep(delay)
                        if (headerState(app, true) != -1) break
                    }
                }
            } catch (_: Exception) {
                // ADB downtime must not interrupt NovaLink.
            } finally {
                checking.set(false)
            }
        }
    }

    // Poll without reconnecting. The reconnect worker and explicit taps request retries.
    fun headerState(ctx: Context, retry: Boolean): Int {
        val script = selectPhone(retry, true) + "\n" + adb("get-state")
        val lines = execute(ctx, script)?.lineSequence()?.map { it.trim() }?.toList().orEmpty()
        return when {
            "NOVA_MULTIPLE" in lines -> -2
            "device" in lines -> 1
            else -> -1
        }
    }

    private fun run(ctx: Context, command: String): String? =
        execute(ctx, selectPhone(true, false) + "\n" + command)

    private fun execute(ctx: Context, command: String): String? {
        if (NovaLinux.currentState(ctx) != NovaLinuxCore.BuilderState.READY) return null
        val id = "adb-ui-" + novaNewId()
        if (NovaLinux.submitTermCommand(ctx, "(\n$command\n)", NovaLinux.homePath(ctx), id) <= 0) return null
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

    private fun adb(args: String): String = "adb -s \"\$target\" $args"

    fun connected(ctx: Context): Boolean = run(ctx, adb("get-state"))?.lineSequence()?.any { it.trim() == "device" } == true

    private fun observe(ctx: Context, goal: NovaPhoneRead.Goal, failed: NovaPhoneRead.Method? = null): String? {
        val turn = NovaTurnRegistry.current()
        // Only two enum preferences. Never retain commands, endpoints or screen content.
        val prefs = runCatching { ctx.getSharedPreferences("nova_read_methods", Context.MODE_PRIVATE) }.getOrNull()
        val prior = runCatching { prefs?.getString(goal.name, null) }.getOrNull()
        val start = android.os.SystemClock.elapsedRealtime()
        return NovaPhoneRead.observe(goal, prior, failed, stopped = {
            turn?.stopRequested == true || Thread.currentThread().isInterrupted ||
                android.os.SystemClock.elapsedRealtime() - start >= 25000L
        }, read = { method ->
            val query = when (method) {
                NovaPhoneRead.Method.WINDOW -> adb("shell dumpsys window windows")
                NovaPhoneRead.Method.ACTIVITY -> adb("shell dumpsys activity activities")
                NovaPhoneRead.Method.STREAM -> adb("exec-out uiautomator dump /dev/tty")
                NovaPhoneRead.Method.FILE -> {
                    val path = "/data/local/tmp/nova-${java.util.UUID.randomUUID()}.xml"
                    adb("shell uiautomator dump $path") + " && " + adb("shell cat $path") + " || echo NOVA_READ_FAILED" +
                        "\n" + adb("shell rm -f $path")
                }
            }
            // Selection failure exits before this group. Only a completed read may pivot.
            run(ctx, "(\n$query\n) || echo NOVA_READ_FAILED")
        }, verified = { method, raw ->
            if (goal == NovaPhoneRead.Goal.FOREGROUND) NovaPhoneRead.packageOf(method, raw)
            else checkedHierarchy(raw)
        }, remember = { method ->
            runCatching { prefs?.edit()?.putString(goal.name, method)?.apply() }
        })
    }

    private fun checkedHierarchy(raw: String): String? {
        val start = raw.indexOf("<hierarchy")
        val end = raw.indexOf("</hierarchy>", start.coerceAtLeast(0))
        if (start < 0 || end < start) return null
        val xml = raw.substring(start, end + "</hierarchy>".length)
        return try {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xml))
            var node = false
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "node" &&
                    !parser.getAttributeValue(null, "bounds").isNullOrBlank()) node = true
            }
            xml.takeIf { node }
        } catch (_: Exception) { null }
    }

    fun foregroundPackage(ctx: Context): String? = observe(ctx, NovaPhoneRead.Goal.FOREGROUND)

    internal fun recoverForeground(ctx: Context, failed: NovaPhoneRead.Method): String? =
        observe(ctx, NovaPhoneRead.Goal.FOREGROUND, failed)

    fun dump(ctx: Context): String? = observe(ctx, NovaPhoneRead.Goal.SCREEN)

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
                    val label = (if (parser.getAttributeValue(null, "password") == "true") "" else desc.ifEmpty { text }).replace("\\", "\\\\").replace("\"", "\\\"").take(100)
                    val value = text.replace("\\", "\\\\").replace("\"", "\\\"").take(100)
                    val editable = cls.contains("EditText")
                    val isCredentialField = parser.getAttributeValue(null, "password") == "true"
                    val clickable = parser.getAttributeValue(null, "clickable") == "true"
                    val checked = parser.getAttributeValue(null, "checked") == "true"
                    val selected = parser.getAttributeValue(null, "selected") == "true"
                    val enabled = parser.getAttributeValue(null, "enabled") != "false"
                    val focused = parser.getAttributeValue(null, "focused") == "true"
                    val id = (parser.getAttributeValue(null, "resource-id") ?: "").replace("\"", "\\\"")
                    lines.add("FIELD idx=${lines.size} class=${cls.substringAfterLast('.')} editable=${if (editable) 1 else 0} clickable=${if (clickable) 1 else 0} reserved=${if (isCredentialField) "credential" else "none"} label=\"$label\" hint=\"\" text=\"${if (isCredentialField) "" else value}\" checked=${if (checked) 1 else 0} selected=${if (selected) 1 else 0} enabled=${if (enabled) 1 else 0} focused=${if (focused) 1 else 0} id=\"$id\" bounds=${nums.joinToString(",")}")
                }
            }
            event = parser.next()
        }
        return lines.joinToString("\n")
    }

    internal fun setRadio(ctx: Context, kind: String, on: Boolean): Boolean {
        if (kind !in setOf("wifi", "data", "nfc")) return false
        val operation = if (on) "enable" else "disable"
        return run(ctx, adb("shell svc $kind $operation")) != null
    }

    // Do not reconnect and reuse old coordinates after a transport failure.
    internal fun tapVisibleTile(ctx: Context, x: Int, y: Int): Boolean =
        execute(ctx, selectPhone(false, false) + "\n" + adb("shell input tap $x $y")) != null

    fun tap(ctx: Context, x: Int, y: Int): Boolean = run(ctx, adb("shell input tap $x $y")) != null
    fun swipe(ctx: Context, x1: Int, y1: Int, x2: Int, y2: Int, ms: Int = 350): Boolean =
        run(ctx, adb("shell input swipe $x1 $y1 $x2 $y2 $ms")) != null
    fun key(ctx: Context, code: Int): Boolean = run(ctx, adb("shell input keyevent $code")) != null

    fun openNotifications(ctx: Context): Boolean = run(ctx, adb("shell cmd statusbar expand-notifications")) != null
    fun openQuickSettings(ctx: Context): Boolean = run(ctx, adb("shell cmd statusbar expand-settings")) != null
    fun forceStop(ctx: Context, packageName: String): Boolean {
        if (!packageName.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) return false
        return run(ctx, adb("shell am force-stop $packageName")) != null
    }
    fun screenshotBase64(ctx: Context): String? {
        val output = run(ctx, adb("exec-out screencap -p") + " | base64 | tr -d '\\n'") ?: return null
        val encoded = Regex("[A-Za-z0-9+/=]{1000,}").find(output)?.value ?: return null
        if (encoded.length >= 8_000_000) return null
        val png = try { android.util.Base64.decode(encoded, android.util.Base64.DEFAULT) } catch (_: Exception) { return null }
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val jpeg = java.io.ByteArrayOutputStream()
        if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, jpeg)) return null
        return android.util.Base64.encodeToString(jpeg.toByteArray(), android.util.Base64.NO_WRAP)
    }
    fun peekText(ctx: Context, needle: String): String {
        val fields = NovaAutoRun.parseStructured(readStructured(ctx))
        val matches = fields.filter { it.label.contains(needle, true) || it.text.contains(needle, true) }
        return when (matches.size) { 0 -> "NOTFOUND: No visible target matches $needle."; 1 -> "OK: ${matches[0].label} ${matches[0].text}".trim(); else -> "AMBIGUOUS: More than one visible target matches $needle." }
    }
    fun textAtPoint(ctx: Context, x: Int, y: Int): String {
        val fields = NovaAutoRun.parseStructured(readStructured(ctx))
        val f = fields.filter { x in it.bounds[0]..it.bounds[2] && y in it.bounds[1]..it.bounds[3] }.minByOrNull { (it.bounds[2]-it.bounds[0]) * (it.bounds[3]-it.bounds[1]) }
        return f?.let { (it.label + " " + it.text).trim() } ?: ""
    }
    fun typeText(ctx: Context, label: String, text: String): String {
        if (text.isEmpty()) return "BLOCKED: No text to type."
        if (label.isNotBlank()) {
            val focus = clickText(ctx, label)
            if (!focus.startsWith("OK")) return focus
        }
        val focused = NovaAutoRun.parseStructured(readStructured(ctx)).firstOrNull { it.editable && it.focused }
            ?: return "BLOCKED: ADB could not verify a focused editable field."
        if (focused.reserved != "none") return "BLOCKED: This is a protected field; enter its value directly on the phone."
        val encoded = text.replace(" ", "%s")
        // The local Linux shell and the Android shell each consume one layer.
        val result = run(ctx, adb("shell input text " + NovaLinuxCore.shellQuote(NovaLinuxCore.shellQuote(encoded))))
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
