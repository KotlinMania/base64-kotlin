@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.engine.generalpurpose

import io.github.kotlinmania.base64.alphabet.Alphabet
import io.github.kotlinmania.base64.decode.DecodeSliceError
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeMetadata
import io.github.kotlinmania.base64.engine.DecodePaddingMode
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.decode.GeneralPurposeEstimate
import io.github.kotlinmania.base64.engine.generalpurpose.decode.decodeHelper
import io.github.kotlinmania.rustlang.core.num.saturatingSub
import io.github.kotlinmania.rustlang.core.result.Result

public typealias DecodeEstimate = GeneralPurposeEstimate

/**
 * A general-purpose base64 engine.
 *
 * - It uses no vector CPU instructions, so it will work on any system.
 * - It is reasonably fast (~2-3GiB/s).
 * - It is not constant-time, though, so it is vulnerable to timing side-channel attacks. For loading cryptographic keys, etc, it is suggested to use the forthcoming constant-time implementation.
 */
public open class GeneralPurpose(
    public var encodeTable: UByteArray,
    public var decodeTable: UByteArray,
    internal var config: GeneralPurposeConfig,
) : Engine<GeneralPurposeConfig, GeneralPurposeEstimate> {
    public open fun clone(): GeneralPurpose = GeneralPurpose(encodeTable, decodeTable, config)

    override fun toString(): String = "GeneralPurpose(encodeTable=$encodeTable, decodeTable=$decodeTable, config=$config)"

    public override fun internalEncode(input: List<UByte>, output: MutableList<UByte>): Int {
        val BLOCKS_PER_FAST_LOOP: Int = 4
        val LOW_SIX_BITS: ULong = 0x3FuL

        // Encode what's left after the fast loop.
        val LOW_SIX_BITS_U8: UByte = 0x3Fu.toUByte()
        var inputIndex: Int = 0
        // we read 8 bytes at a time (u64) but only actually consume 6 of those bytes. Thus, we need
        // 2 trailing bytes to be available to read..
        val lastFastIndex = input.size.saturatingSub(BLOCKS_PER_FAST_LOOP * 6 + 2)
        var outputIndex = 0
        if (lastFastIndex > 0) {
            while (inputIndex <= lastFastIndex) {
                // Major performance wins from letting the optimizer do the bounds check once, mostly
                // on the output side
                val inputChunk = ((input).subList(inputIndex, (inputIndex + (BLOCKS_PER_FAST_LOOP * 6 + 2))))
                val outputChunk = output.subList(outputIndex, (outputIndex + BLOCKS_PER_FAST_LOOP * 8))
                // Hand-unrolling for 32 vs 16 or 8 bytes produces yields performance about equivalent
                // to unchecked pointer code on a Xeon E5-1650v3. 64 byte unrolling was slightly better for
                // large inputs but significantly worse for 50-byte input, unsurprisingly. I suspect
                // that it's a not uncommon use case to encode smallish chunks of data (e.g. a 64-byte
                // SHA-512 digest), so it would be nice if that fit in the unrolled loop at least once.
                // Plus, single-digit percentage performance differences might well be quite different
                // on different hardware.
                val inputU64 = readU64(((inputChunk).subList(0, (inputChunk).size)))
                outputChunk[0] = this.encodeTable[((inputU64 shr 58) and LOW_SIX_BITS).toInt()]
                outputChunk[1] = this.encodeTable[((inputU64 shr 52) and LOW_SIX_BITS).toInt()]
                outputChunk[2] = this.encodeTable[((inputU64 shr 46) and LOW_SIX_BITS).toInt()]
                outputChunk[3] = this.encodeTable[((inputU64 shr 40) and LOW_SIX_BITS).toInt()]
                outputChunk[4] = this.encodeTable[((inputU64 shr 34) and LOW_SIX_BITS).toInt()]
                outputChunk[5] = this.encodeTable[((inputU64 shr 28) and LOW_SIX_BITS).toInt()]
                outputChunk[6] = this.encodeTable[((inputU64 shr 22) and LOW_SIX_BITS).toInt()]
                outputChunk[7] = this.encodeTable[((inputU64 shr 16) and LOW_SIX_BITS).toInt()]
                val inputU641 = readU64(((inputChunk).subList(6, (inputChunk).size)))
                outputChunk[8] = this.encodeTable[((inputU641 shr 58) and LOW_SIX_BITS).toInt()]
                outputChunk[9] = this.encodeTable[((inputU641 shr 52) and LOW_SIX_BITS).toInt()]
                outputChunk[10] = this.encodeTable[((inputU641 shr 46) and LOW_SIX_BITS).toInt()]
                outputChunk[11] = this.encodeTable[((inputU641 shr 40) and LOW_SIX_BITS).toInt()]
                outputChunk[12] = this.encodeTable[((inputU641 shr 34) and LOW_SIX_BITS).toInt()]
                outputChunk[13] = this.encodeTable[((inputU641 shr 28) and LOW_SIX_BITS).toInt()]
                outputChunk[14] = this.encodeTable[((inputU641 shr 22) and LOW_SIX_BITS).toInt()]
                outputChunk[15] = this.encodeTable[((inputU641 shr 16) and LOW_SIX_BITS).toInt()]
                val inputU642 = readU64(((inputChunk).subList(12, (inputChunk).size)))
                outputChunk[16] = this.encodeTable[((inputU642 shr 58) and LOW_SIX_BITS).toInt()]
                outputChunk[17] = this.encodeTable[((inputU642 shr 52) and LOW_SIX_BITS).toInt()]
                outputChunk[18] = this.encodeTable[((inputU642 shr 46) and LOW_SIX_BITS).toInt()]
                outputChunk[19] = this.encodeTable[((inputU642 shr 40) and LOW_SIX_BITS).toInt()]
                outputChunk[20] = this.encodeTable[((inputU642 shr 34) and LOW_SIX_BITS).toInt()]
                outputChunk[21] = this.encodeTable[((inputU642 shr 28) and LOW_SIX_BITS).toInt()]
                outputChunk[22] = this.encodeTable[((inputU642 shr 22) and LOW_SIX_BITS).toInt()]
                outputChunk[23] = this.encodeTable[((inputU642 shr 16) and LOW_SIX_BITS).toInt()]
                val inputU643 = readU64(((inputChunk).subList(18, (inputChunk).size)))
                outputChunk[24] = this.encodeTable[((inputU643 shr 58) and LOW_SIX_BITS).toInt()]
                outputChunk[25] = this.encodeTable[((inputU643 shr 52) and LOW_SIX_BITS).toInt()]
                outputChunk[26] = this.encodeTable[((inputU643 shr 46) and LOW_SIX_BITS).toInt()]
                outputChunk[27] = this.encodeTable[((inputU643 shr 40) and LOW_SIX_BITS).toInt()]
                outputChunk[28] = this.encodeTable[((inputU643 shr 34) and LOW_SIX_BITS).toInt()]
                outputChunk[29] = this.encodeTable[((inputU643 shr 28) and LOW_SIX_BITS).toInt()]
                outputChunk[30] = this.encodeTable[((inputU643 shr 22) and LOW_SIX_BITS).toInt()]
                outputChunk[31] = this.encodeTable[((inputU643 shr 16) and LOW_SIX_BITS).toInt()]
                outputIndex += BLOCKS_PER_FAST_LOOP * 8
                inputIndex += BLOCKS_PER_FAST_LOOP * 6
            }
        }
        val rem = input.size % 3
        val startOfRem = input.size - rem
        // start at the first index not handled by fast loop, which may be 0.
        while (inputIndex < startOfRem) {
            val inputChunk1 = ((input).subList(inputIndex, (inputIndex + 3)))
            val outputChunk1 = output.subList(outputIndex, (outputIndex + 4))
            outputChunk1[0] = this.encodeTable[((inputChunk1[0].toUInt() shr 2).toUByte()).toInt()]
            outputChunk1[1] = this.encodeTable[(((inputChunk1[0].toUInt() shl 4).toUByte() or (inputChunk1[1].toUInt() shr 4).toUByte()) and LOW_SIX_BITS_U8).toInt()]
            outputChunk1[2] = this.encodeTable[(((inputChunk1[1].toUInt() shl 2).toUByte() or (inputChunk1[2].toUInt() shr 6).toUByte()) and LOW_SIX_BITS_U8).toInt()]
            outputChunk1[3] = this.encodeTable[(inputChunk1[2] and LOW_SIX_BITS_U8).toInt()]
            inputIndex += 3
            outputIndex += 4
        }
        if (rem == 2) {
            output[outputIndex] = this.encodeTable[((input[startOfRem].toUInt() shr 2).toUByte()).toInt()]
            output[outputIndex + 1] = this.encodeTable[(((input[startOfRem].toUInt() shl 4).toUByte() or (input[startOfRem + 1].toUInt() shr 4).toUByte()) and LOW_SIX_BITS_U8).toInt()]
            output[outputIndex + 2] = this.encodeTable[(((input[startOfRem + 1].toUInt() shl 2).toUByte()) and LOW_SIX_BITS_U8).toInt()]
            outputIndex += 3
        } else if (rem == 1) {
            output[outputIndex] = this.encodeTable[((input[startOfRem].toUInt() shr 2).toUByte()).toInt()]
            output[outputIndex + 1] = this.encodeTable[(((input[startOfRem].toUInt() shl 4).toUByte()) and LOW_SIX_BITS_U8).toInt()]
            outputIndex += 2
        }
        return outputIndex
    }

    public override fun internalDecodedLenEstimate(inputLen: Int): GeneralPurposeEstimate = GeneralPurposeEstimate.new(inputLen)

    public override fun internalDecode(input: List<UByte>, output: MutableList<UByte>, decodeEstimate: GeneralPurposeEstimate): Result<DecodeMetadata, DecodeSliceError> = decodeHelper(input, decodeEstimate, output, this.decodeTable, this.config.decodeAllowTrailingBits, this.config.decodePaddingMode)

    public override fun config(): GeneralPurposeConfig = this.config

    public companion object {
        /**
         * Create a `GeneralPurpose` engine from an [Alphabet].
         *
         * While not very expensive to initialize, ideally these should be cached
         * if the engine will be used repeatedly.
         */
        public fun new(alphabet: Alphabet, config: GeneralPurposeConfig): GeneralPurpose = GeneralPurpose(encodeTable = encodeTable(alphabet), decodeTable = decodeTable(alphabet), config = config)
    }
}

