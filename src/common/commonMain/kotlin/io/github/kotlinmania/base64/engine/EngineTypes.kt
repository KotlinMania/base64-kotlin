package io.github.kotlinmania.base64.engine

import io.github.kotlinmania.base64.chunkedencoder.ChunkedEncoder
import io.github.kotlinmania.base64.chunkedencoder.StringSink
import io.github.kotlinmania.base64.decode.DecodeError
import io.github.kotlinmania.base64.decode.DecodeSliceError
import io.github.kotlinmania.base64.encode.EncodeSliceError
import io.github.kotlinmania.base64.encode.encodeWithPadding
import io.github.kotlinmania.base64.encode.encodedLen
import io.github.kotlinmania.rustlang.alloc.alloc.Global
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.alloc.string.fromUtf8String
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.core.mem.get
import io.github.kotlinmania.rustlang.core.num.checkedAdd
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.slice.len
import io.github.kotlinmania.rustlang.core.str.len

// When adding an implementation of Engine, include them in the engine test suite:
// - add an implementation of [engine.tests.EngineWrapper]
// - add the implementation to the `allEngines` macro
// All tests run on all engines listed in the macro.

/**
 * An `Engine` provides low-level encoding and decoding operations that all other higher-level parts of the API use. Users of the library will generally not need to implement this.
 *
 * Different implementations offer different characteristics. The library currently ships with
 * [GeneralPurpose] that offers good speed and works on any CPU, with more choices
 * coming later, like a constant-time one when side channel resistance is called for, and vendor-specific vectorized ones for more speed.
 *
 * See [generalPurpose.StandardNoPad] if you just want standard base64. Otherwise, when possible, it's
 * recommended to store the engine in a `const` so that references to it won't pose any scope
 * issues, and to avoid repeating the cost of engine setup.
 *
 * Since almost nobody will need to implement `Engine`, docs for internal methods are hidden.
 */
public interface Engine<out Config, DecodeEstimate> where Config : io.github.kotlinmania.base64.engine.Config, DecodeEstimate : io.github.kotlinmania.base64.engine.DecodeEstimate {
    /**
     * This is not meant to be called directly; it is only for `Engine` implementors.
     * See the other `encode *` functions on this trait.
     *
     * Encode the `input` bytes into the `output` buffer based on the mapping in `encodeTable`.
     *
     * `output` will be long enough to hold the encoded data.
     *
     * Returns the number of bytes written.
     *
     * No padding should be written; that is handled separately.
     *
     * Must not write any bytes into the output slice other than the encoded data.
     */
    public fun internalEncode(input: List<UByte>, output: MutableList<UByte>): Int

    /**
     * This is not meant to be called directly; it is only for `Engine` implementors.
     *
     * As an optimization to prevent the decoded length from being calculated twice, it is
     * sometimes helpful to have a conservative estimate of the decoded size before doing the
     * decoding, so this calculation is done separately and passed to [Engine.decode] as needed.
     */
    public fun internalDecodedLenEstimate(inputLen: Int): DecodeEstimate

    /**
     * This is not meant to be called directly; it is only for `Engine` implementors.
     * See the other `decode *` functions on this trait.
     *
     * Decode `input` base64 bytes into the `output` buffer.
     *
     * `decodeEstimate` is the result of [Engine.internalDecodedLenEstimate], which is passed in to avoid
     * calculating it again (expensive on short inputs).`
     *
     * Each complete 4-byte chunk of encoded data decodes to 3 bytes of decoded data, but this
     * function must also handle the final possibly partial chunk.
     * If the input length is not a multiple of 4, or uses padding bytes to reach a multiple of 4,
     * the trailing 2 or 3 bytes must decode to 1 or 2 bytes, respectively, as per the
     * [RFC](https://tools.ietf.org/html/rfc4648#section-3.5).
     *
     * Decoding must not write any bytes into the output slice other than the decoded data.
     *
     * Non-canonical trailing bits in the final tokens or non-canonical padding must be reported as
     * errors unless the engine is configured otherwise.
     */
    public fun internalDecode(input: List<UByte>, output: MutableList<UByte>, decodeEstimate: DecodeEstimate): Result<DecodeMetadata, DecodeSliceError>

    /**
     * Returns the config for this engine.
     */
    public fun config(): Config

