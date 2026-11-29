package io.github.kotlinmania.base64.engine

import io.github.kotlinmania.base64.Base64Exception
import io.github.kotlinmania.base64.ByteVec
import io.github.kotlinmania.base64.ChunkedEncoder
import io.github.kotlinmania.base64.DecodeBytesResult
import io.github.kotlinmania.base64.DecodeCountResult
import io.github.kotlinmania.base64.DecodeSliceError
import io.github.kotlinmania.base64.DecodeSliceResult
import io.github.kotlinmania.base64.DecodeVecResult
import io.github.kotlinmania.base64.EncodeSliceError
import io.github.kotlinmania.base64.EncodeSliceResult
import io.github.kotlinmania.base64.StringSink
import io.github.kotlinmania.base64.encodeWithPadding
import io.github.kotlinmania.base64.encodedLen
import io.github.kotlinmania.rustlang.core.fmt.DebugStruct
import io.github.kotlinmania.rustlang.core.num.checkedAdd

/** Outcome of low-level [Engine.internalDecode]. */
public class DecodeMetadataResult internal constructor(
    public val value: DecodeMetadata?,
    public val error: DecodeSliceError?,
) {
    init {
        require((value == null) != (error == null)) {
            "DecodeMetadataResult must carry exactly one of value or error"
        }
    }

    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun getOrNull(): DecodeMetadata? = value

    public fun errorOrNull(): DecodeSliceError? = error

    public fun exceptionOrNull(): DecodeSliceError? = error

    public fun getOrThrow(): DecodeMetadata {
        val currentValue = value
        if (currentValue != null) return currentValue
        val err = checkNotNull(error)
        throw Base64Exception(err.toString(), err)
    }

    public fun unwrap(): DecodeMetadata = getOrThrow()

    public fun unwrapErr(): DecodeSliceError {
        val err = error
        if (err != null) return err
        throw IllegalStateException("called unwrapErr on a successful DecodeMetadataResult: $value")
    }

    internal inline fun getOrElse(onFailure: (DecodeSliceError) -> DecodeMetadata): DecodeMetadata {
        val currentValue = value
        if (currentValue != null) return currentValue
        return onFailure(checkNotNull(error))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodeMetadataResult) return false
        return value == other.value && error == other.error
    }

    override fun hashCode(): Int = 31 * (value?.hashCode() ?: 0) + (error?.hashCode() ?: 0)

    override fun toString(): String = if (value != null) "Ok($value)" else "Err($error)"

    public companion object {
        public fun ok(value: DecodeMetadata): DecodeMetadataResult = DecodeMetadataResult(value, null)

        public fun failure(error: DecodeSliceError): DecodeMetadataResult = DecodeMetadataResult(null, error)
    }
}

/**
 * Provides the [Engine] abstraction and out of the box implementations.
 */

// Upstream module re-export: general purpose engine types.
//
// Callers should reference io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose and
// io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig directly.

/**
 * An [Engine] provides low-level encoding and decoding operations that all other higher-level parts
 * of the API use. Users of the library will generally not need to implement this.
 *
 * Different implementations offer different characteristics. The library currently ships with
 * `GeneralPurpose` that offers good speed and works on any CPU, with more choices coming later,
 * like a constant-time one when side channel resistance is called for, and vendor-specific
 * vectorized ones for more speed.
 *
 * See `generalpurpose.STANDARD_NO_PAD` if you just want standard base64. Otherwise, when possible,
 * store the engine in a `val` when possible to avoid repeating the cost of engine setup.
 *
 * Since almost nobody will need to implement `Engine`, docs for internal methods are hidden.
 */
// generic by design: Engine associates concrete Config and DecodeEstimate types per engine implementation.
public interface Engine<C : Config, D : DecodeEstimate> {
    /**
     * This is not meant to be called directly; it is only for [Engine] implementors.
     * See the other `encode*` functions on this interface.
     *
     * Encode the [input] bytes into the [output] buffer based on the mapping in `encodeTable`.
     *
     * [output] will be long enough to hold the encoded data.
     *
     * Returns the number of bytes written.
     *
     * No padding should be written; that is handled separately.
     *
     * Must not write any bytes into the output slice other than the encoded data.
     */
    public fun internalEncode(input: ByteArray, output: ByteArray): Int

