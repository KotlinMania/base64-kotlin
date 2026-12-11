// port-lint: tests engine/naive.rs
@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.engine.naive

import io.github.kotlinmania.base64.alphabet.Alphabet
import io.github.kotlinmania.base64.decode.DecodeError
import io.github.kotlinmania.base64.decode.DecodeSliceError
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.DecodeMetadata
import io.github.kotlinmania.base64.engine.DecodePaddingMode
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.INVALID_VALUE
import io.github.kotlinmania.base64.engine.generalpurpose.decode.completeQuadsLen
import io.github.kotlinmania.base64.engine.generalpurpose.decodeTable
import io.github.kotlinmania.base64.engine.generalpurpose.decodesuffix.decodeSuffix
import io.github.kotlinmania.base64.engine.generalpurpose.encodeTable
import io.github.kotlinmania.rustlang.core.mem.FieldSpec
import io.github.kotlinmania.rustlang.core.mem.PrimitiveLayouts
import io.github.kotlinmania.rustlang.core.mem.ReprKind
import io.github.kotlinmania.rustlang.core.mem.StructLayout
import io.github.kotlinmania.rustlang.core.mem.StructTypeLayout
import io.github.kotlinmania.rustlang.core.num.checkedSub
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.slice.chunksExact

/**
 * Comparatively simple implementation that can be used as something to compare against in tests
 */
public open class Naive(
    public var encodeTable: UByteArray,
    public var decodeTable: UByteArray,
    internal var config: NaiveConfig,
) : Engine<NaiveConfig, NaiveEstimate> {
    public open fun decodeByteIntoU32(offset: Int, byte: UByte): Result<UInt, DecodeError> {
        val decoded = this.decodeTable[byte.toInt()]
        if (decoded == INVALID_VALUE) {
            return Result.Err<UInt, DecodeError>(DecodeError.InvalidByte(offset, byte))
        }
        return Result.Ok<UInt, DecodeError>(decoded.toUInt())
    }

    public override fun internalEncode(input: List<UByte>, output: MutableList<UByte>): Int {
        // complete chunks first
        val LOW_SIX_BITS: UInt = 0x3Fu
        val rem = input.size % Naive.ENCODE_INPUT_CHUNK_SIZE
        // will never underflow
        val completeChunkLen = input.size - rem
        var inputIndex = 0
        var outputIndex = 0
        when (val matchVal = completeChunkLen.checkedSub(Naive.ENCODE_INPUT_CHUNK_SIZE)) {
            null -> {}
            else -> {
                val lastCompleteChunkIndex = matchVal
                while (inputIndex <= lastCompleteChunkIndex) {
                    val chunk = ((input).subList(inputIndex, inputIndex + Naive.ENCODE_INPUT_CHUNK_SIZE))
                    // populate low 24 bits from 3 bytes
                    val chunkInt: UInt = (chunk[0].toUInt()).shl(16u.toUByte()) or (chunk[1].toUInt()).shl(8u.toUByte()) or (chunk[2].toUInt())
                    // encode 4x 6-bit output bytes
                    output[outputIndex] = this.encodeTable[chunkInt.shr(18u.toUByte()).toInt()]
                    output[outputIndex + 1] = this.encodeTable[chunkInt.shr(12u.toUByte()).bitand(LOW_SIX_BITS).toInt()]
                    output[outputIndex + 2] = this.encodeTable[chunkInt.shr(6u.toUByte()).bitand(LOW_SIX_BITS).toInt()]
                    output[outputIndex + 3] = this.encodeTable[chunkInt.bitand(LOW_SIX_BITS).toInt()]
                    inputIndex += Naive.ENCODE_INPUT_CHUNK_SIZE
                    outputIndex += 4
                }
            }
        }
        // then leftovers
        if (rem == 2) {
            val chunk1 = ((input).subList(inputIndex, inputIndex + 2))
            // high six bits of chunk[0]
            output[outputIndex] = this.encodeTable[chunk1[0].shr(2u.toUByte()).toInt()]
            // bottom 2 bits of [0], high 4 bits of [1]
            output[outputIndex + 1] = this.encodeTable[(chunk1[0].shl(4u.toUByte()).bitor(chunk1[1].shr(4u.toUByte())).toUInt()).bitand(LOW_SIX_BITS).toInt()]
            // bottom 4 bits of [1], with the 2 bottom bits as zero
            output[outputIndex + 2] = this.encodeTable[(chunk1[1].shl(2u.toUByte()).toUInt()).bitand(LOW_SIX_BITS).toInt()]
            outputIndex += 3
        } else if (rem == 1) {
            val byte = input[inputIndex]
            output[outputIndex] = this.encodeTable[byte.shr(2u.toUByte()).toInt()]
            output[outputIndex + 1] = this.encodeTable[(byte.shl(4u.toUByte()).toUInt()).bitand(LOW_SIX_BITS).toInt()]
            outputIndex += 2
        }
        return outputIndex
    }

    public override fun internalDecodedLenEstimate(inputLen: Int): NaiveEstimate = NaiveEstimate.new(inputLen)

    public override fun internalDecode(input: List<UByte>, output: MutableList<UByte>, decodeEstimate: NaiveEstimate): Result<DecodeMetadata, DecodeSliceError> {
        val BOTTOM_BYTE: UInt = 0xFFu
        val completeNonterminalQuadsLen = when (val tryResult = completeQuadsLen(input, decodeEstimate.rem, output.size, this.decodeTable)) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(tryResult.errValue()) }
        for ((chunkIndex, chunk) in ((input).subList(0, completeNonterminalQuadsLen)).chunksExact(4).mapIndexed { index, item -> Pair(index, item) }) {
            val inputIndex = chunkIndex * 4
            val outputIndex = chunkIndex * 3
            val decodedInt: UInt = when (val tryResult = this.decodeByteIntoU32(inputIndex, chunk[0])) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue())) }.shl(18u.toUByte()) or when (val tryResult = this.decodeByteIntoU32(inputIndex + 1, chunk[1])) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue())) }.shl(12u.toUByte()) or when (val tryResult = this.decodeByteIntoU32(inputIndex + 2, chunk[2])) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue())) }.shl(6u.toUByte()) or when (val tryResult = this.decodeByteIntoU32(inputIndex + 3, chunk[3])) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(tryResult.errValue())) }
            output[outputIndex] = decodedInt.shr(16u.toUByte()).bitand(BOTTOM_BYTE).toUByte()
            output[outputIndex + 1] = decodedInt.shr(8u.toUByte()).bitand(BOTTOM_BYTE).toUByte()
            output[outputIndex + 2] = decodedInt.bitand(BOTTOM_BYTE).toUByte()
        }
        return decodeSuffix(input, completeNonterminalQuadsLen, output, completeNonterminalQuadsLen / 4 * 3, this.decodeTable, this.config.decodeAllowTrailingBits, this.config.decodePaddingMode)
    }

    public override fun config(): NaiveConfig = this.config

    public companion object {
        public val ENCODE_INPUT_CHUNK_SIZE: Int = 3

        public val DECODE_INPUT_CHUNK_SIZE: Int = 4

        public fun new(alphabet: Alphabet, config: NaiveConfig): Naive = Naive(encodeTable = encodeTable(alphabet), decodeTable = decodeTable(alphabet), config = config)
    }
}

