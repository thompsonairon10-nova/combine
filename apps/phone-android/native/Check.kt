package com.nova.agent

fun main(args: Array<String>) {
    val generic = "error:shell command failed"
    val expected = if (args.single() == "native") "error:permission" else generic
    val longLog = "Shell command failed\n" + "x".repeat(4 * 1024 * 1024) + "\ncp: 'out.apk': Permission denied"
    check(NovaRustRecovery.failure(longLog) == expected)
    check(NovaRustRecovery.failure("Shell command failed\nPermission denied") == expected)
    check(NovaRustRecovery.failure("Shell command failed\nunknown") == generic)
    check(NovaRustRecovery.nextCheck(generic).isEmpty())
    for ((line, checkName) in listOf(
        "cp: 'file': Permission denied" to "authorized file reader",
        "cat: 'file': No such file or directory" to "dependency manifest",
        "echo permission denied\nerror[E03]" to "compiler location",
        "ENOSPC" to "free space",
        "not ok 2" to "failing assertion"
    )) {
        val kind = NovaRustRecovery.failure("Shell command failed\n" + line)
        if (args.single() == "native") check(checkName in NovaRustRecovery.nextCheck(kind))
        else check(kind == generic)
    }
}
