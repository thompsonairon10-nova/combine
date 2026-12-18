package com.nova.agent

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import java.io.File

/**
 * NovaVaultPhone — the PHONE WING of the vault + the
 * snapshot rule's phone-side capture sources (owner, voice
 * call 2026-11-23 07:49–07:53 EST: "put every piece of
 * information of that phone in the vault"; the wing freezes
 * in its own slot after self-view, URGENT like it).
 *
 * The phone AS A SUBJECT, in the vault's shape: organized,
 * one node per piece, index lines, L0/L1/L2 — filed under
 * `vault/phone/` (kind `phone`) beside her library:
 *
 *  - the device node (model, manufacturer, Android release
 *    + API, One UI / Knox where a read exists);
 *  - one node per GRANT (what it is, held or not, what it
 *    unlocks), read through her own grant machinery
 *    (NovaPermState) and the plain platform reads;
 *  - one node per TOGGLE KIND (her eight kinds): the
 *    last-read state + which road read it. A kind with no
 *    plain read files UNKNOWN with the reason — a state is
 *    never invented (hotspot's direct state read is
 *    unverified in her build of record; the hands read it
 *    on screen, and until a drive reads it, the note says
 *    so);
 *  - the installed-apps inventory (names + packages she can
 *    read), the storage layout (her zones, with sizes where
 *    readable), the battery/health node;
 *  - PLATFORM DOCUMENTATION: node sets for Android and iOS
 *    from her carried indexes (the android + ios shelves —
 *    an index note per OS + one note per shelf file, L2
 *    pointers into files/linux/indexes/).
 *
 * BOUNDARY (named to the owner on the call, not redirected):
 * this is the phone's information ABOUT the phone — never a
 * bulk copy of his personal content (messages / photos /
 * files), which stays under the memory law.
 *
 * THE SNAPSHOT RULE (owner: "as soon as she get on anybody
 * phone, and she get integrated, it automatically take a
 * snapshot of the information on that phone and send it to
 * her memory. That's the rule."): at FIRST INTEGRATION on a
 * device (the first settled startup carrying that device's
 * key), the fact set above is filed as phone notes + ONE
 * snapshot node in `vault/snapshots/` (kind `snapshot` —
 * the Snapshots section: every snapshot its own NODE, dated
 * and device-named, independently openable; his word is
 * NODE). Later startups re-collect: a material change
 * refreshes the phone notes in place and files a NEW
 * snapshot node (kept as the meaningful past); no change —
 * the capture is CULLED under the Universal Learning Law
 * (kept: the good and the bad; deleted: the neutral rest),
 * counted in the state and spoken in the next kept
 * snapshot's journal line. A fact set carrying read
 * failures files its snapshot as a BAD node (kept, cause
 * tagged) — a failure state is a lesson, never culled. The
 * snapshot and every refresh are journalled: automatic
 * never means invisible.
 *
 * PHONE-USE CAPTURE ([closeDrive]): when her hands /
 * automation drive the phone, the drive's per-action
 * screen-state captures are working material; at drive end
 * the SAME learning pass as every other domain runs
 * (NovaLearning.closeJob): the outcome node (the drive that
 * landed — the good) + one node per failed step (the bad)
 * file as lessons, the neutral captures are dropped with
 * the drive's working set, and a repeat drive checkpoints
 * the kept lessons first. Residue per drive, named: 1
 * outcome node + 1 node per failed step (text, KB-scale —
 * the captures are view-tree text, the light kind; they are
 * never store snapshots).
 *
 * The dir-seam core ([filePhoneWing] / [onFactsAt]) takes
 * plain facts, so the host fixture drives it with simulated
 * device facts. Nothing here throws into a caller.
 */
object NovaVaultPhone {

    const val FOLDER = "phone"
    const val SNAP_FOLDER = "snapshots"
    const val LEDGER = "phoneLedger"
    const val SNAP_LEDGER = "snapshotLedger"

    // ---------- facts (plain data; the wrapper gathers them) ----------

