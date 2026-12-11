// port-lint: source engine/general_purpose/decode.rs
@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.engine.generalpurpose.decode

import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.decode.DecodeError
import io.github.kotlinmania.base64.decode.DecodeSliceError
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.DecodeMetadata
import io.github.kotlinmania.base64.engine.DecodePaddingMode
import io.github.kotlinmania.base64.engine.generalpurpose.INVALID_VALUE
import io.github.kotlinmania.base64.engine.generalpurpose.decodesuffix.decodeSuffix
import io.github.kotlinmania.rustlang.core.mem.FieldSpec
import io.github.kotlinmania.rustlang.core.mem.PrimitiveLayouts
import io.github.kotlinmania.rustlang.core.mem.ReprKind
import io.github.kotlinmania.rustlang.core.mem.StructLayout
import io.github.kotlinmania.rustlang.core.mem.StructTypeLayout
import io.github.kotlinmania.rustlang.core.num.saturatingSub
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.slice.chunksExact

public open class GeneralPurposeEstimate(
    /**
     * input len % 4
     */
    public var rem: Int,
    public var conservativeDecodedLen: Int,
) : DecodeEstimate {
    public override fun decodedLenEstimate(): Int = this.conservativeDecodedLen

    public companion object {
        public val TYPE_LAYOUT: StructTypeLayout<GeneralPurposeEstimate> =
            StructTypeLayout(
                StructLayout.compute(
                    name = "GeneralPurposeEstimate",
                    fields = listOf(
                        FieldSpec("rem", 4L, 4L),
                        FieldSpec("conservativeDecodedLen", 4L, 4L),
                    ),
                    repr = ReprKind.RUST,
                ),
                { addr ->
                    GeneralPurposeEstimate(
                        (PrimitiveLayouts.USIZE32).readNative(addr),
                        (PrimitiveLayouts.USIZE32).readNative(addr + 4L),
                    )
                },
                { addr, value ->
                    (PrimitiveLayouts.USIZE32).writeNative(addr, value.rem)
                    (PrimitiveLayouts.USIZE32).writeNative(addr + 4L, value.conservativeDecodedLen)
                },
            )

        public fun typeLayout(): StructTypeLayout<GeneralPurposeEstimate> = TYPE_LAYOUT

        public fun new(encodedLen: Int): GeneralPurposeEstimate {
            val rem = encodedLen % 4
            return GeneralPurposeEstimate(rem = rem, conservativeDecodedLen = (encodedLen / 4 + (if (rem > 0) 1 else 0)) * 3)
        }
    }
}

// We're on the fragile edge of compiler heuristics here. If this is not inlined, slow. If this is
// inlined(always), a different slow. plain ol' inline makes the benchmarks happiest at the moment,
// but this is fragile and the best setting changes with only minor code modifications.

/**
 * Helper to avoid duplicating numChunks calculation, which is costly on short inputs.
 * Returns the decode metadata, or an error.
 */
