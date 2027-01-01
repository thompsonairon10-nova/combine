package com.nova.agent

/** Only observations can enter this retry loop. Null transport means stop immediately. */
internal object NovaPhoneRead {
    enum class Method { WINDOW, ACTIVITY, FILE, STREAM }
    enum class Goal(val primary: Method, val alternate: Method) {
        FOREGROUND(Method.WINDOW, Method.ACTIVITY),
        SCREEN(Method.FILE, Method.STREAM)
    }

    fun observe(
        goal: Goal, previous: String?, failedFirst: Method? = null, stopped: () -> Boolean,
        read: (Method) -> String?, verified: (Method, String) -> String?,
        remember: (String) -> Unit
    ): String? {
        val order = listOf(goal.primary, goal.alternate).let {
            if ((failedFirst?.name ?: previous) == goal.alternate.name) it.reversed() else it
        }
        for (method in order) repeat(if (method == failedFirst) 1 else 2) {
            if (stopped()) return null
            val raw = read(method) ?: return null
            if (stopped()) return null
            if (raw.contains("Permission Denial", true) || raw.contains("permission denied", true) ||
                raw.contains("SecurityException") || raw.contains("error: device offline") ||
                raw.contains("error: device unauthorized")) return null
            val result = if (raw.lineSequence().any { it.trim() == "NOVA_READ_FAILED" }) null else verified(method, raw)
            if (result != null && result.isNotBlank() && !stopped()) {
                if (previous != method.name) remember(method.name)
                return result
            }
        }
        return null
    }

    fun failedObservation(command: String, tail: String): Method? {
        if (listOf("unauthorized", "denied", "SecurityException", "multiple", "more than one", "not allowed")
            .any { tail.contains(it, ignoreCase = true) }) return null
        return when (command.trim()) {
            "adb shell dumpsys window windows" -> Method.WINDOW
            "adb shell dumpsys activity activities" -> Method.ACTIVITY
            else -> null
        }
    }

    private val component = Regex("""([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)*)/[.a-zA-Z0-9_$]+""")
    fun packageOf(method: Method, raw: String): String? {
        val marker = when (method) {
            Method.WINDOW -> Regex("""^\s*mCurrentFocus\s*=""")
            Method.ACTIVITY -> Regex("""^\s*(?:topResumedActivity|mResumedActivity|ResumedActivity)\s*[:=]""")
            else -> return null
        }
        return raw.lineSequence().filter { marker.containsMatchIn(it) }
            .mapNotNull { component.find(it)?.groupValues?.get(1) }.distinct().singleOrNull()
    }
}
