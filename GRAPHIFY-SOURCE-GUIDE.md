# Source graphs with Graphify

The checked-in `graphify-out/graph.json` contains the source graph. Open `graphify-out/graph.html` for navigation or read `graphify-out/GRAPH_REPORT.md` for the summary. Graphify's local cache and machine-specific state are excluded from Git.

## Refresh

Install Graphify locally, then run `bash tools/update-code-graph.sh` from the repository root. The script runs Graphify's code-only update and verifies the expected terminal-step symbols. It uses no API key and does not change MCP connections.

Use `graphify explain NovaTerminalBubble` or `graphify explain terminalStepRecord` from the relevant repository root to inspect a symbol. Use `graphify query "How does the terminal step reach the phone?"` to explore related nodes. Graphify's extracted relationships are a navigation aid and should be checked against the source.

## Coverage

The graph reflects the working tree at generation time. Graphify records the base commit separately, so its commit marker can precede the commit containing the refreshed graph. Code-only updates do not refresh semantic extraction of changed documentation or media. Some language constructs may be partially parsed. Review Graphify's warnings when refreshing.
