package com.nova.agent

import com.nova.agent.NovaPhoneRead.Method.*
import com.nova.agent.NovaPhoneRead.Goal.*

fun main() {
    var saved: String? = null
    val calls = mutableListOf<NovaPhoneRead.Method>()
    fun probe(vararg answers: String?, stopAfter: Int = 99): String? {
        calls.clear()
        return NovaPhoneRead.observe(FOREGROUND, saved, null, { calls.size >= stopAfter }, {
            calls.add(it)
            answers[calls.lastIndex]
        }, NovaPhoneRead::packageOf) { saved = it }
    }
    val window = " mCurrentFocus=Window{a u0 com.example/.Main}"
    val activity = " topResumedActivity=ActivityRecord{b u0 com.example/.Main t8}"
    check(probe("", "unknown", activity) == "com.example")
    check(calls == listOf(WINDOW, WINDOW, ACTIVITY) && saved == "ACTIVITY")
    check(probe(activity) == "com.example" && calls == listOf(ACTIVITY))
    check(probe("", "", window) == "com.example" && saved == "WINDOW")
    check(probe("", "", "", "") == null && calls == listOf(WINDOW, WINDOW, ACTIVITY, ACTIVITY))
    check(probe(null) == null && calls.size == 1)
    check(probe("Permission Denial") == null && calls.size == 1)
    check(probe("error: device unauthorized") == null && calls.size == 1)
    check(probe(window, stopAfter = 1) == null && calls.size == 1)
    check(probe(stopAfter = 0) == null && calls.isEmpty())
    check(probe(window + "\nNOVA_READ_FAILED", window) == "com.example" && calls.size == 2)
    check(probe(window + "\n" + window.replace("com.example", "org.other"), window) == "com.example" && calls.size == 2)
    calls.clear()
    check(NovaPhoneRead.observe(SCREEN, "WINDOW", null, { false }, { calls.add(it); "test" },
        { method, raw -> raw.takeIf { method == STREAM } }) { saved = it } == "test")
    check(calls == listOf(FILE, FILE, STREAM) && saved == "STREAM")
    val query = "adb shell dumpsys window windows"
    check(NovaPhoneRead.failedObservation(query, "offline") == WINDOW)
    check(NovaPhoneRead.failedObservation(query, "Permission denied") == null)
    for (action in listOf("adb shell input tap 10 20", "adb shell input text abc", "adb install x.apk",
        "adb -s other shell dumpsys window windows", "$query && echo hi", "adb connect localhost"))
        check(NovaPhoneRead.failedObservation(action, "") == null)
    calls.clear()
    check(NovaPhoneRead.observe(FOREGROUND, "WINDOW", ACTIVITY, { false },
        { calls.add(it); if (it == WINDOW) window else "" }, NovaPhoneRead::packageOf) {} == "com.example")
    check(calls == listOf(ACTIVITY, WINDOW))
    println("Read recovery, verified memory, STOP, authorization and no-replay checks passed")
}
