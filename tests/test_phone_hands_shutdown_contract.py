from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'project/src/com/nova/agent'
if not SRC.exists():
    SRC = ROOT / 'apps/phone-android/src/com/nova/agent'


class PhoneHandsShutdownContract(unittest.TestCase):
    def test_service_lifetime_is_checked(self):
        service = (SRC / 'NovaAccessibilityService.java').read_text()
        self.assertIn('public boolean onUnbind(', service)
        self.assertIn('stopServiceHands();', service)
        self.assertIn('serviceGeneration.incrementAndGet();', service)
        self.assertIn('if (!serviceActive || instance != this || interruptHalt) return true;', service)
        self.assertIn('if (!serviceActive || instance != this) return true;', service)

    def test_drive_cannot_resume_after_service_restart(self):
        hands = (SRC / 'NovaPhoneHands.kt').read_text()
        self.assertIn('!s.isCurrentGeneration(generation) || driveStopped(stopRequested)', hands)
        self.assertIn('phone control stopped before the touch', hands)


if __name__ == '__main__':
    unittest.main()
