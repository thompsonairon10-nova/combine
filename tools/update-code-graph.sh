#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if command -v graphify >/dev/null 2>&1; then
  graphify update . --force
elif [ -x "$HOME/.local/bin/graphify" ]; then
  "$HOME/.local/bin/graphify" update . --force
else
  echo "Install Graphify before refreshing the source graph." >&2
  exit 1
fi
python3 tools/link-skill-tools.py
if [ -f generated/document-index.json ]; then
  python3 tools/graph-documents.py
fi
graphify_bin="$(command -v graphify || printf '%s' "$HOME/.local/bin/graphify")"
graphify_python="$(head -n 1 "$graphify_bin")"
graphify_python="${graphify_python#\#!}"
if [ -x "$graphify_python" ]; then
  "$graphify_python" tools/render-skill-graph.py
else
  echo "Graph JSON updated. Render HTML with Graphify's Python environment." >&2
fi
python3 - <<'PYGRAPH'
import json
from pathlib import Path
graph = json.loads(Path("graphify-out/graph.json").read_text())
nodes = graph["nodes"]
print(f"Graph contains {len(nodes)} nodes and {len(graph['links'])} edges.")
expected = []
if Path("project/src/com/nova/agent/NovaTerminalBubble.kt").exists() or Path("apps/phone-android/src/com/nova/agent/NovaTerminalBubble.kt").exists():
    expected.append("NovaTerminalBubble")
if Path("nova-terminal-step.mjs").exists() or Path("apps/powers-pc/cli/nova-terminal-step.mjs").exists():
    expected.extend(["terminalStepRecord", "terminalStepResult"])
for symbol in expected:
    if not any(symbol in str(n.get("label", "")) for n in nodes):
        raise SystemExit(f"Missing expected symbol: {symbol}")
    print(f"Found {symbol}")
PYGRAPH
