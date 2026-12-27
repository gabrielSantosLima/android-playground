package com.example.voiceinputlab.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class WerTest {

    @Test
    fun normalize_lowercasesAndStripsPunctuation() {
        assertEquals(
            "and so my fellow americans ask not what your country can do for you",
            Wer.normalize("And so, my fellow Americans: ask not what your country can do for you?"),
        )
        assertEquals("don't stop", Wer.normalize("  Don’t   STOP! "))
    }

    @Test
    fun wordErrorRate_isZeroForIdenticalTextIgnoringCaseAndPunctuation() {
        val reference = "And so my fellow Americans, ask not what your country can do for you."
        val hypothesis = "and so my fellow americans ask not what your country can do for you"
        assertEquals(0f, Wer.wordErrorRate(reference, hypothesis), 0f)
    }

    @Test
    fun wordErrorRate_countsSubstitutionsDeletionsAndInsertions() {
        val reference = "the quick brown fox jumps over the lazy dog"
        // "quick" -> "quack" (1 substitution), "brown" removed (1 deletion), "very" inserted (1 insertion).
        val hypothesis = "the quack fox very jumps over the lazy dog"
        assertEquals(3, Wer.editDistance(Wer.words(reference), Wer.words(hypothesis)))
        assertEquals(3f / 9f, Wer.wordErrorRate(reference, hypothesis), 1e-6f)
    }

    @Test
    fun wordErrorRate_handlesEmptyInputs() {
        assertEquals(0f, Wer.wordErrorRate("", ""), 0f)
        assertEquals(1f, Wer.wordErrorRate("", "unexpected"), 0f)
        assertEquals(1f, Wer.wordErrorRate("expected", ""), 0f)
    }
}
