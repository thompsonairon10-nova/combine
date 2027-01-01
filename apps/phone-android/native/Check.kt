package com.nova.agent

fun main(args: Array<String>) {
    val generic = "error:shell command failed"
    val expected = if (args.single() == "native") "error:permission" else generic
    check(NovaRustRecovery.failure("Shell command failed\nPermission denied") == expected)
    check(NovaRustRecovery.failure("Shell command failed\nunknown") == generic)
}