    /**
     * Encode arbitrary octets as base64 using the provided `Engine`.
     * Returns a `String`.
     *
     * # Example
     *
     * ```kotlin
     * import base64.alphabet.URL_SAFE
     * import base64.engine
     * import base64.engine.generalpurpose.NO_PAD
     * import base64.engine.generalpurpose.STANDARD
     *
     * val CUSTOM_ENGINE: base64.engine.GeneralPurpose = base64.engine.GeneralPurpose.new(URL_SAFE, NO_PAD)
     * val b64 = STANDARD.encode("hello world~".encodeToByteArray())
     * println("$b64")
     * val b64Url = CUSTOM_ENGINE.encode("hello internet~".encodeToByteArray())
     * ```
     */
    public fun encode(input: List<UByte>): RustAllocString {
        fun <Config, DecodeEstimate, E> inner(engine: E, inputBytes: List<UByte>): RustAllocString where E : Engine<Config, DecodeEstimate> {
            val encodedSize = (encodedLen(inputBytes.size, engine.config().encodePadding()) ?: error("integer overflow when calculating buffer size"))
            val buf = Vec.fromElem(0, encodedSize)
            encodeWithPadding(inputBytes, buf.asSlice().toMutableList(), engine, encodedSize)
            return fromUtf8String(buf).expect("Invalid UTF8")
        }
        return inner(this, input)
    }

    /**
     * Encode arbitrary octets as base64 into a supplied `String`.
     * Writes into the supplied `String`, which may allocate if its internal buffer isn't big enough.
     *
     * # Example
     *
     * ```kotlin
     * import base64.alphabet.URL_SAFE
     * import base64.engine
     * import base64.engine.generalpurpose.NO_PAD
     * import base64.engine.generalpurpose.STANDARD
     * import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
     *
     * val CUSTOM_ENGINE: base64.engine.GeneralPurpose = base64.engine.GeneralPurpose.new(URL_SAFE, NO_PAD)
     * fun main() {
     *     var buf = RustAllocString.new()
     *     STANDARD.encodeString("hello world~".encodeToByteArray(), buf)
     *     println("$buf")
     *     buf.clear()
     *     CUSTOM_ENGINE.encodeString("hello internet~".encodeToByteArray(), buf)
     *     println("$buf")
     * }
     * ```
     */
    public fun encodeString(input: List<UByte>, outputBuf: RustAllocString) {
        fun <Config, DecodeEstimate, E> inner(engine: E, inputBytes: List<UByte>, outputBuf1: RustAllocString) where E : Engine<Config, DecodeEstimate> {
            val sink = StringSink.new(outputBuf1)
            ChunkedEncoder.new(engine).encode(inputBytes, sink).expect("Writing to a String shouldn't fail")
        }
        inner(this, input, outputBuf)
    }

    /**
     * Encode arbitrary octets as base64 into a supplied slice.
     * Writes into the supplied output buffer.
     *
     * This is useful if you wish to avoid allocation entirely (e.g. encoding into a stack-resident
     * or statically-allocated buffer).
     *
     * # Example
     *
     * use base64::(Engine as _, engine.generalPurpose);
     * let s = b"hello internet!";
     * let mut buf = Vec.new();
     * // make sure we'll have a slice big enough for base64 + padding
     * buf.resize(s.len() * 4 / 3 + 4, 0);
     *
     * let bytesWritten = generalPurpose.Standard.encodeSlice(s, buf).unwrap();
     *
     * // shorten our vec down to just what was written
     * buf.truncate(bytesWritten);
     *
     * assertEq(s, generalPurpose.Standard.decode(&buf).unwrap().asSlice());
     * ```kotlin
     */
    public fun encodeSlice(input: List<UByte>, outputBuf: MutableList<UByte>): Result<Int, EncodeSliceError> {
        fun <Config, DecodeEstimate, E> inner(engine: E, inputBytes: List<UByte>, outputBuf1: MutableList<UByte>): Result<Int, EncodeSliceError> where E : Engine<Config, DecodeEstimate> {
            val encodedSize = (encodedLen(inputBytes.size, engine.config().encodePadding()) ?: error("usize overflow when calculating buffer size"))
            if (outputBuf1.size < encodedSize) {
                return Result.Err<Int, EncodeSliceError>(EncodeSliceError.OutputSliceTooSmall)
            }
            val b64Output = outputBuf1.subList(0, encodedSize)
            encodeWithPadding(inputBytes, b64Output, engine, encodedSize)
            return Result.Ok<Int, EncodeSliceError>(encodedSize)
        }
        return inner(this, input, outputBuf)
    }

