// port-lint: source decode.rs
package io.github.kotlinmania.base64.decode

import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.rustlang.alloc.alloc.Global
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.core.error.Error
import io.github.kotlinmania.rustlang.core.result.Result

/**
 * Errors that can occur while decoding.
 */
public sealed class DecodeError : Error {
    /**
     * An invalid byte was found in the input. The offset and offending byte are provided.
     *
     * Padding characters (`=`) interspersed in the encoded form are invalid, as they may only
     * be present as the last 0-2 bytes of input.
     *
     * This error may also indicate that extraneous trailing input bytes are present, causing
     * otherwise valid padding to no longer be the last bytes of input.
     */
    public data class InvalidByte(public var field0: Int, public var field1: UByte) : DecodeError()
    /**
     * The length of the input, as measured in valid base64 symbols, is invalid.
     * There must be 2-4 symbols in the last input quad.
     */
    public data class InvalidLength(public var value: Int) : DecodeError()
    /**
     * The last non-padding input symbol's encoded 6 bits have nonzero bits that will be discarded.
     * This is indicative of corrupted or truncated Base64.
     * Unlike [DecodeError.InvalidByte], which reports symbols that aren't in the alphabet,
     * this error is for symbols that are in the alphabet but represent nonsensical encodings.
     */
    public data class InvalidLastSymbol(public var field0: Int, public var field1: UByte) : DecodeError()
    /**
     * The nature of the padding was not as configured: absent or incorrect when it must be
     * canonical, or present when it must be absent, etc.
     */
    public data object InvalidPadding : DecodeError()

    public fun rustEquals(other: DecodeError): Boolean = this == other

    public open fun fmt(f: StringBuilder): Result<Unit, io.github.kotlinmania.rustlang.core.fmt.Error> =
        when (this) {
            is DecodeError.InvalidByte -> {
                val (index, byte) = this
                run { f.append("Invalid symbol $byte, offset $index."); Result.Ok<Unit, io.github.kotlinmania.rustlang.core.fmt.Error>(Unit) }
            }
            is DecodeError.InvalidLength -> {
                val (len) = this
                run { f.append("Invalid input length: $len"); Result.Ok<Unit, io.github.kotlinmania.rustlang.core.fmt.Error>(Unit) }
            }
            is DecodeError.InvalidLastSymbol -> {
                val (index1, byte1) = this
                run { f.append("Invalid last symbol $byte1, offset $index1."); Result.Ok<Unit, io.github.kotlinmania.rustlang.core.fmt.Error>(Unit) }
            }
            DecodeError.InvalidPadding -> run { f.append("Invalid padding"); Result.Ok<Unit, io.github.kotlinmania.rustlang.core.fmt.Error>(Unit) }
        }
}

/**
 * Errors that can occur while decoding into a slice.
 */
public sealed class DecodeSliceError : Error {
    /**
     * A [DecodeError] occurred
     */
    public data class DecodeError(public var value: io.github.kotlinmania.base64.decode.DecodeError) : DecodeSliceError()
    /**
     * The provided slice is too small.
     */
    public data object OutputSliceTooSmall : DecodeSliceError()

    public fun rustEquals(other: DecodeSliceError): Boolean = this == other

    public open fun fmt(f: StringBuilder): Result<Unit, io.github.kotlinmania.rustlang.core.fmt.Error> =
        when (this) {
            is DecodeSliceError.DecodeError -> {
                val (e) = this
                run { f.append("DecodeError: $e"); Result.Ok<Unit, io.github.kotlinmania.rustlang.core.fmt.Error>(Unit) }
            }
            DecodeSliceError.OutputSliceTooSmall -> run { f.append("Output slice too small"); Result.Ok<Unit, io.github.kotlinmania.rustlang.core.fmt.Error>(Unit) }
        }

    public override fun source(): Error? =
        when (this) {
            is DecodeSliceError.DecodeError -> {
                val (e) = this
                e
            }
            DecodeSliceError.OutputSliceTooSmall -> null
        }

    public companion object {
        public fun from(e: io.github.kotlinmania.base64.decode.DecodeError): DecodeSliceError = DecodeSliceError.DecodeError(e)
    }
}

/**
 * Decode the input into the provided output slice.
 *
 * See [Engine.decodeSlice].
 */
public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> decodeEngineSlice(input: List<UByte>, output: MutableList<UByte>, engine: E): Result<Int, DecodeSliceError> = engine.decodeSlice(input, output)

/**
 * Returns a conservative estimate of the decoded size of `encodedLen` base64 symbols (rounded up
 * to the next group of 3 decoded bytes).
 *
 * The resulting length will be a safe choice for the size of a decode buffer, but may have up to
 * 2 trailing bytes that won't end up being needed.
 *
 * # Examples
 *
 * ```kotlin
 * import base64.decodedLenEstimate
 *
 * check(3 == decodedLenEstimate(1))
 * check(3 == decodedLenEstimate(2))
 * check(3 == decodedLenEstimate(3))
 * check(3 == decodedLenEstimate(4))
 * // start of the next quad of encoded symbols
 * check(6 == decodedLenEstimate(5))
 * ```
 */
public fun decodedLenEstimate(encodedLen: Int): Int = STANDARD.internalDecodedLenEstimate(encodedLen).decodedLenEstimate()

public class InlineTests {
    /**
     * Decode base64 using the [`STANDARD` engine](STANDARD).
     *
     * See [Engine.decode].
     */
    @kotlin.test.Test
    public fun decode(input: List<UByte>): Result<Vec<UByte, Global>, DecodeError> = STANDARD.decode(input)

    /**
     * Decode from string reference as octets using the specified [Engine].
     *
     * See [Engine.decode].
     * Returns a `Result` containing a `Vec<UByte>`.
     */
    @kotlin.test.Test
    public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> decodeEngine(input: List<UByte>, engine: E): Result<Vec<UByte, Global>, DecodeError> = engine.decode(input)

    /**
     * Decode from string reference as octets.
     *
     * See [Engine.decodeVec].
     */
    @kotlin.test.Test
    public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> decodeEngineVec(input: List<UByte>, buffer: Vec<UByte, Global>, engine: E): Result<Unit, DecodeError> = engine.decodeVec(input, buffer)
}
