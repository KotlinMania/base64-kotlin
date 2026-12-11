@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.engine.generalpurpose

import io.github.kotlinmania.base64.alphabet.Alphabet

/**
 * Returns a table mapping a 6-bit index to the ASCII byte encoding of the index
 */
public fun encodeTable(alphabet: Alphabet): UByteArray {
    // the encode table is just the alphabet:
    // 6-bit index lookup -> printable byte
    val encodeTable = UByteArray(64) { 0u.toUByte() }
    run {
        var index = 0
        while (index < 64) {
            encodeTable[index] = alphabet.symbols[index]
            index += 1
        }
    }
    return encodeTable
}

/**
 * Returns a table mapping base64 bytes as the lookup index to either:
 * - [INVALID_VALUE] for bytes that aren't members of the alphabet
 * - a byte whose lower 6 bits are the value that was encoded into the index byte
 */
public fun decodeTable(alphabet: Alphabet): UByteArray {
    val decodeTable = UByteArray(256) { INVALID_VALUE }
    // Since the table is full of `INVALID_VALUE` already, we only need to overwrite
    // the parts that are valid.
    var index = 0
    while (index < 64) {
        // The index in the alphabet is the 6-bit value we care about.
        // Since the index is in 0-63, it is safe to cast to u8.
        decodeTable[alphabet.symbols[index].toInt()] = index.toUByte()
        index += 1
    }
    return decodeTable
}

internal fun readU64(s: List<UByte>): ULong =
    run {
        val bytesTmp0 = ((s).subList(0, 8))
        ((bytesTmp0[0].toULong() shl 56) or (bytesTmp0[1].toULong() shl 48) or (bytesTmp0[2].toULong() shl 40) or (bytesTmp0[3].toULong() shl 32) or (bytesTmp0[4].toULong() shl 24) or (bytesTmp0[5].toULong() shl 16) or (bytesTmp0[6].toULong() shl 8) or bytesTmp0[7].toULong())
    }
