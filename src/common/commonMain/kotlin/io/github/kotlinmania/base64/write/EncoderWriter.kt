// port-lint: source write/encoder.rs
package io.github.kotlinmania.base64.write

import io.github.kotlinmania.base64.Base64Exception
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeEstimate
import io.github.kotlinmania.base64.io.ByteWriter
import io.github.kotlinmania.base64.io.StreamError
import io.github.kotlinmania.base64.io.StreamErrorKind
import io.github.kotlinmania.base64.io.StreamIoCountResult
import io.github.kotlinmania.base64.io.StreamIoUnitResult
import io.github.kotlinmania.rustlang.core.fmt.DebugStruct
import io.github.kotlinmania.rustlang.core.num.checkedSub

public const val ENCODER_BUF_SIZE: Int = 1024

private const val MAX_INPUT_LEN: Int = ENCODER_BUF_SIZE / 4 * 3
private const val MIN_ENCODE_CHUNK_SIZE: Int = 3

/** Outcome of finalizing an [EncoderWriter] via [EncoderWriter.finish]. */
// generic by design: finish() unwraps and returns the concrete wrapped ByteWriter subtype W.
public class EncoderFinishResult<W : ByteWriter> internal constructor(
    public val value: W?,
    public val error: StreamError?,
) {
    init {
        require((value == null) != (error == null)) {
            "EncoderFinishResult must carry exactly one of value or error"
        }
    }

    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun getOrNull(): W? = value

    public fun errorOrNull(): StreamError? = error

    public fun exceptionOrNull(): StreamError? = error

    public fun getOrThrow(): W {
        val currentValue = value
        if (currentValue != null) return currentValue
        val err = checkNotNull(error)
        throw Base64Exception(err.toString(), err)
    }

    public fun unwrap(): W = getOrThrow()

    public fun unwrapErr(): StreamError =
        error ?: throw IllegalStateException("called unwrapErr on a successful EncoderFinishResult: $value")

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncoderFinishResult<*>) return false
        return value == other.value && error == other.error
    }

    override fun hashCode(): Int {
        var result = value?.hashCode() ?: 0
        result = 31 * result + (error?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        if (value != null) "Ok($value)" else "Err($error)"

    public companion object {
        public fun <W : ByteWriter> ok(value: W): EncoderFinishResult<W> = EncoderFinishResult(value, null)

        public fun <W : ByteWriter> failure(error: StreamError): EncoderFinishResult<W> =
            EncoderFinishResult(null, error)
    }
}

/**
 * A [ByteWriter] implementation that base64 encodes data before delegating to the wrapped writer.
 *
 * Because base64 has special handling for the end of the input data (padding, etc), there's a
 * [finish] method on this type that encodes any leftover input bytes and adds padding if
 * appropriate.
 *
 * # Panics
 *
 * Calling [write] (or related methods) or [finish] after [finish] has completed without
 * error is invalid and will throw an [IllegalStateException].
 *
 * # Errors
 *
 * Base64 encoding itself does not generate errors, but errors from the wrapped writer will be
 * returned as per the contract of [ByteWriter].
 *
 * # Performance
 *
 * It has some minor performance loss compared to encoding slices (a couple percent).
 * It does not do any heap allocation.
 */
// generic by design: parameterized by Engine types and concrete ByteWriter so finish() and intoInner() preserve W.
public class EncoderWriter<C : Config, D : DecodeEstimate, W : ByteWriter>(
    delegate: W,
    private val engine: Engine<C, D>,
) : ByteWriter {
    private var delegate: W? = delegate
    private val extraInput = ByteArray(MIN_ENCODE_CHUNK_SIZE)
    private var extraInputOccupiedLen = 0
    private val output = ByteArray(ENCODER_BUF_SIZE)
    private var outputOccupiedLen = 0
    private var panicked: Boolean = false

    /**
     * Encode all remaining buffered data and write it, including any trailing incomplete input
     * triples and associated padding.
     *
     * Once this succeeds, no further writes or calls to this method are allowed.
     *
     * This may write to the delegate writer multiple times if the delegate writer does not accept
     * all input provided to its [write] each invocation.
     *
     * Returns the writer that this was constructed around.
     */
    public fun finish(): EncoderFinishResult<W> {
        if (delegate == null) {
            throw IllegalStateException("Encoder has already had finish() called")
        }

        writeFinalLeftovers().getOrElse { return EncoderFinishResult.failure(it) }
        val writer = delegate ?: throw IllegalStateException("Writer must be present")
        delegate = null
        return EncoderFinishResult.ok(writer)
    }

    private fun writeFinalLeftovers(): StreamIoUnitResult {
        if (delegate == null) {
            return StreamIoUnitResult.ok()
        }

        writeAllEncodedOutput().getOrElse { return StreamIoUnitResult.failure(it) }

        if (extraInputOccupiedLen > 0) {
            val encodedLen =
                engine
                    .encodeSlice(extraInput.copyOfRange(0, extraInputOccupiedLen), output)
                    .getOrThrow()
            outputOccupiedLen = encodedLen

            writeAllEncodedOutput().getOrElse { return StreamIoUnitResult.failure(it) }
            extraInputOccupiedLen = 0
        }

        return StreamIoUnitResult.ok()
    }

    private fun writeToDelegate(currentOutputLen: Int): StreamIoUnitResult {
        val writer = delegate ?: throw IllegalStateException("Writer must be present")
        panicked = true
        val outcome = writer.write(output, 0, currentOutputLen)
        panicked = false

        val consumed = outcome.getOrElse { return StreamIoUnitResult.failure(it) }

        require(consumed in 0..currentOutputLen)
        if (consumed < currentOutputLen) {
            outputOccupiedLen = checkNotNull(currentOutputLen.checkedSub(consumed))
            output.copyInto(output, 0, consumed, currentOutputLen)
        } else {
            outputOccupiedLen = 0
        }

        return StreamIoUnitResult.ok()
    }

    private fun writeAllEncodedOutput(): StreamIoUnitResult {
        while (outputOccupiedLen > 0) {
            val remainingLen = outputOccupiedLen
            val result = writeToDelegate(remainingLen)
            val error = result.error
            if (error != null) {
                if (error.kind == StreamErrorKind.Interrupted) {
                    continue
                }
                return result
            }
        }

        return StreamIoUnitResult.ok()
    }

    /**
     * Encode input and then write to the delegate writer.
     *
     * Under non-error circumstances, this returns [StreamIoCountResult.ok] with the value being the
     * number of bytes of [buffer] consumed.
     *
     * If the previous call to [write] provided more (encoded) data than the delegate writer could
     * accept in a single call to its [write], the remaining data is buffered. As long as buffered
     * data is present, subsequent calls to [write] will try to write the remaining buffered data
     * to the delegate and return either `StreamIoCountResult.ok(0)` -- and therefore not consume
     * any of the input -- or an error.
     *
     * # Errors
     *
     * Any errors emitted by the delegate writer are returned.
     */
    override fun write(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): StreamIoCountResult {
        require(offset >= 0)
        require(length >= 0)
        require(offset + length <= buffer.size)

        if (delegate == null) {
            throw IllegalStateException("Cannot write more after calling finish()")
        }

        if (length == 0) {
            return StreamIoCountResult.ok(0)
        }

        if (outputOccupiedLen > 0) {
            val currentLen = outputOccupiedLen
            val leftoverWrite = writeToDelegate(currentLen)
            val err = leftoverWrite.error
            return if (err != null) {
                StreamIoCountResult.failure(err)
            } else {
                StreamIoCountResult.ok(0)
            }
        }

        var extraInputReadLen = 0
        var inputOffset = offset
        var inputLen = length
        val origExtraLen = extraInputOccupiedLen
        var encodedSize = 0
        var maxInputLen = MAX_INPUT_LEN

        if (extraInputOccupiedLen > 0) {
            if (inputLen + extraInputOccupiedLen >= MIN_ENCODE_CHUNK_SIZE) {
                extraInputReadLen = MIN_ENCODE_CHUNK_SIZE - extraInputOccupiedLen
                buffer.copyInto(
                    extraInput,
                    extraInputOccupiedLen,
                    inputOffset,
                    inputOffset + extraInputReadLen,
                )

                val len = engine.internalEncode(extraInput, output)
                check(len == 4)

                inputOffset += extraInputReadLen
                inputLen -= extraInputReadLen
                extraInputOccupiedLen = 0
                encodedSize = 4
                maxInputLen = MAX_INPUT_LEN - MIN_ENCODE_CHUNK_SIZE
            } else {
                extraInput[extraInputOccupiedLen] = buffer[inputOffset]
                extraInputOccupiedLen += 1
                return StreamIoCountResult.ok(1)
            }
        } else if (inputLen < MIN_ENCODE_CHUNK_SIZE) {
            buffer.copyInto(extraInput, 0, inputOffset, inputOffset + inputLen)
            extraInputOccupiedLen = inputLen
            return StreamIoCountResult.ok(inputLen)
        }

        val inputCompleteChunksLen = inputLen - (inputLen % MIN_ENCODE_CHUNK_SIZE)
        val inputChunksToEncodeLen = minOf(inputCompleteChunksLen, maxInputLen)
        if (inputChunksToEncodeLen > 0) {
            val encodedInput = ByteArray(inputChunksToEncodeLen / MIN_ENCODE_CHUNK_SIZE * 4)
            val encodedInputLen =
                engine.internalEncode(
                    buffer.copyOfRange(inputOffset, inputOffset + inputChunksToEncodeLen),
                    encodedInput,
                )
            encodedInput.copyInto(
                output,
                encodedSize,
                0,
                encodedInputLen,
            )
            encodedSize += encodedInputLen
        }

        val delegateResult = writeToDelegate(encodedSize)
        val delegateError = delegateResult.error
        if (delegateError != null) {
            extraInputOccupiedLen = origExtraLen
            return StreamIoCountResult.failure(delegateError)
        }

        return StreamIoCountResult.ok(extraInputReadLen + inputChunksToEncodeLen)
    }

    /**
     * Because this is usually treated as OK to call multiple times, it will *not* flush any
     * incomplete chunks of input or write padding.
     *
     * # Errors
     *
     * The first error that is not of [StreamErrorKind.Interrupted] will be returned.
     */
    override fun flush(): StreamIoUnitResult {
        writeAllEncodedOutput().getOrElse { return StreamIoUnitResult.failure(it) }
        return (delegate ?: throw IllegalStateException("Writer must be present")).flush()
    }

    /**
     * Unwraps this [EncoderWriter], detaching and returning the base writer it writes base64
     * encoded output to.
     *
     * Normally this method should not be needed, since [finish] returns the inner writer if
     * it completes successfully. That will also ensure all data has been flushed, which the
     * [intoInner] function does *not* do.
     *
     * Calling this method detaches the inner writer without flushing buffered data. Calling
     * [intoInner], [finish], [write], or [flush] afterward (or calling [intoInner] after [finish]
     * has completed successfully) will throw an [IllegalStateException], since the writer has
     * already been returned, while [close] and [drop] become no-ops.
     *
     * This method may be useful if the writer implements additional APIs beyond [ByteWriter]. Note
     * that the inner writer might be in an error state or have an incomplete base64 string written
     * to it.
     */
    public fun intoInner(): W {
        val writer = delegate ?: throw IllegalStateException("Encoder has already had finish() called")
        delegate = null
        return writer
    }

    public fun close(): StreamIoUnitResult =
        if (panicked) {
            StreamIoUnitResult.ok()
        } else {
            writeFinalLeftovers()
        }

    /**
     * Flush final buffered leftovers on scope exit while ignoring delegate write errors, matching
     * upstream destructor behavior (and skipping any write if the delegate threw while writing).
     */
    public fun drop() {
        if (!panicked) {
            writeFinalLeftovers()
        }
    }

    public fun fmt(f: StringBuilder) {
        DebugStruct(f, "EncoderWriter")
            .field("extraInput", extraInput.contentToString())
            .field("extraInputOccupiedLen", extraInputOccupiedLen)
            .field("outputPrefix", output.copyOfRange(0, minOf(5, output.size)).contentToString())
            .field("outputOccupiedLen", outputOccupiedLen)
            .finish()
    }

    override fun toString(): String {
        val out = StringBuilder()
        fmt(out)
        return out.toString()
    }

    public companion object {
        /**
         * Create a new encoder that will write to the provided delegate writer.
         */
        public fun <C : Config, D : DecodeEstimate, W : ByteWriter> new(
            delegate: W,
            engine: Engine<C, D>,
        ): EncoderWriter<C, D, W> = EncoderWriter(delegate, engine)

        /** Create a new encoder backed by a [GeneralPurpose] engine. */
        public fun forGeneralPurpose(
            delegate: ByteWriter,
            engine: GeneralPurpose,
        ): EncoderWriter<GeneralPurposeConfig, GeneralPurposeEstimate, ByteWriter> =
            EncoderWriter(delegate, engine)
    }
}
