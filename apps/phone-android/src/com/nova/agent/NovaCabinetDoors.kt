package com.nova.agent

import org.json.JSONObject
import java.io.File

/**
 * NovaCabinetDoors — BUILD 94 (owner's words, 2026-11-28
 * 06:09–06:17 EST): the cabinet's uniform doors, the
 * time-and-date on everything, and the rollback auto-save.
 *
 * THE FOUR DOORS, EVERY CATEGORY: every category the
 * cabinet holds (NovaCabinetHome.SECTIONS — memory, goals,
 * people, chats, laws, the four logs, lessons, knowledge,
 * library, in hand, to learn) carries on its entries:
 * EDIT, DELETE, ADD ENTRY, SEND TO VAULT — and EVERYTHING
 * in the cabinet is an option to edit: no entry stands
 * read-only to him. The doors ride the cabinet's own
 * machinery (NovaCabinetHome.hisWrite / hisEdit / hisDelete,
 * NovaCabinetRecords for the logs and the rollback saves);
 * this file carries the DOOR MAP the page renders from, so
 * a category can never silently lack a door — the fixture
 * enumerates the real section list against this map.
 *
 * TIME AND DATE ON EVERYTHING: every entry row renders
 * with its stamp (NovaCabinetHome.stampLine — the house
 * form, date + time) through [rowStamp] below; the detail
 * pages already carried Filed/Changed stamps.
 *
 * ROLLBACK AUTO-SAVE (item 17): rollbacks save ON THEIR
 * OWN on an interval — EVERY HOUR where it starts — and
 * inside the Rollback section he can change the time,
 * FROM 30 MINUTES UP (the choices in
 * [INTERVAL_CHOICES_SEC]). The setting lives in the store
 * settings object under [SETTINGS_KEY] ({intervalSec,
 * lastAutoSaveAt}); it is a standing rule of his about her
 * records, so the system reset PRESERVES it (named in
 * NovaSystemResetCore.PRESERVED_SETTINGS_KEYS, the
 * auto-reply rules' family). Scheduling rides the app's
 * standing alarm machinery (NovaRollbackReceiver, modelled
 * on NovaPresenceReceiver: one exact-or-inexact alarm,
 * re-armed on fire, on boot, and on owner interaction; no
 * new always-on service). Each auto-save is a REAL rollback
 * save through the store's standing explicit-save door
 * (NovaStore.snapshotBackupNow — never deduped away),
 * journalled with its time and date and marked as an
 * auto-save in its recorded why.
 *
 * The pure core (door map, stamps, the interval store, the
 * due maths, the save pass over a loaded store) carries no
 * Android types beyond the store's own, so the host fixture
 * drives it directly.
 */
object NovaCabinetDoors {

    enum class Door { EDIT, DELETE, ADD_ENTRY, SEND_TO_VAULT }

    /** The four doors, standing on EVERY category — the
     *  owner's words name no exception, so the map has
     *  none. The page renders a category's doors from this
     *  one place. */
    fun doors(section: String): Set<Door> {
        if (section !in NovaCabinetHome.SECTIONS) return emptySet()
        return setOf(Door.EDIT, Door.DELETE, Door.ADD_ENTRY, Door.SEND_TO_VAULT)
    }

    /** True when [section] carries [door] — the page's one
     *  question before it renders a door. */
    fun hasDoor(section: String, door: Door): Boolean = door in doors(section)

    // ---------- time and date on everything ----------

    /** The stamp a list row carries for one entry: its
     *  creation time + date in the house form. Empty only
     *  when the entry itself carries no stamp at all (the
     *  stores stamp at birth; an unstamped record renders
     *  its line without inventing a date). */
    fun rowStamp(created: Long): String = NovaCabinetHome.stampLine(created)

    /** One section-list row's full label: the entry's line,
     *  whose hand it stands under, and its time and date. */
    fun rowLine(l0: String, hand: String, created: Long): String {
        val stamp = rowStamp(created)
        val handMark = if (hand == NovaCabinetHome.HAND_HIS) " · his" else ""
        return l0 + handMark + if (stamp.isNotEmpty()) " · $stamp" else ""
    }

    // ---------- rollback auto-save: the interval store ----------

    /** The settings sub-key holding the auto-save rule:
     *  {intervalSec, lastAutoSaveAt}. */
    const val SETTINGS_KEY: String = "rollbackAutoSave"

    /** Where it starts: every hour (owner's words). */
    const val DEFAULT_INTERVAL_SEC: Long = 3600L

    /** The floor: from 30 minutes up (owner's words). A set
     *  below the floor is refused by clamping to it — the
     *  stored value never stands under 30 minutes. */
    const val MIN_INTERVAL_SEC: Long = 1800L

    /** The choices standing inside Rollback, seconds:
     *  30 minutes, then up — 1, 2, 4, 8, 24 hours. */
    val INTERVAL_CHOICES_SEC: List<Long> =
        listOf(1800L, 3600L, 7200L, 14400L, 28800L, 86400L)

