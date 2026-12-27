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
    check(phoneShell("echo hi") == "echo hi")
    for (raw in listOf("adb devices", "adb -s other shell id", "adb connect localhost", "adb shell id; echo hi", "adb shell id" + 10.toChar() + "adb shell id")) {
        val bound = phoneShell(raw)
        check(bound != raw && bound.contains("ANDROID_SERIAL") && bound.contains(raw))
    }
    java.io.File("bound").writeText(phoneShell("adb shell id && echo BOUND"))
    java.io.File("action").writeText(phoneShell("adb shell input tap 10 20"))
    for (r in listOf(true,false)) """ +
                       'java.io.File("select-$r").writeText(selectPhone(r,true)+"\\necho \\"\\$target\\"") }')
    subprocess.run(["kotlinc", "Selector.kt", "-include-runtime", "-d", "selector.jar"], cwd=folder, check=True)
    subprocess.run(["java", "-jar", "selector.jar"], cwd=folder, check=True)
    retry, poll = Path(folder, "select-true"), Path(folder, "select-false")
    log = Path(folder, "log")
    adb = Path(folder, "adb")
    adb.write_text("""#!/bin/sh
echo "SERIAL=${ANDROID_SERIAL:-} $*" >> "$LOG"
case "$1" in
 devices) printf 'List of devices attached\\n%s\\n' "$ROWS";;
 mdns) echo "$MDNS";;
 connect) [ "$2" != "$FAIL" ];;
 -s) if [ "$3" = shell ]; then exit 17; fi
     [ "$2" = "$GOOD" ] && echo device || exit 1;;
 shell) [ "${ANDROID_SERIAL:-}" = "$GOOD" ] || exit 1; echo id; exit 0;;
 *) exit 1;;
esac
""")
    adb.chmod(0o700)
    timeout = Path(folder, "timeout")
    timeout.write_text("#!/bin/sh\nshift\nexec \"$@\"\n")
    timeout.chmod(0o700)

    def check(rows, good, expected, script=retry, records="", passive=False, fail=""):
        log.write_text("")
        env = dict(os.environ, PATH=folder + os.pathsep + os.environ["PATH"],
                   LOG=str(log), GOOD=good, FAIL=fail, ROWS=rows, MDNS=records)
        result = subprocess.run(["sh", script], env=env, capture_output=True, text=True, timeout=15)
        assert result.stdout.strip() == expected, (result, log.read_text())
        assert (result.returncode == 0) == bool(expected)
        commands = log.read_text().splitlines()
        allowed = {"SERIAL= devices", "SERIAL= mdns services"}
        for addr in (phone, tls):
            allowed.update(("SERIAL= connect " + addr, "SERIAL= -s " + addr + " get-state"))
        assert commands and set(commands) <= allowed, commands
        if passive:
            assert not any(" connect " in c for c in commands)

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
        assert actions == ([f"SERIAL= -s {good} shell input tap 10 20"] if good else [])
    for good, code in ((phone, 0), ("", 1)):
        log.write_text("")
        rows = (phone + " device\nemulator-5554 device") if good else ""
        env = dict(os.environ, PATH=folder + os.pathsep + os.environ["PATH"],
                   LOG=str(log), GOOD=phone, FAIL="" if good else phone, ROWS=rows, MDNS="")
        result = subprocess.run(["sh", Path(folder, "bound")], env=env, capture_output=True, text=True, timeout=15)
        commands = log.read_text().splitlines()
        assert result.returncode == code, (result, commands)
        if good:
            assert "BOUND" in result.stdout
            assert any(line == f"SERIAL={phone} shell id" for line in commands), commands
        else:
            assert "BOUND" not in result.stdout
    print("15 selection, 5 bound routes, 3 dispatch and 2 serial cases passed")
