// port-lint: source read/decoder.rs
@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.read.decoder

import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.decode.DecodeError
import io.github.kotlinmania.base64.decode.DecodeSliceError
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.rustlang.alloc.io.error.new
import io.github.kotlinmania.rustlang.alloc.io.read.Read
import io.github.kotlinmania.rustlang.core.fmt.Formatter
import io.github.kotlinmania.rustlang.core.fmt.builders.debugStructNew
import io.github.kotlinmania.rustlang.core.io.error.Error
import io.github.kotlinmania.rustlang.core.io.error.ErrorKind
import io.github.kotlinmania.rustlang.core.mem.copyWithin
import io.github.kotlinmania.rustlang.core.num.checkedMul
import io.github.kotlinmania.rustlang.core.ops.range.Bound
import io.github.kotlinmania.rustlang.core.ops.range.RangeBounds
import io.github.kotlinmania.rustlang.core.result.Result

// This should be large, but it has to fit on the stack.
public val BUF_SIZE: Int = 1024

// 4 bytes of base64 data encode 3 bytes of raw data (modulo padding).
public val BASE64_CHUNK_SIZE: Int = 4

public val DECODED_CHUNK_SIZE: Int = 3

/**
 * A `Read` implementation that decodes base64 data read from an underlying reader.
 *
 * # Examples
 *
 * ```kotlin
 * import base64.engine.generalPurpose
 * import base64.engine.generalpurpose.STANDARD
 * import base64.read.DecoderReader
 * import io.github.kotlinmania.rustlang.alloc.io.read.Read
 * import io.github.kotlinmania.rustlang.std.io.Cursor
 *
 * // use a cursor as the simplest possible `Read` -- in real code this is probably a file, etc.
 * var wrappedReader = Cursor.new("YXNkZg==".encodeToByteArray())
 * var decoder = DecoderReader.new(wrappedReader, STANDARD)
 * // handle errors as you normally would
 * val result = Vec.new()
 * decoder.readToEnd(result).unwrap()
 * check("asdf".encodeToByteArray() == (result).asSlice())
 * ```
 */
