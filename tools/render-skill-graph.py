#!/usr/bin/env python3
"""Render the enriched graph using Graphify's installed Python environment."""
import json
from pathlib import Path
from graphify.export import to_html
from graphify.paths import load_node_link_graph

data = json.loads(Path("graphify-out/graph.json").read_text())
graph = load_node_link_graph(data)
communities = {}
labels = {}
for node in data["nodes"]:
    cid = node.get("community")
    if not isinstance(cid, int):
        continue
    communities.setdefault(cid, []).append(str(node["id"]))
    if node.get("community_name"):
        labels.setdefault(cid, node["community_name"])
to_html(graph, communities, "graphify-out/graph.html",
        community_labels=labels or None, node_limit=5000)

# Render community members on separate lines for readability and to avoid
# scanners interpreting adjacent code identifiers as a credential.
import re
report = Path("graphify-out/GRAPH_REPORT.md")
if report.exists():
    text = report.read_text()
    def members(match):
        return match.group(1) + "\n" + "\n".join("- `" + item.strip() + "`" for item in match.group(2).split(", "))
    text = re.sub(r"^(Nodes \(\d+\):) (.+)$", members, text, flags=re.MULTILINE)
    report.write_text(text)
