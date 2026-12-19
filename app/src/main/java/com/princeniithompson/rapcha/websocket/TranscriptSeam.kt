package com.princeniithompson.rapcha.websocket

import java.util.Locale

/**
 * Joins finalized dictation pieces and drops the repeated seam left when the
 * last two seconds of audio are replayed into the next piece.
 */
object TranscriptSeam {
    data class Overlap(val text: String, val wordsRemoved: Int)

    fun append(existing: String, piece: String): String {
        val next = piece.trim()
        if (next.isEmpty()) return existing.trim()
        val previous = existing.trim()
        if (previous.isEmpty()) return next
        return "$previous $next"
    }

    /**
     * Lowercase and strip punctuation, then drop the longest overlapping prefix that the start
     * of [next] shares with the end of [previous].
     *
     * When [allowFuzzy] is true (used after a reconnect replay), small rewording differences
     * (contractions, 1-word substitutions/insertions/deletions) across a 3+ word seam are also
     * detected and removed cleanly.
     * When [allowSingleWord] is true (used after a reconnect replay), a 1-word boundary duplicate
     * such as `"Xiaomi"` + `"Xiaomi ..."` is also removed.
     */
    fun dropOverlap(
        previous: String,
        next: String,
        window: Int = 15,
        allowSingleWord: Boolean = false,
        allowFuzzy: Boolean = false
    ): Overlap {
        val nextTokens = tokens(next)
        val minTokensNeeded = if (allowSingleWord) 1 else 2
        if (nextTokens.size < minTokensNeeded || previous.isBlank()) {
            return Overlap(next.trim(), 0)
        }
        val prevTokens = tokens(previous).takeLast(window)
        val prevNorm = prevTokens.map { normalize(it) }
        val nextHeadTokens = nextTokens.take(window)
        val nextNorm = nextHeadTokens.map { normalize(it) }
        val limit = minOf(prevNorm.size, nextNorm.size)

        // 1. Exact multi-word suffix-prefix match (>= 2 words).
        var bestExact = 0
        for (length in limit downTo 2) {
            if (prevNorm.takeLast(length) == nextNorm.take(length)) {
                bestExact = length
                break
            }
        }
        if (bestExact >= 2) {
            return Overlap(nextTokens.drop(bestExact).joinToString(" "), bestExact)
        }

        // 2. Fuzzy seam match for small rewording differences after a replay (3+ words, or 2-word contraction).
        if (allowFuzzy && prevNorm.isNotEmpty() && nextNorm.size >= 2) {
            val fuzzyDrop = findFuzzySeamOverlapCount(prevNorm, nextNorm)
            if (fuzzyDrop > 0) {
                return Overlap(nextTokens.drop(fuzzyDrop).joinToString(" "), fuzzyDrop)
            }
        }

        // 3. Single-word boundary duplicate after a reconnect replay (e.g. "Xiaomi" + "Xiaomi ...").
        if (allowSingleWord && prevNorm.isNotEmpty() && nextNorm.isNotEmpty()) {
            val prevLast = prevNorm.last()
            val nextFirst = nextNorm.first()
            if (prevLast.isNotEmpty() && wordsMatchLoosely(prevLast, nextFirst)) {
                return Overlap(nextTokens.drop(1).joinToString(" "), 1)
            }
        }

        return Overlap(next.trim(), 0)
    }

    /**
     * Appends [next] onto [existing] while preventing duplicate utterances or raw-vs-polished
     * double batches, and stripping any seam overlap between adjacent pieces.
     */
    fun appendDeduplicated(
        existing: String,
        next: String,
        overlapWindow: Int = 25,
        allowSingleWordOverlap: Boolean = false,
        allowFuzzySeam: Boolean = false
    ): String {
        return appendDeduplicatedDetailed(
            existing = existing,
            next = next,
            overlapWindow = overlapWindow,
            allowSingleWordOverlap = allowSingleWordOverlap,
            allowFuzzySeam = allowFuzzySeam
        ).text
    }

