"""Run from the repository with kotlinc, java, and Python 3. Uses a fake adb."""
import os
import subprocess
import tempfile
from pathlib import Path


phone = "127.0.0.1:5555"
tls = "127.0.0.1:39999"
mdns = "phone _adb-tls-connect._tcp " + tls
with tempfile.TemporaryDirectory() as folder:
    source = (Path(__file__).resolve().parents[1] / "src/com/nova/agent/NovaAdbUi.kt").read_text()
    selector = source.split("internal fun selectPhone", 1)[1].split('""".trimIndent()', 1)[0]
    routing = source[source.index("internal fun phoneShell"):source.index("// Only an explicit confirmation")]
    fixture = Path(folder, "Selector.kt")
    fixture.write_text('fun localIps() = "127.0.0.1"\ninternal fun selectPhone' + selector +
                       '""".trimIndent()\n' + routing + """
fun main() {
    for (raw in listOf("adb devices", "adb -s other shell id", "adb connect localhost", "adb shell id; echo hi", "adb shell id" + 10.toChar() + "adb shell id", "echo hi")) check(phoneShell(raw) == raw)
    java.io.File("action").writeText(phoneShell("adb shell input tap 10 20"))
    for (r in listOf(true,false)) """ +
                       'java.io.File("select-$r").writeText(selectPhone(r,true)+"\\necho \\"\\$target\\"") }')
    subprocess.run(["kotlinc", "Selector.kt", "-include-runtime", "-d", "selector.jar"], cwd=folder, check=True)
    subprocess.run(["java", "-jar", "selector.jar"], cwd=folder, check=True)
    retry, poll = Path(folder, "select-true"), Path(folder, "select-false")
    log = Path(folder, "log")
    adb = Path(folder, "adb")
    adb.write_text("""#!/bin/sh
echo "$*" >> "$LOG"
case "$1" in
 devices) printf 'List of devices attached\\n%s\\n' "$ROWS";;
 mdns) echo "$MDNS";;
 connect) [ "$2" != "$FAIL" ];;
 -s) if [ "$3" = shell ]; then exit 17; fi
     [ "$2" = "$GOOD" ] && echo device || exit 1;;
 *) exit 1;;
esac
""")
    adb.chmod(0o700)

    def check(rows, good, expected, script=retry, records="", passive=False, fail=""):
        log.write_text("")
        env = dict(os.environ, PATH=folder + os.pathsep + os.environ["PATH"],
                   LOG=str(log), GOOD=good, FAIL=fail, ROWS=rows, MDNS=records)
        result = subprocess.run(["sh", script], env=env, capture_output=True, text=True, timeout=15)
        assert result.stdout.strip() == expected, (result, log.read_text())
        assert (result.returncode == 0) == bool(expected)
        commands = log.read_text().splitlines()
        allowed = {"devices", "mdns services"}
        for addr in (phone, tls):
            allowed.update(("connect " + addr, "-s " + addr + " get-state"))
        assert commands and set(commands) <= allowed, commands
        if passive:
            assert not any(c.startswith("connect ") for c in commands)

    check(phone+" device\n"+tls+" device\nemulator-5554 device", phone, phone, passive=True)
    check("emulator-5554 device\n192.0.2.1:5555 device", phone, phone)
    check("", phone, phone, records=mdns)
    check("", tls, tls, records=mdns)
    check(tls+" device", tls, tls, poll, passive=True)
    check("", phone, "", poll, passive=True)
    check(phone+" unauthorized", phone, "", passive=True)
    check(tls+" device\n127.0.0.1:40000 device", tls, "NOVA_MULTIPLE", passive=True)
    check("", "", "")
    check(phone+" device", tls, tls, records=mdns)
    check(phone+" device", tls, "", poll, records=mdns, passive=True)
    check("", tls, tls, records=mdns, fail=phone)
    check("", "", "", records=mdns, fail=tls)
    check(phone+" device", "", "", records=mdns)
    check(phone+" device\n"+tls+" unauthorized", tls, "", records=mdns, passive=True)
    for good, code in ((phone, 17), (tls, 17), ("", 1)):
        log.write_text("")
        env = dict(os.environ, PATH=folder + os.pathsep + os.environ["PATH"],
                   LOG=str(log), GOOD=good, FAIL="", ROWS="", MDNS=mdns)
        result = subprocess.run(["sh", Path(folder, "action")], env=env, timeout=15)
        actions = [line for line in log.read_text().splitlines() if " shell " in line]
        assert result.returncode == code
        assert actions == ([f"-s {good} shell input tap 10 20"] if good else [])
    print("15 selection, 6 pass-through and 3 dispatch cases passed")