    data class DeviceFact(
        val model: String, val manufacturer: String,
        val androidRelease: String, val apiLevel: String,
        val oneUi: String?, val oneUiWhy: String,
        val knox: String?, val knoxWhy: String
    )

    data class GrantFact(val key: String, val title: String, val held: Boolean?, val why: String, val unlocks: String)
    data class ToggleFact(val kind: String, val state: String?, val why: String, val road: String)
    data class AppFact(val label: String, val pkg: String, val system: Boolean)
    data class ZoneFact(val name: String, val path: String, val bytes: Long?)
    data class BatteryFact(val levelPct: Int?, val charging: Boolean?, val health: String?, val tempTenthC: Int?)
    data class PlatformFileFact(val os: String, val file: String, val head: String)
    data class PlatformFact(val os: String, val scope: String, val files: List<PlatformFileFact>)

    data class PhoneFacts(
        val deviceName: String,
        val device: DeviceFact,
        val grants: List<GrantFact>,
        val toggles: List<ToggleFact>,
        val apps: List<AppFact>,
        val zones: List<ZoneFact>,
        val battery: BatteryFact,
        val platforms: List<PlatformFact>,
        val readFailures: List<String>
    )

    data class SnapshotReport(
        val filedSnapshot: Boolean,
        val refreshed: Boolean,
        val culled: Boolean,
        val snapshotId: String?
    )

    private fun unknown(v: String?, why: String): String = v ?: "UNKNOWN — $why"

    // ---------- the phone notes ----------