/**
 * Contains configuration parameters for base64 encoding and decoding.
 *
 * ```kotlin
 * val config = GeneralPurposeConfig.new().withEncodePadding(false)
 * // further customize using `.with_ *` methods as needed
 * ```
 *
 * The constants [PAD] and [NO_PAD] cover most use cases.
 *
 * To specify the characters used, see [Alphabet].
 */
public open class GeneralPurposeConfig(
    internal var encodePadding: Boolean,
    public var decodeAllowTrailingBits: Boolean,
    public var decodePaddingMode: DecodePaddingMode,
) : Config {
    public open fun clone(): GeneralPurposeConfig = GeneralPurposeConfig(encodePadding, decodeAllowTrailingBits, decodePaddingMode)

    override fun toString(): String = "GeneralPurposeConfig(encodePadding=$encodePadding, decodeAllowTrailingBits=$decodeAllowTrailingBits, decodePaddingMode=$decodePaddingMode)"

    /**
     * Create a new config based on `self` with an updated `padding` setting.
     *
     * If `padding` is `true`, encoding will append either 1 or 2 `=` padding characters as needed
     * to produce an output whose length is a multiple of 4.
     *
     * Padding is not needed for correct decoding and only serves to waste bytes, but it's in the
     * [spec](https://datatracker.ietf.org/doc/html/rfc4648#section-3.2).
     *
     * For new applications, consider not using padding if the decoders you're using don't require
     * padding to be present.
     */
    public open fun withEncodePadding(padding: Boolean): GeneralPurposeConfig = this.let { structBase0 -> GeneralPurposeConfig(encodePadding = padding, decodeAllowTrailingBits = structBase0.decodeAllowTrailingBits, decodePaddingMode = structBase0.decodePaddingMode) }

    /**
     * Create a new config based on `self` with an updated `decodeAllowTrailingBits` setting.
     *
     * Most users will not need to configure this. It's useful if you need to decode base64
     * produced by a buggy encoder that has bits set in the unused space on the last base64
     * character as per [forgiving-base64 decode](https://infra.spec.whatwg.org/#forgiving-base64-decode).
     * If invalid trailing bits are present and this is `true`, those bits will
     * be silently ignored, else `DecodeError.InvalidLastSymbol` will be emitted.
     */
    public open fun withDecodeAllowTrailingBits(allow: Boolean): GeneralPurposeConfig = this.let { structBase1 -> GeneralPurposeConfig(encodePadding = structBase1.encodePadding, decodeAllowTrailingBits = allow, decodePaddingMode = structBase1.decodePaddingMode) }

    /**
     * Create a new config based on `self` with an updated `decodePaddingMode` setting.
     *
     * Padding is not useful in terms of representing encoded data -- it makes no difference to
     * the decoder if padding is present or not, so if you have some un-padded input to decode, it
     * is perfectly fine to use `DecodePaddingMode.Indifferent` to prevent errors from being
     * emitted.
     *
     * However, since in practice
     * [people who learned nothing from BER vs DER seem to expect base64 to have one canonical encoding](https://eprint.iacr.org/2022/361),
     * the default setting is the stricter `DecodePaddingMode.RequireCanonicalPadding`.
     *
     * Or, if "canonical" in your circumstance means _no_ padding rather than padding to the
     * next multiple of four, there's `DecodePaddingMode.RequireNoPadding`.
     */
    public open fun withDecodePaddingMode(mode: DecodePaddingMode): GeneralPurposeConfig = this.let { structBase2 -> GeneralPurposeConfig(encodePadding = structBase2.encodePadding, decodeAllowTrailingBits = structBase2.decodeAllowTrailingBits, decodePaddingMode = mode) }

    public override fun encodePadding(): Boolean = this.encodePadding

    public companion object {
        /**
         * Create a new config with `padding` = `true`, `decodeAllowTrailingBits` = `false`, and
         * `decodePaddingMode = DecodePaddingMode.RequireCanonicalPadding`.
         *
         * This probably matches most people's expectations, but consider disabling padding to save
         * a few bytes unless you specifically need it for compatibility with some legacy system.
         */
        public fun new(): GeneralPurposeConfig = GeneralPurposeConfig(encodePadding = true, decodeAllowTrailingBits = false, decodePaddingMode = DecodePaddingMode.RequireCanonical)

        /**
         * Delegates to [GeneralPurposeConfig.new].
         */
        public fun default(): GeneralPurposeConfig = GeneralPurposeConfig.new()
    }
}
