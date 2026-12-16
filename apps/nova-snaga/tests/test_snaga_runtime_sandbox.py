"""OS-boundary tests for Nova Snaga's dynamically generated Python runner."""
import json
import os
import socket
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from snaga.runtime import nova_snaga


@unittest.skipUnless(sys.platform == "darwin", "macOS sandbox-exec integration test")
class SnagaSandboxTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix="snaga-sandbox-test-")
        self.root = Path(self.tmp.name)
        self.home = self.root / "home"
        self.home.mkdir()
        self.tools = self.home / "tools"
        self.tools.mkdir()
        self.registry = self.root / "registry.json"
        self.registry.write_text(json.dumps({"version": 1, "tools": {}}))
        self.patches = [
            patch.object(nova_snaga, "TOOLS_DIR", self.tools),
            patch.object(nova_snaga, "REGISTRY_FILE", self.registry),
            patch.dict(os.environ, {"HOME": str(self.home)}),
        ]
        for p in self.patches:
            p.start()

    def tearDown(self):
        for p in reversed(self.patches):
            p.stop()
        self.tmp.cleanup()

    def create(self, name, source, capabilities=()):
        return nova_snaga.create_tool(name, "sandbox test", list(capabilities), source)

    def test_tool_runs_within_its_workspace(self):
        self.create("basic", "import json\nprint(json.dumps({'ok': True}))")
        self.assertEqual(nova_snaga.invoke("basic"), {"ok": True})

    def test_tool_cannot_read_neighboring_home_file_or_write_outside_workspace(self):
        sentinel = self.home / "owner-secret-test.txt"
        sentinel.write_text("synthetic sentinel")
        outside = self.home / "escape-attempt.txt"
        source = f'''import json
from pathlib import Path
home = Path.cwd().parents[1]
try:
    (home / {sentinel.name!r}).read_text()
    read_denied = False
except (OSError, PermissionError):
    read_denied = True
try:
    (home / {outside.name!r}).write_text("escape")
    write_denied = False
except (OSError, PermissionError):
    write_denied = True
print(json.dumps({{"read_denied": read_denied, "write_denied": write_denied}}))
'''
        self.create("escape", source)
        self.assertEqual(nova_snaga.invoke("escape"), {"read_denied": True, "write_denied": True})
        self.assertFalse(outside.exists())

    def test_network_is_denied_without_http_capability(self):
        listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        listener.bind(("127.0.0.1", 0))
        listener.listen(1)
        port = listener.getsockname()[1]
        source = f'''import json, socket
client = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
try:
    denied = client.connect_ex(("127.0.0.1", {port})) != 0
except OSError:
    denied = True
finally:
    client.close()
print(json.dumps({{"denied": denied}}))
'''
        self.create("no_network", source, capabilities=("http_get",))
        registry = nova_snaga.load_registry()
        registry["tools"]["no_network"]["capabilities"] = []
        nova_snaga.save_registry(registry)
        try:
            self.assertEqual(nova_snaga.invoke("no_network"), {"denied": True})
        finally:
            listener.close()

    def test_unsupported_platform_fails_closed(self):
        with patch.object(nova_snaga.sys, "platform", "unknown-os"):
            with self.assertRaisesRegex(nova_snaga.SnagaError, "OS sandbox unsupported"):
                nova_snaga._sandbox_command(self.tools, self.tools / "tool.py", "{}", set())

    def test_linux_workspace_is_read_only_without_file_write(self):
        with patch.object(nova_snaga.sys, "platform", "linux"), \
             patch.object(nova_snaga.shutil, "which", return_value="/usr/bin/bwrap"):
            command = nova_snaga._sandbox_command(self.tools / "tool", self.tools / "tool" / "tool.py", "{}", set())
            self.assertIn("--ro-bind", command)
            self.assertNotIn("--bind", command)
            writable = nova_snaga._sandbox_command(self.tools / "tool", self.tools / "tool" / "tool.py", "{}", {"file_write"})
            self.assertIn("--bind", writable)

    def test_subprocess_is_denied_without_shell_capability(self):
        source = '''import json, subprocess, sys
try:
    subprocess.run([sys.executable, "-c", "print('escaped')"], check=True)
    denied = False
except (OSError, PermissionError):
    denied = True
print(json.dumps({"denied": denied}))
'''
        self.create("no_child", source, capabilities=("shell_exec",))
        registry = nova_snaga.load_registry()
        registry["tools"]["no_child"]["capabilities"] = []
        nova_snaga.save_registry(registry)
        self.assertEqual(nova_snaga.invoke("no_child"), {"denied": True})

    def test_timeout_returns_a_runner_error_and_stops_tool(self):
        self.create("slow", "import time\ntime.sleep(5)\nprint('{}')")
        with self.assertRaisesRegex(nova_snaga.SnagaError, "timed out after 1 seconds"):
            nova_snaga.invoke("slow", timeout=1)

    def test_captured_output_is_bounded(self):
        self.create("large_output", "print('x' * 70000)")
        result = nova_snaga.invoke("large_output")
        self.assertEqual(result["raw"], "x" * nova_snaga.MAX_OUTPUT)


if __name__ == "__main__":
    unittest.main()
