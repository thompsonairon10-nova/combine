from pathlib import Path
import unittest

HERE = Path(__file__).resolve().parent
_SRC_CANDIDATES = [
    HERE.parent / 'project/src/com/nova/agent',          # nova repo: tests/ next to project/
    HERE.parent / 'src/com/nova/agent',                  # combine: apps/phone-android/tests/ next to src/
    HERE.parent / 'apps/phone-android/src/com/nova/agent',
]
SRC = next((p for p in _SRC_CANDIDATES if p.exists()), _SRC_CANDIDATES[0])


class PhoneHandsShutdownContract(unittest.TestCase):
    """Phone-hands shutdown/STOP contract for the ADB-hands road.

    NovaAccessibilityService was removed (ef9a745) and phone screen control
    now rides NovaPhoneHands.AdbHands over NovaAdbUi. The contract it must
    still satisfy: the "generation" is the LIVE ADB connection, the
    interrupt halt follows disconnection, and a drive can never resume or
    land a touch after a disconnect or after the owner's STOP.
    """

    def setUp(self):
        self.hands = (SRC / 'NovaPhoneHands.kt').read_text()
        self.adb = (SRC / 'NovaAdbUi.kt').read_text()

    def test_service_lifetime_is_checked(self):
        # no hands object is handed out while ADB is disconnected
        self.assertIn('if (NovaAdbUi.connected(ctx)) AdbHands(ctx) else null', self.hands)
        # generation is valid only while the live ADB connection stands
        self.assertIn('fun getServiceGeneration(): Long = 1L', self.hands)
        self.assertIn('fun isCurrentGeneration(generation: Long): Boolean = generation == 1L && NovaAdbUi.connected(ctx)', self.hands)
        # the interrupt halt follows disconnection
        self.assertIn('fun consumeInterruptHalt(): Boolean = !NovaAdbUi.connected(ctx)', self.hands)
        # ADB invariants preserved (never pair / change adbd settings while driving)
        self.assertIn('Never pair, change adbd settings or replay an action.', self.adb)

    def test_drive_cannot_resume_after_service_restart(self):
        # the drive loop's proceed predicate stops on disconnect or STOP
        self.assertIn('!s.isCurrentGeneration(generation) || driveStopped(stopRequested)', self.hands)
        # every touch boundary re-checks STOP and the live connection before touching
        self.assertIn('if (driveStopped(stopRequested) || !s.isCurrentGeneration(generation)) {', self.hands)
        self.assertIn('"Not done: phone control stopped before the touch."', self.hands)
        # loop boundaries check STOP + interrupt halt (before screen read, before touch, after touch)
        self.assertGreaterEqual(self.hands.count('if (driveStopped(stopRequested) || s.consumeInterruptHalt()) {'), 2)
        # STOP hook is pure and never throws
        self.assertIn('fun driveStopped(stopRequested: (() -> Boolean)?): Boolean =', self.hands)


if __name__ == '__main__':
    unittest.main()