    /**
     * Same as [appendDeduplicated], additionally returning how many overlap words were removed
     * from [next] at the join seam so reconnect diagnostics can report `dedup=<N>w`.
     */
    fun appendDeduplicatedDetailed(
        existing: String,
        next: String,
        overlapWindow: Int = 25,
        allowSingleWordOverlap: Boolean = false,
        allowFuzzySeam: Boolean = false
    ): Overlap {
        val prev = existing.trim()
        val incoming = next.trim()
        if (incoming.isEmpty()) return Overlap(prev, 0)
        if (prev.isEmpty()) return Overlap(incoming, 0)

        val prevTokens = tokens(prev)
        val nextTokens = tokens(incoming)
        val prevNorm = prevTokens.map { normalize(it) }.filter { it.isNotEmpty() }
        val nextNorm = nextTokens.map { normalize(it) }.filter { it.isNotEmpty() }

        if (nextNorm.isEmpty()) return Overlap(prev, 0)
        if (prevNorm.isEmpty()) return Overlap(incoming, 0)

        // 1. Exact normalized match -> prefer incoming (typically the finalized/SMART-polished version).
        if (prevNorm == nextNorm) return Overlap(incoming, nextNorm.size)

        // 2. Incoming is a fuller version that already starts with all of previous.
        if (nextNorm.size >= prevNorm.size && nextNorm.take(prevNorm.size) == prevNorm) {
            return Overlap(incoming, prevNorm.size)
        }

        // 2b. Cumulative SMART replacement guard: incoming starts with a slightly edited/re-formatted
        //     version of all of previous followed by new continuation speech.
        if (nextNorm.size > prevNorm.size && prevNorm.size >= 6) {
            val openingWindow = minOf(6, prevNorm.size)
            val prevOpening = prevNorm.take(openingWindow)
            val nextOpening = nextNorm.take(minOf(openingWindow + 2, nextNorm.size)).toSet()
            val openingHits = prevOpening.count { it in nextOpening }
            val requiredHits = if (openingWindow >= 5) 3 else 2
            if (openingHits >= requiredHits) {
                val headLen = minOf(nextNorm.size, (prevNorm.size * 1.15).toInt().coerceAtLeast(prevNorm.size))
                val headNorm = nextNorm.take(headLen)
                if (isLikelySameUtteranceRewrite(prevNorm, headNorm, threshold = 0.78)) {
                    return Overlap(incoming, prevNorm.size)
                }
            }
        }

        // 3. Previous already ends with incoming verbatim (normalized).
        if (nextNorm.size >= 2 && prevNorm.size >= nextNorm.size &&
            prevNorm.takeLast(nextNorm.size) == nextNorm
        ) {
            return Overlap(prev, nextNorm.size)
        }

        // 4. Full-utterance SMART rewrite guard (e.g. raw live preview vs SMART-polished fallback
        //    of the exact same speech where minor words/punctuation differ).
        if (isLikelySameUtteranceRewrite(prevNorm, nextNorm)) {
            return Overlap(incoming, minOf(prevNorm.size, nextNorm.size))
        }

        // 5. Trailing-utterance rewrite guard for multi-piece sessions where only the last piece
        //    was re-transcribed by fallback.
        if (prevNorm.size > nextNorm.size && nextNorm.size >= 4) {
            val tailLen = minOf(prevNorm.size, (nextNorm.size * 1.35).toInt().coerceAtLeast(nextNorm.size))
            val tailNorm = prevNorm.takeLast(tailLen)
            if (isLikelySameUtteranceRewrite(tailNorm, nextNorm, threshold = 0.78)) {
                val keepCount = (prevTokens.size - nextTokens.size).coerceAtLeast(0)
                val prefix = prevTokens.take(keepCount).joinToString(" ")
                return Overlap(append(prefix, incoming), nextNorm.size)
            }
        }

        // 6. Seam overlap stripping when joining distinct adjacent pieces.
        val seam = dropOverlap(
            previous = prev,
            next = incoming,
            window = overlapWindow,
            allowSingleWord = allowSingleWordOverlap,
            allowFuzzy = allowFuzzySeam
        )
        return Overlap(append(prev, seam.text), seam.wordsRemoved)
    }

