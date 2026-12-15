#!/usr/bin/env python3
"""Attach evidence-based document references to Graphify's source graph."""
import json
import posixpath
import re
from pathlib import Path
from urllib.parse import unquote, urlsplit

root = Path.cwd()
graph_path = root / "graphify-out/graph.json"
graph = json.loads(graph_path.read_text())
origin = "document-reference-index"
graph["nodes"] = [n for n in graph["nodes"] if n.get("_origin") != origin]
graph["links"] = [e for e in graph["links"] if e.get("_origin") != origin]
nodes, links = graph["nodes"], graph["links"]
docs = {d["path"]: d for d in json.loads((root / "generated/document-index.json").read_text())["documents"]
        if d.get("embedded") and isinstance(d.get("text"), str)}
source_files = {}
for n in nodes:
    path = n.get("source_file", "")
    if path and n.get("label") == Path(path).name:
        source_files.setdefault(path, str(n["id"]))
by_name = {}
for path in source_files:
    by_name.setdefault(Path(path).name, []).append(path)
tool_names = {}
for n in nodes:
    m = re.fullmatch(r"(?:nova|powers) tool: ([a-z][a-z0-9_]*)", str(n.get("label", "")))
    if m:
        tool_names.setdefault(m.group(1), []).append(str(n["id"]))
ids = {}
for path in docs:
    ident = "document:" + path
    ids[path] = ident
    nodes.append({"id": ident, "label": path, "source_file": path, "file_type": "document",
                  "community": 0, "_origin": origin})
seen = set()
def edge(a, b, relation, path, line):
    key = (a, b, relation)
    if a == b or key in seen: return
    seen.add(key)
    links.append({"source": a, "target": b, "relation": relation, "source_file": path,
                  "source_location": f"L{line}", "confidence": "EXTRACTED",
                  "confidence_score": 1.0, "weight": 1.0, "_origin": origin})
def resolve_ref(raw, source):
    raw = unquote(raw.strip().split("#", 1)[0])
    if not raw or re.match(r"^[A-Za-z][A-Za-z0-9+.-]*:", raw) or raw.startswith(("/", "\\")): return None
    raw = raw.replace("\\", "/")
    for candidate in (posixpath.normpath(posixpath.join(posixpath.dirname(source), raw)),
                      posixpath.normpath(raw)):
        if candidate in ids or candidate in source_files: return candidate
    matches = by_name.get(raw, [])
    return matches[0] if len(matches) == 1 else None
for path, doc in docs.items():
    for line, text in enumerate(doc["text"].splitlines(), 1):
        for match in re.finditer(r"(?<!!)\[[^\]]*\]\(([^\s)]+)\)|`([^`\n]+)`", text):
            ref = match.group(1) or match.group(2)
            target = resolve_ref(ref, path)
            if target in ids:
                edge(ids[path], ids[target], "links_to_document", path, line)
            elif target in source_files:
                edge(ids[path], source_files[target], "references_source", path, line)
            elif match.group(2) and len(tool_names.get(ref, [])) == 1:
                edge(ids[path], tool_names[ref][0], "mentions_tool", path, line)
graph_path.write_text(json.dumps(graph, ensure_ascii=False, separators=(",", ":")))
report = ["# Document references", "",
          "Graphify includes indexed, non-protected text documents. Links are based on explicit Markdown links or code-formatted paths and tool names. Ambiguous references are skipped.", "",
          f"- Documents indexed in the graph: {len(ids)}",
          f"- Explicit reference edges: {len(seen)}", "",
          "Original documents remain in the repository and in the text fallback bundle. Protected documents are excluded from this graph.", ""]
(root / "graphify-out/DOCUMENT-REFERENCES.md").write_text("\n".join(report))
print(f"Graph includes {len(ids)} documents and {len(seen)} explicit document references.")
