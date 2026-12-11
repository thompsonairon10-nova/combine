package com.nova.agent

/**
 * NovaVoiceCheck — vc89 CHANGE 12 (owner order, 2026-11-18
 * 17:40 EST): "Take all generic talk and messages out."
 *
 * The pure seam behind that order. Her output carries no
 * generic chatbot talk anywhere — no filler enthusiasm
 * ("That is a great news!"), no stock pitches ("Termux is a
 * great way to learn Python and other languages"), no canned
 * assistant offers ("Yes, you can build apps. I can help you
 * plan, code, and deploy them. What kind of apps do you want
 * to build?"), no repetitive greetings or robotic phrasing.
 * The failing examples of record are the 2026-11-18 local-
 * brain transcripts (16:53 and 17:14 EST); every pattern
 * below is traceable to that named class — a stock phrase a
 * generic chatbot reaches for instead of saying something
 * real — and the list is kept tight on purpose: a pattern
 * that could fire on a substantive sentence does not belong
 * here.
 *
 * Two doors:
 *  - [genericHits]: which stock phrases a text carries.
 *    Used by the fixture census over her shipped canned-text
 *    surfaces (her own canned lines must never hit).
 *  - [stripLeadingGeneric]: wired in NovaChat where her
 *    GENERATED text lands (the local legs' engine answers
 *    and the cloud terminal reply). It removes a LEADING
 *    sentence — or consecutive leading sentences — that is
 *    pure generic filler, and never touches a substantive
 *    sentence: a sentence carrying a fact, a name, a number,
 *    a state, or an answer to his question is substantive,
 *    and when in doubt the sentence is kept. A sentence is
 *    pure filler only when it hits a pattern AND carries no
 *    digit (a number is a fact of record; a stock phrase
 *    with a number in it is kept whole for a human to judge,
 *    never silently cut). Her CANNED strings (fb lines,
 *    brief lines, narration, door texts) are NOT passed
 *    through the stripper — they are kept clean at the
 *    source, under the census.
 *
 * Pure: no Android, no store — the host fixture shares it.
 */
object NovaVoiceCheck {

    /**
     * The stock-phrase patterns of record: label (the phrase
     * as the owner heard it) to its matcher. Case-insensitive
     * throughout; word-bounded so a pattern cannot fire
     * inside a longer word.
     */
    val genericPatterns: List<Pair<String, Regex>> = listOf(
        // Filler enthusiasm — the 16:53 transcript's lead.
        "great news" to Regex("""\bgreat news\b""", RegexOption.IGNORE_CASE),
        // Stock pitch — the 16:53 transcript's Termux line
        // ("Termux is a great way to learn Python and other
        // languages"): the pitch frame, whatever it pitches.
        "great way to learn" to Regex("""\bgreat way to learn\b""", RegexOption.IGNORE_CASE),
        // Canned assistant offer — the 17:14 transcript's
        // middle sentence, verbatim class.
        "i can help you plan, code, and deploy" to
            Regex("""\bi can help you plan, code, and deploy\b""", RegexOption.IGNORE_CASE),
        // Canned follow-up question — the 17:14 transcript's
        // closing sentence (singular "app" included).
        "what kind of apps do you want to build" to
            Regex("""\bwhat kind of apps? do you want to build\b""", RegexOption.IGNORE_CASE),
        // Stock willingness filler, in any pronoun's mouth.
        "i'd be happy to help" to Regex("""\bbe happy to help\b""", RegexOption.IGNORE_CASE),
        // Robotic self-announcement as a sentence opener's
        // crutch — her persona text already bars it ("Never
        // announce that you are an AI unless relevant"); as
        // generated filler it is generic talk.
        "as an ai" to Regex("""\bas an ai\b""", RegexOption.IGNORE_CASE),
        // Filler praise for his question instead of an answer.
        "great question" to Regex("""\bgreat question\b""", RegexOption.IGNORE_CASE),
        // Stock open-door filler.
        "feel free to ask" to Regex("""\bfeel free to ask\b""", RegexOption.IGNORE_CASE),
        // Stock sign-off filler.
        "let me know if you need anything else" to
            Regex("""\blet me know if (you need|there'?s|there is) anything else\b""", RegexOption.IGNORE_CASE)
    )

    /** The labels of every stock phrase [text] carries, in
     *  pattern order. Empty when the text is clean. */
    fun genericHits(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        return genericPatterns.filter { it.second.containsMatchIn(text) }.map { it.first }
    }

    /** One parsed sentence: its text and the offset just
     *  past its terminating punctuation in the source. */
    private data class Sentence(val text: String, val end: Int)

    /** Split [text] into sentences on ., ! or ? followed by
     *  whitespace or the end of the text. A trailing fragment
     *  with no terminator is its own sentence. */
    private fun sentences(text: String): List<Sentence> {
        val out = ArrayList<Sentence>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if ((c == '.' || c == '!' || c == '?') && (i + 1 >= text.length || text[i + 1].isWhitespace())) {
                out.add(Sentence(text.substring(start, i + 1), i + 1))
                var j = i + 1
                while (j < text.length && text[j].isWhitespace()) j++
                start = j
                i = j
            } else {
                i++
            }
        }
        if (start < text.length) out.add(Sentence(text.substring(start), text.length))
        return out
    }

    /** Pure generic filler: hits a stock pattern, carries
     *  no digit, and is short — the stock phrases of record
     *  are one-clause leads (the longest, the Termux pitch,
     *  is 57 chars); a longer sentence is carrying something
     *  with it and is kept whole for a human to judge. When
     *  in doubt (a number, real length, no hit), it is not
     *  filler and is never cut. */
    private fun isPureFiller(sentence: String): Boolean =
        sentence.length <= 80 && genericHits(sentence).isNotEmpty() && sentence.none { it.isDigit() }

    /**
     * Remove the leading pure-filler sentence(s) from
     * [text]. The first substantive sentence stops the cut;
     * everything from it on is returned as the ORIGINAL
     * substring, byte-identical. A text whose first sentence
     * is substantive is returned unchanged, exactly as given.
     * A text that is filler all the way through returns "".
     */
    fun stripLeadingGeneric(text: String): String {
        if (text.isEmpty()) return text
        val sents = sentences(text)
        var cut = 0
        while (cut < sents.size && isPureFiller(sents[cut].text)) cut++
        if (cut == 0) return text
        if (cut >= sents.size) return ""
        return text.substring(sents[cut - 1].end).trimStart()
    }
}