    /**
     * Finds the longest prefix of [nextNorm] that matches a suffix of [prevNorm] despite minor
     * rewording differences (contractions, singular/plural, 1-word substitution or skip) caused
     * by SMART re-transcribing a 3-second replayed overlap.
     */
    private fun findFuzzySeamOverlapCount(prevNorm: List<String>, nextNorm: List<String>): Int {
        // First check contraction-expanded exact match (e.g. "it is good" vs "it's good").
        val prevExpanded = expandTokens(prevNorm)
        val nextExpanded = expandTokens(nextNorm)
        val maxExp = minOf(prevExpanded.size, nextExpanded.size)
        for (len in maxExp downTo 2) {
            val prevSlice = prevExpanded.subList(prevExpanded.size - len, prevExpanded.size)
            val nextSlice = nextExpanded.subList(0, len)
            if (prevSlice.indices.all { idx -> prevSlice[idx].word == nextSlice[idx].word }) {
                // Only cut on a whole original token boundary in nextNorm.
                val lastOrigIdx = nextSlice.last().origIndex
                val cutsWholeToken = (len == nextExpanded.size) || (nextExpanded[len].origIndex != lastOrigIdx)
                if (cutsWholeToken) {
                    return lastOrigIdx + 1
                }
            }
        }

        // Next check anchored fuzzy LCS overlap for 3+ word replay seams.
        val maxNextLen = nextNorm.size
        for (nextLen in maxNextLen downTo 3) {
            val nextPrefix = nextNorm.subList(0, nextLen)
            val minPrevLen = maxOf(2, nextLen - 2)
            val maxPrevLen = minOf(prevNorm.size, nextLen + 2)
            for (prevLen in maxPrevLen downTo minPrevLen) {
                val prevSuffix = prevNorm.subList(prevNorm.size - prevLen, prevNorm.size)
                // Anchor check: start of nextPrefix matches near start of prevSuffix, AND
                // end of nextPrefix matches near end of prevSuffix so we never eat unrelated text.
                val startAnchored = wordsMatchLoosely(prevSuffix[0], nextPrefix[0]) ||
                    (prevSuffix.size >= 2 && wordsMatchLoosely(prevSuffix[1], nextPrefix[0])) ||
                    (nextPrefix.size >= 2 && wordsMatchLoosely(prevSuffix[0], nextPrefix[1]))
                if (!startAnchored) continue
                val endAnchored = wordsMatchLoosely(prevSuffix.last(), nextPrefix.last()) ||
                    (prevSuffix.size >= 2 && wordsMatchLoosely(prevSuffix[prevSuffix.size - 2], nextPrefix.last()))
                if (!endAnchored) continue

                val matched = fuzzyLcsLength(prevSuffix, nextPrefix)
                val maxLen = maxOf(prevLen, nextLen)
                val edits = maxLen - matched
                val maxAllowedEdits = maxOf(1, nextLen / 3)
                val similarity = matched.toDouble() / maxLen.toDouble()
                val requiredSimilarity = if (nextLen <= 4) 0.72 else 0.70
                if (matched >= 2 && edits <= maxAllowedEdits && similarity >= requiredSimilarity) {
                    return nextLen
                }
            }
        }
        return 0
    }

    private data class ExpandedToken(val word: String, val origIndex: Int)

    private val contractionMap = mapOf(
        "its" to listOf("it", "is"),
        "im" to listOf("i", "am"),
        "ive" to listOf("i", "have"),
        "id" to listOf("i", "would"),
        "ill" to listOf("i", "will"),
        "dont" to listOf("do", "not"),
        "doesnt" to listOf("does", "not"),
        "didnt" to listOf("did", "not"),
        "cant" to listOf("can", "not"),
        "cannot" to listOf("can", "not"),
        "wont" to listOf("will", "not"),
        "isnt" to listOf("is", "not"),
        "arent" to listOf("are", "not"),
        "wasnt" to listOf("was", "not"),
        "werent" to listOf("were", "not"),
        "thats" to listOf("that", "is"),
        "theres" to listOf("there", "is"),
        "whats" to listOf("what", "is"),
        "youre" to listOf("you", "are"),
        "were" to listOf("we", "are"),
        "theyre" to listOf("they", "are"),
        "weve" to listOf("we", "have"),
        "youve" to listOf("you", "have"),
        "theyve" to listOf("they", "have"),
        "hes" to listOf("he", "is"),
        "shes" to listOf("she", "is"),
        "lets" to listOf("let", "us")
    )

