"""Source contract checks for the Android terminal lifecycle.

These checks catch missing wiring during local builds. Device tests are still
needed for rendering and network behavior.
"""
import unittest
from pathlib import Path

SOURCE = (Path(__file__).resolve().parents[1] /
          "src/com/nova/agent/NovaMainActivity.kt").read_text()


def section(start, end):
    return SOURCE.split(start, 1)[1].split(end, 1)[0]


class TerminalHistoryContract(unittest.TestCase):
    def test_switch_saves_restores_and_restarts(self):
        body = section("private fun switchPcTermSession(", "/** Professional rendering")
        steps = ["pcTermStashCurrent()", "pcTermPolling = false", "pcTermGen++",
                 "pcTermSessionId = id", "pcTermRestore(id)", "startPcTermPoll()"]
        positions = [body.index(step) for step in steps]
        self.assertEqual(positions, sorted(positions))

    def test_cursor_is_applied_on_ui_thread_after_lines(self):
        body = section("private fun startPcTermPoll()", "/** Toggle the slide-up")
        ui = body.split("runOnUiThread", 1)[1].split("finally", 1)[0]
        self.assertIn("myGen == pcTermGen", ui)
        self.assertIn("sess == pcTermSessionId", ui)
        self.assertLess(ui.index("appendPcTermLines(collected)"), ui.index("pcTermSince = total"))
        self.assertIn("applied.await", body)
        self.assertIn('total >= 0 && lines != null', body)

    def test_cold_start_and_server_clear(self):
        body = section("private fun startPcTermPoll()", "/** Toggle the slide-up")
        self.assertIn("if (since == 0) maxOf(0, lines.length() - 80)", body)
        self.assertIn("if (total < since)", body)
        self.assertIn("pcTermSince = 0", body)

    def test_close_invalidates_poll(self):
        body = section("private fun togglePcTermPanel()", "startPcTermPoll()")
        self.assertIn("pcTermPolling = false", body)
        self.assertIn("pcTermGen++", body)
        self.assertIn("pcTermStashCurrent()", body)

    def test_phone_message_echo_is_suppressed_by_session(self):
        self.assertIn("pcTermLocalEchoes.remember(session, line", SOURCE)
        self.assertIn("pcTermLocalEchoes.shouldSuppress(", SOURCE)
        self.assertIn("pcTermSessionId, body", SOURCE)
        self.assertIn("clearPcTermEchoState(pcTermSessionId)", SOURCE)
        helper = section("private fun clearPcTermEchoState(", "private fun pcTermIsConversation()")
        self.assertIn("pcTermLocalEchoes.clear(session)", helper)
        self.assertIn("pcTermAssistantEchoes.clear(session)", helper)
        self.assertIn("pcTermLastFrame.remove(session)", helper)

    def test_assistant_plain_text_echo_is_hidden_after_chat_frame(self):
        self.assertIn("pcTermAssistantEchoes.remember(pcTermSessionId, body", SOURCE)
        self.assertIn("pcTermAssistantEchoes.shouldSuppress(", SOURCE)

    def test_model_picker_always_targets_mac_powers_session(self):
        body = section("private fun showPcTermModels()", "private fun showPcTermCommands()")
        self.assertIn('NovaPcTerminal.termSend(this, routed, "powers")', body)
        self.assertNotIn("[ctrl] model", body)


if __name__ == "__main__":
    unittest.main()
