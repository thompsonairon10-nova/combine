package com.nova.agent

/**
 * Phone-side record of the UI harness virtual-display contract.
 *
 * Creating a public virtual display that hosts other packages requires
 * authorized ADB shell uid 2000. This source does not start a daemon,
 * does not pair, and does not change NovaLink or Show Work Live.
 * The computer-side harness owns the task-scoped display helper.
 *
 * Apache License 2.0 portions adapted from Mika ShellService.displayFlags
 * (Copyright 2026 wangzan101).
 */
object NovaUiDisplay {
    const val HELPER_CLASS = "com.nova.ui.NovaUiDisplayMain"
    const val INSPECT_CLASS = "com.nova.ui.NovaUiInspectMain"
    const val SHELL_UID = 2000

    data class Plan(
        val width: Int,
        val height: Int,
        val density: Int,
        val sdk: Int,
        val flags: Int,
        val taskScoped: Boolean = true,
        val daemon: Boolean = false
    )

    fun plan(width: Int, height: Int, density: Int, sdk: Int, trusted: Boolean = true): Plan =
        Plan(width, height, density, sdk, NovaUiHarness.displayFlags(sdk, trusted, false))

    fun launchCommand(packageName: String, displayId: Int): String =
        "am start --display $displayId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $packageName"

    fun inputTap(x: Int, y: Int, displayId: Int): String =
        if (displayId == 0) "input tap $x $y" else "input -d $displayId tap $x $y"

    fun previewCommand(displayId: Int): String =
        if (displayId == 0) "screencap -p" else "screencap -d $displayId -p"
}
