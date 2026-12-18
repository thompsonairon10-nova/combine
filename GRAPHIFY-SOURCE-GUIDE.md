# Source graphs with Graphify

The checked-in `graphify-out/graph.json` contains the source graph. Open `graphify-out/graph.html` for navigation or read `graphify-out/GRAPH_REPORT.md` for the summary. Graphify's local cache and machine-specific state are excluded from Git.

## Refresh

Refresh the document catalog first with `python3 tools/build-document-index.py`; this rebuilds the document index, text bundle, and catalog assets from the current repository files. Then run `bash tools/update-code-graph.sh`. That script runs `graphify update . --force`, links skill/tool references, adds document relationships when the generated index exists, renders the skill graph, and checks expected terminal-step symbols. The refresh uses no API key and does not change MCP connections.

Use `graphify explain NovaTerminalBubble` or `graphify explain terminalStepRecord` from the relevant repository root to inspect a symbol. Use `graphify query "How does the terminal step reach the phone?"` to explore related nodes. Graphify's extracted relationships are a navigation aid and should be checked against the source.

## Coverage

The graph reflects the working tree at generation time. Graphify records the base commit separately, so its commit marker can precede the commit containing the refreshed graph. Code-only updates do not refresh semantic extraction of changed documentation or media. Some language constructs may be partially parsed. Review Graphify's warnings when refreshing.