    /** File (or refresh) every phone note from [facts].
     *  Returns the count of notes standing. His-edit
     *  discipline applies (the phone ledger). */
    fun filePhoneWing(storeDir: File, facts: PhoneFacts, now: Long): Int {
        val state = NovaVaultNotes.stateJson(storeDir)
        val prescanned = NovaVaultNotes.scanFolder(storeDir, FOLDER).associateBy { it.id }
        var count = 0
        fun file(subDir: String, id: String, label: String, l0: String, l1: String, body: String) {
            NovaVaultNotes.fileNote(
                storeDir, state, LEDGER, FOLDER, subDir, id, "phone",
                label, l0, l1, "phone", body, now, prescanned
            )
            count++
        }
        val d = facts.device
        file(
            "", "phone-device", "This phone",
            "This phone: ${d.manufacturer} ${d.model}, Android ${d.androidRelease} (API ${d.apiLevel})",
            "",
            "# This phone\n\n- Model: ${d.model}\n- Manufacturer: ${d.manufacturer}\n" +
                "- Android: ${d.androidRelease} (API ${d.apiLevel})\n" +
                "- One UI: ${unknown(d.oneUi, d.oneUiWhy)}\n- Knox: ${unknown(d.knox, d.knoxWhy)}\n" +
                "\nRead live at the last phone-wing pass. A fact she cannot read files as UNKNOWN with its reason — never invented.\n"
        )
        for (g in facts.grants) {
            file(
                "", "phone-grant-${NovaMemoryVault.slugOf(g.key)}", "Grant — ${g.title}",
                "Grant ${g.title}: ${if (g.held == true) "held" else if (g.held == false) "not held" else "UNKNOWN"} — unlocks: ${g.unlocks}",
                "",
                "# Grant — ${g.title}\n\n- Held: ${if (g.held == null) "UNKNOWN — ${g.why}" else if (g.held) "yes" else "no"}\n" +
                    "- What it unlocks: ${g.unlocks}\n" +
                    (if (g.why.isNotEmpty() && g.held != null) "- Read: ${g.why}\n" else "")
            )
        }
        for (t in facts.toggles) {
            file(
                "", "phone-toggle-${NovaMemoryVault.slugOf(t.kind)}", "Toggle — ${t.kind}",
                "Toggle ${t.kind}: ${t.state ?: "UNKNOWN"} (last read, ${t.road})",
                "",
                "# Toggle — ${t.kind}\n\n- Last-read state: ${t.state ?: "UNKNOWN — ${t.why}"}\n- Read by: ${t.road}\n" +
                    "\nThe last state her machinery read, refreshed at each phone-wing pass and after her drives. UNKNOWN until a road reads it — never guessed.\n"
            )
        }
        run {
            val user = facts.apps.filter { !it.system }
            val system = facts.apps.filter { it.system }
            val body = StringBuilder("# Installed apps — the inventory she can read\n\n${facts.apps.size} packages (${user.size} user, ${system.size} system).\n")
            body.append("\n## User apps\n")
            for (a in user.sortedBy { it.label.lowercase() }) body.append("\n- ${a.label} — `${a.pkg}`")
            body.append("\n\n## System apps\n")
            for (a in system.sortedBy { it.label.lowercase() }) body.append("\n- ${a.label} — `${a.pkg}`")
            body.append('\n')
            file(
                "", "phone-apps", "Installed apps",
                "Installed apps: ${facts.apps.size} packages she can read (${user.size} user, ${system.size} system)",
                "", body.toString()
            )
        }
        run {
            val body = StringBuilder("# Storage layout — her zones\n")
            for (z in facts.zones) {
                body.append("\n- ${z.name}: `${z.path}`")
                if (z.bytes != null) body.append(" — ${z.bytes} bytes free-or-total as read")
            }
            body.append("\n\nHer zones only: where she lives and works on this phone. His personal files are not inventoried here — they stay under the memory law.\n")
            file("", "phone-storage", "Storage layout", "Storage layout: her zones on this phone", "", body.toString())
        }
        run {
            val b = facts.battery
            val body = "# Battery and health\n\n- Level: ${b.levelPct?.let { "$it%" } ?: "UNKNOWN"}\n" +
                "- Charging: ${b.charging?.let { if (it) "yes" else "no" } ?: "UNKNOWN"}\n" +
                "- Health: ${b.health ?: "UNKNOWN"}\n" +
                "- Temperature: ${b.tempTenthC?.let { "${it / 10.0}°C" } ?: "UNKNOWN"}\n"
            file(
                "", "phone-battery", "Battery and health",
                "Battery: ${b.levelPct?.let { "$it%" } ?: "UNKNOWN"}, health ${b.health ?: "UNKNOWN"}",
                "", body
            )
        }
        for (p in facts.platforms) {
            val osSlug = NovaMemoryVault.slugOf(p.os)
            for (f in p.files) {
                val body = "# ${p.os} — ${f.file}\n\n${f.head}\n\nL2: the full text lives in her carried indexes at files/linux/indexes/${osShelfDir(p.os)}/${f.file}.\n"
                file(
                    "", "phone-platform-$osSlug-${NovaMemoryVault.slugOf(f.file.removeSuffix(".md"))}",
                    "${p.os} — ${f.file}",
                    "${p.os} platform knowledge: ${f.file} from her carried indexes",
                    "", body
                )
            }
            val body = StringBuilder("# Platform — ${p.os}\n\n${p.scope}\n\nHer carried knowledge of this platform, from her indexes shelf. One node per shelf file:\n")
            for (f in p.files) body.append("\n- ${f.file}")
            body.append('\n')
            file(
                "", "phone-platform-$osSlug", "Platform — ${p.os}",
                "Platform documentation: ${p.os} — her carried knowledge, ${p.files.size} shelf files",
                p.scope, body.toString()
            )
        }
        NovaVaultNotes.saveStateJson(storeDir, state)
        return count
    }

    private fun osShelfDir(os: String): String = when (os) {
        "Android" -> "android-failure-index"
        "iOS" -> "ios-failure-index"
        else -> "${os.lowercase()}-failure-index"
    }

    // ---------- the snapshot rule ----------