    /**
     * Decode the input into a new `Vec`.
     *
     * # Example
     *
     * ```kotlin
     * import base64.alphabet.URL_SAFE
     * import base64.engine
     * import base64.engine.generalpurpose.NO_PAD
     * import base64.engine.generalpurpose.STANDARD
     *
     * val bytes = STANDARD.decode("aGVsbG8gd29ybGR+Cg==").unwrap()
     * println("$bytes")
     * // custom engine setup
     * val bytesUrl = base64.engine.GeneralPurpose.new(URL_SAFE, NO_PAD).decode("aGVsbG8gaW50ZXJuZXR-Cg").unwrap()
     * println("$bytesUrl")
     * ```
     */
    public fun decode(input: List<UByte>): Result<Vec<UByte, Global>, DecodeError> {
        fun <Config, DecodeEstimate, E> inner(engine: E, inputBytes: List<UByte>): Result<Vec<UByte, Global>, DecodeError> where E : Engine<Config, DecodeEstimate> {
            val estimate = engine.internalDecodedLenEstimate(inputBytes.size)
            val buffer = Vec.fromElem(0, estimate.decodedLenEstimate())
            val bytesWritten =
                when (val tryResult = engine.internalDecode(inputBytes, buffer.asMutSlice(), estimate).mapErr({ e -> when (e) {
                    is DecodeSliceError.DecodeError -> {
                        val (e1) = e
                        e1
                    }
                    DecodeSliceError.OutputSliceTooSmall -> {
                        error("Vec is sized conservatively")
                    }
                } })) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<Vec<UByte, Global>, DecodeError>(tryResult.errValue()) }.decodedLen
            buffer.truncate(bytesWritten)
            return Result.Ok<Vec<UByte, Global>, DecodeError>(buffer)
        }
        return inner(this, input)
    }

    /**
     * Decode the `input` into the supplied `buffer`.
     *
     * Writes into the supplied `Vec`, which may allocate if its internal buffer isn't big enough.
     * Returns a `Result` containing an empty tuple, aka `()`.
     *
     * # Example
     *
     * ```kotlin
     * import base64.alphabet.URL_SAFE
     * import base64.engine
     * import base64.engine.generalpurpose.PAD
     * import base64.engine.generalpurpose.STANDARD
     * import io.github.kotlinmania.rustlang.alloc.vec.Vec
     *
     * val CUSTOM_ENGINE: base64.engine.GeneralPurpose = base64.engine.GeneralPurpose.new(URL_SAFE, PAD)
     * fun main() {
     *     val buffer = Vec.new()
     *     // with the default engine
     *     STANDARD.decodeVec("aGVsbG8gd29ybGR+Cg==", buffer).unwrap()
     *     println("$buffer")
     *     buffer.clear()
     *     // with a custom engine
     *     CUSTOM_ENGINE.decodeVec("aGVsbG8gaW50ZXJuZXR-Cg==", buffer).unwrap()
     *     println("$buffer")
     * }
     * ```
     */
    public fun decodeVec(input: List<UByte>, buffer: Vec<UByte, Global>): Result<Unit, DecodeError> {
        fun <Config, DecodeEstimate, E> inner(engine: E, inputBytes: List<UByte>, buffer1: Vec<UByte, Global>): Result<Unit, DecodeError> where E : Engine<Config, DecodeEstimate> {
            val startingOutputLen = buffer1.len()
            val estimate = engine.internalDecodedLenEstimate(inputBytes.size)
            val totalLenEstimate = (estimate.decodedLenEstimate().checkedAdd(startingOutputLen) ?: error("Overflow when calculating output buffer length"))
            buffer1.resize(totalLenEstimate, 0)
            val bufferSlice = buffer1.asSlice()[startingOutputLen until buffer1.asSlice().size]
            val bytesWritten =
                when (val tryResult = engine.internalDecode(inputBytes, bufferSlice, estimate).mapErr({ e -> when (e) {
                    is DecodeSliceError.DecodeError -> {
                        val (e1) = e
                        e1
                    }
                    DecodeSliceError.OutputSliceTooSmall -> {
                        error("Vec is sized conservatively")
                    }
                } })) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<Unit, DecodeError>(tryResult.errValue()) }.decodedLen
            buffer1.truncate(startingOutputLen + bytesWritten)
            return Result.Ok<Unit, DecodeError>(Unit)
        }
        return inner(this, input, buffer)
    }

    /**
     * Decode the input into the provided output slice.
     *
     * Returns the number of bytes written to the slice, or an error if `output` is smaller than
     * the estimated decoded length.
     *
     * This will not write any bytes past exactly what is decoded (no stray garbage bytes at the end).
     *
     * See [decodedLenEstimate] for calculating buffer sizes.
     *
     * See [Engine.decodeSliceUnchecked] for a version that panics instead of returning an error
     * if the output buffer is too small.
     */
    public fun decodeSlice(input: List<UByte>, output: MutableList<UByte>): Result<Int, DecodeSliceError> {
        fun <Config, DecodeEstimate, E> inner(engine: E, inputBytes: List<UByte>, output1: MutableList<UByte>): Result<Int, DecodeSliceError> where E : Engine<Config, DecodeEstimate> = engine.internalDecode(inputBytes, output1, engine.internalDecodedLenEstimate(inputBytes.size)).map({ dm -> dm.decodedLen })
        return inner(this, input, output)
    }

    /**
     * Decode the input into the provided output slice.
     *
     * Returns the number of bytes written to the slice.
     *
     * This will not write any bytes past exactly what is decoded (no stray garbage bytes at the end).
     *
     * See [decodedLenEstimate] for calculating buffer sizes.
     *
     * See [Engine.decodeSlice] for a version that returns an error instead of panicking if the output
     * buffer is too small.
     *
     * # Panics
     *
     * Panics if the provided output buffer is too small for the decoded data.
     */
    public fun decodeSliceUnchecked(input: List<UByte>, output: MutableList<UByte>): Result<Int, DecodeError> {
        fun <Config, DecodeEstimate, E> inner(engine: E, inputBytes: List<UByte>, output1: MutableList<UByte>): Result<Int, DecodeError> where E : Engine<Config, DecodeEstimate> =
            engine.internalDecode(inputBytes, output1, engine.internalDecodedLenEstimate(inputBytes.size)).map({ dm -> dm.decodedLen }).mapErr({ e -> when (e) {
                is DecodeSliceError.DecodeError -> {
                    val (e1) = e
                    e1
                }
                DecodeSliceError.OutputSliceTooSmall -> {
                    error("Output slice is too small")
                }
            } })
        return inner(this, input, output)
    }
}

