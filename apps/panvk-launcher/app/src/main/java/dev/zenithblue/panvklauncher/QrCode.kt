// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

/**
 * A QR code (ISO/IEC 18004) for one short text. Always version 5, error correction L, byte mode and mask 0: one block of data, and
 * room for [MAX] bytes. The standard wants the best of 8 masks, but a reader takes every one.
 */
internal object QrCode {
    const val SIZE = 37
    const val MAX = 106
    private const val DATA = 108
    private const val CHECK = 26
    private const val FORMAT = 0b111011111000100 // level L, mask 0, with its own checksum

    /** Rows of dark modules, without the white border of 4 modules that a reader needs. */
    fun encode(text: String): Array<BooleanArray> {
        val dark = Array(SIZE) { BooleanArray(SIZE) }
        val fixed = Array(SIZE) { BooleanArray(SIZE) }
        fun set(row: Int, col: Int, on: Boolean) { dark[row][col] = on; fixed[row][col] = true }
        fun square(row: Int, col: Int, radius: Int, light: Int) {
            for (r in -radius..radius) for (c in -radius..radius) if (row + r in 0 until SIZE && col + c in 0 until SIZE) {
                val ring = maxOf(Math.abs(r), Math.abs(c))
                set(row + r, col + c, ring != light && ring != 4)
            }
        }
        for (i in 0 until SIZE) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
        square(3, 3, 4, 2); square(3, SIZE - 4, 4, 2); square(SIZE - 4, 3, 4, 2)
        square(SIZE - 7, SIZE - 7, 2, 1)
        for (i in 0 until 15) {
            val on = FORMAT shr i and 1 == 1
            when { i < 6 -> set(i, 8, on); i < 8 -> set(i + 1, 8, on); i == 8 -> set(8, 7, on); else -> set(8, 14 - i, on) }
            if (i < 8) set(8, SIZE - 1 - i, on) else set(SIZE - 15 + i, 8, on)
        }
        set(SIZE - 8, 8, true)

        val bytes = codewords(text.toByteArray())
        var bit = 0
        var up = true
        for (right in intArrayOf(36, 34, 32, 30, 28, 26, 24, 22, 20, 18, 16, 14, 12, 10, 8, 5, 3, 1)) {
            for (row in if (up) SIZE - 1 downTo 0 else 0 until SIZE) for (col in right downTo right - 1) if (!fixed[row][col]) {
                val on = bit < bytes.size * 8 && bytes[bit / 8] shr (7 - bit % 8) and 1 == 1
                dark[row][col] = on != ((row + col) % 2 == 0)
                bit++
            }
            up = !up
        }
        return dark
    }

    /** Mode 4 (bytes), the length, the text, filling, and then the Reed-Solomon checksum. */
    private fun codewords(text: ByteArray): IntArray {
        require(text.size <= MAX) { "Too long for the QR code" }
        val out = IntArray(DATA + CHECK)
        val half = intArrayOf(4, text.size shr 4, text.size and 15) + text.flatMap { listOf(it.toInt() shr 4 and 15, it.toInt() and 15) } + 0
        for (i in half.indices) out[i / 2] = out[i / 2] or (half[i] shl if (i % 2 == 0) 4 else 0)
        for (i in half.size / 2 until DATA) out[i] = if ((i - half.size / 2) % 2 == 0) 0xEC else 0x11

        fun times(a: Int, b: Int): Int {
            var product = 0
            for (i in 7 downTo 0) product = (product shl 1 xor (product shr 7) * 0x11D) xor (b shr i and 1) * a
            return product
        }
        val generator = IntArray(CHECK).also { it[CHECK - 1] = 1 }
        var root = 1
        repeat(CHECK) {
            for (i in 0 until CHECK) generator[i] = times(generator[i], root) xor if (i + 1 < CHECK) generator[i + 1] else 0
            root = times(root, 2)
        }
        val rest = IntArray(CHECK)
        for (i in 0 until DATA) {
            val factor = out[i] xor rest[0]
            rest.copyInto(rest, 0, 1)
            rest[CHECK - 1] = 0
            for (k in 0 until CHECK) rest[k] = rest[k] xor times(generator[k], factor)
        }
        rest.copyInto(out, DATA)
        return out
    }
}
