from pathlib import Path
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / 'project'
if not APP.exists():
    APP = ROOT / 'apps/phone-android'


class LinuxAdbPathTest(unittest.TestCase):
    def test_shell_path_and_guidance(self):
        source = APP / 'src/com/nova/agent'
        self.assertIn('$prefix/$ANDROID_TOOLS_REL/bin', (source / 'NovaLinux.kt').read_text())
        self.assertIn('adb devices -l', (source / 'NovaContext.kt').read_text())

    def test_bundled_client(self):
        payload = APP / 'assets/linux-payload.zip'
        if not payload.exists():
            self.skipTest('Linux payload is supplied by the Nova build checkout')
        with zipfile.ZipFile(payload) as archive:
            entry = archive.getinfo('usr/opt/android/bin/adb')
            self.assertTrue((entry.external_attr >> 16) & 0o111)
            with archive.open(entry) as stream:
                self.assertEqual(stream.read(4), b'\x7fELF')


if __name__ == '__main__':
    unittest.main()