public open class DecoderReader<E : Engine<Config, DecodeEstimate>, R : Read<R>, Config, DecodeEstimate>(
    public var engine: E,
    /**
     * Where b64 data is read from
     */
    public var inner: R,
    /**
     * Holds b64 data read from the delegate reader.
     */
    public var b64Buffer: UByteArray,
    /**
     * The start of the pending buffered data in `b64Buffer`.
     */
    public var b64Offset: Int,
    /**
     * The amount of buffered b64 data after `b64Offset` in `b64Len`.
     */
    public var b64Len: Int,
    /**
     * Since the caller may provide us with a buffer of size 1 or 2 that's too small to copy a
     * decoded chunk in to, we have to be able to hang on to a few decoded bytes.
     * Technically we only need to hold 2 bytes, but then we'd need a separate temporary buffer to
     * decode 3 bytes into and then juggle copying one byte into the provided read buf and the rest
     * into here, which seems like a lot of complexity for 1 extra byte of storage.
     */
    public var decodedChunkBuffer: UByteArray,
    /**
     * Index of start of decoded data in `decodedChunkBuffer`
     */
    public var decodedOffset: Int,
    /**
     * Length of decoded data after `decodedOffset` in `decodedChunkBuffer`
     */
    public var decodedLen: Int,
    /**
     * Input length consumed so far.
     * Used to provide accurate offsets in errors
     */
    public var inputConsumedLen: Int,
    /**
     * offset of previously seen padding, if any
     */
    public var paddingOffset: Int?,
) : Read<DecoderReader<E, R, Config, DecodeEstimate>> {
    // exclude b64Buffer as it's uselessly large
    public open fun fmt(f: Formatter): Result<Unit, io.github.kotlinmania.rustlang.core.fmt.Error> =
        run {
            debugStructNew(f, "DecoderReader")
                .field("b64_offset", this.b64Offset)
                .field("b64_len", this.b64Len)
                .field("decoded_chunk_buffer", this.decodedChunkBuffer)
                .field("decoded_offset", this.decodedOffset)
                .field("decoded_len", this.decodedLen)
                .field("input_consumed_len", this.inputConsumedLen)
                .field("padding_offset", this.paddingOffset)
                .finish()
            Result.Ok<Unit, io.github.kotlinmania.rustlang.core.fmt.Error>(Unit)
        }

    /**
     * Write as much as possible of the decoded buffer into the target buffer.
     * Must only be called when there is something to write and space to write into.
     * Returns a Result with the number of (decoded) bytes copied.
     */
    public open fun flushDecodedBuf(buf: MutableList<UByte>): Result<Int, Error> {
        check(this.decodedLen > 0)
        check(!buf.isEmpty())
        val copyLen = minOf(this.decodedLen, buf.size)
        check(copyLen > 0)
        check(copyLen <= this.decodedLen)
        run { val dstTmp0 = buf; val srcTmp0 = ((this.decodedChunkBuffer).sliceArray(this.decodedOffset until this.decodedOffset + copyLen)); for (idxTmp0 in srcTmp0.indices) dstTmp0[idxTmp0] = srcTmp0[idxTmp0] }
        this.decodedOffset += copyLen
        this.decodedLen -= copyLen
        check(this.decodedLen < DECODED_CHUNK_SIZE)
        return Result.Ok<Int, Error>(copyLen)
    }

    /**
     * Read into the remaining space in the buffer after the current contents.
     * Must only be called when there is space to read into in the buffer.
     * Returns the number of bytes read.
     */
    public open fun readFromDelegate(): Result<Int, Error> {
        check(this.b64Offset + this.b64Len < BUF_SIZE)
        val read = when (val tryResult = run { val subSlice0 = this.b64Buffer.sliceArray(this.b64Offset + this.b64Len until this.b64Buffer.size); try { this.inner.read(subSlice0) } finally { subSlice0.copyInto(this.b64Buffer, destinationOffset = this.b64Offset + this.b64Len) } }) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<Int, Error>(tryResult.errValue()) }
        this.b64Len += read
        check(this.b64Offset + this.b64Len <= BUF_SIZE)
        return Result.Ok<Int, Error>(read)
    }

    /**
     * Decode the requested number of bytes from the b64 buffer into the provided buffer. It's the
     * caller's responsibility to choose the number of b64 bytes to decode correctly.
     *
     * Returns a Result with the number of decoded bytes written to `buf`.
     *
     * # Panics
     *
     * panics if `buf` is too small
     */
    public open fun decodeToBuf(b64LenToDecode: Int, buf: MutableList<UByte>): Result<Int, Error> {
        check(this.b64Len >= b64LenToDecode)
        check(this.b64Offset + this.b64Len <= BUF_SIZE)
        check(!buf.isEmpty())
        val b64ToDecode = ((this.b64Buffer).sliceArray(this.b64Offset until this.b64Offset + b64LenToDecode))
        val decodeMetadata =
            when (val tryResult = this.engine.internalDecode(b64ToDecode.asList(), buf, this.engine.internalDecodedLenEstimate(b64LenToDecode)).mapErr({ dse -> when (dse) {
                is DecodeSliceError.DecodeError -> {
                    val (de) = dse
                    when (de) {
                        is DecodeError.InvalidByte -> {
                            val (offset, byte) = de
                            run {
                                val matchVal = Pair(byte, this.paddingOffset)
                                when {
                                    // if there was padding in a previous block of decoding that happened to
                                    // be correct, and we now find more padding that happens to be incorrect,
                                    // to be consistent with non-reader decodes, record the error at the first
                                    // padding
                                    matchVal.first == PAD_BYTE && matchVal.second != null -> {
                                        val firstPadOffset = matchVal.second!!
                                        DecodeError.InvalidByte(firstPadOffset, PAD_BYTE)
                                    }
                                    else -> {
                                        DecodeError.InvalidByte(this.inputConsumedLen + offset, byte)
                                    }
                                }
                            }
                        }
                        is DecodeError.InvalidLength -> {
                            val (len) = de
                            DecodeError.InvalidLength(this.inputConsumedLen + len)
                        }
                        is DecodeError.InvalidLastSymbol -> {
                            val (offset1, byte1) = de
                            DecodeError.InvalidLastSymbol(this.inputConsumedLen + offset1, byte1)
                        }
                        DecodeError.InvalidPadding -> DecodeError.InvalidPadding
                    }
                }
                DecodeSliceError.OutputSliceTooSmall -> {
                    error("buf is sized correctly in calling code")
                }
            } }).mapErr({ e -> Error.new(ErrorKind.InvalidData, e) })) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<Int, Error>(tryResult.errValue()) }
        when (val matchVal = this.paddingOffset) {
            null -> {}
            else -> {
                val offset = matchVal
                // we've already seen padding
                if (decodeMetadata.decodedLen > 0) {
                    // we read more after already finding padding; report error at first padding byte
                    return Result.Err<Int, Error>(Error.new(ErrorKind.InvalidData, DecodeError.InvalidByte(offset, PAD_BYTE)))
                }
            }
        }
        this.paddingOffset = run { val optRecv1 = this.paddingOffset; val optDefault1 = decodeMetadata.paddingOffset?.let({ offset1 -> this.inputConsumedLen + offset1 }); optRecv1 ?: optDefault1 }
        this.inputConsumedLen += b64LenToDecode
        this.b64Offset += b64LenToDecode
        this.b64Len -= b64LenToDecode
        check(this.b64Offset + this.b64Len <= BUF_SIZE)
        return Result.Ok<Int, Error>(decodeMetadata.decodedLen)
    }

    /**
     * Unwraps this `DecoderReader`, returning the base reader which it reads base64 encoded
     * input from.
     *
     * Because `DecoderReader` performs internal buffering, the state of the inner reader is
     * unspecified. This function is mainly provided because the inner reader type may provide
     * additional functionality beyond the `Read` implementation which may still be useful.
     */
    public open fun intoInner(): R = this.inner

    /**
     * Decode input from the wrapped reader.
     *
     * Under non-error circumstances, this returns `Ok` with the value being the number of bytes
     * written in `buf`.
     *
     * Where possible, this function buffers base64 to minimize the number of read() calls to the
     * delegate reader.
     *
     * # Errors
     *
     * Any errors emitted by the delegate reader are returned. Decoding errors due to invalid
     * base64 are also possible, and will have `io.ErrorKind.InvalidData`.
     */
    public override fun read(buf: MutableList<UByte>): Result<Int, Error> {
        if (buf.isEmpty()) {
            return Result.Ok<Int, Error>(0)
        }
        // offset == BUF_SIZE when we copied it all last time
        check(this.b64Offset <= BUF_SIZE)
        check(this.b64Offset + this.b64Len <= BUF_SIZE)
        check(if (this.b64Offset == BUF_SIZE) {
            this.b64Len == 0
        } else {
            this.b64Len <= BUF_SIZE
        })
        check(if (this.decodedLen == 0) {
            // can be = when we were able to copy the complete chunk
            this.decodedOffset <= DECODED_CHUNK_SIZE
        } else {
            this.decodedOffset < DECODED_CHUNK_SIZE
        })
        // We shouldn't ever decode into decodedBuffer when we can't immediately write at least one
        // byte into the provided buf, so the effective length should only be 3 momentarily between
        // when we decode and when we copy into the target buffer.
        check(this.decodedLen < DECODED_CHUNK_SIZE)
        check(this.decodedLen + this.decodedOffset <= DECODED_CHUNK_SIZE)
        return if (this.decodedLen > 0) {
            // we have a few leftover decoded bytes; flush that rather than pull in more b64
            this.flushDecodedBuf(buf)
        } else {
            var atEof = false
            while (this.b64Len < BASE64_CHUNK_SIZE) {
                // Copy any bytes we have to the start of the buffer.
                this.b64Buffer.copyWithin(run { val rStart: Int = this.b64Offset; val rEnd: Int = this.b64Offset + this.b64Len; object : RangeBounds<Int> { override fun startBound(): Bound<Int> = Bound.Included(rStart); override fun endBound(): Bound<Int> = Bound.Excluded(rEnd) } }, 0)
                this.b64Offset = 0
                // then fill in more data
                val read = when (val tryResult = this.readFromDelegate()) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<Int, Error>(tryResult.errValue()) }
                if (read == 0) {
                    // we never read into an empty buf, so 0 => we've hit EOF
                    atEof = true
                    break
                }
            }
            if (this.b64Len == 0) {
                check(atEof)
                // we must be at EOF, and we have no data left to decode
                return Result.Ok<Int, Error>(0)
            }
            check(if (atEof) {
                // if we are at eof, we may not have a complete chunk
                this.b64Len > 0
            } else {
                // otherwise, we must have at least one chunk
                this.b64Len >= BASE64_CHUNK_SIZE
            })
            check(0 == this.decodedLen)
            if (buf.size < DECODED_CHUNK_SIZE) {
                // caller requested an annoyingly short read
                // have to write to a tmp buf first to avoid double mutable borrow
                val decodedChunk = UByteArray(DECODED_CHUNK_SIZE) { 0u.toUByte() }
                // if we are at eof, could have less than BASE64_CHUNK_SIZE, in which case we have
                // to assume that these last few tokens are, in fact, valid (i.e. must be 2-4 b64
                // tokens, not 1, since 1 token can't decode to 1 byte).
                val toDecode = minOf(this.b64Len, BASE64_CHUNK_SIZE)
                val decoded = when (val tryResult = this.decodeToBuf(toDecode, decodedChunk.toMutableList())) { is Result.Ok<*, *> -> tryResult.okValue(); is Result.Err<*, *> -> return Result.Err<Int, Error>(tryResult.errValue()) }
                ((decodedChunk).sliceArray(0 until decoded)).copyInto(this.decodedChunkBuffer, destinationOffset = 0)
                this.decodedOffset = 0
                this.decodedLen = decoded
                // can be less than 3 on last block due to padding
                check(decoded <= 3)
                this.flushDecodedBuf(buf)
            } else {
                val b64BytesThatCanDecodeIntoBuf = ((buf.size / DECODED_CHUNK_SIZE).checkedMul(BASE64_CHUNK_SIZE) ?: error("too many chunks"))
                check(b64BytesThatCanDecodeIntoBuf >= BASE64_CHUNK_SIZE)
                val b64BytesAvailableToDecode =
                    if (atEof) {
                        this.b64Len
                    } else {
                        // only use complete chunks
                        this.b64Len - this.b64Len % 4
                    }
                val actualDecodeLen = minOf(b64BytesThatCanDecodeIntoBuf, b64BytesAvailableToDecode)
                this.decodeToBuf(actualDecodeLen, buf)
            }
        }
    }

    public companion object {
        /**
         * Create a new decoder that will read from the provided reader `r`.
         */
        public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>, R : Read<R>> new(reader: R, engine: E): DecoderReader<E, R, Config, DecodeEstimate> = DecoderReader(engine = engine, inner = reader, b64Buffer = UByteArray(BUF_SIZE) { 0u.toUByte() }, b64Offset = 0, b64Len = 0, decodedChunkBuffer = UByteArray(DECODED_CHUNK_SIZE) { 0u.toUByte() }, decodedOffset = 0, decodedLen = 0, inputConsumedLen = 0, paddingOffset = null)
    }
}
