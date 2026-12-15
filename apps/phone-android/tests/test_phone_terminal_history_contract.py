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


if __name__ == "__main__":
    unittest.main()
