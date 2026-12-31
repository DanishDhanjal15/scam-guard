package com.scamguard.core

import java.text.Normalizer

/** How safe an answer in a practice call was. The order matches the order of the texts in the resources. */
enum class Answer(val points: Int) { SAFE(2), RISKY(1), DANGEROUS(0) }

/** Practice only: nothing here creates events, alerts or SMS. */
object Drill {
    /** 0 to 100. No answers counts as 0. */
    fun score(answers: List<Answer>): Int =
        if (answers.isEmpty()) 0 else answers.sumOf { it.points } * 100 / (answers.size * Answer.SAFE.points)
}

object CodeWord {
    const val MIN_LENGTH = 4

    /** Spoken words are typed differently each time, so case, spaces and punctuation do not count. */
    private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        .filter { it.isLetterOrDigit() || Character.getType(it).let { t -> t == Character.NON_SPACING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt() } }

    fun usable(word: String) = plain(word).length >= MIN_LENGTH

    fun matches(saved: String, said: String) = usable(saved) && plain(saved) == plain(said)
}
