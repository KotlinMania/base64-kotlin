// port-lint: source encode.rs
package io.github.kotlinmania.base64.encode

import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.core.error.Error
import io.github.kotlinmania.rustlang.core.num.checkedAdd
import io.github.kotlinmania.rustlang.core.num.checkedMul
import io.github.kotlinmania.rustlang.core.result.Result

/**
 * Encode arbitrary octets as base64 into a supplied slice.
 *
 * See [Engine.encodeSlice].
 */
public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> encodeEngineSlice(input: List<UByte>, outputBuf: MutableList<UByte>, engine: E): Result<Int, EncodeSliceError> = engine.encodeSlice(input, outputBuf)

/**
 * B64-encode and pad (if configured).
 *
 * This helper exists to avoid recalculating encodedSize, which is relatively expensive on short
 * inputs.
 *
 * `encodedSize` is the encoded size calculated for `input`.
 *
 * `output` must be of size `encodedSize`.
 *
 * All bytes in `output` will be written to since it is exactly the size of the output.
 */
public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> encodeWithPadding(input: List<UByte>, output: MutableList<UByte>, engine: E, expectedEncodedSize: Int) {
    check(expectedEncodedSize == output.size)
    val b64BytesWritten = engine.internalEncode(input, output)
    val paddingBytes =
        if (engine.config().encodePadding()) {
            addPadding(b64BytesWritten, output.subList(b64BytesWritten, output.size))
        } else {
            0
        }
    val encodedBytes = (b64BytesWritten.checkedAdd(paddingBytes) ?: error("usize overflow when calculating b64 length"))
    check(expectedEncodedSize == encodedBytes)
}

/**
 * Calculate the base64 encoded length for a given input length, optionally including any
 * appropriate padding bytes.
 *
 * Returns `None` if the encoded length can't be represented in `Int`. This will happen for
 * input lengths in approximately the top quarter of the range of `Int`.
 */
public fun encodedLen(bytesLen: Int, padding: Boolean): Int? {
    val rem = bytesLen % 3
    val completeInputChunks = bytesLen / 3
    // `?` is disallowed in const, and `val Some(_) = _ else` requires 1.65.0, whereas this
    // messier syntax works on 1.48
    val completeChunkOutput1 =
        when (val matchVal = completeInputChunks.checkedMul(4)) {
            null -> {
                return null
            }
            else -> {
                val completeChunkOutput = matchVal
                completeChunkOutput
            }
        }
    return if (rem > 0) {
        if (padding) {
            completeChunkOutput1.checkedAdd(4)
        } else {
            val encodedRem =
                when (rem) {
                    1 -> 2
                    // only other possible remainder is 2
                    // can't use a separate _ => unreachable() in const fns in ancient rust versions
                    else -> 3
                }
            completeChunkOutput1.checkedAdd(encodedRem)
        }
    } else {
        completeChunkOutput1
    }
}

/**
 * Write padding characters.
 * `unpaddedOutputLen` is the size of the unpadded but base64 encoded data.
 * `output` is the slice where padding should be written, of length at least 2.
 *
 * Returns the number of padding bytes written.
 */
public fun addPadding(unpaddedOutputLen: Int, output: MutableList<UByte>): Int {
    val padBytes = (4 - (unpaddedOutputLen % 4)) % 4
    // for just a couple bytes, this has better performance than using
    // .fill(), or iterating over mutable refs, which call memset()
    for (i in 0 until padBytes) {
        output[i] = PAD_BYTE
    }
    return padBytes
}

/**
 * Errors that can occur while encoding into a slice.
 */
public sealed class EncodeSliceError : Error {
    /**
     * The provided slice is too small.
     */
    public data object OutputSliceTooSmall : EncodeSliceError()

    public fun rustEquals(other: EncodeSliceError): Boolean = this == other

    private fun kmDiscriminant(): Int =
        when (this) {
        OutputSliceTooSmall -> 0
        }

    public fun toByte(): Byte = kmDiscriminant().toByte()

    public fun toUByte(): UByte = kmDiscriminant().toUByte()

    public fun toShort(): Short = kmDiscriminant().toShort()

    public fun toUShort(): UShort = kmDiscriminant().toUShort()

    public fun toInt(): Int = kmDiscriminant()

    public fun toUInt(): UInt = kmDiscriminant().toUInt()

    public fun toLong(): Long = kmDiscriminant().toLong()

    public fun toULong(): ULong = kmDiscriminant().toULong()

    public open fun fmt(f: StringBuilder): Result<Unit, io.github.kotlinmania.rustlang.core.fmt.Error> =
        when (this) {
            EncodeSliceError.OutputSliceTooSmall -> run { f.append("Output slice too small"); Result.Ok<Unit, io.github.kotlinmania.rustlang.core.fmt.Error>(Unit) }
        }
}

public class InlineTests {
    /**
     * Encode arbitrary octets as base64 using the [`STANDARD` engine](STANDARD).
     *
     * See [Engine.encode].
     */
    @kotlin.test.Test
    public fun encode(input: List<UByte>): RustAllocString = STANDARD.encode(input)

    /**
     * Encode arbitrary octets as base64 using the provided `Engine` into a new `String`.
     *
     * See [Engine.encode].
     */
    @kotlin.test.Test
    public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> encodeEngine(input: List<UByte>, engine: E): RustAllocString = engine.encode(input)

    /**
     * Encode arbitrary octets as base64 into a supplied `String`.
     *
     * See [Engine.encodeString].
     */
    @kotlin.test.Test
    public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> encodeEngineString(input: List<UByte>, outputBuf: RustAllocString, engine: E) {
        engine.encodeString(input, outputBuf)
    }
}
