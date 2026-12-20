"""Run with Python 3, kotlinc and java. No provider credentials or network needed."""
from pathlib import Path
import subprocess
import tempfile

src = Path(__file__).resolve().parents[1] / "src/com/nova/agent"
main = (src / "NovaMainActivity.kt").read_text()
settings = (src / "NovaSettingsPicker.kt").read_text()
chat = main.split('if (modelDropProvider == "google") {', 1)[1].split('} else if (modelDropProvider == "opencode")', 1)[0]
page = settings.split('private fun directProviderPage(', 1)[1].split('private fun providerPage(', 1)[0]
assert 'if (keyReady)' not in chat and 'row.setOnClickListener' in chat
assert 'NovaSettingsPicker.selectGoogleModel(activeId, entry.id)' in chat
assert 'selectGoogleModel(activeId, entry.id)' in page
assert 'enabled = enabled' in page
for block in (chat, page):
    assert 'it.category == "chat_text" && it.status != "shutdown"' in block
    assert 'googleKeyStatus()' in block
helper = settings[settings.index('internal fun googleKeyStatus'):settings.index('private fun directProviderPage')]
fixture = """
object NovaVault {
    var present = false
    var usable = false
    fun plainKey(slot: String) = if(present) "fixture" else ""
    fun keyUsable(slot: String) = usable
}
object NovaChat {
    val overrides = mutableSetOf("current", "other")
    fun chatProviderOpenCode(id: String) = id in overrides
    fun setChatProvider(id: String, on: Boolean) { check(!on); overrides.remove(id) }
}
object NovaBrains {
    var saved = ""
    fun setPick(provider: String, model: String) {
        check(provider == "google" && "current" !in NovaChat.overrides)
        saved = model
    }
}
""" + helper + """
fun main() {
    check(googleKeyStatus().contains("missing", true))
    check(directRowEnabled("google", false, false))
    check(!directRowEnabled("opencode", false, false))
    check(!directRowEnabled("opencode", true, true))
    check(directRowEnabled("opencode", true, false))
    selectGoogleModel("current", "gemini-fixture")
    check(NovaBrains.saved == "gemini-fixture" && NovaChat.overrides == setOf("other"))
    NovaVault.present = true
    check(googleKeyStatus().contains("recently failed"))
    selectGoogleModel("current", "gemini-second")
    check(NovaBrains.saved == "gemini-second")
    NovaVault.usable = true
    check(googleKeyStatus().contains("present"))
}
"""
with tempfile.TemporaryDirectory() as tmp:
    Path(tmp, "Check.kt").write_text(fixture)
    subprocess.run(["kotlinc", "-nowarn", "Check.kt", "-include-runtime", "-d", "test.jar"], cwd=tmp, check=True)
    subprocess.run(["java", "-jar", "test.jar"], cwd=tmp, check=True)
print("Gemini picker and OpenCode isolation checks passed")
