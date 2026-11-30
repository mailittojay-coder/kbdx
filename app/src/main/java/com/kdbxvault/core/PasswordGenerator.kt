package com.kdbxvault.core

import java.security.SecureRandom
import kotlin.math.ln
import kotlin.math.roundToInt

/** KeePassX-style random password generator. */
object PasswordGenerator {

    const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    const val DIGITS = "0123456789"
    const val SPECIAL = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
    const val LOOK_ALIKE = "Il1|O0B8G6S5Z2"

    data class Options(
        val length: Int = 20,
        val upper: Boolean = true,
        val lower: Boolean = true,
        val digits: Boolean = true,
        val special: Boolean = false,
        val excludeLookAlike: Boolean = true,
        /** Make sure at least one character of every selected group is used. */
        val everyGroup: Boolean = true,
    )

    private val random = SecureRandom()

    private fun groups(o: Options): List<String> {
        val raw = buildList {
            if (o.upper) add(UPPER)
            if (o.lower) add(LOWER)
            if (o.digits) add(DIGITS)
            if (o.special) add(SPECIAL)
        }
        return raw.map { g -> if (o.excludeLookAlike) g.filter { it !in LOOK_ALIKE } else g }
            .filter { it.isNotEmpty() }
    }

    fun generate(o: Options): String {
        val groups = groups(o)
        if (groups.isEmpty() || o.length <= 0) return ""
        val all = groups.joinToString("")
        val chars = CharArray(o.length) { all[random.nextInt(all.length)] }
        if (o.everyGroup && o.length >= groups.size) {
            // Put one char from each group at distinct random positions.
            val positions = (0 until o.length).shuffled(random).take(groups.size)
            groups.forEachIndexed { i, g -> chars[positions[i]] = g[random.nextInt(g.length)] }
        }
        return String(chars)
    }

    /** Entropy in bits of a password made by this generator. */
    fun entropyBits(o: Options): Int {
        val n = groups(o).sumOf { it.length }
        if (n <= 1) return 0
        return (o.length * ln(n.toDouble()) / ln(2.0)).roundToInt()
    }

    /** Rough strength estimate of an arbitrary password, in bits (KeePassX shows this). */
    fun estimateBits(pw: String): Int {
        if (pw.isEmpty()) return 0
        var pool = 0
        if (pw.any { it.isLowerCase() }) pool += 26
        if (pw.any { it.isUpperCase() }) pool += 26
        if (pw.any { it.isDigit() }) pool += 10
        if (pw.any { !it.isLetterOrDigit() && it.code < 128 }) pool += 33
        if (pw.any { it.code >= 128 }) pool += 100
        // Penalise repeated characters a little.
        val unique = pw.toSet().size.toDouble() / pw.length
        val bits = pw.length * ln(pool.coerceAtLeast(2).toDouble()) / ln(2.0) * (0.5 + unique / 2)
        return bits.roundToInt()
    }

    fun strengthLabel(bits: Int): String = when {
        bits < 40 -> "Poor"
        bits < 65 -> "Weak"
        bits < 100 -> "Good"
        else -> "Excellent"
    }
}