    /**
     * This is not meant to be called directly; it is only for [Engine] implementors.
     *
     * As an optimization to prevent the decoded length from being calculated twice, it is
     * sometimes helpful to have a conservative estimate of the decoded size before doing the
     * decoding, so this calculation is done separately and passed to [decode] as needed.
     */
    public fun internalDecodedLenEstimate(inputLen: Int): D

    /**
     * This is not meant to be called directly; it is only for [Engine] implementors.
     * See the other `decode*` functions on this interface.
     *
     * Decode [input] base64 bytes into the [output] buffer.
     *
     * [decodeEstimate] is the result of [internalDecodedLenEstimate], which is passed in to avoid
     * calculating it again (expensive on short inputs).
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
    public fun internalDecode(
        input: ByteArray,
        output: ByteArray,
        decodeEstimate: D,
    ): DecodeMetadataResult

    /** Returns the config for this engine. */
    public fun config(): C

    /**
     * Encode arbitrary octets as base64 using the provided [Engine].
     * Returns a [String].
     */
    public fun encode(input: ByteArray): String {
        val encodedSize =
            encodedLen(input.size, config().encodePadding())
                ?: throw IllegalStateException("integer overflow when calculating buffer size")

        val buf = ByteArray(encodedSize)

        encodeWithPadding(input, buf, this, encodedSize)

        return buf.decodeToString(throwOnInvalidSequence = true)
    }

    /**
     * Encode arbitrary octets as base64 into a supplied [StringBuilder].
     * Writes into the supplied [StringBuilder], which may allocate if its internal buffer isn't
     * big enough.
     */
    public fun encodeString(input: ByteArray, outputBuf: StringBuilder) {
        val sink = StringSink(outputBuf)

        ChunkedEncoder(this)
            .encode(input, sink)
            .getOrThrow()
    }

    /**
     * Encode arbitrary octets as base64 into a supplied slice.
     * Writes into the supplied output buffer.
     *
     * This is useful if you wish to avoid allocation entirely (e.g. encoding into a stack-resident
     * or statically-allocated buffer).
     */
    public fun encodeSlice(input: ByteArray, outputBuf: ByteArray): EncodeSliceResult {
        val encodedSize =
            encodedLen(input.size, config().encodePadding())
                ?: throw IllegalStateException("Int overflow when calculating buffer size")

        if (outputBuf.size < encodedSize) {
            return EncodeSliceResult.failure(EncodeSliceError.OutputSliceTooSmall)
        }

        if (outputBuf.size == encodedSize) {
            encodeWithPadding(input, outputBuf, this, encodedSize)
        } else {
            val b64Output = outputBuf.copyOfRange(0, encodedSize)
            try {
                encodeWithPadding(input, b64Output, this, encodedSize)
            } finally {
                b64Output.copyInto(outputBuf, 0, 0, encodedSize)
            }
        }

        return EncodeSliceResult.ok(encodedSize)
    }

    /**
     * Decode the input into a new [ByteArray].
     */
    public fun decode(input: ByteArray): DecodeBytesResult {
        val estimate = internalDecodedLenEstimate(input.size)
        val buffer = ByteArray(estimate.decodedLenEstimate())

        val outcome = internalDecode(input, buffer, estimate)
        val metadata = outcome.value
        if (metadata != null) {
            return DecodeBytesResult.ok(buffer.copyOf(metadata.decodedLen))
        }
        return when (val err = checkNotNull(outcome.error)) {
            is DecodeSliceError.DecodeErrorVariant -> DecodeBytesResult.failure(err.error)
            DecodeSliceError.OutputSliceTooSmall ->
                throw IllegalStateException("ByteArray is sized conservatively")
        }
    }

    /**
     * Decode the [input] into the supplied [buffer].
     *
     * Writes into the supplied [ByteVec], which may allocate if its internal buffer isn't big
     * enough.
     */
    public fun decodeVec(input: ByteArray, buffer: ByteVec): DecodeVecResult {
        val startingOutputLen = buffer.size
        val estimate = internalDecodedLenEstimate(input.size)
        val decodedLenEstimate = estimate.decodedLenEstimate()

        val totalLenEstimate =
            decodedLenEstimate.checkedAdd(startingOutputLen)
                ?: throw IllegalStateException("Overflow when calculating output buffer length")

        // Resize destination buffer with zeros before decoding into the tail slice,
        // matching upstream execution order so failure returns before truncation.
        buffer.resize(totalLenEstimate, 0)

        val bufferSlice = ByteArray(decodedLenEstimate)
        val decodeResult =
            try {
                internalDecode(input, bufferSlice, estimate)
            } finally {
                for (i in 0 until decodedLenEstimate) {
                    buffer[startingOutputLen + i] = bufferSlice[i]
                }
            }

        val metadata =
            decodeResult.getOrElse { err ->
                return when (err) {
                    is DecodeSliceError.DecodeErrorVariant -> DecodeVecResult.failure(err.error)
                    DecodeSliceError.OutputSliceTooSmall ->
                        throw IllegalStateException("ByteArray is sized conservatively")
                }
            }

        buffer.truncate(startingOutputLen + metadata.decodedLen)

        return DecodeVecResult.ok()
    }

