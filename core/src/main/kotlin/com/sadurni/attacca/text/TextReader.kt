package com.sadurni.attacca.text

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Words that carry a mood in one language: cheerful and calm, cheerful and lively, sombre and
 * calm, sombre and lively, and the words that turn the next one round ("not"). Matched at the
 * start of a word (stems), or anywhere in the text for scripts written without spaces
 * ([substrings]).
 */
class MoodLexicon(
    val code: String,
    val joyCalm: List<String>,
    val joyLively: List<String>,
    val sadCalm: List<String>,
    val sadLively: List<String>,
    val not: List<String>,
    val substrings: Boolean = false,
) {
    /** Each stem's kind (0 joy-calm, 1 joy-lively, 2 sad-calm, 3 sad-lively, 4 not), longest first. */
    internal val stems: List<Pair<String, Int>> = listOf(joyCalm, joyLively, sadCalm, sadLively, not)
        .flatMapIndexed { kind, words -> words.map { TextReader.fold(it) to kind } }
        .filter { it.first.isNotEmpty() }
        .sortedByDescending { it.first.length }
}

/** How a text feels: [positivity] and [energy], as the collection's percentiles to aim at (0 … 1). */
data class TextTone(val energy: Float, val positivity: Float)

/**
 * A text read for a list: its [parts] (verses, sentences or paragraphs, in order), each track's
 * tone ([tones]) and the part it goes with ([partOf]; [passOf] of [passes] when a part has more
 * than one track), the language its words were read in (null: none known, signs only).
 */
class TextReading(
    val parts: List<String>,
    val tones: List<TextTone>,
    val partOf: List<Int>,
    val passOf: List<Int>,
    val passes: List<Int>,
    val language: String?,
    /** The whole text's tone. */
    val whole: TextTone,
)

/**
 * Reads the mood of a text on the device: its words (a small list of words with a mood for each
 * language, [MoodWords]), its signs (exclamations, questions, trailing dots), capitals, emoji and
 * how long its sentences run. A list can follow the whole text from beginning to end, or each
 * part (verse, sentence, paragraph) can be a track, in order, as a mosaic's tiles.
 */
object TextReader {
    enum class Mode { WHOLE, PARTS }

    /**
     * [text] read for [count] tracks in [mode]; [preferred] is the language to favour when the
     * words fit several (the device's). Null when the text has no words at all.
     */
    fun read(text: String, count: Int, mode: Mode, preferred: String? = null, lexicons: List<MoodLexicon> = MoodWords.all): TextReading? {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (clean.none { it.isLetterOrDigit() } && emojiOf(clean).isEmpty()) return null
        val lexicon = languageOf(clean, preferred, lexicons)
        val parts = partsOf(clean).ifEmpty { listOf(clean) }
        val raw = parts.map { moodOf(it, lexicon) }
        val whole = moodOf(clean, lexicon)
        val n = count.coerceAtLeast(1)
        return when (mode) {
            Mode.WHOLE -> {
                // The way the text goes, smoothed, spread over the tracks.
                val smooth = smoothed(raw)
                val tones = List(n) { i ->
                    val x = if (n == 1) 0f else i * (smooth.size - 1f) / (n - 1f)
                    val a = x.toInt().coerceIn(0, smooth.size - 1)
                    val b = min(smooth.size - 1, a + 1)
                    val t = x - a
                    TextTone(smooth[a].energy * (1 - t) + smooth[b].energy * t, smooth[a].positivity * (1 - t) + smooth[b].positivity * t)
                }
                val spread = spread(tones)
                TextReading(parts, spread, List(n) { (it * parts.size / n).coerceAtMost(parts.size - 1) }, List(n) { 0 }, List(n) { 1 }, lexicon?.code, whole)
            }
            Mode.PARTS -> {
                // As many parts as tracks at most: neighbours joined when there are more.
                val joined = if (parts.size > n) join(parts, n) else parts
                val tonesOfParts = spread(if (joined === parts) raw else joined.map { moodOf(it, lexicon) })
                // Fewer parts than tracks: the first parts take what is left over, a pass each.
                val total = max(n, joined.size)
                val each = List(joined.size) { total / joined.size + if (it < total % joined.size) 1 else 0 }
                val tones = ArrayList<TextTone>()
                val partOf = ArrayList<Int>()
                val passOf = ArrayList<Int>()
                val passes = ArrayList<Int>()
                for ((p, k) in each.withIndex()) repeat(k) { pass ->
                    tones.add(tonesOfParts[p])
                    partOf.add(p)
                    passOf.add(pass)
                    passes.add(k)
                }
                TextReading(joined, tones, partOf, passOf, passes, lexicon?.code, whole)
            }
        }
    }

