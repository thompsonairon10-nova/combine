"""Source-scan rules used to select auditable document text for generated code."""
import math
import re

DETECTORS = [
    ("Google API key", re.compile(r"AIza[0-9A-Za-z_\-]{35}")),
    ("OpenRouter API key", re.compile(r"sk-or-[A-Za-z0-9_\-]{16,}")),
    ("GitHub token", re.compile(r"gh[pousr]_[A-Za-z0-9]{30,}")),
    ("GitHub fine-grained token", re.compile(r"github_pat_[A-Za-z0-9_]{20,}")),
    ("Slack token", re.compile(r"xox[baprs]-[A-Za-z0-9\-]{10,}")),
    ("AWS access key", re.compile(r"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b")),
    ("Generic API key (sk-)", re.compile(r"\bsk-[A-Za-z0-9_\-]{20,}\b")),
    ("API key (ak_)", re.compile(r"\bak_[A-Za-z0-9_\-]{8,}")),
]
PRIVATE_KEY = re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----")
ASSIGNED = re.compile(r"\b(api[_-]?key|secret|password|passwd|auth[_-]?token|access[_-]?token)\s*[:=]\s*[\"']?([A-Za-z0-9_\-./+=]{8,})[\"']?", re.IGNORECASE)
URL_RE = re.compile(r"https?://[^\s\"'<>]+")
TOKEN_RE = re.compile(r"[A-Za-z0-9+/=_-]{32,}")
HEX_RE = re.compile(r"^[0-9a-fA-F\-]+$")

SECRETS_ENTRY = "source/com/nova/agent/NovaSecrets.kt"
BINARY_EXTS = (".dex", ".class", ".jar", ".zip", ".png", ".so", ".orig",
               ".keystore", ".jks", ".p12", ".pem", ".apk")
SIGNER_NAMES = (".keystore", ".jks", ".p12", ".pem")
SIGNER_STRINGS = ("debug.keystore", "androiddebugkey")
CONCRETE_KEY = re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----\s*\n\s*[A-Za-z0-9+/=]{20,}")


def shannon(s: str) -> float:
    freq = {}
    for c in s:
        freq[c] = freq.get(c, 0) + 1
    e = 0.0
    for n in freq.values():
        p = n / len(s)
        e -= p * (math.log(p) / math.log(2))
    return e


def in_detector_literal(line: str, start: int, end: int) -> bool:
    """True when the span [start,end) sits inside a Regex(\"\"\"...\"\"\")
    literal on this line — the one fenced G1 exemption shape."""
    i = line.find('Regex("""')
    if i < 0:
        return False
    lit_start = i + len('Regex("""')
    lit_end = line.find('""")', lit_start)
    if lit_end < 0:
        lit_end = len(line)
    return start >= lit_start and end <= lit_end


def g1_scan(name: str, text: str):
    """Yield (line_no, detector, matched_text) hits for one
    entry's text. The Regex-literal exemption class of
    NovaSecrets.kt is applied here; named exemptions from
    gates/source_scan_exemptions.txt are applied by main()."""
    lines = text.splitlines()
    hits = []

    def in_def(lineno: int, start: int, end: int) -> bool:
        if name != SECRETS_ENTRY:
            return False
        return in_detector_literal(lines[lineno - 1], start, end)

    for lineno, line in enumerate(lines, 1):
        for dname, rx in DETECTORS:
            for m in rx.finditer(line):
                if not in_def(lineno, m.start(), m.end()):
                    hits.append((lineno, dname, m.group(0)))
        for m in ASSIGNED.finditer(line):
            if m.group(2).startswith("•"):
                continue
            if not in_def(lineno, m.start(), m.end()):
                hits.append((lineno, f"Assigned secret ({m.group(1).lower()})",
                             m.group(2)))
    # Private-key blocks + entropy run over the whole text
    # (the shipped scanner's own order and scope).
    for m in PRIVATE_KEY.finditer(text):
        lineno = text.count("\n", 0, m.start()) + 1
        ls = text.rfind("\n", 0, m.start()) + 1
        if not in_def(lineno, m.start() - ls, m.end() - ls):
            hits.append((lineno, "Private key block", m.group(0)[:40]))
    spans = [(m.start(), m.end()) for m in URL_RE.finditer(text)]
    for m in TOKEN_RE.finditer(text):
        v = m.group(0)
        if any(m.start() >= a and m.start() < b for a, b in spans):
            continue
        if HEX_RE.match(v):
            continue
        if not (any(c.islower() for c in v) and any(c.isupper() for c in v)
                and any(c.isdigit() for c in v)):
            continue
        if shannon(v) < 4.5:
            continue
        lineno = text.count("\n", 0, m.start()) + 1
        ls = text.rfind("\n", 0, m.start()) + 1
        if not in_def(lineno, m.start() - ls, m.end() - ls):
            hits.append((lineno, "High-entropy token", v))
    return hits


def safe_document(name, text):
    if any(x in text.lower() for x in SIGNER_STRINGS):
        return False
    if CONCRETE_KEY.search(text):
        return False
    return not any(g1_scan(name, text))
