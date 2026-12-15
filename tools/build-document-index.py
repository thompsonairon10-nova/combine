#!/usr/bin/env python3
"""Compile Markdown into searchable records and preserve a text fallback."""
import hashlib
import json
import re
import subprocess
import zipfile
from pathlib import Path

root = Path.cwd()
files = subprocess.check_output(
    ["git", "ls-files", "--cached", "--others", "--exclude-standard", "-z"]
).decode().split("\0")
out = root / "generated"
out.mkdir(exist_ok=True)
records = []
fallback = {}
private_name = re.compile(r"(^|[/_. -])(signing|credential|password|secret|private-key|keystore|pairing|token|vault)([/_. -]|$)", re.I)
private_value = re.compile(
    r"-----BEGIN (?:RSA |EC |OPENSSH |ENCRYPTED )?PRIVATE KEY-----|"
    r"\b(?:gh[pousr]_[A-Za-z0-9]{30,}|sk-[A-Za-z0-9_-]{25,}|AKIA[A-Z0-9]{16})\b|"
    r"""(?i:(?:api[_-]?key|password|access[_-]?token|secret)\s*[:=]\s*["']?[A-Za-z0-9+/=_-]{20,})"""
)
for name in sorted(set(files)):
    p = root / name
    parts = Path(name).parts
    suffix = p.suffix.lower()
    text_document = suffix in {".txt", ".rst", ".adoc"} and any(part.lower() in {"docs", "documents"} for part in parts[:-1])
    if not (suffix in {".md", ".markdown"} or text_document) or not p.is_file():
        continue
    if name.startswith(("graphify-out/", "generated/")) or any(
        part in {".git", ".venv", "venv", "node_modules", "__pycache__", "build", "dist", ".cache"}
        or part.startswith("build-out") for part in parts
    ):
        continue
    if p.is_symlink() or p.stat().st_size > 4_000_000:
        continue
    raw = p.read_bytes()
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError:
        continue
    safe = not private_name.search(name) and not private_value.search(text)
    headings = [{"line": i, "title": m.group(2), "level": len(m.group(1))}
                for i, line in enumerate(text.splitlines(), 1)
                if (m := re.match(r"^(#{1,6})\s+(.+?)\s*#*\s*$", line))]
    record = {"path": name, "sha256": hashlib.sha256(raw).hexdigest(), "headings": headings if safe else [],
              "embedded": bool(safe)}
    if safe:
        record["text"] = text
        fallback[name] = raw
    records.append(record)
data = json.dumps({"version": 1, "documents": records}, ensure_ascii=False, separators=(",", ":"))
(out / "document-index.json").write_text(data, encoding="utf-8")
with zipfile.ZipFile(out / "document-text.zip", "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for name, raw in fallback.items():
        entry = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
        entry.compress_type = zipfile.ZIP_DEFLATED
        z.writestr(entry, raw)
# Package the same fallback in each Android source tree present.
for assets in (root / "project/assets", root / "apps/phone-android/assets"):
    if assets.is_dir():
        (assets / "document-index.json").write_text(data, encoding="utf-8")
        (assets / "document-text.zip").write_bytes((out / "document-text.zip").read_bytes())
print(f"Indexed {len(records)} documents; {len(fallback)} text fallbacks embedded.")

# Keep the generated code catalog synchronized with the text index.
subprocess.run([__import__("sys").executable, str(root / "tools/compile-document-catalog.py")], check=True)
