#!/usr/bin/env python3
"""Add evidence-based skill-to-tool references to a Graphify source graph."""
import json
import re
from pathlib import Path

root = Path.cwd()
graph_path = root / "graphify-out/graph.json"
graph = json.loads(graph_path.read_text())
origin = "skill-tool-index"
graph["nodes"] = [n for n in graph["nodes"] if n.get("_origin") != origin]
graph["links"] = [e for e in graph["links"] if e.get("_origin") != origin]
nodes = graph["nodes"]
links = graph["links"]
by_id = {str(n["id"]): n for n in nodes}
registries = []
for platform, candidates in [
    ("nova", ["project/src/com/nova/agent/NovaBrains.kt",
              "apps/phone-android/src/com/nova/agent/NovaBrains.kt"]),
    ("powers", ["nova-powers.mjs", "apps/powers-pc/cli/nova-powers.mjs"]),
]:
    path = next((p for p in candidates if (root / p).is_file()), None)
    if not path:
        continue
    lines = (root / path).read_text().splitlines()
    if platform == "nova":
        names = {}
        for i, line in enumerate(lines, 1):
            m = re.search(r'"([a-z][a-z0-9_]*)"\s*->\s*.*(?:tool[OG]|Tool[OG])', line)
            if m:
                names.setdefault(m.group(1), i)
    else:
        catalog_path = Path(path).parent / "nova-tool-catalog.mjs"
        catalog_rel = catalog_path.as_posix()
        catalog_lines = (root / catalog_rel).read_text().splitlines()
        names = {}
        for i, line in enumerate(catalog_lines, 1):
            m = re.match(r"\s*\['([a-z][a-z0-9_]*)',", line)
            if m:
                names.setdefault(m.group(1), i)
        path = catalog_rel
    file_node = next((n for n in nodes if n.get("source_file") == path
                      and n.get("label") == Path(path).name), None)
    if file_node is None:
        file_node = {"id": f"registry:{platform}", "label": Path(path).name,
                     "source_file": path, "file_type": "code", "_origin": origin,
                     "community": 0}
        nodes.append(file_node)
        by_id[file_node["id"]] = file_node
    tool_ids = {}
    for name, line in names.items():
        ident = f"registered-tool:{platform}:{name}"
        node = {"id": ident, "label": f"{platform} tool: {name}", "norm_label": name,
                "source_file": path, "source_location": f"L{line}", "file_type": "code",
                "community": file_node.get("community", 0), "_origin": origin}
        nodes.append(node)
        tool_ids[name] = ident
        links.append({"source": ident, "target": file_node["id"], "relation": "declared_in",
                      "source_file": path, "source_location": f"L{line}", "_origin": origin,
                      "confidence": "EXTRACTED", "confidence_score": 1.0, "weight": 1.0})
    registries.append((platform, tool_ids))

skill_paths = sorted(set(root.glob("project/assets/skills/**/SKILL.md")) |
                     set(root.glob("apps/phone-android/project/assets/skills/**/SKILL.md")) |
                     set(root.glob("apps/phone-android/assets/skills/**/SKILL.md")) |
                     set(root.glob("skills/*.md")) |
                     set(root.glob("apps/powers-pc/cli/skills/*.md")))
# Combine's Android source uses project/assets in some layouts.
for p in root.glob("apps/phone-android/**/skills/**/SKILL.md"):
    if "build" not in p.parts:
        skill_paths.append(p)
skill_paths = sorted(set(skill_paths))
rows = []
for p in skill_paths:
    if p.name == "INDEX.md":
        continue
    rel = p.relative_to(root).as_posix()
    platform = "nova" if "/skills/" in "/" + rel and p.name == "SKILL.md" else "powers"
    tools = dict(registries).get(platform, {})
    if not tools:
        continue
    # Require explicit code formatting or call syntax, avoiding ordinary prose.
    found = {}
    for i, line in enumerate(p.read_text(errors="replace").splitlines(), 1):
        for match in re.finditer(r"`([a-z][a-z0-9_]*)`|\b([a-z][a-z0-9_]*)\(", line):
            name = match.group(1) or match.group(2)
            if name in tools and name not in found:
                found[name] = (tools[name], i)
    if not found:
        continue
    existing = next((n for n in nodes if n.get("source_file") == rel
                     and n.get("label") == p.name), None)
    if existing is None:
        sid = f"skill-document:{rel}"
        existing = {"id": sid, "label": p.parent.name if p.name == "SKILL.md" else p.stem,
                    "source_file": rel, "file_type": "document", "community": 0,
                    "_origin": origin}
        nodes.append(existing)
    sid = existing["id"]
    for name, (tid, line) in sorted(found.items()):
        links.append({"source": sid, "target": tid, "relation": "mentions_tool",
                      "source_file": rel, "source_location": f"L{line}", "_origin": origin,
                      "confidence": "EXTRACTED", "confidence_score": 1.0, "weight": 1.0})
    rows.append((rel, sorted(found)))
temp = graph_path.with_suffix(".tmp")
temp.write_text(json.dumps(graph, ensure_ascii=False, separators=(",", ":")))
temp.replace(graph_path)
report = ["# Skill and tool references", "",
          "Explicit code-formatted or function-call mentions in skill documents, matched to tool declarations. A mention does not prove a tool is available or was executed.", ""]
for rel, names in rows:
    report.append(f"- [{rel}](../{rel}) — " + ", ".join(f"`{n}`" for n in names))
(root / "graphify-out/SKILL-TOOL-REFERENCES.md").write_text("\n".join(report) + "\n")
print(f"Linked {len(rows)} skill documents to registered tools.")
