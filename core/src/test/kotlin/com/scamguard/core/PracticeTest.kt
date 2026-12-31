package com.scamguard.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PracticeTest {
    @Test fun scoreRunsFromZeroToHundred() {
        assertEquals(0, Drill.score(emptyList()))
        assertEquals(100, Drill.score(List(4) { Answer.SAFE }))
        assertEquals(0, Drill.score(List(4) { Answer.DANGEROUS }))
        assertEquals(62, Drill.score(listOf(Answer.SAFE, Answer.SAFE, Answer.RISKY, Answer.DANGEROUS)))
    }

    @Test fun codeWordIgnoresCaseSpacesAndPunctuation() {
        assertTrue(CodeWord.matches("Neela Aam", " neela-aam. "))
        assertTrue(CodeWord.matches("नीला आम", "नीलाआम"))
    }

    @Test fun codeWordKeepsHindiVowelSigns() = assertFalse(CodeWord.matches("नीला आम", "नील आम"))

    @Test fun wrongEmptyOrTooShortWordNeverMatches() {
        assertFalse(CodeWord.matches("neela aam", "peela aam"))
        assertFalse(CodeWord.matches("", ""))
        assertFalse(CodeWord.matches("abc", "abc"))
        assertFalse(CodeWord.usable(" . - "))
    }
}
