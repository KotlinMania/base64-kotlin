package io.github.kotlinmania.base64.engine

import io.github.kotlinmania.base64.ByteVec
import io.github.kotlinmania.base64.DecodeError
import io.github.kotlinmania.base64.DecodeSliceError
import io.github.kotlinmania.base64.decodeEngineVec
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EngineDecodeVecParityTest {
    @Test
    fun customEngineFailureRetainsPrefixExpandsToEstimateAndPreservesPartialWrites() {
        val expectedError = DecodeError.InvalidByte(3, '!'.code.toByte())
        val buffer = ByteVec.fromBytes(byteArrayOf(0x7A, 0x7B))
        var observedDuringDecode: List<Byte>? = null

        val engine =
            StubEngine(
                estimatedDecodedLen = 6,
                onDecode = { _, output, _ ->
                    observedDuringDecode = buffer.toList()
                    output[0] = 0x11
                    output[1] = 0x22
                    output[4] = 0x55
                    DecodeMetadataResult.failure(DecodeSliceError.DecodeErrorVariant(expectedError))
                },
            )

        val result = engine.decodeVec("abcd!".encodeToByteArray(), buffer)

        assertTrue(result.isFailure)
        assertSame(expectedError, result.exceptionOrNull())
        assertEquals(
            listOf<Byte>(0x7A, 0x7B, 0, 0, 0, 0, 0, 0),
            observedDuringDecode,
        )
        assertEquals(
            listOf<Byte>(0x7A, 0x7B, 0x11, 0x22, 0, 0, 0x55, 0),
            buffer.toList(),
        )
    }

    @Test
    fun customEngineSuccessTruncatesEstimateTailAndHandlesEmptyInputWithPrefix() {
        val buffer = ByteVec.fromBytes(byteArrayOf(0x0A, 0x0B, 0x0C))
        var observedSizeDuringDecode = -1

        val engine =
            StubEngine(
                estimatedDecodedLen = 9,
                onDecode = { _, output, _ ->
                    observedSizeDuringDecode = buffer.size
                    output[0] = 0x31
                    output[1] = 0x32
                    output[2] = 0x33
                    output[3] = 0x34
                    DecodeMetadataResult.ok(DecodeMetadata.new(decodedBytes = 4, paddingIndex = null))
                },
            )

        val result = engine.decodeVec("YWJjZA==".encodeToByteArray(), buffer)

        assertTrue(result.isSuccess)
        assertEquals(12, observedSizeDuringDecode)
        assertEquals(
            listOf<Byte>(0x0A, 0x0B, 0x0C, 0x31, 0x32, 0x33, 0x34),
            buffer.toList(),
        )

        val prefixedEmpty = ByteVec.fromBytes(byteArrayOf(0x41, 0x42))
        assertTrue(STANDARD.decodeVec(byteArrayOf(), prefixedEmpty).isSuccess)
        assertEquals(listOf<Byte>(0x41, 0x42), prefixedEmpty.toList())
    }

    @Test
    fun standardEngineInvalidSuffixAndMidStreamInvalidBytePreserveDecodedQuadsAndZeroTail() {
        val suffixFailureBuffer = ByteVec.fromBytes(byteArrayOf(0x5A, 0x5B))
        val suffixResult = STANDARD.decodeVec("Zm9v/x==".encodeToByteArray(), suffixFailureBuffer)

        assertEquals(
            DecodeError.InvalidLastSymbol(5, 'x'.code.toByte()),
            suffixResult.exceptionOrNull(),
        )
        assertEquals(
            listOf<Byte>(
                0x5A,
                0x5B,
                'f'.code.toByte(),
                'o'.code.toByte(),
                'o'.code.toByte(),
                0,
                0,
                0,
            ),
            suffixFailureBuffer.toList(),
        )

        val midStreamBuffer = ByteVec.fromBytes(byteArrayOf(0x10))
        val midStreamResult = STANDARD.decodeVec("Zm9vYm*rZg==".encodeToByteArray(), midStreamBuffer)

        assertEquals(
            DecodeError.InvalidByte(6, '*'.code.toByte()),
            midStreamResult.exceptionOrNull(),
        )
        assertEquals(
            listOf<Byte>(
                0x10,
                'f'.code.toByte(),
                'o'.code.toByte(),
                'o'.code.toByte(),
                0,
                0,
                0,
                0,
                0,
                0,
            ),
            midStreamBuffer.toList(),
        )

        val wrapperBuffer = ByteVec.fromBytes(byteArrayOf(0x20))
        val wrapperResult = decodeEngineVec("Zm9v/x==".encodeToByteArray(), wrapperBuffer, STANDARD)
        assertEquals(
            DecodeError.InvalidLastSymbol(5, 'x'.code.toByte()),
            wrapperResult.exceptionOrNull(),
        )
        assertEquals(
            listOf<Byte>(
                0x20,
                'f'.code.toByte(),
                'o'.code.toByte(),
                'o'.code.toByte(),
                0,
                0,
                0,
            ),
            wrapperBuffer.toList(),
        )
    }

    @Test
    fun outputSliceTooSmallThrownCallbackAndLengthOverflowMatchSourceOrder() {
        val tooSmallBuffer = ByteVec.fromBytes(byteArrayOf(0x01))
        val tooSmallEngine =
            StubEngine(
                estimatedDecodedLen = 3,
                onDecode = { _, output, _ ->
                    output[0] = 0x61
                    DecodeMetadataResult.failure(DecodeSliceError.OutputSliceTooSmall)
                },
            )

        val tooSmallError =
            assertFailsWith<IllegalStateException> {
                tooSmallEngine.decodeVec("AAAA".encodeToByteArray(), tooSmallBuffer)
            }
        assertEquals("ByteArray is sized conservatively", tooSmallError.message)
        assertEquals(listOf<Byte>(0x01, 0x61, 0, 0), tooSmallBuffer.toList())

        val callbackBuffer = ByteVec.fromBytes(byteArrayOf(0x02))
        val sentinel = CallbackSentinelException("unexpected callback failure")
        val throwingEngine =
            StubEngine(
                estimatedDecodedLen = 3,
                onDecode = { _, output, _ ->
                    output[0] = 0x77
                    throw sentinel
                },
            )

        val thrown =
            assertFailsWith<CallbackSentinelException> {
                throwingEngine.decodeVec("AAAA".encodeToByteArray(), callbackBuffer)
            }
        assertSame(sentinel, thrown)
        assertEquals(listOf<Byte>(0x02, 0x77, 0, 0), callbackBuffer.toList())

        val overflowBuffer = ByteVec.fromBytes(byteArrayOf(0x03))
        val overflowEngine =
            StubEngine(
                estimatedDecodedLen = Int.MAX_VALUE,
                onDecode = { _, _, _ ->
                    error("decode must not run when total length overflows")
                },
            )

        val overflowError =
            assertFailsWith<IllegalStateException> {
                overflowEngine.decodeVec("AAAA".encodeToByteArray(), overflowBuffer)
            }
        assertEquals("Overflow when calculating output buffer length", overflowError.message)
        assertEquals(listOf<Byte>(0x03), overflowBuffer.toList())
    }

    private class CallbackSentinelException(
        message: String,
    ) : RuntimeException(message)

    private class FixedEstimate(
        private val len: Int,
    ) : DecodeEstimate {
        override fun decodedLenEstimate(): Int = len
    }

    private object NoPadStubConfig : Config {
        override fun encodePadding(): Boolean = false
    }

    private class StubEngine(
        private val estimatedDecodedLen: Int,
        private val onDecode: (ByteArray, ByteArray, FixedEstimate) -> DecodeMetadataResult,
    ) : Engine<Config, FixedEstimate> {
        override fun internalEncode(
            input: ByteArray,
            output: ByteArray,
        ): Int = 0

        override fun internalDecodedLenEstimate(inputLen: Int): FixedEstimate = FixedEstimate(estimatedDecodedLen)

        override fun internalDecode(
            input: ByteArray,
            output: ByteArray,
            decodeEstimate: FixedEstimate,
        ): DecodeMetadataResult = onDecode(input, output, decodeEstimate)

        override fun config(): Config = NoPadStubConfig
    }
}
