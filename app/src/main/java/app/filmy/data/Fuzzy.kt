package app.filmy.data

import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

/**
 * Typo-tolerant title matching (port of the web app's fuzzy.js).
 *  - Edit distance that counts a missing, extra, wrong or swapped letter as one mistake.
 *  - A "sound skeleton" so common English spellings of Indian titles match each other:
 *    aa/a, ee/i, oo/u, th/t, dh/d, bh/b, kh/k, gh/g, sh/s, ph/f, w/v, z/j, y/i, doubled letters.
 */
object Fuzzy {
    private val marks = Regex("\\p{M}+")
    private val nonAlnum = Regex("[^a-z0-9]+")

    fun normalize(s: String?): String =
        Normalizer.normalize((s ?: "").lowercase(), Normalizer.Form.NFD)
            .replace(marks, "")
            .replace("&", " and ")
            .replace(nonAlnum, " ")
            .trim()
            .removePrefix("the ")

    fun skeleton(s: String): String = s
        .replace("ph", "f")
        .replace(Regex("([bcdgjkpstr])h"), "$1")
        .replace(Regex("aa+"), "a")
        .replace(Regex("ee+"), "i")
        .replace(Regex("oo+"), "u")
        .replace("ck", "k")
        .replace("q", "k")
        .replace("w", "v")
        .replace("z", "j")
        .replace("y", "i")
        .replace(Regex("([a-z])\\1+"), "$1")

    /** Optimal string alignment distance (Damerau–Levenshtein with adjacent swaps). */
    fun distance(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        if (m == 0) return n
        if (n == 0) return m
        var prev2: IntArray? = null
        var prev = IntArray(n + 1) { it }
        for (i in 1..m) {
            val cur = IntArray(n + 1)
            cur[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = min(min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + cost)
                if (prev2 != null && i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = min(v, prev2[j - 2] + 1)
                cur[j] = v
            }
            prev2 = prev
            prev = cur
        }
        return prev[n]
    }

    private fun sim(a: String, b: String): Double =
        if (a.isEmpty() || b.isEmpty()) 0.0 else 1.0 - distance(a, b).toDouble() / max(a.length, b.length)

    /** How closely what was typed matches a title, 0–1. */
    fun titleScore(query: String, title: String): Double {
        val q = normalize(query)
        val t = normalize(title)
        if (q.isEmpty() || t.isEmpty()) return 0.0
        if (q == t) return 1.0
        var best = 0.0
        for ((x, y) in listOf(q to t, skeleton(q) to skeleton(t))) {
            val xs = x.replace(" ", "")
            val ys = y.replace(" ", "")
            best = max(best, sim(xs, ys))
            // Typed the beginning of a longer title ("interstel" -> "Interstellar").
            if (ys.length > xs.length && xs.length >= 4) best = max(best, sim(xs, ys.take(xs.length)) * 0.96)
            // Word by word, for titles with the words in a different order or extra words.
            val xw = x.split(" ").filter { it.isNotEmpty() }
            val yw = y.split(" ").filter { it.isNotEmpty() }
            if (xw.isEmpty() || yw.isEmpty()) continue
            val avg = xw.sumOf { w -> yw.maxOf { v -> sim(w, v) } } / xw.size
            val coverage = min(1.0, xw.size.toDouble() / yw.size)
            best = max(best, avg * (0.85 + 0.1 * coverage))
        }
        return best
    }

    fun <T> rank(query: String, items: List<T>, min: Double = 0.6, key: (T) -> String): List<Pair<T, Double>> =
        items.map { it to titleScore(query, key(it)) }
            .filter { it.second >= min }
            .sortedByDescending { it.second }

    /** Shorter search terms that still contain the user's intent when a word is misspelt. */
    fun looserQueries(query: String): List<String> {
        val words = normalize(query).split(" ").filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        val trimmed = words.joinToString(" ") { if (it.length > 4) it.take(max(3, Math.ceil(it.length * 0.6).toInt())) else it }
        if (trimmed.isNotEmpty() && trimmed != words.joinToString(" ")) out.add(trimmed)
        val longest = words.maxByOrNull { it.length }
        if (longest != null && longest.length >= 5) {
            val stem = longest.take(4)
            if (stem !in out) out.add(stem)
        }
        return out
    }
}
