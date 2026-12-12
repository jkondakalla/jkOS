package net.jkos.tonearm.lessons

/**
 * Multiple choice graded on the watch, the same way the server's `mcq` kind grades it
 * (apps/sylibos/backend/src/kinds/index.js): one right index, or a set that must match exactly.
 * The server grades again when the answer reaches it and its verdict is the one kept; this is
 * so the watch can say right or wrong at once, offline.
 */
object Mcq {
    data class Result(val correct: Boolean, val score: Double)

    fun grade(correct: List<Int>, choice: List<Int>?): Result {
        if (choice == null) return Result(false, 0.0)
        val ok = choice.toSet() == correct.toSet()
        return Result(ok, if (ok) 1.0 else 0.0)
    }
}