public fun decodeHelper(input: List<UByte>, estimate: GeneralPurposeEstimate, output: MutableList<UByte>, decodeTable: UByteArray, decodeAllowTrailingBits: Boolean, paddingMode: DecodePaddingMode): Result<DecodeMetadata, DecodeSliceError> {
    val UNROLLED_INPUT_CHUNK_SIZE: Int = 32
    val UNROLLED_OUTPUT_CHUNK_SIZE: Int = UNROLLED_INPUT_CHUNK_SIZE / 4 * 3
    val inputCompleteNonterminalQuadsLen = when (val tryResult = completeQuadsLen(input, estimate.rem, output.size, decodeTable)) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(tryResult.errValue()) }
    val inputCompleteQuadsAfterUnrolledChunksLen = inputCompleteNonterminalQuadsLen % UNROLLED_INPUT_CHUNK_SIZE
    val inputUnrolledLoopLen = inputCompleteNonterminalQuadsLen - inputCompleteQuadsAfterUnrolledChunksLen
    // chunks of 32 bytes
    for ((chunkIndex, chunk) in ((input).subList(0, inputUnrolledLoopLen)).chunksExact(UNROLLED_INPUT_CHUNK_SIZE).mapIndexed { index, item -> Pair(index, item) }) {
        val inputIndex = chunkIndex * UNROLLED_INPUT_CHUNK_SIZE
        val chunkOutput = output.subList(chunkIndex * UNROLLED_OUTPUT_CHUNK_SIZE, (chunkIndex + 1) * UNROLLED_OUTPUT_CHUNK_SIZE)
        when (val tryResult = decodeChunk8(((chunk).subList(0, 8)), inputIndex, decodeTable, chunkOutput.subList(0, 6))) {
            is Result.Ok<*, *> -> tryResult.okValue()
            is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue()))
        }
        when (val tryResult = decodeChunk8(((chunk).subList(8, 16)), inputIndex + 8, decodeTable, chunkOutput.subList(6, 12))) {
            is Result.Ok<*, *> -> tryResult.okValue()
            is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue()))
        }
        when (val tryResult = decodeChunk8(((chunk).subList(16, 24)), inputIndex + 16, decodeTable, chunkOutput.subList(12, 18))) {
            is Result.Ok<*, *> -> tryResult.okValue()
            is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue()))
        }
        when (val tryResult = decodeChunk8(((chunk).subList(24, 32)), inputIndex + 24, decodeTable, chunkOutput.subList(18, 24))) {
            is Result.Ok<*, *> -> tryResult.okValue()
            is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue()))
        }
    }
    // remaining quads, except for the last possibly partial one, as it may have padding
    val outputUnrolledLoopLen = inputUnrolledLoopLen / 4 * 3
    val outputCompleteQuadLen = inputCompleteNonterminalQuadsLen / 4 * 3
    run {
        val outputAfterUnroll = output.subList(outputUnrolledLoopLen, outputCompleteQuadLen)
        for ((chunkIndex1, chunk1) in ((input).subList(inputUnrolledLoopLen, inputCompleteNonterminalQuadsLen)).chunksExact(4).mapIndexed { index, item -> Pair(index, item) }) {
            val chunkOutput1 = outputAfterUnroll.subList(chunkIndex1 * 3, chunkIndex1 * 3 + 3)
            when (val tryResult = decodeChunk4(chunk1, inputUnrolledLoopLen + chunkIndex1 * 4, decodeTable, chunkOutput1)) {
                is Result.Ok<*, *> -> tryResult.okValue()
                is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue()))
            }
        }
    }
    return decodeSuffix(input, inputCompleteNonterminalQuadsLen, output, outputCompleteQuadLen, decodeTable, decodeAllowTrailingBits, paddingMode)
}

/**
 * Returns the length of complete quads, except for the last one, even if it is complete.
 *
 * Returns an error if the output len is not big enough for decoding those complete quads, or if
 * the input % 4 == 1, and that last byte is an invalid value other than a pad byte.
 *
 * - `input` is the base64 input
 * - `inputLenRem` is input len % 4
 * - `outputLen` is the length of the output slice
 */
public fun completeQuadsLen(input: List<UByte>, inputLenRem: Int, outputLen: Int, decodeTable: UByteArray): Result<Int, DecodeSliceError> {
    check(input.size % 4 == inputLenRem)
    // detect a trailing invalid byte, like a newline, as a user convenience
    if (inputLenRem == 1) {
        val lastByte = input[input.size - 1]
        // exclude pad bytes; might be part of padding that extends from earlier in the input
        if (lastByte != PAD_BYTE && decodeTable[lastByte.toInt()] == INVALID_VALUE) {
            return Result.Err<Int, DecodeSliceError>(DecodeSliceError.from(DecodeError.InvalidByte(input.size - 1, lastByte)))
        }
    }
    // skip last quad, even if it's complete, as it may have padding
    val inputCompleteNonterminalQuadsLen = input.size.saturatingSub(inputLenRem).saturatingSub((if (inputLenRem == 0) 1 else 0) * 4)
    check(input.isEmpty() || (1..4).contains((input.size - inputCompleteNonterminalQuadsLen)))
    // check that everything except the last quad handled by decodeSuffix will fit
    if (outputLen < inputCompleteNonterminalQuadsLen / 4 * 3) {
        return Result.Err<Int, DecodeSliceError>(DecodeSliceError.OutputSliceTooSmall)
    }
    return Result.Ok<Int, DecodeSliceError>(inputCompleteNonterminalQuadsLen)
}

