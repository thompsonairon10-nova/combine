package com.nova.agent

/**
 * NovaSyntax — the pure semantic-colour tokenizer for code in
 * her chat (CHAT RENDER lane, owner orders 2026-11-22 09:55 /
 * 10:06 EST: "her coding should be in a semantics — different
 * colors", "That's what I want build it").
 *
 * [tokenize] splits a code text into runs, each classified as
 * KEYWORD / STRING / FUNCTION / NUMBER / TYPE / COMMENT /
 * PLAIN. The colours themselves live in NovaTheme (its syntax
 * set: Kw/Str/Fn/Num, proven in the vc99 track-T2 report, plus
 * Type on the theme's gold step and Comment on its grey step —
 * see NovaTheme.syntaxColor). This file holds NO Android state
 * and NO colour values: it is host-testable like the
 * NovaLinkify / NovaMark.parse seams.
 *
 * Languages: a real scanner per family — Kotlin and Java (one
 * C-family scanner, per-language keyword sets), Python,
 * JavaScript / TypeScript, JSON, and shell. An unknown or
 * absent language returns ONE PLAIN run over the whole text:
 * the honest fallback. Code she cannot classify is never
 * coloured wrong.
 *
 * Scanner order at each position (first match wins): line /
 * block comments, strings (incl. Kotlin & JS template
 * strings, Python triple-quoted and prefixed strings, char
 * literals), numbers (hex / binary / floats / suffixes),
 * identifiers (keyword set → KEYWORD; Capitalized → TYPE;
 * directly before '(' → FUNCTION; else PLAIN), annotations
 * (@Name → TYPE), everything else PLAIN. Runs are maximal:
 * adjacent PLAIN characters coalesce.
 */
object NovaSyntax {

    enum class Kind { KEYWORD, STRING, FUNCTION, NUMBER, TYPE, COMMENT, PLAIN }

    /** One classified run over [start, end) of the source. */
    data class Run(val start: Int, val end: Int, val kind: Kind)

    /** The language families the scanner knows. */
    fun familyOf(lang: String?): String = when (lang?.trim()?.lowercase()) {
        "kotlin", "kt", "kts" -> "kotlin"
        "java" -> "java"
        "python", "py" -> "python"
        "javascript", "js", "typescript", "ts", "jsx", "tsx", "mjs" -> "js"
        "json", "jsonc" -> "json"
        "bash", "sh", "shell", "zsh" -> "shell"
        else -> ""
    }

    private val KOTLIN_KEYWORDS = setOf(
        "as", "break", "class", "continue", "do", "else", "false", "for",
        "fun", "if", "in", "interface", "is", "null", "object", "package",
        "return", "super", "this", "throw", "true", "try", "typealias",
        "typeof", "val", "var", "when", "while", "by", "catch", "constructor",
        "delegate", "dynamic", "field", "finally", "get", "import", "init",
        "param", "property", "receiver", "set", "setparam", "where", "actual",
        "abstract", "annotation", "companion", "const", "crossinline", "data",
        "enum", "expect", "external", "final", "infix", "inline", "inner",
        "internal", "lateinit", "noinline", "open", "operator", "out",
        "override", "private", "protected", "public", "reified", "sealed",
        "suspend", "tailrec", "vararg"
    )

