package com.example.voiceinputlab.core.text

/**
 * Word Error Rate (WER) utilities. Text is normalized before comparison:
 * lowercase, punctuation removed (word-internal apostrophes kept), whitespace collapsed.
 */
object Wer {
    private val NON_WORD = Regex("[^a-z0-9'\\s]")
    private val MULTI_SPACE = Regex("\\s+")

    fun normalize(text: String): String =
        text.lowercase()
            .replace('’', '\'')
            .replace(NON_WORD, " ")
            .replace(MULTI_SPACE, " ")
            .trim()

    fun words(text: String): List<String> {
        val normalized = normalize(text)
        return if (normalized.isEmpty()) emptyList() else normalized.split(' ')
    }

    /**
     * Returns (substitutions + deletions + insertions) / reference word count.
     * If the reference is empty, returns 1.0 when the hypothesis is non-empty, else 0.0.
     */
    fun wordErrorRate(reference: String, hypothesis: String): Float {
        val ref = words(reference)
        val hyp = words(hypothesis)
        if (ref.isEmpty()) return if (hyp.isEmpty()) 0f else 1f
        return editDistance(ref, hyp).toFloat() / ref.size
    }

    fun editDistance(ref: List<String>, hyp: List<String>): Int {
        var previous = IntArray(hyp.size + 1) { it }
        var current = IntArray(hyp.size + 1)
        for (i in 1..ref.size) {
            current[0] = i
            for (j in 1..hyp.size) {
                val substitution = previous[j - 1] + if (ref[i - 1] == hyp[j - 1]) 0 else 1
                val deletion = previous[j] + 1
                val insertion = current[j - 1] + 1
                current[j] = minOf(substitution, deletion, insertion)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[hyp.size]
    }
}
