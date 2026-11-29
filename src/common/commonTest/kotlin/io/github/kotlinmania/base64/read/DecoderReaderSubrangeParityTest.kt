package io.github.kotlinmania.base64.read

import io.github.kotlinmania.base64.DecodeError
import io.github.kotlinmania.base64.DecodeSliceError
import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.decodeErrorOrNull
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.DecodeMetadata
import io.github.kotlinmania.base64.engine.DecodeMetadataResult
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.base64.io.ByteArrayReader
import io.github.kotlinmania.base64.io.ByteReader
import io.github.kotlinmania.base64.io.StreamErrorKind
import io.github.kotlinmania.base64.io.StreamIoCountResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DecoderReaderSubrangeParityTest {
    @Test
    fun standardInvalidSuffixSubrangeReadMatchesWholeBufferSliceAndPreservesOuterBytes() {
        val b64 = "Zm9v/x==".encodeToByteArray()

        val wholeBuf = byteArrayOf(0x20, 0x21, 0x22, 0x23, 0x24, 0x25)
        val wholeResult = DecoderReader.new(ByteArrayReader(b64), STANDARD).read(wholeBuf, 0, 6)

        val subBuf = byteArrayOf(0x10, 0x11, 0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x30, 0x31)
        val subResult = DecoderReader.new(ByteArrayReader(b64), STANDARD).read(subBuf, 2, 6)

        val expectedError = DecodeError.InvalidLastSymbol(5, 'x'.code.toByte())
        assertEquals(expectedError, wholeResult.exceptionOrNull()?.decodeErrorOrNull())
        assertEquals(expectedError, subResult.exceptionOrNull()?.decodeErrorOrNull())
        assertEquals(
            listOf<Byte>(
                'f'.code.toByte(),
                'o'.code.toByte(),
                'o'.code.toByte(),
                0x23,
                0x24,
                0x25,
            ),
            wholeBuf.toList(),
        )
        assertEquals(listOf<Byte>(0x10, 0x11), subBuf.take(2))
        assertEquals(wholeBuf.toList(), subBuf.slice(2 until 8))
        assertEquals(listOf<Byte>(0x30, 0x31), subBuf.drop(8))

        // Second read after valid 4-byte chunk: verifies error index adjustment + subrange writes
        val multiStream = "YWJjZm9v/x==".encodeToByteArray()
        val multiReader = DecoderReader.new(ByteArrayReader(multiStream), STANDARD)
        val multiBuf = byteArrayOf(0x01, 0x02, 0x03, 0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x7E, 0x7F)

        assertEquals(StreamIoCountResult.ok(3), multiReader.read(multiBuf, 0, 3))
        assertEquals("abc", multiBuf.copyOfRange(0, 3).decodeToString())

        val secondRead = multiReader.read(multiBuf, 3, 6)
        assertEquals(
            DecodeError.InvalidLastSymbol(9, 'x'.code.toByte()),
            secondRead.exceptionOrNull()?.decodeErrorOrNull(),
        )
        assertEquals(
            listOf<Byte>(
                'a'.code.toByte(),
                'b'.code.toByte(),
                'c'.code.toByte(),
                'f'.code.toByte(),
                'o'.code.toByte(),
                'o'.code.toByte(),
                0x43,
                0x44,
                0x45,
                0x7E,
                0x7F,
            ),
            multiBuf.toList(),
        )
    }

    @Test
    fun customEngineObservesInitialCallerSliceExactRestrictedCapacityAndWholeBufferIdentity() {
        var observedSize = -1
        var observedInitial: List<Byte>? = null
        var observedRef: ByteArray? = null

        val engine =
            StubDecodeEngine { _, output, _ ->
                observedSize = output.size
                observedInitial = output.toList()
                observedRef = output
                output[0] = 0x51
                output[1] = 0x52
                DecodeMetadataResult.ok(DecodeMetadata.new(decodedBytes = 2, paddingIndex = null))
            }

        val subBuf = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09)
        val subDecoder = DecoderReader.new(ByteArrayReader("YWJj".encodeToByteArray()), engine)
        val subRead = subDecoder.read(subBuf, 3, 4)

        assertEquals(StreamIoCountResult.ok(2), subRead)
        assertEquals(4, observedSize)
        assertEquals(listOf<Byte>(0x04, 0x05, 0x06, 0x07), observedInitial)
        assertEquals(
            listOf<Byte>(0x01, 0x02, 0x03, 0x51, 0x52, 0x06, 0x07, 0x08, 0x09),
            subBuf.toList(),
        )

        val wholeBuf = byteArrayOf(0x21, 0x22, 0x23, 0x24)
        val wholeDecoder = DecoderReader.new(ByteArrayReader("YWJj".encodeToByteArray()), engine)
        val wholeRead = wholeDecoder.read(wholeBuf, 0, wholeBuf.size)

        assertEquals(StreamIoCountResult.ok(2), wholeRead)
        assertSame(wholeBuf, observedRef)
        assertEquals(listOf<Byte>(0x21, 0x22, 0x23, 0x24), observedInitial)
        assertEquals(listOf<Byte>(0x51, 0x52, 0x23, 0x24), wholeBuf.toList())
    }

    @Test
    fun typedDecodeFailureAndOutputSliceTooSmallRetainSubrangeWritesAndPreserveReaderState() {
        var callCount = 0
        val observedInputs = mutableListOf<String>()
        val engine =
            StubDecodeEngine { input, output, _ ->
                callCount += 1
                observedInputs.add(input.decodeToString())
                if (callCount == 1) {
                    output[0] = 0x31
                    output[1] = 0x32
                    output[2] = 0x33
                    DecodeMetadataResult.ok(DecodeMetadata.new(decodedBytes = 3, paddingIndex = null))
                } else {
                    output[0] = 0x61
                    output[1] = 0x62
                    output[4] = 0x65
                    DecodeMetadataResult.failure(
                        DecodeSliceError.DecodeErrorVariant(
                            DecodeError.InvalidByte(2, '!'.code.toByte()),
                        ),
                    )
                }
            }

        val reader =
            DecoderReader.new(
                ChunkedByteReader("AAAABBBB".encodeToByteArray(), 4),
                engine,
            )
        val firstBuf = ByteArray(3)
        assertEquals(StreamIoCountResult.ok(3), reader.read(firstBuf, 0, 3))
        assertEquals(listOf<Byte>(0x31, 0x32, 0x33), firstBuf.toList())

        val subBuf = byteArrayOf(0x10, 0x11, 0x20, 0x21, 0x22, 0x23, 0x24, 0x30, 0x31)
        val failureResult = reader.read(subBuf, 2, 5)
        assertTrue(failureResult.isFailure)
        val streamErr = assertNotNull(failureResult.exceptionOrNull())
        assertEquals(StreamErrorKind.InvalidData, streamErr.kind)
        assertEquals(DecodeError.InvalidByte(6, '!'.code.toByte()), streamErr.decodeErrorOrNull())
        assertEquals(
            listOf<Byte>(0x10, 0x11, 0x61, 0x62, 0x22, 0x23, 0x65, 0x30, 0x31),
            subBuf.toList(),
        )

        // Because decode failed before state update, buffered "BBBB" and inputConsumedLen=4 remain unconsumed
        val retryBuf = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
        val retryResult = reader.read(retryBuf, 0, 5)
        assertEquals(DecodeError.InvalidByte(6, '!'.code.toByte()), retryResult.exceptionOrNull()?.decodeErrorOrNull())
        assertEquals(listOf("AAAA", "BBBB", "BBBB"), observedInputs)

        val tooSmallEngine =
            StubDecodeEngine { _, output, _ ->
                output[0] = 0x77
                DecodeMetadataResult.failure(DecodeSliceError.OutputSliceTooSmall)
            }
        val tooSmallBuf = byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F)
        val tooSmallError =
            assertFailsWith<IllegalStateException> {
                DecoderReader
                    .new(ByteArrayReader("AAAA".encodeToByteArray()), tooSmallEngine)
                    .read(tooSmallBuf, 1, 4)
            }
        assertEquals("buffer is sized correctly", tooSmallError.message)
        assertEquals(listOf<Byte>(0x0A, 0x77, 0x0C, 0x0D, 0x0E, 0x0F), tooSmallBuf.toList())
    }

    @Test
    fun thrownCallbackExceptionPropagatesUnchangedAndRetainsSubrangeWrites() {
        val sentinel = CallbackSentinelException("custom decode callback boom")
        val engine =
            StubDecodeEngine { _, output, _ ->
                output[0] = 0x71
                output[1] = 0x72
                throw sentinel
            }

        val buf = byteArrayOf(0x10, 0x11, 0x20, 0x21, 0x22, 0x23, 0x30, 0x31)
        val thrown =
            assertFailsWith<CallbackSentinelException> {
                DecoderReader
                    .new(ByteArrayReader("YWJj".encodeToByteArray()), engine)
                    .read(buf, 2, 4)
            }

        assertSame(sentinel, thrown)
        assertEquals(
            listOf<Byte>(0x10, 0x11, 0x71, 0x72, 0x22, 0x23, 0x30, 0x31),
            buf.toList(),
        )
    }

    @Test
    fun dataAfterPaddingSubrangeReadReportsFirstPaddingOffsetAndMatchesWholeBufferBehavior() {
        val concatenated = "Zg==YmFy".encodeToByteArray()

        val wholeReader = DecoderReader.new(ChunkedByteReader(concatenated, 4), STANDARD)
        val wholeFirst = ByteArray(4)
        assertEquals(StreamIoCountResult.ok(1), wholeReader.read(wholeFirst, 0, 4))
        assertEquals('f'.code.toByte(), wholeFirst[0])
        val wholeSecond = byteArrayOf(0x41, 0x42, 0x43, 0x44)
        val wholeSecondResult = wholeReader.read(wholeSecond, 0, 4)

        val subReader = DecoderReader.new(ChunkedByteReader(concatenated, 4), STANDARD)
        val subBuf = byteArrayOf(0x10, 0x20, 0x41, 0x42, 0x43, 0x44, 0x7F)
        assertEquals(StreamIoCountResult.ok(1), subReader.read(subBuf, 1, 4))
        assertEquals('f'.code.toByte(), subBuf[1])
        val subSecondResult = subReader.read(subBuf, 2, 4)

        val expectedPadError = DecodeError.InvalidByte(2, PAD_BYTE)
        assertEquals(expectedPadError, wholeSecondResult.exceptionOrNull()?.decodeErrorOrNull())
        assertEquals(expectedPadError, subSecondResult.exceptionOrNull()?.decodeErrorOrNull())
        assertEquals(wholeSecond.toList(), subBuf.slice(2 until 6))
        assertEquals(0x10.toByte(), subBuf[0])
        assertEquals(0x7F.toByte(), subBuf[6])
    }

    private class CallbackSentinelException(
        message: String,
    ) : RuntimeException(message)

    private class ChunkedByteReader(
        private val data: ByteArray,
        private val maxChunk: Int,
    ) : ByteReader {
        private var pos = 0

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): StreamIoCountResult {
            if (pos >= data.size || length == 0) return StreamIoCountResult.ok(0)
            val n = minOf(minOf(length, maxChunk), data.size - pos)
            data.copyInto(buffer, offset, pos, pos + n)
            pos += n
            return StreamIoCountResult.ok(n)
        }
    }

    private object NoPadStubConfig : Config {
        override fun encodePadding(): Boolean = false
    }

    private class StubEstimate(
        private val len: Int,
    ) : DecodeEstimate {
        override fun decodedLenEstimate(): Int = len
    }

    private class StubDecodeEngine(
        private val onDecode: (ByteArray, ByteArray, StubEstimate) -> DecodeMetadataResult,
    ) : Engine<Config, StubEstimate> {
        override fun internalEncode(
            input: ByteArray,
            output: ByteArray,
        ): Int = error("unused in DecoderReader tests")

        override fun internalDecodedLenEstimate(inputLen: Int): StubEstimate =
            StubEstimate((inputLen + 3) / 4 * 3)

        override fun internalDecode(
            input: ByteArray,
            output: ByteArray,
            decodeEstimate: StubEstimate,
        ): DecodeMetadataResult = onDecode(input, output, decodeEstimate)

        override fun config(): Config = NoPadStubConfig
    }
}
