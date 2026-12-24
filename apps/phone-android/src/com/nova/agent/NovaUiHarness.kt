package com.nova.agent

/**
 * Phone-side semantic UI harness for the Universal Interaction Engine.
 *
 * Adapted from Mika UiTree, ActionEffect, ScreenDiagnosis, RouteAnchors,
 * ManualControl, and DeviceProfile (Apache License 2.0, Copyright 2026 wangzan101).
 * Pure Kotlin: no pairing, no daemon, no second agent runtime.
 * Live device control stays on the existing authorized ADB path.
 */
object NovaUiHarness {

    const val MAJOR_MIN = 3
    const val MAJOR_SHARE = 0.10
    const val NEAR = 50
    const val PREVIEW_SHORT_SIDE = 360

    data class Element(
        val ref: String,
        val role: String,
        val name: String,
        val bounds: List<Int>,
        val resourceId: String?,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean,
        val focused: Boolean,
        val secret: Boolean,
        val states: Set<String>
    ) {
        val meaningful: Boolean get() = name.isNotBlank() || clickable || editable || scrollable
        val centerX: Int get() = if (bounds.size == 4) (bounds[0] + bounds[2]) / 2 else 0
        val centerY: Int get() = if (bounds.size == 4) (bounds[1] + bounds[3]) / 2 else 0
    }

    data class Snapshot(
        val snapshotId: String,
        val packageName: String?,
        val elements: List<Element>,
        val width: Int,
        val height: Int
    )

    data class Diff(
        val added: Int,
        val removed: Int,
        val moved: Int,
        val edited: Int,
        val toggled: Int,
        val total: Int
    ) {
        val changes: Int get() = added + removed + moved + edited + toggled
        val none: Boolean get() = changes == 0
        val major: Boolean get() = changes >= maxOf(MAJOR_MIN, kotlin.math.ceil(total * MAJOR_SHARE).toInt())
    }

    data class Diagnosis(
        val state: String,
        val needsHuman: Boolean,
        val takeoverReason: String? = null,
        val cause: String? = null
    )

    data class Compat(
        val family: String,
        val canVirtualDisplay: Boolean,
        val canOwnFocus: Boolean,
        val restrictions: List<String>
    )

    enum class Control { Automatic, Requesting, Manual, Closed }

    private val captcha = listOf("captcha", "verify you are human", "not a robot")
    private val payment = listOf("confirm payment", "pay now", "payment password")

    fun displayFlags(sdk: Int, trusted: Boolean, focusWindow: Boolean = false): Int {
        var flags = (1 shl 0) or (1 shl 3) or (1 shl 6) or (1 shl 7) or (1 shl 8)
        if (sdk >= 33) {
            flags = flags or (1 shl 13)
            if (trusted) flags = flags or (1 shl 10) or (1 shl 11) or (1 shl 12)
        }
        if (sdk >= 34 && trusted) {
            flags = flags or (1 shl 14)
            if (!focusWindow) flags = flags or (1 shl 16)
        }
        return flags
    }

