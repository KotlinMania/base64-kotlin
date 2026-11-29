package io.github.kotlinmania.base64.engine

import io.github.kotlinmania.base64.EncodeSliceError
import io.github.kotlinmania.base64.EncodeSliceResult
import io.github.kotlinmania.base64.encodeEngineSlice
import io.github.kotlinmania.base64.encodeWithPadding
import io.github.kotlinmania.base64.encodedLen
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeEstimate
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD_NO_PAD
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EngineEncodeSliceParityTest {
    @Test
    fun oversizedBuffersPassExactEncodedSizePrefixForPaddedNoPadAndEmptyInputs() {
        val cases =
            listOf(
                Triple(STANDARD, "", ""),
                Triple(STANDARD, "f", "Zg=="),
                Triple(STANDARD, "fo", "Zm8="),
                Triple(STANDARD, "foo", "Zm9v"),
                Triple(STANDARD_NO_PAD, "", ""),
                Triple(STANDARD_NO_PAD, "f", "Zg"),
                Triple(STANDARD_NO_PAD, "fo", "Zm8"),
                Triple(STANDARD_NO_PAD, "foo", "Zm9v"),
            )

        for ((delegate, plainText, expectedEncoded) in cases) {
            val input = plainText.encodeToByteArray()
            val expectedBytes = expectedEncoded.encodeToByteArray()
            val encodedSize = expectedBytes.size
            val tailLen = 5
            val outputBuf =
                ByteArray(encodedSize + tailLen) { idx ->
                    (0x21 + idx).toByte()
                }
            val originalSnapshot = outputBuf.toList()
            val engine = RecordingDelegateEngine(delegate)

            val result = engine.encodeSlice(input, outputBuf)

            assertEquals(EncodeSliceResult.ok(encodedSize), result)
            assertEquals(1, engine.invocations)
            assertEquals(encodedSize, engine.lastObservedOutputSize)
            assertEquals(
                originalSnapshot.take(encodedSize),
                engine.lastObservedInitialPrefix,
            )
            assertContentEquals(
                expectedBytes,
                outputBuf.copyOfRange(0, encodedSize),
            )
            assertEquals(
                originalSnapshot.drop(encodedSize),
                outputBuf.drop(encodedSize),
            )
        }

        val wrapperDelegate = RecordingDelegateEngine(STANDARD_NO_PAD)
        val wrapperBuf = byteArrayOf(0x11, 0x12, 0x13, 0x7A, 0x7B, 0x7C)
        val wrapperResult = encodeEngineSlice("fo".encodeToByteArray(), wrapperBuf, wrapperDelegate)

        assertEquals(EncodeSliceResult.ok(3), wrapperResult)
        assertEquals(3, wrapperDelegate.lastObservedOutputSize)
        assertEquals(listOf<Byte>(0x11, 0x12, 0x13), wrapperDelegate.lastObservedInitialPrefix)
        assertContentEquals("Zm8".encodeToByteArray(), wrapperBuf.copyOfRange(0, 3))
        assertEquals(listOf<Byte>(0x7A, 0x7B, 0x7C), wrapperBuf.drop(3))
    }

    @Test
    fun exactSizeBuffersPassDestinationDirectlyWithoutExtraSliceCopy() {
        val cases =
            listOf(
                Triple(STANDARD, "", ""),
                Triple(STANDARD, "f", "Zg=="),
                Triple(STANDARD, "fo", "Zm8="),
                Triple(STANDARD, "foo", "Zm9v"),
                Triple(STANDARD_NO_PAD, "", ""),
                Triple(STANDARD_NO_PAD, "f", "Zg"),
                Triple(STANDARD_NO_PAD, "fo", "Zm8"),
                Triple(STANDARD_NO_PAD, "foo", "Zm9v"),
            )

        for ((delegate, plainText, expectedEncoded) in cases) {
            val input = plainText.encodeToByteArray()
            val expectedBytes = expectedEncoded.encodeToByteArray()
            val encodedSize = expectedBytes.size
            val outputBuf = ByteArray(encodedSize) { idx -> (0x41 + idx).toByte() }
            val originalPrefix = outputBuf.toList()
            val engine = RecordingDelegateEngine(delegate)

            val result = engine.encodeSlice(input, outputBuf)

            assertEquals(EncodeSliceResult.ok(encodedSize), result)
            assertEquals(1, engine.invocations)
            assertEquals(encodedSize, engine.lastObservedOutputSize)
            assertSame(outputBuf, engine.lastObservedOutputRef)
            assertEquals(originalPrefix, engine.lastObservedInitialPrefix)
            assertContentEquals(expectedBytes, outputBuf)
        }
    }

    @Test
    fun tooSmallOutputRejectedBeforeInternalEncodeCallback() {
        val cases =
            listOf(
                Triple(STANDARD, "f", 3),
                Triple(STANDARD, "foo", 3),
                Triple(STANDARD_NO_PAD, "f", 1),
                Triple(STANDARD_NO_PAD, "fo", 2),
            )

        for ((delegate, plainText, bufLen) in cases) {
            val outputBuf = ByteArray(bufLen) { idx -> (0x50 + idx).toByte() }
            val before = outputBuf.toList()
            val engine = RecordingDelegateEngine(delegate)

            val result = engine.encodeSlice(plainText.encodeToByteArray(), outputBuf)

            assertTrue(result.isFailure)
            assertSame(EncodeSliceError.OutputSliceTooSmall, result.exceptionOrNull())
            assertEquals(0, engine.invocations)
            assertEquals(before, outputBuf.toList())
        }
    }

    @Test
    fun thrownCallbackPropagatesUnchangedAndPreservesPartialPrefixWritesWithoutTouchingTail() {
        val sentinel = CallbackSentinelException("custom internalEncode failure")
        var oversizedObservedLen = -1
        var oversizedObservedInitial: List<Byte>? = null

        val oversizedEngine =
            ThrowingPartialWriteEngine(
                encodePadding = true,
                onEncode = { output ->
                    oversizedObservedLen = output.size
                    oversizedObservedInitial = output.toList()
                    output[0] = 0x61
                    output[1] = 0x62
                    throw sentinel
                },
            )

        val oversizedBuf = byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x7D, 0x7E, 0x7F)
        val oversizedThrown =
            assertFailsWith<CallbackSentinelException> {
                oversizedEngine.encodeSlice("f".encodeToByteArray(), oversizedBuf)
            }

        assertSame(sentinel, oversizedThrown)
        assertEquals(4, oversizedObservedLen)
        assertEquals(listOf<Byte>(0x10, 0x20, 0x30, 0x40), oversizedObservedInitial)
        assertEquals(
            listOf<Byte>(0x61, 0x62, 0x30, 0x40, 0x7D, 0x7E, 0x7F),
            oversizedBuf.toList(),
        )

        val exactSentinel = CallbackSentinelException("exact-size callback failure")
        val exactBuf = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        val exactEngine =
            ThrowingPartialWriteEngine(
                encodePadding = false,
                onEncode = { output ->
                    output[0] = 0x51
                    throw exactSentinel
                },
            )

        val exactThrown =
            assertFailsWith<CallbackSentinelException> {
                exactEngine.encodeSlice("foo".encodeToByteArray(), exactBuf)
            }

        assertSame(exactSentinel, exactThrown)
        assertEquals(listOf<Byte>(0x51, 0x22, 0x33, 0x44), exactBuf.toList())
    }

    @Test
    fun encodeWithPaddingRequiresExactOutputSizeAndStandardEnginesPreserveOversizedTail() {
        val input = "fo".encodeToByteArray()
        val paddedLen = encodedLen(input.size, true)!!
        assertEquals(4, paddedLen)

        val recordingEngine = RecordingDelegateEngine(STANDARD)
        assertFailsWith<IllegalStateException> {
            encodeWithPadding(input, ByteArray(paddedLen + 1), recordingEngine, paddedLen)
        }
        assertEquals(0, recordingEngine.invocations)

        assertFailsWith<IllegalStateException> {
            encodeWithPadding(input, ByteArray(paddedLen - 1), recordingEngine, paddedLen)
        }
        assertEquals(0, recordingEngine.invocations)

        val paddedOversized = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x6A, 0x6B)
        assertEquals(EncodeSliceResult.ok(4), STANDARD.encodeSlice(input, paddedOversized))
        assertContentEquals("Zm8=".encodeToByteArray(), paddedOversized.copyOfRange(0, 4))
        assertEquals(listOf<Byte>(0x6A, 0x6B), paddedOversized.drop(4))

        val noPadOversized = byteArrayOf(0x01, 0x02, 0x03, 0x6C, 0x6D)
        assertEquals(EncodeSliceResult.ok(3), STANDARD_NO_PAD.encodeSlice(input, noPadOversized))
        assertContentEquals("Zm8".encodeToByteArray(), noPadOversized.copyOfRange(0, 3))
        assertEquals(listOf<Byte>(0x6C, 0x6D), noPadOversized.drop(3))
    }

    private class CallbackSentinelException(
        message: String,
    ) : RuntimeException(message)

    private class RecordingDelegateEngine(
        private val delegate: GeneralPurpose,
    ) : Engine<GeneralPurposeConfig, GeneralPurposeEstimate> {
        var invocations: Int = 0
        var lastObservedOutputSize: Int = -1
        var lastObservedInitialPrefix: List<Byte>? = null
        var lastObservedOutputRef: ByteArray? = null

        override fun internalEncode(
            input: ByteArray,
            output: ByteArray,
        ): Int {
            invocations += 1
            lastObservedOutputSize = output.size
            lastObservedInitialPrefix = output.toList()
            lastObservedOutputRef = output
            return delegate.internalEncode(input, output)
        }

        override fun internalDecodedLenEstimate(inputLen: Int): GeneralPurposeEstimate =
            delegate.internalDecodedLenEstimate(inputLen)

        override fun internalDecode(
            input: ByteArray,
            output: ByteArray,
            decodeEstimate: GeneralPurposeEstimate,
        ): DecodeMetadataResult = delegate.internalDecode(input, output, decodeEstimate)

        override fun config(): GeneralPurposeConfig = delegate.config()
    }

    private class StubConfig(
        private val pad: Boolean,
    ) : Config {
        override fun encodePadding(): Boolean = pad
    }

    private class StubEstimate(
        private val len: Int,
    ) : DecodeEstimate {
        override fun decodedLenEstimate(): Int = len
    }

    private class ThrowingPartialWriteEngine(
        encodePadding: Boolean,
        private val onEncode: (ByteArray) -> Int,
    ) : Engine<Config, StubEstimate> {
        private val cfg = StubConfig(encodePadding)

        override fun internalEncode(
            input: ByteArray,
            output: ByteArray,
        ): Int = onEncode(output)

        override fun internalDecodedLenEstimate(inputLen: Int): StubEstimate = StubEstimate(inputLen)

        override fun internalDecode(
            input: ByteArray,
            output: ByteArray,
            decodeEstimate: StubEstimate,
        ): DecodeMetadataResult = error("unused in encodeSlice tests")

        override fun config(): Config = cfg
    }
}
