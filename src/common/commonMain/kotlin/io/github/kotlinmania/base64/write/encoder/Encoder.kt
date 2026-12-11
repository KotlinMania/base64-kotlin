// port-lint: source write/encoder.rs
@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.write.encoder

import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.rustlang.alloc.io.impls.flush
import io.github.kotlinmania.rustlang.alloc.io.impls.write
import io.github.kotlinmania.rustlang.core.fmt.Error
import io.github.kotlinmania.rustlang.core.fmt.Formatter
import io.github.kotlinmania.rustlang.core.io.error.ErrorKind
import io.github.kotlinmania.rustlang.core.io.error.Result
import io.github.kotlinmania.rustlang.core.io.write.Write
import io.github.kotlinmania.rustlang.core.mem.rotateLeft
import io.github.kotlinmania.rustlang.core.num.checkedSub
import io.github.kotlinmania.rustlang.core.result.Result as RustResult

public val BUF_SIZE: Int = 1024

/**
 * The most bytes whose encoding will fit in `BUF_SIZE`
 */
public val MAX_INPUT_LEN: Int = BUF_SIZE / 4 * 3

// 3 bytes of input = 4 bytes of base64, always (because we don't allow line wrapping)
public val MIN_ENCODE_CHUNK_SIZE: Int = 3

/**
 * A `Write` implementation that base64 encodes data before delegating to the wrapped writer.
 *
 * Because base64 has special handling for the end of the input data (padding, etc), there's a
 * `finish()` method on this type that encodes any leftover input bytes and adds padding if
 * appropriate. It's called automatically when deallocated (see the `Drop` implementation), but
 * any error that occurs when invoking the underlying writer will be suppressed. If you want to
 * handle such errors, call `finish()` yourself.
 *
 * # Examples
 *
 * ```kotlin
 * import base64.engine.generalPurpose
 * import base64.engine.generalpurpose.STANDARD
 * import base64.write.EncoderWriter
 * import io.github.kotlinmania.rustlang.core.io.write.Write
 *
 * // use a vec as the simplest possible `Write` -- in real code this is probably a file, etc.
 * var enc = EncoderWriter.new(Vec.new(), STANDARD)
 * // handle errors as you normally would
 * enc.writeAll("asdf".encodeToByteArray()).unwrap()
 * // could leave this out to be called by Drop, if you don't care
 * // about handling errors or getting the delegate writer back
 * val delegate = enc.finish().unwrap()
 * // base64 was written to the writer
 * check("YXNkZg==".encodeToByteArray() == delegate)
 * ```
 *
 * # Panics
 *
 * Calling `write()` (or related methods) or `finish()` after `finish()` has completed without
 * error is invalid and will panic.
 *
 * # Errors
 *
 * Base64 encoding itself does not generate errors, but errors from the wrapped writer will be
 * returned as per the contract of `Write`.
 *
 * # Performance
 *
 * It has some minor performance loss compared to encoding slices (a couple percent).
 * It does not do any heap allocation.
 *
 * # Limitations
 *
 * Owing to the specification of the `write` and `flush` methods on the `Write` trait and their
 * implications for a buffering implementation, these methods may not behave as expected. In
 * particular, calling `writeAll` on this interface may fail with `io.ErrorKind.WriteZero`.
 * See the documentation of the `Write` trait implementation for further details.
 */
