package com.nova.agent

fun main() {
    val echoes = NovaTerminalEchoSuppressor(windowMs = 30, maxEntriesPerSession = 2)
    echoes.remember("powers", "  hello  ", 100)
    check(echoes.shouldSuppress("powers", "hello", 101))
    check(echoes.shouldSuppress("powers", "hello", 102))
    check(!echoes.shouldSuppress("shell", "hello", 102))
    check(!echoes.shouldSuppress("powers", "hello", 130))
    echoes.remember("powers", "first", 200)
    echoes.remember("powers", "second", 201)
    echoes.remember("powers", "third", 202)
    check(!echoes.shouldSuppress("powers", "first", 203))
    check(echoes.shouldSuppress("powers", "third", 203))
    echoes.clear("powers")
    check(!echoes.shouldSuppress("powers", "third", 204))
    println("Terminal echo suppression fixture passed")
}