    private fun factsSha(facts: PhoneFacts): String {
        val sb = StringBuilder()
        sb.append(facts.device.toString())
        for (g in facts.grants) sb.append("|g:").append(g.key).append('=').append(g.held)
        for (t in facts.toggles) sb.append("|t:").append(t.kind).append('=').append(t.state)
        for (a in facts.apps) sb.append("|a:").append(a.pkg)
        for (z in facts.zones) sb.append("|z:").append(z.name).append('=').append(z.bytes)
        sb.append("|b:").append(facts.battery.levelPct).append(',').append(facts.battery.health)
        return NovaVaultNotes.sha(sb.toString())
    }

    private fun snapshotBody(facts: PhoneFacts, date: String, culledSince: Int): String {
        val d = facts.device
        val sb = StringBuilder()
        sb.append("# Snapshot — ${facts.deviceName} · $date\n")
        sb.append("\nVerdict: ").append(if (facts.readFailures.isEmpty()) "good" else "bad")
        if (facts.readFailures.isNotEmpty()) {
            sb.append("\nCause: environment")
            sb.append("\nRead failures: ").append(facts.readFailures.joinToString("; "))
        }
        sb.append("\nDevice: ${d.manufacturer} ${d.model}, Android ${d.androidRelease} (API ${d.apiLevel}), One UI ${unknown(d.oneUi, d.oneUiWhy)}, Knox ${unknown(d.knox, d.knoxWhy)}")
        sb.append("\nGrants: ").append(facts.grants.joinToString("; ") { "${it.title}=${it.held?.let { h -> if (h) "held" else "not held" } ?: "UNKNOWN"}" })
        sb.append("\nToggles: ").append(facts.toggles.joinToString("; ") { "${it.kind}=${it.state ?: "UNKNOWN"}" })
        sb.append("\nApps: ${facts.apps.size} packages read")
        sb.append("\nBattery: ${facts.battery.levelPct?.let { "$it%" } ?: "UNKNOWN"}")
        if (culledSince > 0) sb.append("\nCulled since the last kept snapshot: $culledSince no-change capture(s) (the learning cull — capture is total, retention keeps the good and the bad).")
        sb.append("\n\nThe phone-as-subject fact set at this snapshot. The full per-piece notes stand in the phone wing; this node is the dated record of the whole set, one node per snapshot, never merged.\n")
        return sb.toString()
    }

    /**
     * THE SNAPSHOT RULE at a settled startup: [deviceKey]
     * names the device (a hash of its stable id). First
     * integration on the device → file the phone wing + one
     * snapshot node. A material change → refresh the wing +
     * a new snapshot node. No change → the capture is culled
     * (counted, and spoken at the next kept snapshot).
     * Journalled at every kept filing. Never throws.
     */
    fun onFactsAt(storeDir: File, deviceKey: String, facts: PhoneFacts, now: Long): SnapshotReport {
        return try {
            if (!NovaMemoryVault.isMigrated(storeDir)) return SnapshotReport(false, false, false, null)
            val state = NovaVaultNotes.stateJson(storeDir)
            val wing = NovaVaultNotes.stateSection(state, "phoneWing")
            val sha = factsSha(facts)
            val sameDevice = wing.optString("deviceKey", "") == deviceKey
            val lastSha = if (sameDevice) wing.optString("factsSha", "") else ""
            if (sameDevice && lastSha == sha) {
                val culled = wing.optInt("culledSinceKept", 0) + 1
                wing.put("culledSinceKept", culled)
                NovaVaultNotes.saveStateJson(storeDir, state)
                return SnapshotReport(false, false, true, null)
            }
            val culledSince = if (sameDevice) wing.optInt("culledSinceKept", 0) else 0
            filePhoneWing(storeDir, facts, now)
            val date = NovaVaultNotes.dateOf(now)
            val id = "snapshot-${NovaMemoryVault.slugOf(facts.deviceName)}-$date-" +
                NovaVaultNotes.sha("$deviceKey|$sha|$now").take(8)
            val body = snapshotBody(facts, date, culledSince)
            val state2 = NovaVaultNotes.stateJson(storeDir)
            val r = NovaVaultNotes.fileNote(
                storeDir, state2, SNAP_LEDGER, SNAP_FOLDER, "", id, "snapshot",
                "Snapshot — ${facts.deviceName}",
                "Snapshot of ${facts.deviceName} ($date): ${facts.device.model}, Android ${facts.device.androidRelease}, ${facts.grants.count { it.held == true }}/${facts.grants.size} grants held",
                "", facts.deviceName, body, now
            )
            val wing2 = NovaVaultNotes.stateSection(state2, "phoneWing")
            wing2.put("deviceKey", deviceKey)
            wing2.put("factsSha", sha)
            wing2.put("culledSinceKept", 0)
            wing2.put("lastSnapshotId", id)
            wing2.put("lastSnapshotAt", now)
            NovaVaultNotes.saveStateJson(storeDir, state2)
            NovaJournal.write(
                "vault", "phone-snapshot",
                (if (!sameDevice) "First integration on ${facts.deviceName}: the phone snapshot was taken automatically and filed to her memory (snapshot $id) — the phone-as-subject fact set: device, grants, toggles, ${facts.apps.size} apps, storage, battery."
                else "The phone's facts changed on ${facts.deviceName}: the phone wing refreshed in place and a new snapshot node was filed ($id); $culledSince no-change capture(s) had been culled since the last kept snapshot.")
            )
            SnapshotReport(true, sameDevice, false, id)
        } catch (e: Exception) {
            try {
                NovaJournal.write("vault", "phone-snapshot-failed", "The phone snapshot pass failed (${e.javaClass.simpleName}); the vault's standing notes are untouched and the next start retries.")
            } catch (ignored: Exception) {
            }
            SnapshotReport(false, false, false, null)
        }
    }

