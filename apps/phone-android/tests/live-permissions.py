"""Run with Python 3, kotlinc and java. No phone or credentials required."""
from pathlib import Path
import subprocess
import tempfile

src = Path(__file__).resolve().parents[1] / "src/com/nova/agent"
settings = (src / "NovaSettings.kt").read_text()
hands = (src / "NovaPhoneHands.kt").read_text()
doors = (src / "NovaChatDoors.kt").read_text()
page = settings.split("fun permissionsPage(", 1)[1].split("// HER ROOTED PERMISSION", 1)[0]
assert '"How she works on your phone"' in page
assert '"Show her work live"' in page
mode = (src / "NovaSettingMode.kt").read_text()
tools = (src / "NovaPhoneTools.kt").read_text()
assert "NovaSettingMode.savedLive()" in page and "NovaSettingMode.setSavedLive(on)" in page
assert '"phoneSettingsLive"' in mode and 'NovaPhoneHands.setSavedLive' not in mode
assert 'NovaSelfDrive' not in mode
toggle = doors.split("val togAsk =", 1)[1].split("val toggleNote =", 1)[0]
assert toggle.index('gateAsk("automation"') < toggle.index("NovaSettingMode.change(b, key, on, t)")
assert 'val live = false' not in toggle
tool = tools.split("private fun phoneSettingsSet(", 1)[1].split("// ===", 1)[0]
assert tool.index('gateRefusal("automation"') < tool.index("NovaSettingMode.change(b, kind, on, words)")
assert 'NovaPhoneHands.resolveManner(savedLive(), words)' in mode
resolver = hands[hands.index("private val QUIET_PHRASES"):hands.index("/** Whether the owner's own words")]
grammar = doors[doors.index("internal object NovaToggleDoorGrammar"):doors.index("// ---------- the router ----------", doors.index("internal object NovaToggleDoorGrammar"))]
with tempfile.TemporaryDirectory() as folder:
    code = Path(folder, "Check.kt")
    code.write_text("enum class Manner { QUIET, LIVE }\n" + resolver + grammar + """
fun main() {
    val request = "turn off Bluetooth"
    check(NovaToggleDoorGrammar.parse(request)?.kind == "bluetooth")
    check(NovaToggleDoorGrammar.parse("show me, turn Bluetooth on")?.on == true)
    check(NovaToggleDoorGrammar.parse("turn off wifi quietly")?.on == false)
    check(NovaToggleDoorGrammar.parse("turn off wifi, just do it")?.on == false)
    check(resolveManner(true, request) == Manner.LIVE)
    check(resolveManner(false, request) == Manner.QUIET)
    check(resolveManner(false, "show me") == Manner.LIVE)
    check(resolveManner(true, "quietly") == Manner.QUIET)
    check(resolveManner(true, "don't show me") == Manner.QUIET)
    check(NovaToggleDoorGrammar.parse("show me how to turn off Bluetooth") == null)
}
""")
    subprocess.run(["kotlinc", "Check.kt", "-include-runtime", "-d", "check.jar"], cwd=folder, check=True)
    subprocess.run(["java", "-jar", "check.jar"], cwd=folder, check=True)
print("Permissions switch and phone toggle checks passed")
