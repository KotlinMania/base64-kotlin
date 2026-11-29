package io.github.kotlinmania.base64

import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.DecodeMetadataResult
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD_NO_PAD
import io.github.kotlinmania.base64.io.StreamIoCountResult
import io.github.kotlinmania.base64.write.EncoderStringWriter
import io.github.kotlinmania.base64.write.StrConsumer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class Utf8OutputParityTest {
    @Test
    fun engineEncodeRejectsMalformedUtf8FromCustomEngine() {
        val malformedPayloads =
            listOf(
                // Lone continuation byte + ASCII (2 encoded bytes from 1 input byte, unpadded)
                byteArrayOf(0x01) to byteArrayOf(0x80.toByte(), 0x41),
                // Overlong 2-byte sequence (2 encoded bytes from 1 input byte, unpadded)
                byteArrayOf(0x01) to byteArrayOf(0xC0.toByte(), 0xAF.toByte()),
                // Truncated 3-byte sequence (2 encoded bytes from 1 input byte, unpadded)
                byteArrayOf(0x01) to byteArrayOf(0xE2.toByte(), 0x82.toByte()),
                // UTF-8 encoded UTF-16 high surrogate U+D800 (3 encoded bytes from 2 input bytes, unpadded)
                byteArrayOf(0x01, 0x02) to byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()),
                // Invalid 0xFF byte inside 4-byte block (3 input bytes)
                byteArrayOf(0x01, 0x02, 0x03) to byteArrayOf(0x41, 0xFF.toByte(), 0x42, 0x43),
            )

        for ((input, invalidEncoded) in malformedPayloads) {
            val engine =
                FixedBytesEngine(encodePadding = false) { _, output ->
                    invalidEncoded.copyInto(output, 0, 0, invalidEncoded.size)
                    invalidEncoded.size
                }

            assertFailsWith<CharacterCodingException> {
                engine.encode(input)
            }
            assertFailsWith<CharacterCodingException> {
                encodeEngine(input, engine)
            }
        }
    }

    @Test
    fun encodeStringRejectsMalformedUtf8AndPreservesPriorValidChunksWithoutReplacement() {
        val singleChunkInvalid =
            FixedBytesEngine(encodePadding = true) { _, output ->
                output[0] = 0x80.toByte()
                output[1] = 0x41
                2
            }

        val untouchedBuf = StringBuilder("prefix:")
        assertFailsWith<CharacterCodingException> {
            singleChunkInvalid.encodeString(byteArrayOf(0x01), untouchedBuf)
        }
        assertEquals("prefix:", untouchedBuf.toString())

        val wrapperBuf = StringBuilder("wrap:")
        assertFailsWith<CharacterCodingException> {
            encodeEngineString(byteArrayOf(0x01), wrapperBuf, singleChunkInvalid)
        }
        assertEquals("wrap:", wrapperBuf.toString())

        // ChunkedEncoder processes 768-byte input chunks -> 1024 encoded bytes per full chunk.
        var chunkCall = 0
        val secondChunkInvalid =
            FixedBytesEngine(encodePadding = false) { chunk, output ->
                chunkCall += 1
                val outLen = chunk.size / 3 * 4
                if (chunkCall == 1) {
                    output.fill('A'.code.toByte(), 0, outLen)
                } else {
                    output[0] = 0x41
                    output[1] = 0xFF.toByte()
                    output[2] = 0x42
                    output[3] = 0x43
                }
                outLen
            }

        val multiChunkBuf = StringBuilder("head:")
        assertFailsWith<CharacterCodingException> {
            secondChunkInvalid.encodeString(ByteArray(768 + 3), multiChunkBuf)
        }
        assertEquals(2, chunkCall)
        assertEquals("head:" + "A".repeat(1024), multiChunkBuf.toString())
    }

    @Test
    fun base64DisplayRejectsMalformedUtf8AcrossFmtAndToStringWhilePreservingPriorChunks() {
        val invalidEngine =
            FixedBytesEngine(encodePadding = false) { _, output ->
                output[0] = 0xED.toByte()
                output[1] = 0xA0.toByte()
                output[2] = 0x80.toByte()
                3
            }

        val display = Base64Display.new(byteArrayOf(0x01, 0x02), invalidEngine)
        val formatter = StringBuilder("fmt:")
        assertFailsWith<CharacterCodingException> {
            display.fmt(formatter)
        }
        assertEquals("fmt:", formatter.toString())

        assertFailsWith<CharacterCodingException> {
            display.toString()
        }

        var chunkCall = 0
        val secondChunkInvalid =
            FixedBytesEngine(encodePadding = false) { chunk, output ->
                chunkCall += 1
                val outLen = chunk.size / 3 * 4
                if (chunkCall == 1) {
                    output.fill('B'.code.toByte(), 0, outLen)
                } else {
                    output[0] = 0xF0.toByte()
                    output[1] = 0x9F.toByte()
                    output[2] = 0xA6.toByte()
                    output[3] = 0x41
                }
                outLen
            }

        val multiChunkFormatter = StringBuilder("start:")
        assertFailsWith<CharacterCodingException> {
            Base64Display.new(ByteArray(768 + 3), secondChunkInvalid).fmt(multiChunkFormatter)
        }
        assertEquals(2, chunkCall)
        assertEquals("start:" + "B".repeat(1024), multiChunkFormatter.toString())
    }

    @Test
    fun encoderStringWriterRejectsMalformedUtf8OnDirectWriteAndFinalLeftoverFlush() {
        var callIndex = 0
        val secondTripleInvalid =
            FixedBytesEngine(encodePadding = false) { _, output ->
                callIndex += 1
                if (callIndex == 1) {
                    "ABCD".encodeToByteArray().copyInto(output, 0, 0, 4)
                } else {
                    byteArrayOf(0x41, 0xFF.toByte(), 0x42, 0x43).copyInto(output, 0, 0, 4)
                }
                4
            }

        val consumed = mutableListOf<String>()
        val consumer =
            object : StrConsumer {
                override fun consume(buffer: String) {
                    consumed.add(buffer)
                }
            }

        val writer = EncoderStringWriter.fromConsumer(consumer, secondTripleInvalid)
        assertEquals(StreamIoCountResult.ok(3), writer.write(byteArrayOf(1, 2, 3), 0, 3))
        assertEquals(listOf("ABCD"), consumed)

        assertFailsWith<CharacterCodingException> {
            writer.write(byteArrayOf(4, 5, 6), 0, 3)
        }
        assertEquals(listOf("ABCD"), consumed)

        val leftoverInvalid =
            FixedBytesEngine(encodePadding = true) { _, output ->
                output[0] = 0xC0.toByte()
                output[1] = 0xAF.toByte()
                2
            }

        val leftoverConsumed = mutableListOf<String>()
        val leftoverWriter =
            EncoderStringWriter.fromConsumer(
                object : StrConsumer {
                    override fun consume(buffer: String) {
                        leftoverConsumed.add(buffer)
                    }
                },
                leftoverInvalid,
            )

        // 1-byte write buffers in extraInput without invoking delegate writer until intoInner()
        assertEquals(StreamIoCountResult.ok(1), leftoverWriter.write(byteArrayOf(0x2A), 0, 1))
        assertEquals(emptyList(), leftoverConsumed)

        assertFailsWith<CharacterCodingException> {
            leftoverWriter.intoInner()
        }
        assertEquals(emptyList(), leftoverConsumed)
    }

    @Test
    fun validMultibyteUtf8OrdinaryAsciiEmptyAndThrownEngineExceptionsBehaveFaithfully() {
        // 1-byte input with padding: 2-byte UTF-8 "é" + "==" -> "é==" (4 bytes)
        val twoBytePaddedEngine =
            FixedBytesEngine(encodePadding = true) { _, output ->
                val utf8 = "é".encodeToByteArray()
                utf8.copyInto(output, 0, 0, utf8.size)
                utf8.size
            }
        assertAllFourStringPathsProduce("é==", byteArrayOf(0x01), twoBytePaddedEngine)

        // 2-byte input without padding: 3-byte UTF-8 "理" (3 bytes)
        val threeByteNoPadEngine =
            FixedBytesEngine(encodePadding = false) { _, output ->
                val utf8 = "理".encodeToByteArray()
                utf8.copyInto(output, 0, 0, utf8.size)
                utf8.size
            }
        assertAllFourStringPathsProduce("理", byteArrayOf(0x01, 0x02), threeByteNoPadEngine)

        // 3-byte input: 4-byte UTF-8 "🦀" (4 bytes)
        val fourByteUtf8Engine =
            FixedBytesEngine(encodePadding = true) { _, output ->
                val utf8 = "🦀".encodeToByteArray()
                utf8.copyInto(output, 0, 0, utf8.size)
                utf8.size
            }
        assertAllFourStringPathsProduce("🦀", byteArrayOf(0x01, 0x02, 0x03), fourByteUtf8Engine)

        // Ordinary ASCII and empty controls with real engines
        assertAllFourStringPathsProduce("", byteArrayOf(), STANDARD)
        assertAllFourStringPathsProduce("", byteArrayOf(), STANDARD_NO_PAD)
        assertAllFourStringPathsProduce("Zm9vYmFyZg==", "foobarf".encodeToByteArray(), STANDARD)
        assertAllFourStringPathsProduce("Zm9vYmFyZg", "foobarf".encodeToByteArray(), STANDARD_NO_PAD)

        // Direct callback exception propagation remains unwrapped across all 4 public paths
        val sentinel = EngineCallbackSentinelException("boom")
        val throwingEngine =
            FixedBytesEngine(encodePadding = false) { _, _ ->
                throw sentinel
            }
        val threeBytes = byteArrayOf(1, 2, 3)

        assertSame(
            sentinel,
            assertFailsWith<EngineCallbackSentinelException> { throwingEngine.encode(threeBytes) },
        )
        assertSame(
            sentinel,
            assertFailsWith<EngineCallbackSentinelException> {
                throwingEngine.encodeString(threeBytes, StringBuilder())
            },
        )
        assertSame(
            sentinel,
            assertFailsWith<EngineCallbackSentinelException> {
                Base64Display.new(threeBytes, throwingEngine).toString()
            },
        )
        assertSame(
            sentinel,
            assertFailsWith<EngineCallbackSentinelException> {
                val w = EncoderStringWriter.new(throwingEngine)
                w.write(threeBytes, 0, 3)
            },
        )
    }

    private fun <C : Config, D : DecodeEstimate> assertAllFourStringPathsProduce(
        expected: String,
        input: ByteArray,
        engine: Engine<C, D>,
    ) {
        assertEquals(expected, engine.encode(input))
        assertEquals(expected, encodeEngine(input, engine))

        val stringBuf = StringBuilder("p:")
        engine.encodeString(input, stringBuf)
        assertEquals("p:$expected", stringBuf.toString())

        val fmtBuf = StringBuilder("d:")
        assertEquals(FormatResult.ok(), Base64Display.new(input, engine).fmt(fmtBuf))
        assertEquals("d:$expected", fmtBuf.toString())
        assertEquals(expected, Base64Display.new(input, engine).toString())

        val streamWriter = EncoderStringWriter.new(engine)
        var offset = 0
        while (offset < input.size) {
            val written = streamWriter.write(input, offset, input.size - offset).getOrThrow()
            offset += written
        }
        assertEquals(expected, streamWriter.intoInner().intoString())
    }

    private class EngineCallbackSentinelException(
        message: String,
    ) : RuntimeException(message)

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

    private class FixedBytesEngine(
        encodePadding: Boolean,
        private val encoder: (ByteArray, ByteArray) -> Int,
    ) : Engine<Config, StubEstimate> {
        private val cfg = StubConfig(encodePadding)

        override fun internalEncode(
            input: ByteArray,
            output: ByteArray,
        ): Int = encoder(input, output)

        override fun internalDecodedLenEstimate(inputLen: Int): StubEstimate = StubEstimate(inputLen)

        override fun internalDecode(
            input: ByteArray,
            output: ByteArray,
            decodeEstimate: StubEstimate,
        ): DecodeMetadataResult = error("unused in UTF-8 output tests")

        override fun config(): Config = cfg
    }
}