public open class NaiveEstimate(
    /**
     * remainder from dividing input by `Naive.DECODE_CHUNK_SIZE`
     */
    public var rem: Int,
    /**
     * Length of input that is in complete `Naive.DECODE_CHUNK_SIZE`-length chunks
     */
    public var completeChunkLen: Int,
) : DecodeEstimate {
    public override fun decodedLenEstimate(): Int = ((this.completeChunkLen / 4) + ((if (this.rem > 0) 1 else 0))) * 3

    public companion object {
        public val TYPE_LAYOUT: StructTypeLayout<NaiveEstimate> =
            StructTypeLayout(
                StructLayout.compute(
                    name = "NaiveEstimate",
                    fields = listOf(
                        FieldSpec("rem", 4L, 4L),
                        FieldSpec("completeChunkLen", 4L, 4L),
                    ),
                    repr = ReprKind.RUST,
                ),
                { addr ->
                    NaiveEstimate(
                        (PrimitiveLayouts.USIZE32).readNative(addr),
                        (PrimitiveLayouts.USIZE32).readNative(addr + 4L),
                    )
                },
                { addr, value ->
                    (PrimitiveLayouts.USIZE32).writeNative(addr, value.rem)
                    (PrimitiveLayouts.USIZE32).writeNative(addr + 4L, value.completeChunkLen)
                },
            )

        public fun typeLayout(): StructTypeLayout<NaiveEstimate> = TYPE_LAYOUT

        public fun new(inputLen: Int): NaiveEstimate {
            val rem = inputLen % Naive.DECODE_INPUT_CHUNK_SIZE
            val completeChunkLen = inputLen - rem
            return NaiveEstimate(rem = rem, completeChunkLen = completeChunkLen)
        }
    }
}

public open class NaiveConfig(
    internal var encodePadding: Boolean,
    public var decodeAllowTrailingBits: Boolean,
    public var decodePaddingMode: DecodePaddingMode,
) : Config {
    public open fun clone(): NaiveConfig = NaiveConfig(encodePadding, decodeAllowTrailingBits, decodePaddingMode)

    override fun toString(): String = "NaiveConfig(encodePadding=$encodePadding, decodeAllowTrailingBits=$decodeAllowTrailingBits, decodePaddingMode=$decodePaddingMode)"

    public override fun encodePadding(): Boolean = this.encodePadding

    public companion object
}