    // ---------- phone-use capture (the third source) ----------

    /** One action of a drive, as her hands recorded it: the
     *  action, whether it landed, and the screen-state
     *  capture's reference (the capture itself is working
     *  material, held by the drive and dropped at its end). */
    data class DriveStepFact(val action: String, val ok: Boolean, val screenRef: String)

    /**
     * A drive's end: run the learning pass over its steps —
     * the outcome node (the good) + one node per failed step
     * (the bad) file as lessons under the drive's home; the
     * neutral captures die with the drive's working set. A
     * repeat drive starts with NovaLearning.checkpoint on
     * the same home — the kept lesson is consulted first.
     */
    fun closeDrive(storeDir: File, driveKey: String, steps: List<DriveStepFact>, now: Long): NovaLearning.CloseReport {
        val home = "drive: $driveKey"
        val succeeded = steps.all { it.ok }
        return NovaLearning.closeJob(
            storeDir = storeDir,
            jobKey = home,
            succeeded = succeeded,
            outcomeTried = "drive $driveKey: ${steps.size} action(s)",
            outcomeHappened = if (succeeded) "the drive landed" else "the drive failed at: ${steps.filter { !it.ok }.joinToString("; ") { it.action }}",
            outcomeTakeAway = if (succeeded) {
                "next time, this drive lands as driven — its steps are the map"
            } else {
                "next time, read this drive's fail lessons before driving $driveKey again"
            },
            steps = steps.map { s ->
                NovaLearning.StepFact(
                    point = s.action,
                    verdict = if (s.ok) NovaLearning.Verdict.GOOD else NovaLearning.Verdict.BAD,
                    cause = if (s.ok) null else NovaLearning.Cause.HERS,
                    takeAway = if (s.ok) "" else "next time, the '${s.action}' step failed on this drive — check its screen state (${s.screenRef}) before repeating it",
                    snapshotId = null
                )
            },
            now = now,
            outcomeCause = NovaLearning.Cause.HERS
        )
    }

    // ---------- production gathering + the startup door ----------

