// port-lint: source engine/general_purpose/decode_suffix.rs
@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.engine.generalpurpose.decodesuffix

import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.decode.DecodeError
import io.github.kotlinmania.base64.decode.DecodeSliceError
import io.github.kotlinmania.base64.engine.DecodeMetadata
import io.github.kotlinmania.base64.engine.DecodePaddingMode
import io.github.kotlinmania.base64.engine.generalpurpose.INVALID_VALUE
import io.github.kotlinmania.rustlang.core.result.Result

/**
 * Decode the last 0-4 bytes, checking for trailing set bits and padding per the provided
 * parameters.
 *
 * Returns the decode metadata representing the total number of bytes decoded, including the ones
 * indicated as already written by `outputIndex`.
 */
public fun decodeSuffix(input: List<UByte>, inputIndex: Int, output: MutableList<UByte>, outputIndex: Int, decodeTable: UByteArray, decodeAllowTrailingBits: Boolean, paddingMode: DecodePaddingMode): Result<DecodeMetadata, DecodeSliceError> {
    var outputIndex1 = outputIndex
    check((input.size - inputIndex) <= 4)
    // Decode any leftovers that might not be a complete input chunk of 4 bytes.
    // Use a u32 as a stack-resident 4 byte buffer.
    var morselsInLeftover = 0
    var paddingBytesCount = 0
    // offset from inputIndex
    var firstPaddingOffset: Int = 0
    var lastSymbol = 0u.toUByte()
    val morsels = UByteArray(4) { 0u.toUByte() }
    for ((leftoverIndex, b) in ((input).subList(inputIndex, (input).size)).mapIndexed { index, item -> Pair(index, item) }) {
        // '=' padding
        if (b == PAD_BYTE) {
            // There can be bad padding bytes in a few ways:
            // 1 - Padding with non-padding characters after it
            // 2 - Padding after zero or one characters in the current quad (should only
            // be after 2 or 3 chars)
            // 3 - More than two characters of padding. If 3 or 4 padding chars
            // are in the same quad, that implies it will be caught by #2.
            // If it spreads from one quad to another, it will be an invalid byte
            // in the first quad.
            // 4 - Non-canonical padding -- 1 byte when it should be 2, etc.
            // Per config, non-canonical but still functional non- or partially-padded base64
            // may be treated as an error condition.
            if (leftoverIndex < 2) {
                // Check for error #2.
                // Either the previous byte was padding, in which case we would have already hit
                // this case, or it wasn't, in which case this is the first such error.
                check(leftoverIndex == 0 || (leftoverIndex == 1 && paddingBytesCount == 0))
                val badPaddingIndex = inputIndex + leftoverIndex
                return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(DecodeError.InvalidByte(badPaddingIndex, b)))
            }
            if (paddingBytesCount == 0) {
                firstPaddingOffset = leftoverIndex
            }
            paddingBytesCount += 1
            continue
        }
        // Check for case #1.
        // To make '=' handling consistent with the main loop, don't allow
        // non-suffix '=' in trailing chunk either. Report error as first
        // erroneous padding.
        if (paddingBytesCount > 0) {
            return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(DecodeError.InvalidByte(inputIndex + firstPaddingOffset, PAD_BYTE)))
        }
        lastSymbol = b
        // can use up to 8 * 6 = 48 bits of the u64, if last chunk has no padding.
        // Pack the leftovers from left to right.
        val morsel = decodeTable[b.toInt()]
        if (morsel == INVALID_VALUE) {
            return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(DecodeError.InvalidByte(inputIndex + leftoverIndex, b)))
        }
        morsels[morselsInLeftover] = morsel
        morselsInLeftover += 1
    }
    // If there was 1 trailing byte, and it was valid, and we got to this point without hitting
    // an invalid byte, now we can report invalid length
    if (!input.isEmpty() && morselsInLeftover < 2) {
        return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(DecodeError.InvalidLength(inputIndex + morselsInLeftover)))
    }
    when (paddingMode) {
        DecodePaddingMode.Indifferent -> {
            // everything we care about was already checked
        }
        DecodePaddingMode.RequireCanonical -> {
            // allow empty input
            if ((paddingBytesCount + morselsInLeftover) % 4 != 0) {
                return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(DecodeError.InvalidPadding))
            }
        }
        DecodePaddingMode.RequireNone -> {
            if (paddingBytesCount > 0) {
                // check at the end to make sure we let the cases of padding that should be InvalidByte
                // get hit
                return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(DecodeError.InvalidPadding))
            }
        }
    }
    // When encoding 1 trailing byte (e.g. 0xFF), 2 base64 bytes ("/w") are needed.
    // / is the symbol for 63 (0x3F, bottom 6 bits all set) and w is 48 (0x30, top 2 bits
    // of bottom 6 bits set).
    // When decoding two symbols back to one trailing byte, any final symbol higher than
    // w would still decode to the original byte because we only care about the top two
    // bits in the bottom 6, but would be a non-canonical encoding. So, we calculate a
    // mask based on how many bits are used for just the canonical encoding, and optionally
    // error if any other bits are set. In the example of one encoded byte -> 2 symbols,
    // 2 symbols can technically encode 12 bits, but the last 4 are non-canonical, and
    // useless since there are no more symbols to provide the necessary 4 additional bits
    // to finish the second original byte.
    val leftoverBytesToAppend = morselsInLeftover * 6 / 8
    // Put the up to 6 complete bytes as the high bytes.
    // Gain a couple percent speedup from nudging these ORs to use more ILP with a two-way split.
    var leftoverNum = (morsels[0].toUInt() shl 26) or (morsels[1].toUInt() shl 20) or (morsels[2].toUInt() shl 14) or (morsels[3].toUInt() shl 8)
    // if there are bits set outside the bits we care about, last symbol encodes trailing bits that
    // will not be included in the output
    val mask = 0u.inv() shr (leftoverBytesToAppend * 8)
    if (!decodeAllowTrailingBits && (leftoverNum and mask) != 0u) {
        // last morsel is at `morselsInLeftover` - 1
        return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.from(DecodeError.InvalidLastSymbol(inputIndex + morselsInLeftover - 1, lastSymbol)))
    }
    // Strangely, this approach benchmarks better than writing bytes one at a time,
    // or copyFromSlice into output.
    for (unused in 0 until leftoverBytesToAppend) {
        val hiByte = (leftoverNum shr 24).toUByte()
        leftoverNum = leftoverNum shl 8
        when (val tryResult = (output.getOrNull(outputIndex1)?.let { Result.Ok<UByte, DecodeSliceError>(it) } ?: Result.Err<UByte, DecodeSliceError>(DecodeSliceError.OutputSliceTooSmall))) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(tryResult.errValue()) } = hiByte
        outputIndex1 += 1
    }
    return Result.Ok<DecodeMetadata, DecodeSliceError>(DecodeMetadata.new(outputIndex1, if (paddingBytesCount > 0) {
        inputIndex + firstPaddingOffset
    } else {
        null
    }))
}
