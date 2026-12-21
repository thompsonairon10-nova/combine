package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * NovaCalendarDoor — the device wiring for Nova's OWN
 * built-in calendar (vc83 item 2): every store mutation,
 * the reminder-ping sync, the in-chat CARD posts and the
 * typed doors, in one place, so the chat doors and the
 * nova_calendar model tool share one implementation (the
 * thin-door mould: a thin door over the pure
 * NovaCalendar core).
 *
 * HER CALENDAR IS NOT A TAB, a tile or a screen: it is a
 * store array ([NovaCalendar.KEY]) in her knowledge. She
 * holds it, adds to it, reads it, shows it in chat as a
 * card when asked, and her reminders draw from it through
 * the shipped reminder machinery (a ping is a tracked
 * reminder item with the deterministic id "cal-<eventId>"
 * — re-sync replaces, never duplicates).
 *
 * THE PHONE'S calendar (CalendarContract, via the bridge)
 * and GOOGLE's calendar keep their own doors under their
 * own names ("phone calendar …", "google calendar …");
 * the bare word "calendar" is HERS.
 */
object NovaCalendarDoor {

    /** The numbered list her delete/cancel doors resolve —
     *  set by every card/list read of HER calendar. */
    @Volatile
    var lastNovaCalendarIds: List<String> = emptyList()

    /** The numbered list for the re-homed PHONE-calendar
     *  legs (the bridge's text protocol, parsed properly —
     *  the shipped renderCalendar expected JSON the bridge
     *  never returns, so its list was never set; vc83 fixes
     *  that as part of the door move). */
    @Volatile
    private var lastPhoneCalendarIds: List<String> = emptyList()

    /** W-SEAL3: a numbered list from the outgoing account
     *  must never resolve under the incoming one. Called
     *  from NovaChatDoors.resetForAccountSwitch beside the
     *  existing list clears. */
    fun resetForAccountSwitch() {
        lastNovaCalendarIds = emptyList()
        lastPhoneCalendarIds = emptyList()
    }

    // ---------- store access ----------

    private fun events(): JSONArray =
        NovaStore.root().optJSONArray(NovaCalendar.KEY)
            ?: JSONArray().also { NovaStore.root().put(NovaCalendar.KEY, it) }