    private fun settingsOf(root: JSONObject): JSONObject =
        root.optJSONObject("settings") ?: JSONObject().also { root.put("settings", it) }

    private fun autoSaveOf(root: JSONObject): JSONObject =
        settingsOf(root).optJSONObject(SETTINGS_KEY)
            ?: JSONObject().also { settingsOf(root).put(SETTINGS_KEY, it) }

    /** Clamp a wanted interval onto the standing choices:
     *  under the floor becomes the floor; between choices
     *  becomes the next choice up; over the top becomes the
     *  top. The stored value is always one of the choices. */
    fun clampInterval(sec: Long): Long {
        if (sec <= MIN_INTERVAL_SEC) return MIN_INTERVAL_SEC
        for (c in INTERVAL_CHOICES_SEC) if (sec <= c) return c
        return INTERVAL_CHOICES_SEC.last()
    }

    /** The standing interval, seconds — the default when he
     *  has never set it; a stored value is clamped on read
     *  so a damaged store can never run under the floor. */
    fun intervalSec(root: JSONObject): Long {
        val raw = autoSaveOf(root).optLong("intervalSec", 0L)
        return if (raw <= 0L) DEFAULT_INTERVAL_SEC else clampInterval(raw)
    }

    /** Set the interval by his hand (Rollback section).
     *  Returns the value that stands after the floor and
     *  the choices have had their say. */
    fun setIntervalSec(root: JSONObject, sec: Long): Long {
        val standing = clampInterval(sec)
        autoSaveOf(root).put("intervalSec", standing)
        return standing
    }

    /** When the last auto-save landed (epoch millis), 0
     *  when none ever has. */
    fun lastAutoSaveAt(root: JSONObject): Long =
        autoSaveOf(root).optLong("lastAutoSaveAt", 0L)

    /** The plain-words label for an interval, for the
     *  Rollback section and the journal. */
    fun intervalLabel(sec: Long): String = when (sec) {
        1800L -> "30 minutes"
        3600L -> "1 hour"
        7200L -> "2 hours"
        14400L -> "4 hours"
        28800L -> "8 hours"
        86400L -> "24 hours"
        else -> if (sec % 3600L == 0L) "${sec / 3600L} hours" else "${sec / 60L} minutes"
    }

    // ---------- rollback auto-save: the due maths ----------

    /** Due when no auto-save has ever landed, or a full
     *  interval has passed since the last one. */
    fun isDue(lastAutoSaveAt: Long, intervalSec: Long, now: Long): Boolean {
        if (lastAutoSaveAt <= 0L) return true
        return now - lastAutoSaveAt >= intervalSec * 1000L
    }

    /** The next fire time for the alarm: last + interval,
     *  or — when that already stands in the past (a due or
     *  first save) — a breath from now, so the alarm lands
     *  and the due check inside the save pass decides. */
    fun nextFireMs(lastAutoSaveAt: Long, intervalSec: Long, now: Long): Long {
        if (lastAutoSaveAt <= 0L) return now + intervalSec * 1000L
        val at = lastAutoSaveAt + intervalSec * 1000L
        return if (at > now) at else now + 5000L
    }

    /** The recorded why an auto-save carries: it names
     *  itself an auto-save and the interval it rode, so the
     *  save's own details tell how it was born. */
    fun autoSaveWhy(intervalSec: Long): String =
        "auto-save — taken on her own every ${intervalLabel(intervalSec)} (Rollback auto-save)"

    /**
     * The auto-save pass over the LOADED store: when due,
     * take a real rollback save through the store's
     * explicit-save door, stamp the rule's last-save time,
     * and journal it with its time and date, marked as an
     * auto-save. Returns true when a save landed. A save
     * that fails leaves the last-save time untouched, so
     * the next arm retries — never a silent skip.
     */
    fun performAutoSaveIfDue(root: JSONObject, now: Long): Boolean {
        val interval = intervalSec(root)
        if (!isDue(lastAutoSaveAt(root), interval, now)) return false
        val ok = try {
            NovaStore.snapshotBackupNow(autoSaveWhy(interval))
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            // BUILD 95: a due auto-save that fails is named —
            // journalled, and its hit records on the rollback
            // save's own blocker (the last-save time still
            // stands untouched, so the next arm retries).
            try {
                NovaJournal.write(
                    "rollback", "auto-save-failed",
                    "Rollback auto-save was due and its save did not land; the last-save time stands, so the next arm retries."
                )
            } catch (e: Exception) {
            }
            NovaBlockerLog.programHit(
                "rollback-save-failed", "rollback · save", "the snapshot save did not land",
                "take the rollback auto-save", "the save did not happen"
            )
            return false
        }
        autoSaveOf(root).put("lastAutoSaveAt", now)
        try {
            NovaJournal.write(
                "rollback", "auto-save",
                "Rollback auto-save landed at ${NovaCabinetHome.stampLine(now)} — " +
                    "she saved herself on her own, on the every-${intervalLabel(interval)} rule."
            )
        } catch (e: Exception) {
            // The save stands; the journal line is clerical.
        }
        return true
    }
}