    /** A name for a list made of [text]: its first words. */
    fun nameOf(text: String, max: Int = 40): String {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = StringBuilder()
        for (w in words) {
            if (out.length + w.length + 1 > max) {
                if (out.isEmpty()) out.append(w.take(max))
                out.append('…')
                break
            }
            if (out.isNotEmpty()) out.append(' ')
            out.append(w)
        }
        return out.toString().trimEnd(',', ';', ':').ifEmpty { text.take(max) }
    }

    /**
     * The text's parts: its lines when it is written in short lines (a poem, a song), else its
     * sentences (paragraph breaks end one too).
     */
    fun partsOf(text: String): List<String> {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size >= 3 && lines.map { it.length }.average() < 70) return lines
        val out = ArrayList<String>()
        for (para in text.split(Regex("\\n\\s*\\n"))) {
            val p = para.replace('\n', ' ').trim()
            if (p.isEmpty()) continue
            // A sentence ends at . ! ? … (and their wide forms) followed by a space or the end.
            var start = 0
            val ends = Regex("[.!?…。！？]+[\"'”’»)]*(\\s+|$)")
            for (m in ends.findAll(p)) {
                val s = p.substring(start, m.range.last + 1).trim()
                if (s.isNotEmpty()) out.add(s)
                start = m.range.last + 1
            }
            if (start < p.length) p.substring(start).trim().takeIf { it.isNotEmpty() }?.let(out::add)
        }
        // Very short bits (an interjection) go with the one before.
        val merged = ArrayList<String>()
        for (s in out) {
            if (merged.isNotEmpty() && s.count { it.isLetter() } < 4) merged[merged.size - 1] = merged.last() + " " + s else merged.add(s)
        }
        return merged
    }

    /** [parts] joined into [n] parts of about the same length, keeping their order. */
    private fun join(parts: List<String>, n: Int): List<String> {
        val lengths = parts.map { it.length.coerceAtLeast(1) }
        val total = lengths.sum().toFloat()
        val out = ArrayList<String>()
        var cur = StringBuilder()
        var acc = 0
        var made = 0
        for ((i, p) in parts.withIndex()) {
            if (cur.isNotEmpty()) cur.append(if (parts.any { it.length < 70 }) "\n" else " ")
            cur.append(p)
            acc += lengths[i]
            val left = parts.size - i - 1
            val need = n - made - 1
            if (made < n - 1 && (acc >= total * (made + 1) / n || left == need)) {
                out.add(cur.toString())
                cur = StringBuilder()
                made++
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    /** The lexicon whose words the text uses most ([preferred] winning a tie); null when none fits. */
    fun languageOf(text: String, preferred: String?, lexicons: List<MoodLexicon> = MoodWords.all): MoodLexicon? {
        val tokens = tokensOf(text)
        var best: MoodLexicon? = null
        var bestScore = 0f
        for (lex in lexicons) {
            val hits = if (lex.substrings) substringHits(text, lex).size else tokens.count { kindOf(it, lex) != null }
            val score = hits + if (preferred != null && lex.code.substringBefore('-') == preferred.substringBefore('-')) 0.5f else 0f
            if (hits > 0 && score > bestScore) {
                bestScore = score
                best = lex
            }
        }
        return best ?: lexicons.firstOrNull { preferred != null && it.code == preferred }
    }

    /** A part's tone: its words and signs. */
    fun moodOf(part: String, lexicon: MoodLexicon?): TextTone {
        var joy = 0f
        var sad = 0f
        var calm = 0f
        var lively = 0f
        fun count(kind: Int, flip: Boolean) {
            val k = if (flip) when (kind) { 0 -> 2; 1 -> 3; 2 -> 0; 3 -> 1; else -> kind } else kind
            when (k) {
                0 -> { joy++; calm++ }
                1 -> { joy++; lively++ }
                2 -> { sad++; calm++ }
                3 -> { sad++; lively++ }
            }
        }
        val tokens = tokensOf(part)
        if (lexicon != null) {
            if (lexicon.substrings) {
                for ((at, kind) in substringHits(part, lexicon)) {
                    // A negation just before (within a few characters) turns it round.
                    val before = part.substring(max(0, at - 3), at)
                    // (Japanese turns a word round after it: 楽しくない.)
                    val after = part.substring(min(part.length, at + 1), min(part.length, at + 8))
                    count(kind, lexicon.not.any { before.contains(it) || (lexicon.code in NOT_AFTER && after.contains(it)) })
                }
            } else {
                var notAt = -10
                for ((i, t) in tokens.withIndex()) {
                    when (val kind = kindOf(t, lexicon)) {
                        null -> Unit
                        4 -> notAt = i
                        // A "not" before it, or (languages that put it after) just after it.
                        else -> count(kind, i - notAt <= 2 || (lexicon.code in NOT_AFTER && tokens.getOrNull(i + 1)?.let { kindOf(it, lexicon) == 4 } == true))
                    }
                }
            }
        }
        for (e in emojiOf(part)) count(e, false)
        val words = tokens.size.coerceAtLeast(1)
        val hits = (joy + sad).coerceAtLeast(0f)
        // Words: how much more cheerful than sombre, lively than calm (a few words already count).
        var valence = if (hits > 0) (joy - sad) / (hits + 1f) else 0f
        var arousal = if (hits > 0) (lively - calm) / (hits + 1f) else 0f
        val weight = min(1f, hits / max(2f, words / 6f))
        valence *= 0.4f + 0.6f * weight
        arousal *= 0.4f + 0.6f * weight
        // Signs: exclamations and capitals liven, trailing dots and long sentences calm, questions unsettle a little.
        val sentences = partsOfSentences(part).coerceAtLeast(1)
        val bangs = part.count { it == '!' || it == '！' }.toFloat() / sentences
        val asks = part.count { it == '?' || it == '？' }.toFloat() / sentences
        val dots = (Regex("\\.\\.\\.|…").findAll(part).count()).toFloat() / sentences
        val letters = part.count { it.isLetter() && (it.isUpperCase() || it.isLowerCase()) }
        val caps = if (letters >= 8) part.count { it.isUpperCase() }.toFloat() / letters else 0f
        val perSentence = words.toFloat() / sentences
        arousal += 0.18f * min(2f, bangs) + 0.6f * max(0f, caps - 0.3f) - 0.12f * min(2f, dots)
        arousal += when {
            perSentence < 5 -> 0.08f
            perSentence > 22 -> -0.1f
            else -> 0f
        }
        valence -= 0.05f * min(2f, asks) + 0.05f * min(2f, dots)
        return TextTone(
            energy = (0.5f + 0.42f * arousal.coerceIn(-1f, 1f)).coerceIn(0.03f, 0.97f),
            positivity = (0.5f + 0.42f * valence.coerceIn(-1f, 1f)).coerceIn(0.03f, 0.97f),
        )
    }

    /** Languages whose "not" comes after the word it turns round. */
    private val NOT_AFTER = setOf("kn", "hi", "tr", "ko", "ja", "am")

    private fun partsOfSentences(s: String) = Regex("[.!?…。！？]+").findAll(s).count().coerceAtLeast(1)

    /** Half each part's own tone, half its place among the parts: a list that moves even when the text keeps one mood. */
    private fun spread(tones: List<TextTone>): List<TextTone> {
        if (tones.size < 3) return tones
        fun ranks(v: List<Float>): List<Float> {
            val order = v.indices.sortedBy { v[it] }
            val r = FloatArray(v.size)
            for ((k, i) in order.withIndex()) r[i] = k / (v.size - 1f)
            return r.toList()
        }
        val e = tones.map { it.energy }
        val p = tones.map { it.positivity }
        val re = ranks(e)
        val rp = ranks(p)
        // (Each part's place counts less where the parts are much alike.)
        val spreadE = (e.max() - e.min()).coerceIn(0.05f, 1f)
        val spreadP = (p.max() - p.min()).coerceIn(0.05f, 1f)
        val ke = 0.5f * min(1f, 0.25f / spreadE)
        val kp = 0.5f * min(1f, 0.25f / spreadP)
        return tones.indices.map { i ->
            TextTone(
                (e[i] * (1 - ke) + (0.15f + 0.7f * re[i]) * ke).coerceIn(0.03f, 0.97f),
                (p[i] * (1 - kp) + (0.15f + 0.7f * rp[i]) * kp).coerceIn(0.03f, 0.97f),
            )
        }
    }

    private fun smoothed(tones: List<TextTone>): List<TextTone> {
        if (tones.size < 3) return tones
        return tones.indices.map { i ->
            val near = tones.subList(max(0, i - 1), min(tones.size, i + 2))
            TextTone(near.map { it.energy }.average().toFloat(), near.map { it.positivity }.average().toFloat())
        }
    }

    /** A word folded for matching: lower case, and (Latin, Greek, Cyrillic) without accents. */
    fun fold(word: String): String {
        val lower = Normalizer.normalize(word.trim().lowercase(), Normalizer.Form.NFC)
        if (lower.any { it.code in 0x0900..0x109F || it.code in 0x0600..0x06FF || it.code >= 0x1100 && it.code !in 0x1E00..0x1FFF }) return lower
        return Normalizer.normalize(lower, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
    }

    internal fun tokensOf(text: String): List<String> =
        text.split(Regex("[^\\p{L}\\p{M}\\p{N}'’]+")).map { fold(it.trim('\'', '’')) }.filter { it.isNotEmpty() }

    /** The kind of [token] in [lex] (see [MoodLexicon.stems]), or null. */
    private fun kindOf(token: String, lex: MoodLexicon): Int? {
        // Arabic joins "and", "with", "the" and a verb's person to the word: tried without them too.
        val forms = if (lex.code == "ar") arabicForms(token) else listOf(token)
        for ((stem, kind) in lex.stems) {
            if (kind == 4) {
                if (token == stem) return 4
            } else if (forms.any { it.startsWith(stem) }) return kind
        }
        return null
    }

    private val AR_JOINED = listOf("وبال", "وال", "بال", "فال", "كال", "لل", "ال", "و", "ف", "ب", "ل", "ك")
    private val AR_PERSON = listOf("سن", "سي", "ست", "ن", "ي", "ت", "أ")

    private fun arabicForms(token: String): List<String> {
        val out = LinkedHashSet<String>()
        out.add(token)
        for (p in AR_JOINED + listOf("")) {
            val a = if (p.isEmpty()) token else token.removePrefix(p).takeIf { it != token && it.length >= 3 } ?: continue
            out.add(a)
            for (v in AR_PERSON) a.removePrefix(v).takeIf { it != a && it.length >= 3 }?.let(out::add)
        }
        return out.toList()
    }

    /** Where each stem of [lex] stands in [text] (scripts without spaces), longest first, not overlapping. */
    private fun substringHits(text: String, lex: MoodLexicon): List<Pair<Int, Int>> {
        val folded = text.lowercase()
        val taken = BooleanArray(folded.length)
        val out = ArrayList<Pair<Int, Int>>()
        for ((stem, kind) in lex.stems) {
            if (kind == 4) continue
            var at = folded.indexOf(stem)
            while (at >= 0) {
                if ((at until at + stem.length).none { taken[it] }) {
                    for (k in at until at + stem.length) taken[k] = true
                    out.add(at to kind)
                }
                at = folded.indexOf(stem, at + 1)
            }
        }
        return out.sortedBy { it.first }
    }

    /** The mood of the emoji in [text], each as a kind (see [MoodLexicon.stems]). */
    internal fun emojiOf(text: String): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            EMOJI[cp]?.let(out::add)
            i += Character.charCount(cp)
        }
        return out
    }

    private val EMOJI: Map<Int, Int> = buildMap {
        fun put(kind: Int, s: String) {
            var i = 0
            while (i < s.length) {
                val cp = s.codePointAt(i)
                if (cp > 0x2000) put(cp, kind)
                i += Character.charCount(cp)
            }
        }
        put(0, "😊🙂☺😌😍🥰😘❤💕💖💗💞🌸🌷🌹🌙✨🌅🕊🤗😇🍀🌈☀")
        put(1, "😂🤣😄😁😆😃🎉🥳🔥💃🕺🎶🎵⚡🤩😎🙌👏🚀💪🏆")
        put(2, "😢😔😞😟🙁☹💔🌧😪😓🥀🍂😶🌫😿")
        put(3, "😡🤬😠😱😭💥⚔💀😤😰😨🗡💣🖤")
    }

    /** (Kept for tests: how close two tones are.) */
    fun distance(a: TextTone, b: TextTone): Float = max(abs(a.energy - b.energy), abs(a.positivity - b.positivity))

    /** (A tone as a percentage pair, for logs.) */
    fun describe(t: TextTone) = "e=${(t.energy * 100).roundToInt()} p=${(t.positivity * 100).roundToInt()}"
}
