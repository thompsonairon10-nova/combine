#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
python3 tools/build-document-index.py
bash tools/update-code-graph.sh
