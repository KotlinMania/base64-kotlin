// port-lint: tests engine/general_purpose/decode.rs
package io.github.kotlinmania.base64.engine.generalpurpose.decode

import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.core.U128
import io.github.kotlinmania.rustlang.core.mem.PrimitiveLayouts

public class DecodeInlineTests {
    @kotlin.test.Test
    public fun decodeChunk8WritesOnly6Bytes() {
        val input = "Zm9vYmFy".encodeToByteArray()
        // "foobar"
        val output = mutableListOf(0u.toUByte(), 1u.toUByte(), 2u.toUByte(), 3u.toUByte(), 4u.toUByte(), 5u.toUByte(), 6u.toUByte(), 7u.toUByte())
        decodeChunk8(input, 0, STANDARD.decodeTable, output.toMutableList()).unwrap()
        check(Vec.from(listOf(102u.toUByte(), 111u.toUByte(), 111u.toUByte(), 98u.toUByte(), 97u.toUByte(), 114u.toUByte(), 6, 7), PrimitiveLayouts.U8) == output)
    }

    @kotlin.test.Test
    public fun decodeChunk4WritesOnly3Bytes() {
        val input = "Zm9v".encodeToByteArray()
        // "foobar"
        val output = mutableListOf(0u.toUByte(), 1u.toUByte(), 2u.toUByte(), 3u.toUByte())
        decodeChunk4(input, 0, STANDARD.decodeTable, output.toMutableList()).unwrap()
        check(Vec.from(listOf(102u.toUByte(), 111u.toUByte(), 111u.toUByte(), 3), PrimitiveLayouts.U8) == output)
    }

    @kotlin.test.Test
    public fun estimateShortLengths() {
        for ((range, decodedLenEstimate) in listOf(Pair(0..0, 0), Pair(1..4, 3), Pair(5..8, 6), Pair(9..12, 9), Pair(13..16, 12), Pair(17..20, 15))) {
            for (encodedLen in range) {
                val estimate = GeneralPurposeEstimate.new(encodedLen)
                check(decodedLenEstimate == estimate.decodedLenEstimate())
            }
        }
    }

    @kotlin.test.Test
    public fun estimateViaU128Inflation() {
        // cover both ends of Int
        (0 until 1000).chain(Int.MAX_VALUE - 1000..Int.MAX_VALUE).forEach({ encodedLen ->
            // inflate to 128 bit type to be able to safely use the easy formulas
            val len128 = U128.fromLong(encodedLen.toLong())
            val estimate = GeneralPurposeEstimate.new(encodedLen)
            check((len128 + U128(0x0uL, 0x3uL)) / U128(0x0uL, 0x4uL) * U128(0x0uL, 0x3uL) == U128.fromInt(estimate.conservativeDecodedLen))
        })
    }
}