    fun parseDump(xml: String, width: Int = 0, height: Int = 0): Snapshot {
        val elements = mutableListOf<Element>()
        var packageName: String? = null
        var maxX = width
        var maxY = height
        val node = Regex("""<node\b[^>]*>""")
        for (match in node.findAll(xml)) {
            val tag = match.value
            fun attr(name: String): String =
                Regex("""$name="([^"]*)"""").find(tag)?.groupValues?.get(1).orEmpty()
            val bounds = Regex("""-?\d+""").findAll(attr("bounds")).map { it.value.toInt() }.take(4).toList()
            if (bounds.size < 4) continue
            maxX = maxOf(maxX, bounds[2]); maxY = maxOf(maxY, bounds[3])
            val password = attr("password") == "true"
            val editable = attr("class").contains("EditText")
            val name = if (password) "" else attr("content-desc").ifEmpty { attr("text") }
            val pkg = attr("package").ifEmpty { packageName }
            if (!pkg.isNullOrBlank()) packageName = pkg
            val states = mutableSetOf<String>()
            if (attr("checked") == "true") states += "checked"
            if (attr("selected") == "true") states += "selected"
            if (attr("enabled") == "false") states += "disabled"
            val element = Element(
                ref = "e${elements.size}",
                role = roleOf(attr("class"), editable),
                name = name,
                bounds = bounds,
                resourceId = attr("resource-id").ifEmpty { null },
                clickable = attr("clickable") == "true",
                editable = editable,
                scrollable = attr("scrollable") == "true",
                focused = attr("focused") == "true",
                secret = password,
                states = states
            )
            if (element.meaningful || password) elements += element
        }
        return Snapshot("snap", packageName, elements, maxX, maxY)
    }

    fun diagnose(snapshot: Snapshot): Diagnosis {
        val blob = snapshot.elements.joinToString("\n") { it.name }.lowercase()
        if (snapshot.elements.any { it.secret }) return Diagnosis("needs_human", true, "login", "password field")
        if (captcha.any { it in blob }) return Diagnosis("needs_human", true, "captcha", "captcha text")
        if (payment.any { it in blob }) return Diagnosis("needs_human", true, "payment", "payment text")
        if (snapshot.elements.none { it.meaningful }) return Diagnosis("blank", false, cause = "no readable elements")
        return Diagnosis("normal", false)
    }

    fun diff(before: Snapshot, after: Snapshot): Diff {
        val a = before.elements.filter { it.meaningful }.toMutableList()
        val b = after.elements.filter { it.meaningful }.toMutableList()
        fun key(e: Element) = listOf(e.role, e.name, e.resourceId.orEmpty())
        fun pair(match: (Element, Element) -> Boolean): Int {
            var n = 0
            val it = a.iterator()
            while (it.hasNext()) {
                val x = it.next()
                val j = b.indexOfFirst { y -> match(x, y) }
                if (j >= 0) { b.removeAt(j); it.remove(); n++ }
            }
            return n
        }
        pair { x, y -> key(x) == key(y) && x.bounds == y.bounds && x.states == y.states }
        val toggled = pair { x, y -> key(x) == key(y) && x.bounds == y.bounds }
        val moved = pair { x, y -> key(x) == key(y) }
        val edited = pair { x, y ->
            x.editable && y.editable && x.role == y.role && x.resourceId == y.resourceId && distance(x, y) <= NEAR
        }
        return Diff(b.size, a.size, moved, edited, toggled, maxOf(before.elements.count { it.meaningful }, after.elements.count { it.meaningful }))
    }

    fun effect(before: Snapshot, after: Snapshot): String {
        if (before.packageName != null && after.packageName != null && before.packageName != after.packageName) return "place_changed"
        val d = diff(before, after)
        return when {
            d.major -> "done"
            d.none -> "no_effect"
            else -> "small_change"
        }
    }

    fun compat(sdk: Int, manufacturer: String?, brand: String?, product: String? = null): Compat {
        val family = family(manufacturer, brand, product)
        val restrictions = mutableListOf<String>()
        if (sdk < 31) restrictions += "Android 12 (API 31) is required to operate phone apps on a virtual display."
        if (sdk < 34) restrictions += "Android 14 (API 34) is recommended so the virtual display can keep its own focus."
        restrictions += "A targetSdk 28 application cannot create a public virtual display for other packages; the harness uses authorized ADB shell."
        return Compat(family, sdk >= 31, sdk >= 34, restrictions)
    }

    fun recover(effect: String, diagnosis: Diagnosis): String = when {
        diagnosis.needsHuman -> "takeover"
        diagnosis.state == "loading" -> "wait"
        diagnosis.state == "blank" -> "relaunch"
        effect == "no_effect" -> "retarget"
        else -> "reread"
    }

    fun family(manufacturer: String?, brand: String?, product: String? = null): String {
        val p = product?.trim().orEmpty()
        if (p.startsWith("sdk_gphone") || p.startsWith("sdk_phone")) return "Google"
        val names = mapOf(
            "Google" to setOf("google"),
            "Xiaomi" to setOf("xiaomi", "redmi", "poco"),
            "Oplus" to setOf("oppo", "oneplus", "realme"),
            "Vivo" to setOf("vivo", "iqoo"),
            "Honor" to setOf("honor"),
            "Huawei" to setOf("huawei"),
            "Samsung" to setOf("samsung")
        )
        for (name in listOf(manufacturer, brand)) {
            val n = name?.trim()?.lowercase().orEmpty()
            names.entries.firstOrNull { n in it.value }?.let { return it.key }
        }
        return "Generic"
    }

    private fun roleOf(className: String, editable: Boolean): String {
        val cls = className.substringAfterLast('.')
        return when {
            editable || cls.contains("EditText") -> "textbox"
            cls.contains("Button") -> "button"
            cls.contains("CheckBox") -> "checkbox"
            cls.contains("TextView") -> "text"
            else -> cls.lowercase()
        }
    }

    private fun distance(a: Element, b: Element): Int {
        val dx = a.centerX - b.centerX
        val dy = a.centerY - b.centerY
        return kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toInt()
    }
}