// yes, really inline (worth 30-50% speedup)

/**
 * Decode 8 bytes of input into 6 bytes of output.
 *
 * `input` is the 8 bytes to decode.
 * `indexAtStartOfInput` is the offset in the overall input (used for reporting errors
 * accurately)
 * `decodeTable` is the lookup table for the particular base64 alphabet.
 * `output` will have its first 6 bytes overwritten
 */
internal fun decodeChunk8(input: List<UByte>, indexAtStartOfInput: Int, decodeTable: UByteArray, output: MutableList<UByte>): Result<Unit, DecodeError> {
    val morsel = decodeTable[input[0].toInt()]
    if (morsel == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput, input[0]))
    }
    var accum = morsel.toULong() shl 58
    val morsel1 = decodeTable[input[1].toInt()]
    if (morsel1 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 1, input[1]))
    }
    accum = accum or (morsel1.toULong() shl 52)
    val morsel2 = decodeTable[input[2].toInt()]
    if (morsel2 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 2, input[2]))
    }
    accum = accum or (morsel2.toULong() shl 46)
    val morsel3 = decodeTable[input[3].toInt()]
    if (morsel3 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 3, input[3]))
    }
    accum = accum or (morsel3.toULong() shl 40)
    val morsel4 = decodeTable[input[4].toInt()]
    if (morsel4 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 4, input[4]))
    }
    accum = accum or (morsel4.toULong() shl 34)
    val morsel5 = decodeTable[input[5].toInt()]
    if (morsel5 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 5, input[5]))
    }
    accum = accum or (morsel5.toULong() shl 28)
    val morsel6 = decodeTable[input[6].toInt()]
    if (morsel6 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 6, input[6]))
    }
    accum = accum or (morsel6.toULong() shl 22)
    val morsel7 = decodeTable[input[7].toInt()]
    if (morsel7 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 7, input[7]))
    }
    accum = accum or (morsel7.toULong() shl 16)
    run { val dstTmp0 = output; val srcTmp0 = ((run { val rawBits = accum; ubyteArrayOf((rawBits shr 56).toUByte(), (rawBits shr 48).toUByte(), (rawBits shr 40).toUByte(), (rawBits shr 32).toUByte(), (rawBits shr 24).toUByte(), (rawBits shr 16).toUByte(), (rawBits shr 8).toUByte(), rawBits.toUByte()) }).sliceArray(0 until 6)); for (idxTmp0 in srcTmp0.indices) dstTmp0[idxTmp0] = srcTmp0[idxTmp0] }
    return Result.Ok<Unit, DecodeError>(Unit)
}

/**
 * Like [decodeChunk8] but for 4 bytes of input and 3 bytes of output.
 */
internal fun decodeChunk4(input: List<UByte>, indexAtStartOfInput: Int, decodeTable: UByteArray, output: MutableList<UByte>): Result<Unit, DecodeError> {
    val morsel = decodeTable[input[0].toInt()]
    if (morsel == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput, input[0]))
    }
    var accum = morsel.toUInt() shl 26
    val morsel1 = decodeTable[input[1].toInt()]
    if (morsel1 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 1, input[1]))
    }
    accum = accum or (morsel1.toUInt() shl 20)
    val morsel2 = decodeTable[input[2].toInt()]
    if (morsel2 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 2, input[2]))
    }
    accum = accum or (morsel2.toUInt() shl 14)
    val morsel3 = decodeTable[input[3].toInt()]
    if (morsel3 == INVALID_VALUE) {
        return Result.Err<Unit, DecodeError>(DecodeError.InvalidByte(indexAtStartOfInput + 3, input[3]))
    }
    accum = accum or (morsel3.toUInt() shl 8)
    run { val dstTmp1 = output; val srcTmp1 = ((run { val rawBits = accum; ubyteArrayOf((rawBits shr 24).toUByte(), (rawBits shr 16).toUByte(), (rawBits shr 8).toUByte(), rawBits.toUByte()) }).sliceArray(0 until 3)); for (idxTmp1 in srcTmp1.indices) dstTmp1[idxTmp1] = srcTmp1[idxTmp1] }
    return Result.Ok<Unit, DecodeError>(Unit)
}
