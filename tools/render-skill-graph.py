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