    private val JAVA_KEYWORDS = setOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch",
        "char", "class", "const", "continue", "default", "do", "double",
        "else", "enum", "exports", "extends", "final", "finally", "float",
        "for", "goto", "if", "implements", "import", "instanceof", "int",
        "interface", "long", "module", "native", "new", "package", "private",
        "protected", "public", "requires", "return", "short", "static",
        "strictfp", "super", "switch", "synchronized", "this", "throw",
        "throws", "transient", "transitive", "try", "uses", "var", "void",
        "volatile", "while", "yield", "record", "sealed", "permits",
        "true", "false", "null"
    )

    private val PYTHON_KEYWORDS = setOf(
        "False", "None", "True", "and", "as", "assert", "async", "await",
        "break", "class", "continue", "def", "del", "elif", "else", "except",
        "finally", "for", "from", "global", "if", "import", "in", "is",
        "lambda", "nonlocal", "not", "or", "pass", "raise", "return", "try",
        "while", "with", "yield", "match", "case"
    )

    private val JS_KEYWORDS = setOf(
        "async", "await", "break", "case", "catch", "class", "const",
        "continue", "debugger", "default", "delete", "do", "else", "export",
        "extends", "false", "finally", "for", "from", "function", "if",
        "import", "in", "instanceof", "let", "new", "null", "of", "return",
        "static", "super", "switch", "this", "throw", "true", "try",
        "typeof", "undefined", "var", "void", "while", "with", "yield",
        "type", "interface", "enum", "implements", "namespace", "declare",
        "abstract", "private", "protected", "public", "readonly", "string",
        "number", "boolean", "any", "unknown", "never"
    )

    private val SHELL_KEYWORDS = setOf(
        "if", "then", "else", "elif", "fi", "for", "while", "until", "do",
        "done", "case", "esac", "in", "function", "return", "local",
        "export", "readonly", "declare", "echo", "cd", "set", "unset",
        "shift", "exit", "source", "eval", "exec", "test", "true", "false"
    )

    private val JSON_LITERALS = setOf("true", "false", "null")

    private fun keywordsFor(family: String): Set<String> = when (family) {
        "kotlin" -> KOTLIN_KEYWORDS
        "java" -> JAVA_KEYWORDS
        "python" -> PYTHON_KEYWORDS
        "js" -> JS_KEYWORDS
        "shell" -> SHELL_KEYWORDS
        else -> emptySet()
    }

    /**
     * Classify [code] under [lang]. Unknown language → one
     * PLAIN run (or none for empty text). Runs are contiguous
     * and cover the whole text.
     */
    fun tokenize(code: String, lang: String?): List<Run> {
        if (code.isEmpty()) return emptyList()
        val family = familyOf(lang)
        if (family.isEmpty()) return listOf(Run(0, code.length, Kind.PLAIN))
        val keywords = keywordsFor(family)
        val out = ArrayList<Run>()
        var plainStart = -1
        fun flushPlain(upto: Int) {
            if (plainStart >= 0 && upto > plainStart) out.add(Run(plainStart, upto, Kind.PLAIN))
            plainStart = -1
        }
        fun emit(start: Int, end: Int, kind: Kind) {
            if (end <= start) return
            flushPlain(start)
            out.add(Run(start, end, kind))
        }
        var i = 0
        val n = code.length
        while (i < n) {
            val c = code[i]
            val next = if (i + 1 < n) code[i + 1] else '\u0000'
            when {
                // ---- comments ----
                family != "python" && family != "shell" && c == '/' && next == '/' -> {
                    var j = i
                    while (j < n && code[j] != '\n') j++
                    emit(i, j, Kind.COMMENT); i = j
                }
                family != "python" && family != "shell" && c == '/' && next == '*' -> {
                    var j = code.indexOf("*/", i + 2)
                    j = if (j < 0) n else j + 2
                    emit(i, j, Kind.COMMENT); i = j
                }
                (family == "python" || family == "shell") && c == '#' &&
                    (i == 0 || code[i - 1].isWhitespace() || code[i - 1] == ';') -> {
                    var j = i
                    while (j < n && code[j] != '\n') j++
                    emit(i, j, Kind.COMMENT); i = j
                }
                // ---- Kotlin raw string """...""" ----
                family == "kotlin" && c == '"' && i + 2 < n && code[i + 1] == '"' && code[i + 2] == '"' -> {
                    var j = code.indexOf("\"\"\"", i + 3)
                    j = if (j < 0) n else j + 3
                    emit(i, j, Kind.STRING); i = j
                }
                // ---- Python triple-quoted string ----
                family == "python" && (c == '"' || c == '\'') && i + 2 < n &&
                    code[i + 1] == c && code[i + 2] == c -> {
                    val close = code.indexOf("" + c + c + c, i + 3)
                    val j = if (close < 0) n else close + 3
                    emit(i, j, Kind.STRING); i = j
                }
                // ---- quoted strings & char literals ----
                c == '"' || c == '\'' || (c == '`' && (family == "js" || family == "kotlin")) -> {
                    var j = i + 1
                    while (j < n) {
                        if (code[j] == '\\') { j += 2; continue }
                        if (code[j] == c) { j++; break }
                        if (code[j] == '\n' && c != '`') break
                        j++
                    }
                    if (j > n) j = n
                    emit(i, j, Kind.STRING); i = j
                }
                // ---- annotations (@Name → TYPE) ----
                c == '@' && family != "python" && family != "js" && next.isLetter() -> {
                    var j = i + 1
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '_' || code[j] == '.')) j++
                    emit(i, j, Kind.TYPE); i = j
                }
                // ---- numbers ----
                c.isDigit() || (c == '.' && next.isDigit() && family != "shell") -> {
                    var j = i
                    if (c == '0' && (next == 'x' || next == 'X' || next == 'b' || next == 'B')) {
                        j = i + 2
                        while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                    } else {
                        while (j < n && (code[j].isDigit() || code[j] == '_' ||
                                code[j] == '.' && j + 1 < n && code[j + 1].isDigit())
                        ) j++
                        while (j < n && (code[j].isLetter() || code[j] == '_')) j++
                    }
                    emit(i, j, Kind.NUMBER); i = j
                }
                // ---- identifiers ----
                c.isLetter() || c == '_' || (family == "shell" && c == '$') -> {
                    var j = if (c == '$') i + 1 else i
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                    if (j == i) { // a lone '$'
                        if (plainStart < 0) plainStart = i
                        i++
                        continue
                    }
                    val word = code.substring(i, j)
                    val kind = when {
                        family == "json" && word in JSON_LITERALS -> Kind.KEYWORD
                        word in keywords -> Kind.KEYWORD
                        word[0].isUpperCase() -> Kind.TYPE
                        // a call: identifier, optional spaces, '('
                        isCallAt(code, j) -> Kind.FUNCTION
                        else -> Kind.PLAIN
                    }
                    if (kind == Kind.PLAIN) {
                        if (plainStart < 0) plainStart = i
                    } else {
                        emit(i, j, kind)
                    }
                    i = j
                }
                else -> {
                    if (plainStart < 0) plainStart = i
                    i++
                }
            }
        }
        flushPlain(n)
        return out
    }

    /** True when the next non-space character at/after [from] is '('. */
    private fun isCallAt(code: String, from: Int): Boolean {
        var j = from
        while (j < code.length && (code[j] == ' ' || code[j] == '\t')) j++
        return j < code.length && code[j] == '('
    }

    /**
     * JSON is scanned by the same machinery with its own small
     * rule: object keys (a string directly before ':') read as
     * TYPE so a JSON block is not one amber slab; values keep
     * their kinds. Applied as a post-pass over [tokenize]'s
     * runs when the family is json.
     */
    fun tokenizeJson(code: String): List<Run> {
        val base = tokenize(code, "json")
        if (base.isEmpty()) return base
        val out = ArrayList<Run>(base.size)
        for (r in base) {
            if (r.kind == Kind.STRING) {
                var j = r.end
                while (j < code.length && code[j].isWhitespace()) j++
                if (j < code.length && code[j] == ':') {
                    out.add(Run(r.start, r.end, Kind.TYPE))
                    continue
                }
            }
            out.add(r)
        }
        return out
    }

    /** The one entry NovaMark calls: JSON gets its key rule. */
    fun runs(code: String, lang: String?): List<Run> =
        if (familyOf(lang) == "json") tokenizeJson(code) else tokenize(code, lang)
}