    private fun sysProp(key: String): String? = try {
        val cls = Class.forName("android.os.SystemProperties")
        val m = cls.getMethod("get", String::class.java)
        (m.invoke(null, key) as? String)?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    private fun gatherFacts(ctx: Context): PhoneFacts {
        val failures = ArrayList<String>()
        val device = DeviceFact(
            model = Build.MODEL ?: "UNKNOWN",
            manufacturer = Build.MANUFACTURER ?: "UNKNOWN",
            androidRelease = Build.VERSION.RELEASE ?: "UNKNOWN",
            apiLevel = Build.VERSION.SDK_INT.toString(),
            oneUi = sysProp("ro.build.version.oneui"),
            oneUiWhy = "no readable One UI version property on this device",
            knox = sysProp("ro.config.knox")?.let { "present ($it)" },
            knoxWhy = "no public Knox version read for a non-MDM app"
        )
        val grants = ArrayList<GrantFact>()
        fun grant(key: String, title: String, unlocks: String, read: () -> Boolean?) {
            val held = try {
                read()
            } catch (e: Exception) {
                failures.add("$title read failed (${e.javaClass.simpleName})")
                null
            }
            grants.add(GrantFact(key, title, held, if (held == null) "the read did not settle" else "her grant machinery's live read", unlocks))
        }
        grant("accessibility", "Her hands and eyes (accessibility)", "her hands: driving the phone's screens; her eyes: reading them") {
            val flat = Settings.Secure.getString(
                ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""
            flat.split(':').any { it.contains(ctx.packageName) }
        }
        grant("notifications", "Notifications", "her alerts and the autonomous reply's ears") {
            androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        }
        grant("overlay", "Draw over other apps", "her floating surfaces") {
            Settings.canDrawOverlays(ctx)
        }
        grant("battery-unrestricted", "Battery unrestricted", "she stays alive in the background") {
            (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                .isIgnoringBatteryOptimizations(ctx.packageName)
        }
        grant("all-files", "All-files access", "her file work across shared storage") {
            if (Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager() else true
        }
        grant("default-assistant", "Default digital assistant", "the assistant role on the phone") {
            (Settings.Secure.getString(ctx.contentResolver, "assistant") ?: "").contains(ctx.packageName)
        }
        grant("write-secure-settings", "Her rooted permission (WRITE_SECURE_SETTINGS)", "the quiet settings road: airplane + location flips without a drive") {
            ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        // Toggle states from the plain platform reads; a kind
        // with no plain read files UNKNOWN with its reason.
        val toggles = ArrayList<ToggleFact>()
        fun toggle(kind: String, road: String, why: String, read: (() -> String?)?) {
            val state = try {
                read?.invoke()
            } catch (e: Exception) {
                null
            }
            toggles.add(ToggleFact(kind, state, if (state == null) why else "", road))
        }
        toggle("wifi", "platform read (WifiManager)", "the read did not settle") {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            if (wm.isWifiEnabled) "on" else "off"
        }
        toggle("bluetooth", "platform read (BluetoothAdapter)", "the read did not settle") {
            val a = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            when { a == null -> null; a.isEnabled -> "on"; else -> "off" }
        }
        toggle("airplane", "platform read (Settings.Global)", "the read did not settle") {
            if (Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0) "on" else "off"
        }
        toggle("location", "platform read (LocationManager)", "the read did not settle") {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            if (lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
            ) "on" else "off"
        }
        toggle("dnd", "platform read (NotificationManager)", "the read did not settle") {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (nm.currentInterruptionFilter == android.app.NotificationManager.INTERRUPTION_FILTER_ALL) "off" else "on"
        }
        toggle("rotation", "platform read (Settings.System)", "the read did not settle") {
            if (Settings.System.getInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) != 0) "auto" else "locked"
        }
        toggle("hotspot", "no plain read — her hands read it on screen", "her direct hotspot state read is unverified in this build; the note stays UNKNOWN until a drive reads it on screen", null)
        toggle("flashlight", "no plain read — the camera's torch state is not exposed to her", "Android exposes no torch-state read to apps; UNKNOWN until a drive sets it", null)
        val apps = ArrayList<AppFact>()
        try {
            val pm = ctx.packageManager
            for (pi in pm.getInstalledPackages(0)) {
                val label = try {
                    pm.getApplicationLabel(pi.applicationInfo!!).toString()
                } catch (e: Exception) {
                    pi.packageName
                }
                val system = (pi.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                apps.add(AppFact(label, pi.packageName, system))
            }
        } catch (e: Exception) {
            failures.add("apps inventory read failed (${e.javaClass.simpleName})")
        }
        val zones = ArrayList<ZoneFact>()
        fun zone(name: String, f: File?) {
            if (f == null) {
                zones.add(ZoneFact(name, "UNKNOWN", null))
                return
            }
            val bytes = try {
                android.os.StatFs(f.path).availableBytes
            } catch (e: Exception) {
                null
            }
            zones.add(ZoneFact(name, f.path, bytes))
        }
        zone("app files", ctx.filesDir)
        zone("app cache", ctx.cacheDir)
        zone("her Linux root", NovaLinux.rootDir(ctx))
        zone("her Linux prefix", NovaLinux.prefixDir(ctx))
        zone("her source library", NovaLinux.sourceDir(ctx))
        zone("her indexes", NovaLinux.indexesDir(ctx))
        zone("exports", NovaLinux.exportsDir(ctx))
        zone("shared storage", android.os.Environment.getExternalStorageDirectory())
        val battery = try {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val health = intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1
            val temp = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            BatteryFact(
                if (level >= 0 && scale > 0) level * 100 / scale else null,
                status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
                when (health) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> "good"
                    BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheat"
                    BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
                    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over voltage"
                    BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                    else -> null
                },
                if (temp > 0) temp else null
            )
        } catch (e: Exception) {
            failures.add("battery read failed (${e.javaClass.simpleName})")
            BatteryFact(null, null, null, null)
        }
        val platforms = ArrayList<PlatformFact>()
        for (os in listOf("Android", "iOS")) {
            try {
                val dir = File(NovaLinux.indexesDir(ctx), osShelfDir(os))
                if (dir.isDirectory) {
                    val files = ArrayList<PlatformFileFact>()
                    var scope = ""
                    val indexFile = File(dir, "INDEX.md")
                    if (indexFile.isFile) {
                        scope = indexFile.readText(Charsets.UTF_8).lines()
                            .firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: ""
                    }
                    for (f in dir.listFiles()?.sortedBy { it.name } ?: emptyList()) {
                        if (!f.isFile || !f.name.endsWith(".md")) continue
                        val head = f.readText(Charsets.UTF_8).lines().take(40).joinToString("\n")
                        files.add(PlatformFileFact(os, f.name, head))
                    }
                    platforms.add(PlatformFact(os, scope, files))
                }
            } catch (e: Exception) {
                failures.add("$os platform shelf read failed (${e.javaClass.simpleName})")
            }
        }
        val deviceName = "${device.manufacturer} ${device.model}".trim()
        return PhoneFacts(deviceName, device, grants, toggles, apps, zones, battery, platforms, failures)
    }

    /** The startup door (NovaMainActivity's vault thread,
     *  behind the library ingest): collect the phone's facts
     *  and run the snapshot rule. Fail-open; never throws. */
    fun onStartup(ctx: Context) {
        try {
            if (!NovaStore.isLoaded()) return
            val f = NovaStore.currentFile() ?: return
            val storeDir = f.parentFile ?: return
            if (!NovaMemoryVault.isMigrated(storeDir)) return
            val androidId = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
            val deviceKey = NovaVaultNotes.sha(androidId + "|" + ctx.packageName)
            val facts = gatherFacts(ctx)
            val report = onFactsAt(storeDir, deviceKey, facts, System.currentTimeMillis())
            if (report.filedSnapshot) NovaMemoryVault.refreshIndex(storeDir)
        } catch (e: Exception) {
            // The phone wing decorates startup, like the sync.
        }
    }
}
