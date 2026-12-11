package com.nova.agent

import kotlin.math.ln

/**
 * NovaSecrets — the key-hiding scanner (INV-451), ported detector
 * for detector from the shipped page's scanSecrets +
 * SECRET_DETECTORS: private-key blocks, the named provider-key
 * patterns, assigned secrets (api_key = …), and high-entropy
 * tokens (with URL spans and hex/hash/UUID exemptions, Shannon
 * entropy ≥ 4.5). Redaction keeps the last 4 with the shipped
 * wording shape (••••last4). The page's fallback pair (Google
 * AIza… / sk-…) is inside the detector set already.
 *
 * Owner law 2026-11-15 15:39 sits alongside this: a key the owner
 * pastes in chat is TAKEN to the vault with a masked confirmation
 * (NovaChat's intake) — the scanner's job is that no live secret
 * is ever SHOWN or SAVED in chat text, notes or files.
 *
 * vc80 SUPERSESSION (owner order 2026-11-18 07:20 EST, the
 * pasted-secrets law): a secret pasted as an ORDINARY message is
 * BURNED — never saved from chat, never used, never buffered —
 * and a secure tab rises in its place (NovaChatDoors). The
 * 2026-11-15 take-to-the-vault path survives only for values
 * entered through a capture/the secure tab and the explicit
 * phrasing doors. The scanner's job is unchanged: no live
 * secret is ever SHOWN or SAVED in chat text, notes or files.
 */
object NovaSecrets {

    data class Finding(val detector: String, val tail: String)
    data class Scan(val findings: List<Finding>, val redacted: String)

    private const val MASK = "••••"

    private val DETECTORS: List<Pair<String, Regex>> = listOf(
        "Google API key" to Regex("""AIza[0-9A-Za-z_\-]{35}"""),
        "OpenRouter API key" to Regex("""sk-or-[A-Za-z0-9_\-]{16,}"""),
        "GitHub token" to Regex("""gh[pousr]_[A-Za-z0-9]{30,}"""),
        "GitHub fine-grained token" to Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
        "Slack token" to Regex("""xox[baprs]-[A-Za-z0-9\-]{10,}"""),
        "AWS access key" to Regex("""\b(?:AKIA|ASIA)[0-9A-Z]{16}\b"""),
        "Generic API key (sk-)" to Regex("""\bsk-[A-Za-z0-9_\-]{20,}\b"""),
        "API key (ak_)" to Regex("""\bak_[A-Za-z0-9_\-]{8,}""")
    )

    private val PRIVATE_KEY = Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----""")
    private val ASSIGNED = Regex("""\b(api[_-]?key|secret|password|passwd|auth[_-]?token|access[_-]?token)\s*[:=]\s*["']?([A-Za-z0-9_\-./+=]{8,})["']?""", RegexOption.IGNORE_CASE)
    private val URL_RE = Regex("""https?://[^\s"'<>]+""")
    private val TOKEN_RE = Regex("""[A-Za-z0-9+/=_-]{32,}""")
    private val HEX_RE = Regex("""^[0-9a-fA-F\-]+$""")

    private fun shannonEntropy(s: String): Double {
        val freq = HashMap<Char, Int>()
        for (c in s) freq[c] = (freq[c] ?: 0) + 1
        var e = 0.0
        for ((_, count) in freq) {
            val p = count.toDouble() / s.length
            e -= p * (ln(p) / ln(2.0))
        }
        return e
    }

    private fun tailOf(v: String): String = v.replace(Regex("""\s"""), "").takeLast(4)

    fun scan(text: String): Scan {
        if (text.isEmpty()) return Scan(emptyList(), text)
        val findings = mutableListOf<Finding>()
        var out = text
        out = PRIVATE_KEY.replace(out) { m ->
            val body = m.value
                .replace(Regex("""-----BEGIN [A-Z ]*-----"""), "")
                .replace(Regex("""-----END [A-Z ]*-----"""), "")
                .replace(Regex("""\s"""), "")
            findings.add(Finding("Private key block", tailOf(body)))
            "[private key hidden by key-hiding $MASK${body.takeLast(4)}]"
        }
        for ((name, re) in DETECTORS) {
            out = re.replace(out) { m ->
                findings.add(Finding(name, tailOf(m.value)))
                MASK + m.value.takeLast(4)
            }
        }
        out = ASSIGNED.replace(out) { m ->
            val keyName = m.groupValues[1]
            val value = m.groupValues[2]
            if (value.startsWith("•")) {
                m.value
            } else {
                findings.add(Finding("Assigned secret (${keyName.lowercase()})", tailOf(value)))
                m.value.replace(value, MASK + value.takeLast(4))
            }
        }
        // High-entropy tokens, sparing URLs and hex/hash/UUID shapes.
        val spans = URL_RE.findAll(out).map { it.range.first to it.range.last + 1 }.toList()
        out = TOKEN_RE.replace(out) { m ->
            val v = m.value
            val off = m.range.first
            val inUrl = spans.any { off >= it.first && off < it.second }
            when {
                inUrl -> v
                HEX_RE.matches(v) -> v
                !(v.any { it.isLowerCase() } && v.any { it.isUpperCase() } && v.any { it.isDigit() }) -> v
                shannonEntropy(v) < 4.5 -> v
                else -> {
                    findings.add(Finding("High-entropy token", tailOf(v)))
                    MASK + v.takeLast(4)
                }
            }
        }
        return Scan(findings, out)
    }

    /** The shipped note line for a scan with findings. */
    fun noteLine(findings: List<Finding>): String {
        val desc = findings.joinToString(", ") { "${it.detector} $MASK${it.tail}" }
        return "Key hiding: looks like a live secret — I hid it ($desc). The full value was not shown or saved."
    }
}