public open class EncoderWriter<E : Engine<Config, DecodeEstimate>, W : Write<W>, Config, DecodeEstimate>(
    public var engine: E,
    /**
     * Where encoded data is written to. It's an Option as it's None immediately before Drop is
     * called so that finish() can return the underlying writer. None implies that finish() has
     * been called successfully.
     */
    public var delegate: W?,
    /**
     * Holds a partial chunk, if any, after the last `write()`, so that we may then fill the chunk
     * with the next `write()`, encode it, then proceed with the rest of the input normally.
     */
    public var extraInput: UByteArray,
    /**
     * How much of `extra` is occupied, in `[0, MIN_ENCODE_CHUNK_SIZE]`.
     */
    public var extraInputOccupiedLen: Int,
    /**
     * Buffer to encode into. May hold leftover encoded bytes from a previous write call that the underlying writer
     * did not write last time.
     */
    public var output: UByteArray,
    /**
     * How much of `output` is occupied with encoded data that couldn't be written last time
     */
    public var outputOccupiedLen: Int,
    /**
     * panic safety: don't write again in destructor if writer panicked while we were writing to it
     */
    public var panicked: Boolean,
) : Write<EncoderWriter<E, W, Config, DecodeEstimate>>,
    AutoCloseable {
    override fun close() {
        this.drop()
    }

    public open fun fmt(f: Formatter): RustResult<Unit, Error> = f.writeStr("extra_input: ${this.extraInput} extra_input_occupied_len:${this.extraInputOccupiedLen} output[..5]: ${((this.output).sliceArray(0 until 5))} output_occupied_len: ${this.outputOccupiedLen}")

    /**
     * Encode all remaining buffered data and write it, including any trailing incomplete input
     * triples and associated padding.
     *
     * Once this succeeds, no further writes or calls to this method are allowed.
     *
     * This may write to the delegate writer multiple times if the delegate writer does not accept
     * all input provided to its `write` each invocation.
     *
     * If you don't care about error handling, it is not necessary to call this function, as the
     * equivalent finalization is done by the Drop impl.
     *
     * Returns the writer that this was constructed around.
     *
     * # Errors
     *
     * The first error that is not of `ErrorKind.Interrupted` will be returned.
     */
    public open fun finish(): Result<W> {
        // If we could consume self in finish(), we wouldn't have to worry about this case, but
        // finish() is retryable in the face of I/O errors, so we can't consume here.
        if (this.delegate == null) {
            error("Encoder has already had finish() called")
        }
        when (val tryResult = this.writeFinalLeftovers()) {
            is RustResult.Ok<*, *> -> tryResult.okValue()
            is RustResult.Err<*, *> -> return RustResult.Err<W, io.github.kotlinmania.rustlang.core.io.error.Error>(tryResult.errValue())
        }
        val writer = (this.delegate.also { this.delegate = null } ?: error("Writer must be present"))
        return RustResult.Ok<W, io.github.kotlinmania.rustlang.core.io.error.Error>(writer)
    }

    /**
     * Write any remaining buffered data to the delegate writer.
     */
    public open fun writeFinalLeftovers(): Result<Unit> {
        if (this.delegate == null) {
            // finish() has already successfully called this, and we are now in drop() with a None
            // writer, so just no-op
            return RustResult.Ok<Unit, io.github.kotlinmania.rustlang.core.io.error.Error>(Unit)
        }
        when (val tryResult = this.writeAllEncodedOutput()) {
            is RustResult.Ok<*, *> -> tryResult.okValue()
            is RustResult.Err<*, *> -> return RustResult.Err<Unit, io.github.kotlinmania.rustlang.core.io.error.Error>(tryResult.errValue())
        }
        if (this.extraInputOccupiedLen > 0) {
            val encodedLen = this.engine.encodeSlice(((this.extraInput).sliceArray(0 until this.extraInputOccupiedLen)), this.output.toMutableList()).expect("buffer is large enough")
            this.outputOccupiedLen = encodedLen
            when (val tryResult = this.writeAllEncodedOutput()) {
                is RustResult.Ok<*, *> -> tryResult.okValue()
                is RustResult.Err<*, *> -> return RustResult.Err<Unit, io.github.kotlinmania.rustlang.core.io.error.Error>(tryResult.errValue())
            }
            // write succeeded, do not write the encoding of extra again if finish() is retried
            this.extraInputOccupiedLen = 0
        }
        return RustResult.Ok<Unit, io.github.kotlinmania.rustlang.core.io.error.Error>(Unit)
    }

    /**
     * Write as much of the encoded output to the delegate writer as it will accept, and store the
     * leftovers to be attempted at the next write() call. Updates `self.outputOccupiedLen`.
     *
     * # Errors
     *
     * Errors from the delegate writer are returned. In the case of an error,
     * `self.outputOccupiedLen` will not be updated, as errors from `write` are specified to mean
     * that no write took place.
     */
    public open fun writeToDelegate(currentOutputLen: Int): Result<Unit> {
        this.panicked = true
        val res = (this.delegate ?: error("Writer must be present")).write(((this.output).sliceArray(0 until currentOutputLen)).asList())
        this.panicked = false
        return res.map({ consumed ->
            check(consumed <= currentOutputLen)
            if (consumed < currentOutputLen) {
                this.outputOccupiedLen = currentOutputLen.checkedSub(consumed.toInt())!!
                // If we're blocking on I/O, the minor inefficiency of copying bytes to the
                // start of the buffer is the least of our concerns...
                // Note Rotate moves more than we need to; copyWithin now stable.
                this.output.rotateLeft(consumed)
            } else {
                this.outputOccupiedLen = 0
            }
        })
    }

    /**
     * Write all buffered encoded output. If this returns `Ok`, `self.outputOccupiedLen` is `0`.
     *
     * This is basically writeAll for the remaining buffered data but without the undesirable
     * abort-on-`Ok(0)` behavior.
     *
     * # Errors
     *
     * Any error emitted by the delegate writer abort the write loop and is returned, unless it's
     * `Interrupted`, in which case the error is ignored and writes will continue.
     */
    public open fun writeAllEncodedOutput(): Result<Unit> {
        while (this.outputOccupiedLen > 0) {
            val remainingLen = this.outputOccupiedLen
            run {
                val matchVal = this.writeToDelegate(remainingLen)
                when {
                    // try again on interrupts ala writeAll
                    matchVal is RustResult.Err && matchVal.errValue().kind() == ErrorKind.Interrupted -> {}
                    // other errors return
                    matchVal is RustResult.Err -> {
                        val e = matchVal.errValue()
                        return RustResult.Err<Unit, io.github.kotlinmania.rustlang.core.io.error.Error>(e)
                    }
                    // success no-ops because remaining length is already updated
                    matchVal is RustResult.Ok -> {}
                    else -> error("unreachable")
                }
            }
        }
        check(0 == this.outputOccupiedLen)
        return RustResult.Ok<Unit, io.github.kotlinmania.rustlang.core.io.error.Error>(Unit)
    }

    /**
     * Unwraps this `EncoderWriter`, returning the base writer it writes base64 encoded output
     * to.
     *
     * Normally this method should not be needed, since `finish()` returns the inner writer if
     * it completes successfully. That will also ensure all data has been flushed, which the
     * `intoInner()` function does *not* do.
     *
     * Calling this method after `finish()` has completed successfully will panic, since the
     * writer has already been returned.
     *
     * This method may be useful if the writer implements additional APIs beyond the `Write`
     * trait. Note that the inner writer might be in an error state or have an incomplete
     * base64 string written to it.
     */
    public open fun intoInner(): W = (this.delegate.also { this.delegate = null } ?: error("Encoder has already had finish() called"))

    /**
     * Encode input and then write to the delegate writer.
     *
     * Under non-error circumstances, this returns `Ok` with the value being the number of bytes
     * of `input` consumed. The value may be `0`, which interacts poorly with `writeAll`, which
     * interprets `Ok(0)` as an error, despite it being allowed by the contract of `write`. See
     * <https://github.com/rust-lang/rust/issues/56889> for more on that.
     *
     * If the previous call to `write` provided more (encoded) data than the delegate writer could
     * accept in a single call to its `write`, the remaining data is buffered. As long as buffered
     * data is present, subsequent calls to `write` will try to write the remaining buffered data
     * to the delegate and return either `Ok(0)` -- and therefore not consume any of `input` -- or
     * an error.
     *
     * # Errors
     *
     * Any errors emitted by the delegate writer are returned.
     */
    public override fun write(input: List<UByte>): Result<Int> {
        val input1 = input
        if (this.delegate == null) {
            error("Cannot write more after calling finish()")
        }
        if (input1.isEmpty()) {
            return RustResult.Ok<Int, io.github.kotlinmania.rustlang.core.io.error.Error>(0)
        }
        // The contract of `Write.write` places some constraints on this implementation:
        // - a call to `write()` represents at most one call to a wrapped `Write`, so we can't
        // iterate over the input and encode multiple chunks.
        // - Errors mean that "no bytes were written to this writer", so we need to reset the
        // internal state to what it was before the error occurred
        // before reading any input, write any leftover encoded output from last time
        if (this.outputOccupiedLen > 0) {
            val currentLen = this.outputOccupiedLen
            return this.writeToDelegate(currentLen).map({ 0 })
        }
        check(0 == this.outputOccupiedLen)
        // how many bytes, if any, were read into `extra` to create a triple to encode
        var extraInputReadLen = 0
        var input2 = input1
        val origExtraLen = this.extraInputOccupiedLen
        var encodedSize = 0
        // always a multiple of MIN_ENCODE_CHUNK_SIZE
        var maxInputLen = MAX_INPUT_LEN
        // process leftover un-encoded input from last write
        if (this.extraInputOccupiedLen > 0) {
            check(this.extraInputOccupiedLen < 3)
            if (input2.size + this.extraInputOccupiedLen >= MIN_ENCODE_CHUNK_SIZE) {
                // Fill up `extra`, encode that into `output`, and consume as much of the rest of
                // `input` as possible.
                // We could write just the encoding of `extra` by itself but then we'd have to
                // return after writing only 4 bytes, which is inefficient if the underlying writer
                // would make a syscall.
                extraInputReadLen = MIN_ENCODE_CHUNK_SIZE - this.extraInputOccupiedLen
                check(extraInputReadLen > 0)
                // overwrite only bytes that weren't already used. If we need to rollback extraLen
                // (when the subsequent write errors), the old leading bytes will still be there.
                run { val dstTmp0 = this.extraInput; val srcTmp0 = ((input2).subList(0, extraInputReadLen)); for (idxTmp0 in srcTmp0.indices) dstTmp0[(this.extraInputOccupiedLen) + idxTmp0] = srcTmp0[idxTmp0] }
                val len = this.engine.internalEncode(((this.extraInput).sliceArray(0 until MIN_ENCODE_CHUNK_SIZE)).asList(), this.output.toMutableList())
                check(4 == len)
                input2 = ((input2).subList(extraInputReadLen, (input2).size))
                // consider extra to be used up, since we encoded it
                this.extraInputOccupiedLen = 0
                // don't clobber where we just encoded to
                encodedSize = 4
                // and don't read more than can be encoded
                maxInputLen = MAX_INPUT_LEN - MIN_ENCODE_CHUNK_SIZE
                // fall through to normal encoding
            } else {
                // `extra` and `input` are non empty, but `| extra | + | input |<3`, so there must be
                // 1 byte in each.
                check(1 == input2.size)
                check(1 == this.extraInputOccupiedLen)
                this.extraInput[this.extraInputOccupiedLen] = input2[0]
                this.extraInputOccupiedLen += 1
                return RustResult.Ok<Int, io.github.kotlinmania.rustlang.core.io.error.Error>(1)
            }
        } else if (input2.size < MIN_ENCODE_CHUNK_SIZE) {
            // `extra` is empty, and `input` fits inside it
            run { val dstTmp1 = this.extraInput; val srcTmp1 = input2; for (idxTmp1 in srcTmp1.indices) dstTmp1[idxTmp1] = srcTmp1[idxTmp1] }
            this.extraInputOccupiedLen = input2.size
            return RustResult.Ok<Int, io.github.kotlinmania.rustlang.core.io.error.Error>(input2.size)
        }
        // either 0 or 1 complete chunks encoded from extra
        check(encodedSize == 0 || encodedSize == 4)
        check(MAX_INPUT_LEN == maxInputLen || MAX_INPUT_LEN == maxInputLen + MIN_ENCODE_CHUNK_SIZE)
        // encode complete triples only
        val inputCompleteChunksLen = input2.size - (input2.size % MIN_ENCODE_CHUNK_SIZE)
        val inputChunksToEncodeLen = minOf(inputCompleteChunksLen, maxInputLen)
        check(0 == maxInputLen % MIN_ENCODE_CHUNK_SIZE)
        check(0 == inputChunksToEncodeLen % MIN_ENCODE_CHUNK_SIZE)
        encodedSize += run { val subSlice1 = this.output.sliceArray(encodedSize until this.output.size); try { this.engine.internalEncode(((input2).subList(0, (inputChunksToEncodeLen))), subSlice1) } finally { subSlice1.copyInto(this.output, destinationOffset = encodedSize) } }
        // not updating `self.outputOccupiedLen` here because if the below write fails, it should
        // "never take place" -- the buffer contents we encoded are ignored and perhaps retried
        // later, if the consumer chooses.
        return this.writeToDelegate(encodedSize).map({ extraInputReadLen + inputChunksToEncodeLen }).mapErr({ e ->
            // in case we filled and encoded `extra`, reset extraLen
            this.extraInputOccupiedLen = origExtraLen
            e
        })
    }

    /**
     * Because this is usually treated as OK to call multiple times, it will *not* flush any
     * incomplete chunks of input or write padding.
     * # Errors
     *
     * The first error that is not of [ErrorKind.Interrupted] will be returned.
     */
    public override fun flush(): Result<Unit> {
        when (val tryResult = this.writeAllEncodedOutput()) {
            is RustResult.Ok<*, *> -> tryResult.okValue()
            is RustResult.Err<*, *> -> return RustResult.Err<Unit, io.github.kotlinmania.rustlang.core.io.error.Error>(tryResult.errValue())
        }
        return (this.delegate ?: error("Writer must be present")).flush()
    }

    public open fun drop() {
        if (!this.panicked) {
            // like `BufWriter`, ignore errors during drop
            this.writeFinalLeftovers()
        }
    }

    public companion object {
        /**
         * Create a new encoder that will write to the provided delegate writer.
         */
        public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>, W : Write<W>> new(delegate: W, engine: E): EncoderWriter<E, W, Config, DecodeEstimate> = EncoderWriter(engine = engine, delegate = delegate, extraInput = UByteArray(MIN_ENCODE_CHUNK_SIZE) { 0u.toUByte() }, extraInputOccupiedLen = 0, output = UByteArray(BUF_SIZE) { 0u.toUByte() }, outputOccupiedLen = 0, panicked = false)
    }
}
