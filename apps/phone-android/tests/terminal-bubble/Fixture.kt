package com.nova.agent

// Host-only dependencies for the pure timing seam.
object NovaTheme {
    fun stepText() = 0
    fun stepIcon() = 0
}
object NovaSteps {
    fun cleanStepText(s: String) = s
    fun containsIdentity(s: String) = false
    fun scrubStepTitle(s: String) = s
    fun doingWordFor(type: String, icon: String) = ""
}

fun main() {
    var s = NovaTerminalBubble.begin(NovaTerminalBubble.State())
    s = NovaTerminalBubble.advance(s, 1000)
    check(s.shown == "Thinking")
    s = NovaTerminalBubble.advance(NovaTerminalBubble.step(s, "Reading file"), 1100)
    check(s.shown == "Reading file") // a specific step replaces the feeder immediately
    s = NovaTerminalBubble.advance(s, 1200)
    check(s.shown == "Reading file") // a gap keeps the standing line
    s = NovaTerminalBubble.advance(NovaTerminalBubble.step(s, "Running command"), 1300)
    check(s.shown == "Reading file")
    check(NovaTerminalBubble.waitMs(s, 1300) == 2800L)
    s = NovaTerminalBubble.advance(s, 4099)
    check(s.shown == "Reading file")
    s = NovaTerminalBubble.advance(s, 4100)
    check(s.shown == "Running command")
    s = NovaTerminalBubble.advance(NovaTerminalBubble.finish(), 4200)
    check(s.shown.isEmpty() && !s.open)
    check(NovaTerminalBubble.waitMs(s, 4200) == null)
    println("Terminal bubble timing fixture passed")
}
