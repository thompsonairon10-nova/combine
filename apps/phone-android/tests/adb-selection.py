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
    fixture = Path(folder, "Selector.kt")
    fixture.write_text('fun localIps() = "127.0.0.1"\ninternal fun selectPhone' + selector +
                       '""".trimIndent()\nfun main() { for (r in listOf(true,false)) ' +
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
 connect) exit 0;;
 -s) [ "$2" = "$GOOD" ] && echo device || exit 1;;
 *) exit 1;;
esac
""")
    adb.chmod(0o700)

    def check(rows, good, expected, script=retry, records="", passive=False):
        log.write_text("")
        env = dict(os.environ, PATH=folder + os.pathsep + os.environ["PATH"],
                   LOG=str(log), GOOD=good, ROWS=rows, MDNS=records)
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
    print("9 ADB selection cases passed")
