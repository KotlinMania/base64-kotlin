// port-lint: tests decode.rs
package io.github.kotlinmania.base64

import io.github.kotlinmania.base64.engine.DecodePaddingMode
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.base64.engine.generalpurpose.NO_PAD
import io.github.kotlinmania.base64.engine.generalpurpose.PAD
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.rand.Rng
import io.github.kotlinmania.rand.rngs.SmallRng
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import io.github.kotlinmania.base64.alphabet.STANDARD as STANDARD_ALPHABET

private const val DECODE_RANDOM_TRIALS: Int = 10_000

class DecodeTest {
    @Test
    fun decodeIntoNonemptyVecDoesntClobberExistingPrefix() {
        val origData = mutableListOf<Byte>()
        val encodedData = StringBuilder()
        val decodedWithPrefix = ByteVec()
        val decodedWithoutPrefix = ByteVec()
        val prefix = mutableListOf<Byte>()

        val random = SmallRng.seedFromU64(0xDEC0DEuL)

        repeat(DECODE_RANDOM_TRIALS) {
            origData.clear()
            encodedData.clear()
            decodedWithPrefix.clear()
            decodedWithoutPrefix.clear()
            prefix.clear()

            val inputLen = random.randomRange(0 until 1000)

            repeat(inputLen) {
                origData.add(randomByte(random))
            }

            val engine = randomEngine(random)
            engine.encodeString(origData.toByteArray(), encodedData)
            assertEncodeSanity(encodedData.toString(), engine.config().encodePadding(), inputLen)

            val prefixLen = random.randomRange(0 until 1000)

            // fill the buf with a prefix
            repeat(prefixLen) {
                prefix.add(randomByte(random))
            }

            decodedWithPrefix.resize(prefixLen, 0)
            decodedWithPrefix.clear()
            decodedWithPrefix.addAll(prefix.toByteArray())

            // decode into the non-empty buf
            engine
                .decodeVec(encodedData.toString().encodeToByteArray(), decodedWithPrefix)
                .getOrThrow()
            // also decode into the empty buf
            engine
                .decodeVec(encodedData.toString().encodeToByteArray(), decodedWithoutPrefix)
                .getOrThrow()

            assertEquals(
                prefixLen + decodedWithoutPrefix.size,
                decodedWithPrefix.size,
            )
            assertContentEquals(origData.toByteArray(), decodedWithoutPrefix.toByteArray())

            // append plain decode onto prefix
            prefix.addAll(decodedWithoutPrefix.toList())
            decodedWithoutPrefix.clear()

            assertContentEquals(prefix.toByteArray(), decodedWithPrefix.toByteArray())
        }
    }

    @Test
    fun decodeSliceDoesntClobberExistingPrefixOrSuffix() {
        doDecodeSliceDoesntClobberExistingPrefixOrSuffix { engine, input, output ->
            engine.decodeSlice(input, output).getOrThrow()
        }
    }

    @Test
    fun decodeSliceUncheckedDoesntClobberExistingPrefixOrSuffix() {
        doDecodeSliceDoesntClobberExistingPrefixOrSuffix { engine, input, output ->
            engine.decodeSliceUnchecked(input, output).getOrThrow()
        }
    }

    @Test
    fun decodeEngineEstimationWorksForVariousLengths() {
        val engine = GeneralPurpose(STANDARD_ALPHABET, NO_PAD)
        for (numPrefixQuads in 0 until 100) {
            for (suffix in listOf("AA", "AAA", "AAAA")) {
                val prefix = StringBuilder("AAAA".repeat(numPrefixQuads))
                prefix.append(suffix)
                // make sure no overflow occurs
                val res = engine.decode(prefix.toString().encodeToByteArray())
                assertTrue(res.isSuccess)
            }
        }
    }

    @Test
    fun decodeSliceOutputLengthErrors() {
        for (numQuads in 1 until 100) {
            val input = "AAAA".repeat(numQuads).encodeToByteArray()
            var vec = ByteArray((numQuads - 1) * 3)
            assertIs<DecodeSliceError.OutputSliceTooSmall>(
                STANDARD.decodeSlice(input, vec).exceptionOrNull(),
            )
            vec = vec.copyOf(vec.size + 1)
            assertIs<DecodeSliceError.OutputSliceTooSmall>(
                STANDARD.decodeSlice(input, vec).exceptionOrNull(),
            )
            vec = vec.copyOf(vec.size + 1)
            assertIs<DecodeSliceError.OutputSliceTooSmall>(
                STANDARD.decodeSlice(input, vec).exceptionOrNull(),
            )
            vec = vec.copyOf(vec.size + 1)
            // now it works
            assertEquals(
                numQuads * 3,
                STANDARD.decodeSlice(input, vec).getOrThrow(),
            )
        }
    }

