// port-lint: source read/decoder.rs
package io.github.kotlinmania.base64.read

import io.github.kotlinmania.base64.DecodeError
import io.github.kotlinmania.base64.DecodeSliceError
import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeEstimate
import io.github.kotlinmania.base64.io.ByteReader
import io.github.kotlinmania.base64.io.StreamError
import io.github.kotlinmania.base64.io.StreamErrorKind
import io.github.kotlinmania.base64.io.StreamIoCountResult
import io.github.kotlinmania.rustlang.core.fmt.DebugStruct
import io.github.kotlinmania.rustlang.core.num.checkedMul

public const val DECODER_BUF_SIZE: Int = 1024

private const val BASE64_CHUNK_SIZE: Int = 4
private const val DECODED_CHUNK_SIZE: Int = 3

/**
 * A [ByteReader] implementation that decodes base64 data read from an underlying reader.
 */
// generic by design: parameterized by Engine types and concrete ByteReader so intoInner() preserves R.
public class DecoderReader<C : Config, D : DecodeEstimate, R : ByteReader>(
    private val inner: R,
    private val engine: Engine<C, D>,
) : ByteReader {
    private val b64Buffer = ByteArray(DECODER_BUF_SIZE)
    private var b64Offset: Int = 0
    private var b64Len: Int = 0
    private val decodedChunkBuffer = ByteArray(DECODED_CHUNK_SIZE)
    private var decodedOffset: Int = 0
    private var decodedLen: Int = 0
    private var inputConsumedLen: Int = 0
    private var paddingOffset: Int? = null

    private fun flushDecodedBuf(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): StreamIoCountResult {
        val copyLen = minOf(decodedLen, length)
        decodedChunkBuffer.copyInto(buffer, offset, decodedOffset, decodedOffset + copyLen)
        decodedOffset += copyLen
        decodedLen -= copyLen
        return StreamIoCountResult.ok(copyLen)
    }

    private fun readFromDelegate(): StreamIoCountResult {
        val readOffset = b64Offset + b64Len
        val outcome = inner.read(b64Buffer, readOffset, DECODER_BUF_SIZE - readOffset)
        val read = outcome.value
        if (read != null) {
            b64Len += read
        }
        return outcome
    }

    private fun decodeToBuf(
        b64LenToDecode: Int,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): StreamIoCountResult {
        val b64ToDecode = b64Buffer.copyOfRange(b64Offset, b64Offset + b64LenToDecode)
        val estimate = engine.internalDecodedLenEstimate(b64LenToDecode)
        val decodeResult =
            if (offset == 0 && length == buffer.size) {
                engine.internalDecode(b64ToDecode, buffer, estimate)
            } else {
                val target = buffer.copyOfRange(offset, offset + length)
                try {
                    engine.internalDecode(b64ToDecode, target, estimate)
                } finally {
                    target.copyInto(buffer, offset, 0, length)
                }
            }

        val decodeMetadata =
            decodeResult.getOrElse { error ->
                val decodeError =
                    when (error) {
                        is DecodeSliceError.DecodeErrorVariant -> {
                            adjustDecodeError(error.error)
                        }

                        DecodeSliceError.OutputSliceTooSmall -> {
                            throw IllegalStateException("buffer is sized correctly")
                        }
                    }
                return StreamIoCountResult.failure(
                    StreamError(StreamErrorKind.InvalidData, decodeError.toString(), decodeError),
                )
            }

        val previousPaddingOffset = paddingOffset
        if (previousPaddingOffset != null && decodeMetadata.decodedLen > 0) {
            val error = DecodeError.InvalidByte(previousPaddingOffset, PAD_BYTE)
            return StreamIoCountResult.failure(
                StreamError(StreamErrorKind.InvalidData, error.toString(), error),
            )
        }

        paddingOffset =
            previousPaddingOffset
                ?: decodeMetadata.paddingOffset?.let { padding -> inputConsumedLen + padding }
        inputConsumedLen += b64LenToDecode
        b64Offset += b64LenToDecode
        b64Len -= b64LenToDecode

        return StreamIoCountResult.ok(decodeMetadata.decodedLen)
    }

    private fun adjustDecodeError(error: DecodeError): DecodeError =
        when (error) {
            is DecodeError.InvalidByte -> {
                val currentPaddingOffset = paddingOffset
                if (error.byte == PAD_BYTE && currentPaddingOffset != null) {
                    DecodeError.InvalidByte(currentPaddingOffset, PAD_BYTE)
                } else {
                    DecodeError.InvalidByte(inputConsumedLen + error.index, error.byte)
                }
            }

            is DecodeError.InvalidLength -> {
                DecodeError.InvalidLength(inputConsumedLen + error.len)
            }

            is DecodeError.InvalidLastSymbol -> {
                DecodeError.InvalidLastSymbol(inputConsumedLen + error.index, error.byte)
            }

            DecodeError.InvalidPadding -> {
                DecodeError.InvalidPadding
            }
        }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): StreamIoCountResult {
        require(offset >= 0)
        require(length >= 0)
        require(offset + length <= buffer.size)

        if (length == 0) {
            return StreamIoCountResult.ok(0)
        }

        if (decodedLen > 0) {
            return flushDecodedBuf(buffer, offset, length)
        }

        var atEof = false
        while (b64Len < BASE64_CHUNK_SIZE) {
            b64Buffer.copyInto(b64Buffer, 0, b64Offset, b64Offset + b64Len)
            b64Offset = 0

            val read = readFromDelegate().getOrElse { return StreamIoCountResult.failure(it) }
            if (read == 0) {
                atEof = true
                break
            }
        }

        if (b64Len == 0) {
            return StreamIoCountResult.ok(0)
        }

        return if (length < DECODED_CHUNK_SIZE) {
            val decodedChunk = ByteArray(DECODED_CHUNK_SIZE)
            val toDecode = minOf(b64Len, BASE64_CHUNK_SIZE)
            val decoded =
                decodeToBuf(toDecode, decodedChunk, 0, decodedChunk.size)
                    .getOrElse { return StreamIoCountResult.failure(it) }

            decodedChunk.copyInto(decodedChunkBuffer, 0, 0, decoded)
            decodedOffset = 0
            decodedLen = decoded

            flushDecodedBuf(buffer, offset, length)
        } else {
            val b64BytesThatCanDecodeIntoBuf =
                (length / DECODED_CHUNK_SIZE)
                    .checkedMul(BASE64_CHUNK_SIZE)
                    ?: throw IllegalStateException("too many chunks")
            val b64BytesAvailableToDecode =
                if (atEof) b64Len else b64Len - b64Len % BASE64_CHUNK_SIZE
            val actualDecodeLen =
                minOf(b64BytesThatCanDecodeIntoBuf, b64BytesAvailableToDecode)

            decodeToBuf(actualDecodeLen, buffer, offset, length)
        }
    }

    public fun intoInner(): R = inner

    public fun fmt(f: StringBuilder) {
        DebugStruct(f, "DecoderReader")
            .field("b64Offset", b64Offset)
            .field("b64Len", b64Len)
            .field("decodedChunkBuffer", decodedChunkBuffer.contentToString())
            .field("decodedOffset", decodedOffset)
            .field("decodedLen", decodedLen)
            .field("inputConsumedLen", inputConsumedLen)
            .field("paddingOffset", paddingOffset)
            .finish()
    }

    override fun toString(): String {
        val out = StringBuilder()
        fmt(out)
        return out.toString()
    }

    public companion object {
        /** Create a decoder that reads encoded bytes from [reader]. */
        public fun <C : Config, D : DecodeEstimate, R : ByteReader> new(
            reader: R,
            engine: Engine<C, D>,
        ): DecoderReader<C, D, R> = DecoderReader(reader, engine)

        /** Create a decoder backed by a [GeneralPurpose] engine. */
        public fun forGeneralPurpose(
            reader: ByteReader,
            engine: GeneralPurpose,
        ): DecoderReader<GeneralPurposeConfig, GeneralPurposeEstimate, ByteReader> =
            DecoderReader(reader, engine)
    }
}