    private fun findEvent(id: String): JSONObject? {
        val arr = events()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            if (e.optString("id") == id) return e
        }
        return null
    }

    // ---------- mutations ----------

    /**
     * Add an event to HER calendar. Validates through the
     * pure core, saves, syncs the reminder ping, journals.
     * Returns the stored record, or null with [error] set.
     */
    fun addEvent(
        title: String, startAt: Long, endAt: Long, allDay: Boolean,
        location: String, notes: String, recurrence: JSONObject?,
        remindLeadMin: Int?, source: String
    ): JSONObject? {
        val now = System.currentTimeMillis()
        val e = JSONObject()
        e.put("id", novaNewId())
        e.put("title", title.trim())
        e.put("startAt", startAt)
        e.put("endAt", endAt)
        if (allDay) e.put("allDay", true)
        e.put("tz", TimeZone.getDefault().id)
        if (location.isNotBlank()) e.put("location", location.trim())
        if (notes.isNotBlank()) e.put("notes", notes.trim())
        e.put("status", "confirmed")
        if (recurrence != null) e.put("recurrence", recurrence)
        if (remindLeadMin != null) e.put("remindLeadMin", remindLeadMin)
        e.put("source", source)
        e.put("ts", now)
        e.put("updatedAt", now)
        val err = NovaCalendar.validationError(e)
        if (err != null) {
            NovaJournal.logAction("Calendar add refused: $err", "failed")
            return null
        }
        events().put(e)
        NovaStore.saveNow()
        syncPing(e)
        NovaJournal.logAction("Calendar event added: ${e.optString("title")} — ${NovaCalendar.whenText(e)}", "done")
        return e
    }

    /** Delete an event outright: record removed, ping
     *  torn down. Returns false when the id is unknown. */
    fun deleteEvent(id: String): Boolean {
        val arr = events()
        var removed = false
        for (i in arr.length() - 1 downTo 0) {
            val e = arr.optJSONObject(i) ?: continue
            if (e.optString("id") == id) {
                arr.remove(i)
                removed = true
            }
        }
        if (!removed) return false
        cancelPing(id)
        NovaStore.saveNow()
        NovaJournal.logAction("Calendar event deleted ($id)", "done")
        return true
    }

    /** Cancel an event: it stays readable in the stored
     *  list but leaves the agenda and never pings (the
     *  take-the-know status discipline). */
    fun cancelEvent(id: String): Boolean {
        val e = findEvent(id) ?: return false
        e.put("status", "cancelled")
        e.put("updatedAt", System.currentTimeMillis())
        cancelPing(id)
        NovaStore.saveNow()
        NovaJournal.logAction("Calendar event cancelled: ${e.optString("title")}", "done")
        return true
    }

    // ---------- reminder pings (through the shipped machinery) ----------

    /** The ping record's deterministic id for an event. */
    fun pingId(eventId: String): String = "cal-$eventId"

    private fun trackedPing(eventId: String): JSONObject? {
        val tracked = NovaStore.root().optJSONArray("reminders") ?: return null
        val pid = pingId(eventId)
        for (i in 0 until tracked.length()) {
            val o = tracked.optJSONObject(i) ?: continue
            if (o.optString("id") == pid && o.optString("type") == "reminder") return o
        }
        return null
    }

    /**
     * Sync one event's reminder ping with the shipped
     * machinery: ONE reminder record for the event's NEXT
     * occurrence, registered through the bridge's
     * read-back-verified scheduleReminder plus the
     * background wake — the scheduleStoredReminder legs,
     * mirrored (calendar pings are not owner-typed
     * reminders: no confirmation note of their own; since
     * the vc88 Change 6 merge their record lives in
     * reminders[] like every reminder, under its cal- id).
     *
     * Honest states, never a fake "set":
     *  - no future ping (cancelled / no-ping / all past):
     *    any live ping is torn down;
     *  - too close (the occurrence is ahead but its ping
     *    time is already past): the tracked row is written
     *    with status "saved" and NO alarm — the add
     *    confirmation says so plainly;
     *  - the bridge refuses: the row is marked "failed"
     *    with the bridge's verdict on it.
     * Returns a short state word for confirmations:
     * "set" / "too-close" / "none" / "failed".
     */
    fun syncPing(event: JSONObject): String {
        val eventId = event.optString("id")
        val pid = pingId(eventId)
        val now = System.currentTimeMillis()
        if (NovaCalendar.isCancelled(event)) {
            cancelPing(eventId)
            return "none"
        }
        val next = NovaCalendar.nextPing(event, now)
        if (next == null) {
            // Distinguish "nothing ahead at all" from
            // "ahead, but inside the lead" (too close).
            val occ = nextOccurrenceStart(event, now)
            return if (occ != null && NovaCalendar.pingFor(event, occ) != null) {
                // Too close: record the state honestly — but
                // never disturb a ping already registered for
                // this occurrence (it fires, or has fired,
                // through the receiver's own path).
                val existing = trackedPing(eventId)
                if (existing == null || existing.optString("status") != "scheduled") {
                    upsertPingRow(event, occ, 0L, "saved")
                }
                "too-close"
            } else {
                cancelPing(eventId)
                "none"
            }
        }
        val (occStart, pingMs) = next
        val existing = trackedPing(eventId)
        if (existing != null &&
            existing.optString("status") == "scheduled" &&
            existing.optLong("fireAt", 0L) == pingMs &&
            existing.optLong("occurrenceAt", 0L) == occStart
        ) {
            return "set" // already registered for exactly this ping
        }
        val row = upsertPingRow(event, occStart, pingMs, "scheduled")
        val text = row.optString("text")
        val r = try {
            NovaBridgeHost.bridge?.scheduleReminder(pid, pingMs.toDouble(), "Nova reminder", text)
                ?: "BLOCKED: the phone bridge is not ready, so no alarm was set."
        } catch (e: Exception) {
            "BLOCKED: Scheduling the calendar reminder failed: ${e.message}"
        }
        row.put("alarm", r)
        if (r.startsWith("OK")) {
            val wake = NovaChat.scheduleBackgroundWake("wake-$pid", pingMs, "Calendar: ${event.optString("title")}")
            row.put("wake", wake)
            NovaStore.saveNow()
            return "set"
        }
        row.put("status", "failed")
        NovaStore.saveNow()
        return "failed"
    }

    private fun upsertPingRow(event: JSONObject, occStart: Long, pingMs: Long, status: String): JSONObject {
        val eventId = event.optString("id")
        val pid = pingId(eventId)
        val tracked = NovaStore.root().optJSONArray("reminders")
            ?: JSONArray().also { NovaStore.root().put("reminders", it) }
        var row = trackedPing(eventId)
        if (row == null) {
            row = JSONObject().put("id", pid).put("type", "reminder")
            tracked.put(row)
        }
        val occ = NovaCalendar.occurrenceAt(event, occStart)
        row.put("text", "${event.optString("title")} — ${NovaCalendar.whenText(occ)}")
        row.put("status", status)
        if (pingMs > 0L) row.put("fireAt", pingMs) else row.remove("fireAt")
        row.put("occurrenceAt", occStart)
        row.put("calendarEventId", eventId)
        row.put("ts", System.currentTimeMillis())
        NovaReminderSource.writeSource(row, "calendar", eventId)
        NovaStore.saveNow()
        return row
    }

    /** Tear an event's ping down everywhere (the shipped
     *  cancel path: reminder status, alarm, wake). */
    fun cancelPing(eventId: String) {
        try {
            NovaChat.cancelReminderById(pingId(eventId))
        } catch (e: Exception) {
        }
    }

    /** The first occurrence start strictly after [nowMs],
     *  or null when the event has none ahead. */
    private fun nextOccurrenceStart(event: JSONObject, nowMs: Long): Long? {
        val horizon = nowMs + NovaCalendar.MAX_WINDOW_DAYS.toLong() * 86_400_000L
        val starts = NovaCalendar.occurrenceStarts(event, NovaCalendar.readStartAt(event), horizon)
        for (s in starts) if (s > nowMs) return s
        return null
    }

    /**
     * Face-open roll: re-sync every live event's ping
     * BEFORE the generic reminder pass runs, so a recurring
     * event whose ping the generic pass would mark missed
     * is rolled to its next occurrence first. One-shot past
     * events are left for the generic pass's honest missed.
     */
    fun rescheduleCalendarReminders() {
        try {
            val arr = events()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                if (NovaCalendar.isCancelled(e)) continue
                syncPing(e)
            }
        } catch (e: Exception) {
            NovaJournal.write("calendar", "reschedule", "calendar reminder roll failed: ${e.message}")
        }
    }

    // ---------- the calendar in the conversation ----------

    /**
     * Post the calendar for [view] ("month" / "week" / "agenda")
     * anchored at [anchorMs] as a plain-text note: the title,
     * the event count and the numbered event lines. Also sets
     * the numbered list the delete/cancel doors resolve.
     */
    fun postCard(view: String, anchorMs: Long) {
        val now = System.currentTimeMillis()
        val payload = NovaCalendar.cardPayload(view, anchorMs, events(), now)
        val evs = payload.optJSONArray("events") ?: JSONArray()
        val ids = mutableListOf<String>()
        for (i in 0 until evs.length()) {
            ids.add((evs.optJSONObject(i) ?: JSONObject()).optString("id"))
        }
        lastNovaCalendarIds = ids
        val title = payload.optString("title")
        val sb = StringBuilder()
        if (evs.length() == 0) {
            sb.append("Your calendar — $title: nothing on. Say \u201Cadd to calendar: …\u201D to put something on it.")
        } else {
            sb.append("Your calendar — $title: ${evs.length()} event")
            if (evs.length() != 1) sb.append("s")
            sb.append(". Say \u201Cdelete calendar event N\u201D to remove one.")
            for (i in 0 until evs.length()) {
                val e = evs.optJSONObject(i) ?: continue
                sb.append("\n${e.optInt("n", i + 1)}. ${e.optString("title")} — ${e.optString("when")}")
            }
        }
        NovaChat.appendMessage("note", sb.toString())
    }

    /** Open that day's agenda as a plain-text note. */
    fun showDay(dayStartMs: Long) {
        postCard("agenda", dayStartMs)
    }

    /** The numbered agenda text (the model tool's `list`
     *  answer + the typed agenda door's companion list). */
    fun agendaText(fromMs: Long, toMs: Long): String {
        val list = NovaCalendar.agenda(events(), fromMs, toMs)
        lastNovaCalendarIds = list.map { it.optString("id") }
        if (list.isEmpty()) return "Nothing on your calendar in that stretch."
        val sb = StringBuilder("Your calendar (${list.size}):")
        for ((i, e) in list.withIndex()) {
            sb.append("\n${i + 1}. ${e.optString("title")} — ${NovaCalendar.whenText(e)}")
            val loc = e.optString("location", "")
            if (loc.isNotEmpty()) sb.append(" at ").append(loc)
        }
        return sb.toString()
    }

    // ---------- the nova_calendar model tool ----------

    /**
     * The tool executor (NovaChat.executeTool routes here).
     * Actions: list / add / delete / cancel. Times for add
     * are epoch milliseconds (the doors' parser produces
     * the same) — the contract is stated in the tool
     * description so the model speaks it honestly.
     */
    fun runCalendarTool(args: JSONObject): String {
        return when (args.optString("action", "")) {
            "list" -> {
                val now = System.currentTimeMillis()
                val days = args.optInt("days", 7).coerceIn(1, 366)
                val from = if (args.has("from")) args.optLong("from", now) else now
                agendaText(from, from + days.toLong() * 86_400_000L)
            }
            "add" -> {
                val title = args.optString("title", "").trim()
                val start = args.optLong("start", 0L)
                val end = if (args.has("end")) args.optLong("end", 0L) else start + 3_600_000L
                if (title.isEmpty() || start <= 0L) {
                    "Not added: a calendar event needs a title and a start time (epoch milliseconds)."
                } else {
                    val lead = if (args.has("remind_lead_min")) args.optInt("remind_lead_min", NovaCalendar.DEFAULT_LEAD_MIN) else null
                    val e = addEvent(
                        title, start, end, args.optBoolean("all_day", false),
                        args.optString("location", ""), args.optString("notes", ""),
                        args.optJSONObject("recurrence"), lead, "tool"
                    )
                    if (e == null) "Not added: the event did not validate (a title, a real start, and an end after the start are required)."
                    else "Added \u201C${e.optString("title")}\u201D to your calendar — ${NovaCalendar.whenText(e)}. Its reminder ping rides the calendar reminder machinery."
                }
            }
            "delete" -> {
                val id = args.optString("event_id", "")
                if (id.isEmpty()) "No event_id given — run list first and use an id from its results."
                else if (deleteEvent(id)) "Deleted that event from your calendar, and its reminder ping with it."
                else "No event with that id is on your calendar."
            }
            "cancel" -> {
                val id = args.optString("event_id", "")
                if (id.isEmpty()) "No event_id given — run list first and use an id from its results."
                else if (cancelEvent(id)) "Cancelled that event — it stays readable on your calendar but leaves the agenda and will not ping."
                else "No event with that id is on your calendar."
            }
            else -> "Unknown nova_calendar action — use list, add, delete or cancel."
        }
    }

    // ---------- typed doors ----------

    private fun step(title: String, detail: String, tell: String, doing: String = ""): NovaSteps.Step {
        return NovaSteps.emit("tool", "calendar", title, detail, tell = tell, doing = doing)
    }

    private fun note(text: String) {
        NovaChat.noteWithIdleSteps(text)
    }

    /**
     * Her calendar doors + the re-homed phone-calendar
     * legs. Called from NovaChatDoors.tryHandle BEFORE the
     * Google door, so the bare word "calendar" is hers;
     * anything naming Google or the phone explicitly is
     * left (or routed) to its own door. Returns true when
     * the utterance was hers to answer.
     */
    fun tryHandle(t: String, low: String): Boolean {
        // Explicit other calendars are not hers to claim.
        if (low.contains("google calendar")) return false
        // The phone's own calendar, under its own name.
        if (low.startsWith("phone calendar") || low.contains("phone calendar")) {
            return phoneCalendarLegs(t, low)
        }

        // Show: month / week / agenda cards.
        if (Regex("""^(?:show my calendar|my calendar|what'?s on my calendar|calendar)\s*\??$""", RegexOption.IGNORE_CASE).matches(t)) {
            val s = step("Show your calendar", "month", "I'm pulling up your calendar for this month now, so you can see what's on it.", doing = "Showing your calendar")
            postCard("month", System.currentTimeMillis())
            s.done()
            return true
        }
        if (Regex("""^(?:calendar|my calendar|show my calendar)\s+this week\s*\??$""", RegexOption.IGNORE_CASE).matches(t) ||
            low == "upcoming events"
        ) {
            val s = step("Show your calendar", "week", "I'm pulling up your calendar for this week now, so you can see what's ahead.", doing = "Showing your calendar")
            postCard("week", System.currentTimeMillis())
            s.done()
            return true
        }
        val dayM = Regex("""^(?:calendar|my calendar|what'?s on my calendar)(?:\s+for)?\s+(today|tomorrow)\s*\??$""", RegexOption.IGNORE_CASE).find(t)
        if (dayM != null) {
            val s = step("Show your calendar", dayM.groupValues[1], "I'm pulling up your calendar for ${dayM.groupValues[1]} now, so you can see the day at a glance.", doing = "Showing your calendar")
            val day = NovaCalendar.startOfDay(System.currentTimeMillis()) +
                if (dayM.groupValues[1].equals("tomorrow", true)) 86_400_000L else 0L
            postCard("agenda", day)
            s.done()
            return true
        }
        val monthM = Regex("""^calendar\s+(january|february|march|april|may|june|july|august|september|october|november|december)(?:\s+(\d{4}))?\s*\??$""", RegexOption.IGNORE_CASE).find(t)
        if (monthM != null) {
            val months = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
            val cal = Calendar.getInstance()
            val year = monthM.groupValues[2].toIntOrNull() ?: cal.get(Calendar.YEAR)
            cal.set(Calendar.YEAR, year)
            cal.set(Calendar.MONTH, months.indexOf(monthM.groupValues[1].lowercase()))
            cal.set(Calendar.DAY_OF_MONTH, 1)
            val s = step("Show your calendar", monthM.groupValues[1], "I'm pulling up your calendar for ${monthM.groupValues[1]} now, so you can see that month at a glance.", doing = "Showing your calendar")
            postCard("month", cal.timeInMillis)
            s.done()
            return true
        }

        // Add: the shipped colon form, re-pointed at hers.
        val addCalM = Regex("""^add to calendar\s*[:\-]\s*(.+?)(?:\s+at\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?)?$""", RegexOption.IGNORE_CASE).find(t)
        if (addCalM != null) {
            val title = addCalM.groupValues[1].trim()
            val hour = addCalM.groupValues[2].toIntOrNull()
            val cal = Calendar.getInstance()
            if (hour != null) {
                var hh = hour
                val ap = addCalM.groupValues[4].lowercase()
                if (ap == "pm" && hh < 12) hh += 12
                if (ap == "am" && hh == 12) hh = 0
                cal.set(Calendar.HOUR_OF_DAY, hh)
                cal.set(Calendar.MINUTE, addCalM.groupValues[3].toIntOrNull() ?: 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                if (cal.timeInMillis < System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
            } else {
                cal.add(Calendar.HOUR_OF_DAY, 1)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
            }
            val start = cal.timeInMillis
            val s = step("Add to your calendar", title, "I'm adding \u201c$title\u201d to your calendar now, at the time you gave me.", doing = "Adding to your calendar")
            val e = addEvent(title, start, start + 3_600_000L, false, "", "", null, null, "chat")
            if (e == null) {
                s.fail("Not added")
                note("I couldn't add that to your calendar — it didn't validate.")
            } else {
                s.done()
                note("Added \u201C$title\u201D to your calendar for ${NovaCalendar.whenText(e)} (1 hour). ${pingLine(e)}")
            }
            return true
        }

        // Add: natural form — "add <title> to my calendar
        // <when>" / "put <title> on my calendar <when>".
        val natM = Regex("""^(?:add|put)\s+(.+?)\s+(?:to|on)\s+my calendar\s*(.*)$""", RegexOption.IGNORE_CASE).find(t)
        if (natM != null) {
            val title = natM.groupValues[1].trim()
            val whenText = natM.groupValues[2].trim()
            val allDay = low.contains("all day")
            val parsed = if (whenText.isNotEmpty()) NovaNaturalTime.parse(whenText) else null
            if (parsed == null && !allDay) {
                // Stricter than reminders, on purpose: an
                // undated calendar event is not a lesser
                // event, it is a wrong one — she does not
                // guess into her own knowledge.
                note("I couldn't read a time in that, so I didn't put it on your calendar — give me a day and time (like \u201C$title on Friday at 2pm\u201D) and I'll add it properly.")
                return true
            }
            val s = step("Add to your calendar", title, "I'm putting \u201c$title\u201d on your calendar now, at the time you gave me.", doing = "Adding to your calendar")
            val e = if (allDay) {
                val dayStart = NovaCalendar.startOfDay(parsed?.fireAt ?: System.currentTimeMillis())
                addEvent(title, dayStart, dayStart + 86_400_000L, true, "", "", parsed?.recurrence, null, "chat")
            } else {
                val start = parsed!!.fireAt
                addEvent(title, start, start + 3_600_000L, false, "", "", parsed.recurrence, null, "chat")
            }
            if (e == null) {
                s.fail("Not added")
                note("I couldn't add that to your calendar — it didn't validate.")
            } else {
                s.done()
                note("Added \u201C$title\u201D to your calendar — ${NovaCalendar.whenText(e)}. ${pingLine(e)}")
            }
            return true
        }

        // Delete / cancel by number (her numbered list).
        val delM = Regex("""^(delete|cancel)\s+calendar event\s+(\d+)$""", RegexOption.IGNORE_CASE).find(t)
        if (delM != null) {
            val id = lastNovaCalendarIds.getOrNull(delM.groupValues[2].toInt() - 1)
            if (id == null) {
                note("Say \u201Ccalendar today\u201D first so I have the numbered list, then \u201Cdelete calendar event N\u201D.")
            } else {
                val s = step("Remove a calendar event", "", "I'm removing calendar event #${delM.groupValues[2]} from your calendar now.", doing = "Removing that calendar event")
                val ok = if (delM.groupValues[1].equals("cancel", true)) cancelEvent(id) else deleteEvent(id)
                if (ok) {
                    s.done()
                    note(if (delM.groupValues[1].equals("cancel", true)) "Cancelled that event — it stays on your calendar, off the agenda, and its ping is off." else "Deleted that event from your calendar, and its reminder ping with it.")
                } else {
                    s.fail("Not found")
                    note("That event is no longer on your calendar.")
                }
            }
            return true
        }

        return false
    }

    /** The ping sentence for an add confirmation — honest
     *  about the too-close and failed states. */
    private fun pingLine(event: JSONObject): String {
        return when (syncPingState(event)) {
            "set" -> "I'll ping you ahead of it."
            "too-close" -> "It's inside the ${NovaCalendar.DEFAULT_LEAD_MIN}-minute heads-up, so no ping was set — it's on your calendar."
            "failed" -> "Its reminder ping could not be set (Android refused the alarm) — the event itself is saved."
            else -> ""
        }
    }

    private fun syncPingState(event: JSONObject): String {
        val row = trackedPing(event.optString("id")) ?: return "none"
        return when (row.optString("status")) {
            "scheduled" -> "set"
            "saved" -> "too-close"
            "failed" -> "failed"
            else -> "none"
        }
    }

    // ---------- the phone's calendar, under its own name ----------

    /**
     * The shipped device-calendar legs, re-homed under the
     * explicit "phone calendar" name (nothing he can do
     * today disappears; it stops wearing the bare name).
     * The render parses the bridge's actual TEXT protocol
     * ("<id> | <title> | <yyyy-MM-dd HH:mm> | <location>"),
     * fixing the shipped parser that expected JSON and so
     * never set its numbered list.
     */
    private fun phoneCalendarLegs(t: String, low: String): Boolean {
        val b = NovaBridgeHost.bridge ?: run {
            note("The phone bridge is not ready, so I can't reach the phone's calendar right now.")
            return true
        }
        val readM = Regex("""^phone calendar\s*(today|tomorrow|this week)?\s*\??$""", RegexOption.IGNORE_CASE).find(t)
        if (readM != null) {
            val whenWord = (readM.groupValues[1].ifEmpty { "today" }).lowercase()
            val s = step("Read the phone's calendar", whenWord, "I'm reading the phone's calendar for $whenWord now, so I can tell you exactly what's on it.", doing = "Reading the phone's calendar")
            val (from, to) = dayRange(whenWord)
            val r = b.calendarEvents(from.toDouble(), to.toDouble())
            s.done()
            note(renderPhoneCalendar(r, whenWord))
            return true
        }
        val addM = Regex("""^add to phone calendar\s*[:\-]\s*(.+?)(?:\s+at\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?)?$""", RegexOption.IGNORE_CASE).find(t)
        if (addM != null) {
            val title = addM.groupValues[1].trim()
            val hour = addM.groupValues[2].toIntOrNull()
            val cal = Calendar.getInstance()
            if (hour != null) {
                var hh = hour
                val ap = addM.groupValues[4].lowercase()
                if (ap == "pm" && hh < 12) hh += 12
                if (ap == "am" && hh == 12) hh = 0
                cal.set(Calendar.HOUR_OF_DAY, hh)
                cal.set(Calendar.MINUTE, addM.groupValues[3].toIntOrNull() ?: 0)
                if (cal.timeInMillis < System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
            } else {
                cal.add(Calendar.HOUR_OF_DAY, 1)
                cal.set(Calendar.MINUTE, 0)
            }
            val start = cal.timeInMillis
            val s = step("Add to the phone's calendar", title, "I'm adding \u201c$title\u201d to the phone's calendar now, at the time you gave me.", doing = "Adding to the phone's calendar")
            val r = b.addCalendarEventDirect(title, start.toDouble(), (start + 3_600_000).toDouble(), "", "")
            NovaJournal.logAction("Phone calendar event added from chat: $title", if (r.startsWith("OK")) "done" else "failed")
            if (r.startsWith("OK")) s.done() else s.fail("Not added")
            note(if (r.startsWith("OK")) "Added \u201C$title\u201D to the phone's calendar for 1 hour." else "Add to phone calendar: $r")
            return true
        }
        val delM = Regex("""^delete phone calendar event\s+(\d+)$""", RegexOption.IGNORE_CASE).find(t)
        if (delM != null) {
            val id = lastPhoneCalendarIds.getOrNull(delM.groupValues[1].toInt() - 1)
            if (id == null) {
                note("Say \u201Cphone calendar today\u201D first so I have the numbered list, then \u201Cdelete phone calendar event N\u201D.")
            } else {
                val s = step("Delete a phone calendar event", "", "I'm deleting phone calendar event #${delM.groupValues[1]} now.", doing = "Deleting that calendar event")
                val r = b.deleteCalendarEvent(id)
                if (r.startsWith("OK")) s.done() else s.fail("Not deleted")
                note("Delete: $r")
            }
            return true
        }
        return false
    }

    private fun dayRange(whenWord: String): Pair<Long, Long> {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        when (whenWord) {
            "tomorrow" -> cal.add(Calendar.DAY_OF_YEAR, 1)
            "this week" -> cal.set(Calendar.DAY_OF_WEEK, cal.firstDayOfWeek)
        }
        val from = cal.timeInMillis
        val span = if (whenWord == "this week") 7L * 86_400_000 else 86_400_000L
        return from to from + span
    }

    /** Parse the bridge's text protocol into the numbered
     *  list + display text (the vc83 parser fix). */
    private fun renderPhoneCalendar(raw: String, whenWord: String): String {
        if (!raw.startsWith("OK:")) return "Phone calendar: $raw"
        val lines = raw.lines().drop(1).map { it.trim() }.filter { it.contains("|") }
        val ids = mutableListOf<String>()
        val sb = StringBuilder()
        for (line in lines) {
            val parts = line.split("|").map { it.trim() }
            if (parts.size < 2) continue
            ids.add(parts[0])
            sb.append("\n${ids.size}. ${parts[1]}")
            if (parts.size >= 3 && parts[2].isNotEmpty()) sb.append(" — ${parts[2]}")
            if (parts.size >= 4 && parts[3].isNotEmpty()) sb.append(" at ${parts[3]}")
        }
        lastPhoneCalendarIds = ids
        if (ids.isEmpty()) return "Nothing on the phone's calendar $whenWord."
        return "The phone's calendar $whenWord (${ids.size}):$sb"
    }
}