/**
 * The minimal level of configuration that engines must support.
 */
public interface Config {
    /**
     * Returns `true` if padding should be added after the encoded output.
     *
     * Padding is added outside the engine's encode() since the engine may be used
     * to encode only a chunk of the overall output, so it can't always know when
     * the output is "done" and would therefore need padding (if configured).
     */
    public fun encodePadding(): Boolean
}

/**
 * The decode estimate used by an engine implementation. Users do not need to interact with this;
 * it is only for engine implementors.
 *
 * Implementors may store relevant data here when constructing this to avoid having to calculate
 * them again during actual decoding.
 */
public interface DecodeEstimate {
    /**
     * Returns a conservative (err on the side of too big) estimate of the decoded length to use
     * for pre-allocating buffers, etc.
     *
     * The estimate must be no larger than the next largest complete triple of decoded bytes.
     * That is, the final quad of tokens to decode may be assumed to be complete with no padding.
     */
    public fun decodedLenEstimate(): Int
}

/**
 * Controls how pad bytes are handled when decoding.
 *
 * Each [Engine] must support at least the behavior indicated by
 * [DecodePaddingMode.RequireCanonical], and may support other modes.
 */
public sealed class DecodePaddingMode {
    /**
     * Canonical padding is allowed, but any fewer padding bytes than that is also allowed.
     */
    public data object Indifferent : DecodePaddingMode()

    /**
     * Padding must be canonical (0, 1, or 2 `=` as needed to produce a 4 byte suffix).
     */
    public data object RequireCanonical : DecodePaddingMode()

    /**
     * Padding must be absent -- for when you want predictable padding, without any wasted bytes.
     */
    public data object RequireNone : DecodePaddingMode()

    public fun rustEquals(other: DecodePaddingMode): Boolean = this == other

    private fun kmDiscriminant(): Int =
        when (this) {
            Indifferent -> 0
            RequireCanonical -> 1
            RequireNone -> 2
        }

    public fun toByte(): Byte = kmDiscriminant().toByte()

    public fun toUByte(): UByte = kmDiscriminant().toUByte()

    public fun toShort(): Short = kmDiscriminant().toShort()

    public fun toUShort(): UShort = kmDiscriminant().toUShort()

    public fun toInt(): Int = kmDiscriminant()

    public fun toUInt(): UInt = kmDiscriminant().toUInt()

    public fun toLong(): Long = kmDiscriminant().toLong()

    public fun toULong(): ULong = kmDiscriminant().toULong()
}