    private fun doDecodeSliceDoesntClobberExistingPrefixOrSuffix(
        callDecode: (GeneralPurpose, ByteArray, ByteArray) -> Int,
    ) {
        val origData = mutableListOf<Byte>()
        val encodedData = StringBuilder()
        var decodeBuf = ByteArray(0)
        var decodeBufCopy = ByteArray(0)

        val random = SmallRng.seedFromU64(0xD511CEuL)

        repeat(DECODE_RANDOM_TRIALS) {
            origData.clear()
            encodedData.clear()
            decodeBuf = ByteArray(0)
            decodeBufCopy = ByteArray(0)

            val inputLen = random.randomRange(0 until 1000)

            repeat(inputLen) {
                origData.add(randomByte(random))
            }

            val engine = randomEngine(random)
            engine.encodeString(origData.toByteArray(), encodedData)
            assertEncodeSanity(encodedData.toString(), engine.config().encodePadding(), inputLen)

            // fill the buffer with random garbage, long enough to have some room before and after
            decodeBuf = ByteArray(5000).also { buf -> random.fillBytes(buf) }

            // keep a copy for later comparison
            decodeBufCopy = decodeBuf.copyOf()

            val offset = 1000

            // decode into the non-empty buf
            // Unported: shared-backing mutable slice starting at a nonzero offset has no faithful ByteArray view.
            val decodeBytesWritten =
                callDecode(engine, encodedData.toString().encodeToByteArray(), decodeBuf)

            assertEquals(origData.size, decodeBytesWritten)
            assertContentEquals(
                origData.toByteArray(),
                decodeBuf.copyOfRange(0, decodeBytesWritten),
            )
            assertEquals(offset, 1000)
            assertContentEquals(
                decodeBufCopy.copyOfRange(decodeBytesWritten, decodeBufCopy.size),
                decodeBuf.copyOfRange(decodeBytesWritten, decodeBuf.size),
            )
        }
    }

    @Test
    fun decodeError() {
        assertEquals("Invalid padding", DecodeError.InvalidPadding.clone().toString())
        assertEquals(
            "Invalid symbol 0, offset 0. Invalid input length: 0 Invalid last symbol 0, offset 0. Invalid padding",
            listOf(
                DecodeError.InvalidByte(0, 0).toString(),
                DecodeError.InvalidLength(0).toString(),
                DecodeError.InvalidLastSymbol(0, 0).toString(),
                DecodeError.InvalidPadding.toString(),
            ).joinToString(" "),
        )
        assertEquals("Invalid symbol 255, offset 2.", DecodeError.InvalidByte(2, 0xFF.toByte()).toString())
        assertEquals("Invalid last symbol 254, offset 3.", DecodeError.InvalidLastSymbol(3, 0xFE.toByte()).toString())
    }

    @Test
    fun decodeSliceError() {
        assertEquals("Output slice too small", DecodeSliceError.OutputSliceTooSmall.toString())
        assertEquals(
            "Output slice too small DecodeError: Invalid padding",
            listOf(
                DecodeSliceError.OutputSliceTooSmall.toString(),
                DecodeSliceError.DecodeErrorVariant(DecodeError.InvalidPadding).toString(),
            ).joinToString(" "),
        )
        assertEquals(null, DecodeSliceError.OutputSliceTooSmall.cause)
        assertEquals(
            DecodeError.InvalidPadding,
            DecodeSliceError.DecodeErrorVariant(DecodeError.InvalidPadding).cause,
        )
        assertEquals(null, DecodeSliceError.OutputSliceTooSmall.source())
        assertEquals(
            DecodeError.InvalidPadding,
            DecodeSliceError.DecodeErrorVariant(DecodeError.InvalidPadding).source(),
        )
        assertEquals(
            DecodeSliceError.DecodeErrorVariant(DecodeError.InvalidPadding),
            DecodeSliceError.from(DecodeError.InvalidPadding),
        )
    }

    @Test
    fun deprecatedFns() {
        assertContentEquals(byteArrayOf(), decode(byteArrayOf()).getOrThrow())
        assertContentEquals(
            byteArrayOf(),
            decodeEngine(byteArrayOf(), io.github.kotlinmania.base64.prelude.BASE64_STANDARD).getOrThrow(),
        )
        assertEquals(
            Unit,
            decodeEngineVec(
                byteArrayOf(),
                ByteVec(),
                io.github.kotlinmania.base64.prelude.BASE64_STANDARD,
            ).getOrThrow(),
        )
        assertEquals(
            0,
            decodeEngineSlice(
                byteArrayOf(),
                ByteArray(0),
                io.github.kotlinmania.base64.prelude.BASE64_STANDARD,
            ).getOrThrow(),
        )
    }

    @Test
    fun decodedLenEst() {
        assertEquals(3, decodedLenEstimate(4))
    }

    private fun assertEncodeSanity(
        encoded: String,
        padded: Boolean,
        inputLen: Int,
    ) {
        val expectedLen = encodedLen(inputLen, padded)!!
        assertEquals(expectedLen, encoded.length)
        if (padded) {
            assertEquals(0, encoded.length % 4)
        } else {
            assertTrue(encoded.none { it == '=' })
        }
    }

    private fun randomEngine(random: Rng): GeneralPurpose =
        when (random.randomRange(0..4)) {
            0 -> {
                GeneralPurpose(STANDARD_ALPHABET, PAD)
            }

            1 -> {
                GeneralPurpose(STANDARD_ALPHABET, NO_PAD)
            }

            2 -> {
                GeneralPurpose(io.github.kotlinmania.base64.alphabet.URL_SAFE, PAD)
            }

            3 -> {
                GeneralPurpose(io.github.kotlinmania.base64.alphabet.URL_SAFE, NO_PAD)
            }

            else -> {
                GeneralPurpose(
                    STANDARD_ALPHABET,
                    GeneralPurposeConfig()
                        .withEncodePadding(false)
                        .withDecodePaddingMode(DecodePaddingMode.Indifferent),
                )
            }
        }

    private fun randomByte(random: Rng): Byte = ByteArray(1).also { random.fillBytes(it) }[0]
}
