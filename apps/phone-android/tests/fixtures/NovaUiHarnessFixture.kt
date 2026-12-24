package com.nova.agent

/**
 * Host fixture for NovaUiHarness. No device, no network, no APK.
 */
object NovaUiHarnessFixture {
    private var failures = 0

    private fun check(name: String, cond: Boolean) {
        if (cond) println("PASS $name") else {
            failures++
            println("FAIL $name")
        }
    }

    private val xml = """
        <?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
        <hierarchy rotation="0">
          <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.android.settings" content-desc="" checkable="false" checked="false" clickable="false" enabled="true" focused="false" focusable="false" scrollable="false" long-clickable="false" password="false" selected="false" bounds="[0,0][1080,1920]">
            <node index="0" text="Network" resource-id="com.android.settings:id/title" class="android.widget.TextView" package="com.android.settings" content-desc="" checkable="false" checked="false" clickable="true" enabled="true" focused="false" focusable="true" scrollable="false" long-clickable="false" password="false" selected="false" bounds="[40,200][1040,280]" />
            <node index="1" text="Display" resource-id="com.android.settings:id/display" class="android.widget.TextView" package="com.android.settings" content-desc="" checkable="false" checked="false" clickable="true" enabled="true" focused="false" focusable="true" scrollable="false" long-clickable="false" password="false" selected="false" bounds="[40,300][1040,380]" />
          </node>
        </hierarchy>
    """.trimIndent()

    @JvmStatic
    fun main(args: Array<String>) {
        val snap = NovaUiHarness.parseDump(xml, 1080, 1920)
        check("parses settings package", snap.packageName == "com.android.settings")
        check("finds Display target", snap.elements.any { it.name == "Display" && it.clickable })
        check("normal screen", NovaUiHarness.diagnose(snap).state == "normal")
        val changed = NovaUiHarness.parseDump(xml.replace("Display", "Sound").replace("Network", "Internet"), 1080, 1920)
        check("major change is done", NovaUiHarness.effect(snap, changed) == "done")
        check("same screen is no_effect", NovaUiHarness.effect(snap, snap) == "no_effect")
        val flags = NovaUiHarness.displayFlags(34, true, false)
        check("trusted display keeps own focus", flags and (1 shl 14) != 0)
        check("untrusted display drops trusted bit", NovaUiHarness.displayFlags(34, false, false) and (1 shl 10) == 0)
        val compat = NovaUiHarness.compat(34, "samsung", "samsung", "a16")
        check("samsung family", compat.family == "Samsung")
        check("api 34 can own focus", compat.canOwnFocus)
        check("recovery retargets no_effect", NovaUiHarness.recover("no_effect", NovaUiHarness.diagnose(snap)) == "retarget")
        if (failures > 0) {
            println("NovaUiHarnessFixture: $failures FAILURES")
            kotlin.system.exitProcess(1)
        }
        println("NovaUiHarnessFixture: 10/10 PASS")
    }
}
