"""Source contract checks for the "Show her work live" toggle.

Mirror of nova/tests/test_show_work_live_toggle_contract.py for the
combine phone copy (canonical source stays in the nova repo).

The toggle (NovaPhoneHands.LIVE_KEY, store key "showWorkLive")
governs the LIVE work displays only: with it ON the steps rail
stands in the chat while she works and the up-top zone stands
down; with it OFF no rail stands and the up-top doing-line is the
one home. Restored in vc341 from the vc332 wiring (under-composer
toggle row + tick sync + gates). Device checks still cover
rendering.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MAIN = (ROOT / "src/com/nova/agent/NovaMainActivity.kt").read_text()
HANDS = (ROOT / "src/com/nova/agent/NovaPhoneHands.kt").read_text()


def section(start, end):
    return MAIN.split(start, 1)[1].split(end, 1)[0]


class ShowWorkLiveToggleContract(unittest.TestCase):
    def test_live_rail_version_is_gated_on_the_toggle_and_passed_through(self):
        body = section("private fun chatModelInput(", "/** A local, extractive digest")
        self.assertIn("NovaPhoneHands.savedLive()", body)
        self.assertIn("stepsVersion = stepsVersion", body)
        self.assertNotIn("stepsVersion = 0L", body)

    def test_working_line_is_gated_on_the_toggle(self):
        body = section("private fun chatModelInput(", "/** A local, extractive digest")
        self.assertIn("turnLive = turnLive && NovaPhoneHands.savedLive()", body)

    def test_up_top_zone_stands_down_while_toggle_on(self):
        i = MAIN.index("val show = NovaUnderLogo.shouldShow(")
        window = MAIN[i:i + 400]
        self.assertIn("!NovaPhoneHands.savedLive()", window)

    def test_under_composer_toggle_row_restored_from_vc332(self):
        self.assertIn("private var workLiveRow", MAIN)
        self.assertIn("private var workLiveShown", MAIN)
        self.assertIn("workLiveShown != NovaPhoneHands.savedLive()", MAIN)
        i = MAIN.index("private fun refreshWorkLiveRow()")
        body = MAIN[i:i + 700]
        self.assertIn('"Show her work live"', body)
        self.assertIn("NovaPhoneHands.setSavedLive(newOn)", body)

    def test_toggle_defaults_on_when_never_chosen(self):
        self.assertIn("optBoolean(LIVE_KEY, true)", HANDS)


if __name__ == "__main__":
    unittest.main()