    /**
     * Decode the input into the provided output slice.
     *
     * Returns the number of bytes written to the slice, or an error if [output] is smaller than
     * the estimated decoded length.
     *
     * This will not write any bytes past exactly what is decoded (no stray garbage bytes at the
     * end).
     *
     * See [io.github.kotlinmania.base64.decodedLenEstimate] for calculating buffer sizes.
     *
     * See [decodeSliceUnchecked] for a version that throws instead of returning an error if the
     * output buffer is too small.
     */
    public fun decodeSlice(input: ByteArray, output: ByteArray): DecodeSliceResult {
        val outcome =
            internalDecode(
                input,
                output,
                internalDecodedLenEstimate(input.size),
            )
        val metadata = outcome.value
        return if (metadata != null) {
            DecodeSliceResult.ok(metadata.decodedLen)
        } else {
            DecodeSliceResult.failure(checkNotNull(outcome.error))
        }
    }

    /**
     * Decode the input into the provided output slice.
     *
     * Returns the number of bytes written to the slice.
     *
     * This will not write any bytes past exactly what is decoded (no stray garbage bytes at the
     * end).
     *
     * See [io.github.kotlinmania.base64.decodedLenEstimate] for calculating buffer sizes.
     *
     * See [decodeSlice] for a version that returns an error instead of throwing if the output
     * buffer is too small.
     *
     * # Throws
     *
     * Throws if the provided output buffer is too small for the decoded data.
     */
    public fun decodeSliceUnchecked(input: ByteArray, output: ByteArray): DecodeCountResult {
        val outcome =
            internalDecode(
                input,
                output,
                internalDecodedLenEstimate(input.size),
            )
        val metadata = outcome.value
        if (metadata != null) {
            return DecodeCountResult.ok(metadata.decodedLen)
        }
        return when (val err = checkNotNull(outcome.error)) {
            is DecodeSliceError.DecodeErrorVariant -> DecodeCountResult.failure(err.error)
            DecodeSliceError.OutputSliceTooSmall ->
                throw IllegalStateException("Output slice is too small")
        }
    }
}

/** The minimal level of configuration that engines must support. */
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
public enum class DecodePaddingMode {
    /** Canonical padding is allowed, but any fewer padding bytes than that is also allowed. */
    Indifferent,

    /** Padding must be canonical (0, 1, or 2 `=` as needed to produce a 4 byte suffix). */
    RequireCanonical,

    /** Padding must be absent — for when you want predictable padding, without any wasted bytes. */
    RequireNone,
}

/** Metadata about the result of a decode operation. */
public class DecodeMetadata internal constructor(
    /** Number of decoded bytes output. */
    internal val decodedLen: Int,
    /** Offset of the first padding byte in the input, if any. */
    internal val paddingOffset: Int?,
) {
    public fun clone(): DecodeMetadata = DecodeMetadata(decodedLen, paddingOffset)

    public fun fmt(f: StringBuilder) {
        DebugStruct(f, "DecodeMetadata")
            .field("decodedLen", decodedLen)
            .field("paddingOffset", paddingOffset)
            .finish()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodeMetadata) return false
        return decodedLen == other.decodedLen && paddingOffset == other.paddingOffset
    }

    override fun hashCode(): Int {
        var result = decodedLen
        result = 31 * result + (paddingOffset ?: -1)
        return result
    }

    override fun toString(): String {
        val out = StringBuilder()
        fmt(out)
        return out.toString()
    }

    internal companion object {
        internal fun new(decodedBytes: Int, paddingIndex: Int?): DecodeMetadata =
            DecodeMetadata(decodedLen = decodedBytes, paddingOffset = paddingIndex)
    }
}