    private fun expandTokens(normTokens: List<String>): List<ExpandedToken> {
        val out = ArrayList<ExpandedToken>(normTokens.size + 4)
        for (i in normTokens.indices) {
            val w = normTokens[i]
            if (w.isEmpty()) continue
            val expanded = contractionMap[w]
            if (expanded != null) {
                for (part in expanded) out.add(ExpandedToken(part, i))
            } else {
                out.add(ExpandedToken(w, i))
            }
        }
        return out
    }

    private fun wordsMatchLoosely(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        // Allow simple plural/tense or 1-char typo for words of length >= 4.
        if (a.length >= 4 && b.length >= 4 && kotlin.math.abs(a.length - b.length) <= 2) {
            if ((a + "s") == b || (b + "s") == a || (a + "es") == b || (b + "es") == a ||
                (a + "d") == b || (b + "d") == a || (a + "ed") == b || (b + "ed") == a
            ) {
                return true
            }
            if (kotlin.math.abs(a.length - b.length) <= 1 && isEditDistanceAtMostOne(a, b)) {
                return true
            }
        }
        return false
    }

    private fun isEditDistanceAtMostOne(a: String, b: String): Boolean {
        val lenA = a.length
        val lenB = b.length
        if (kotlin.math.abs(lenA - lenB) > 1) return false
        var i = 0
        var j = 0
        var diffs = 0
        while (i < lenA && j < lenB) {
            if (a[i] == b[j]) {
                i++
                j++
            } else {
                diffs++
                if (diffs > 1) return false
                when {
                    lenA > lenB -> i++
                    lenB > lenA -> j++
                    else -> {
                        i++
                        j++
                    }
                }
            }
        }
        if (i < lenA || j < lenB) diffs++
        return diffs <= 1
    }

    private fun fuzzyLcsLength(a: List<String>, b: List<String>): Int {
        var prev = IntArray(b.size + 1)
        var curr = IntArray(b.size + 1)
        for (i in 1..a.size) {
            val ai = a[i - 1]
            for (j in 1..b.size) {
                curr[j] = if (wordsMatchLoosely(ai, b[j - 1])) {
                    prev[j - 1] + 1
                } else {
                    maxOf(prev[j], curr[j - 1])
                }
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.size]
    }

    internal fun isLikelySameUtteranceRewrite(
        firstNorm: List<String>,
        secondNorm: List<String>,
        threshold: Double = 0.72
    ): Boolean {
        val minSize = minOf(firstNorm.size, secondNorm.size)
        val maxSize = maxOf(firstNorm.size, secondNorm.size)
        if (minSize < 4) return false
        val lengthRatio = minSize.toDouble() / maxSize.toDouble()
        if (lengthRatio < 0.55) return false

        val shared = if (maxSize <= 220) {
            longestCommonSubsequenceLength(firstNorm, secondNorm)
        } else {
            multisetOverlapCount(firstNorm, secondNorm)
        }
        return (shared.toDouble() / minSize.toDouble()) >= threshold
    }

    private fun longestCommonSubsequenceLength(a: List<String>, b: List<String>): Int {
        var prev = IntArray(b.size + 1)
        var curr = IntArray(b.size + 1)
        for (i in 1..a.size) {
            val ai = a[i - 1]
            for (j in 1..b.size) {
                curr[j] = if (ai == b[j - 1]) {
                    prev[j - 1] + 1
                } else {
                    maxOf(prev[j], curr[j - 1])
                }
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.size]
    }

    private fun multisetOverlapCount(a: List<String>, b: List<String>): Int {
        val counts = HashMap<String, Int>(a.size)
        for (w in a) counts[w] = (counts[w] ?: 0) + 1
        var matched = 0
        for (w in b) {
            val left = counts[w] ?: 0
            if (left > 0) {
                matched++
                counts[w] = left - 1
            }
        }
        return matched
    }

    private fun tokens(text: String): List<String> {
        return text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    }

    private fun normalize(word: String): String {
        return word.lowercase(Locale.US).replace(Regex("[^\\p{L}\\p{N}]"), "")
    }
}
