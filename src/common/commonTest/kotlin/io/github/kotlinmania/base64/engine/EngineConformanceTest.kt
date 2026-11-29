// port-lint: tests engine/tests.rs
package io.github.kotlinmania.base64.engine

import io.github.kotlinmania.base64.ByteVec
import io.github.kotlinmania.base64.DecodeBytesResult
import io.github.kotlinmania.base64.DecodeCountResult
import io.github.kotlinmania.base64.DecodeError
import io.github.kotlinmania.base64.DecodeSliceError
import io.github.kotlinmania.base64.DecodeSliceResult
import io.github.kotlinmania.base64.DecodeVecResult
import io.github.kotlinmania.base64.EncodeSliceError
import io.github.kotlinmania.base64.EncodeSliceResult
import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.addPadding
import io.github.kotlinmania.base64.alphabet.Alphabet
import io.github.kotlinmania.base64.alphabet.STANDARD
import io.github.kotlinmania.base64.decodeErrorOrNull
import io.github.kotlinmania.base64.encodedLen
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.base64.io.ByteArrayReader
import io.github.kotlinmania.base64.isJsPlatform
import io.github.kotlinmania.base64.randomAlphabet
import io.github.kotlinmania.base64.randomConfig
import io.github.kotlinmania.base64.read.DecoderReader
import io.github.kotlinmania.base64.readToEnd
import io.github.kotlinmania.rand.Rng
import io.github.kotlinmania.rand.rngs.SmallRng
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD as STANDARD_ENGINE

class EngineConformanceTest {
    @Test
    fun naiveMatchesGeneralPurposeAcrossRandomConfigs() {
        val rng = SmallRng.seedFromU64(0xE109uL)
        repeat(1_000) {
            val alphabet = randomAlphabet(rng)
            val config = randomConfig(rng)
            val generalPurpose = GeneralPurpose(alphabet, config)
            val naive =
                Naive(
                    alphabet,
                    NaiveConfig(
                        shouldEncodePadding = config.encodePadding(),
                        decodeAllowTrailingBits = config.decodeAllowTrailingBits,
                        decodePaddingMode = config.decodePaddingMode,
                    ),
                )
            val input = ByteArray(rng.randomRange(0 until 1000))
            rng.fillBytes(input)

            val generalEncoded = generalPurpose.encode(input)
            val naiveEncoded = naive.encode(input)
            assertEquals(generalEncoded, naiveEncoded)
            assertContentEquals(input, naive.decode(naiveEncoded.bytes()).getOrThrow())

            val generalOutput = ByteArray(generalEncoded.length)
            val naiveOutput = ByteArray(generalEncoded.length)
            assertEquals(
                generalPurpose.internalEncode(input, generalOutput),
                naive.internalEncode(input, naiveOutput),
            )
            assertContentEquals(generalOutput, naiveOutput)

            val generalDecode = ByteArray(input.size)
            val naiveDecode = ByteArray(input.size)
            assertEquals(
                generalPurpose.decodeSliceUnchecked(generalEncoded.bytes(), generalDecode).getOrThrow(),
                naive.decodeSliceUnchecked(naiveEncoded.bytes(), naiveDecode).getOrThrow(),
            )
            assertContentEquals(generalDecode, naiveDecode)
        }
    }

    @Test
    fun rfcTestVectorsStdAlphabet() {
        val data =
            listOf(
                "" to "",
                "f" to "Zg==",
                "fo" to "Zm8=",
                "foo" to "Zm9v",
                "foob" to "Zm9vYg==",
                "fooba" to "Zm9vYmE=",
                "foobar" to "Zm9vYmFy",
            )

        val engine = standard()
        val engineNoPadding = standardUnpadded()

        for ((orig, encoded) in data) {
            val encodedWithoutPadding = encoded.trimEnd('=')
            val input = orig.encodeToByteArray()

            val encodeBufNoPad = ByteArray(8)
            val decodeBufNoPad = ByteArray(6)
            val encodeLenNoPad = engineNoPadding.internalEncode(input, encodeBufNoPad)
            assertEquals(encodedWithoutPadding, encodeBufNoPad.copyOf(encodeLenNoPad).decodeToString())
            val decodeLenNoPad =
                engineNoPadding
                    .decodeSliceUnchecked(encodedWithoutPadding.encodeToByteArray(), decodeBufNoPad)
                    .getOrThrow()
            assertEquals(input.size, decodeLenNoPad)
            assertContentEquals(input, decodeBufNoPad.copyOf(decodeLenNoPad))
            if (encoded.contains('=')) {
                assertDecodeError(DecodeError.InvalidPadding, engineNoPadding.decode(encoded.encodeToByteArray()))
            }

            val encodeBuf = ByteArray(8)
            val decodeBuf = ByteArray(6)
            val encodeLen = engine.internalEncode(input, encodeBuf)
            assertEquals(encodedWithoutPadding, encodeBuf.copyOf(encodeLen).decodeToString())
            val padLen = addPadding(encodeLen, encodeBuf, encodeLen)
            assertContentEquals(encoded.encodeToByteArray(), encodeBuf.copyOf(encodeLen + padLen))

            val decodeLen = engine.decodeSliceUnchecked(encoded.encodeToByteArray(), decodeBuf).getOrThrow()
            assertEquals(input.size, decodeLen)
            assertContentEquals(input, decodeBuf.copyOf(decodeLen))
            if (encoded.contains('=')) {
                assertDecodeError(DecodeError.InvalidPadding, engine.decode(encodedWithoutPadding.encodeToByteArray()))
            }
        }
    }

    @Test
    fun roundtripRandom() {
        val rng = SmallRng.seedFromU64(0xE099uL)
        repeat(500) {
            val engine = randomEngine(rng)
            val original = ByteArray(rng.randomRange(1 until 1000))
            rng.fillBytes(original)
            val encoded = ByteArray(encodedLen(original.size, engine.config().encodePadding()) ?: error("unexpected overflow"))
            val decoded = ByteArray(original.size)

            val encodedLen = engine.encodeSlice(original, encoded).getOrThrow()
            val decodedLen = engine.decodeSliceUnchecked(encoded.copyOf(encodedLen), decoded).getOrThrow()

            assertEquals(original.size, decodedLen)
            assertContentEquals(original, decoded.copyOf(decodedLen))
        }
    }

    @Test
    fun upstreamEngineTemplatesRunAcrossAllWrappers() {
        forAllEngines { wrapper ->
            runRfcVectors(wrapper)
            runRoundtripRandom(wrapper)
            runEncodeDoesntWriteExtraBytes(wrapper)
            runEncodeSliceFitsPrecisely(wrapper)
            runDecodeDoesntWriteExtraBytes(wrapper)
            runInvalidLastSymbolChecks(wrapper)
            runLastQuadInvalidLengthChecks(wrapper)
            runLastQuadInvalidByteChecks(wrapper)
            runRepresentativeTwoSymbolTailChecks(wrapper)
            runRepresentativeThreeSymbolTailChecks(wrapper)
            runTrailingBitsForgivingChecks(wrapper)
            runInvalidByteChecks(wrapper)
            runPaddingModeChecks(wrapper)
            runDecodeIntoSlicePreciseChecks(wrapper)
            runLengthEstimateChecks(wrapper)
            runCheckedDecodeSliceOutputLengthChecks(wrapper)
        }

        forAllEnginesExceptDecoderReader { wrapper ->
            runNoPaddingTrailingByteModeChecks(wrapper)
            runTooMuchPaddingMalleabilityCheck(wrapper)
        }
    }

    @Test
    fun encodeDoesntWriteExtraBytes() {
        val rng = SmallRng.seedFromU64(0xE100uL)
        repeat(500) {
            val engine = randomEngine(rng)
            val orig = ByteArray(rng.randomRange(0 until 1000))
            rng.fillBytes(orig)
            val padded = engine.config().encodePadding()
            val encodeBuf = ByteArray(orig.size * 2 + 1024) { rng.randomRange(0..255).toByte() }
            val backup = encodeBuf.copyOf()
            val expectedNoPadLen = encodedLen(orig.size, false) ?: error("unexpected overflow")

            val encodedLenNoPad = engine.internalEncode(orig, encodeBuf)
            assertEquals(expectedNoPadLen, encodedLenNoPad)
            assertContentEquals(
                backup.copyOfRange(encodedLenNoPad, backup.size),
                encodeBuf.copyOfRange(encodedLenNoPad, encodeBuf.size),
            )
            assertEncodeSanity(
                encodeBuf.copyOfRange(0, encodedLenNoPad).decodeToString(),
                false,
                orig.size,
            )
            val padLen = if (padded) addPadding(encodedLenNoPad, encodeBuf, encodedLenNoPad) else 0
            assertContentEquals(
                orig,
                engine.decode(encodeBuf.copyOfRange(0, encodedLenNoPad + padLen)).getOrThrow(),
            )
        }
    }

    @Test
    fun encodeEngineSliceFitsIntoPreciselySizedSlice() {
        val rng = SmallRng.seedFromU64(0xE101uL)
        repeat(500) {
            val input = ByteArray(rng.randomRange(0 until 1000))
            rng.fillBytes(input)
            val engine = randomEngine(rng)
            val encodedSize = encodedLen(input.size, engine.config().encodePadding()) ?: error("unexpected overflow")
            val encoded = ByteArray(encodedSize)
            val decoded = ByteVec()

            assertEquals(encodedSize, engine.encodeSlice(input, encoded).getOrThrow())
            assertEncodeSanity(encoded.decodeToString(), engine.config().encodePadding(), input.size)
            engine.decodeVec(encoded, decoded).getOrThrow()
            assertContentEquals(input, decoded.toByteArray())
        }
    }

    @Test
    fun decodeDoesntWriteExtraBytes() {
        val rng = SmallRng.seedFromU64(0xE102uL)
        repeat(500) {
            val engine = randomEngine(rng)
            val orig = ByteArray(rng.randomRange(1 until 1000))
            rng.fillBytes(orig)
            val encoded = engine.encode(orig).encodeToByteArray()
            val prefixLen = 1024
            val decodeBuf = ByteArray(prefixLen * 2 + orig.size * 2) { rng.randomRange(0..255).toByte() }
            val backup = decodeBuf.copyOf()
            val window = ByteArray(decodeBuf.size - prefixLen)

            val decodedLen = engine.decodeSliceUnchecked(encoded, window).getOrThrow()
            window.copyInto(decodeBuf, prefixLen, 0, decodedLen)

            assertEquals(orig.size, decodedLen)
            assertContentEquals(orig, decodeBuf.copyOfRange(prefixLen, prefixLen + decodedLen))
            assertContentEquals(backup.copyOfRange(0, prefixLen), decodeBuf.copyOfRange(0, prefixLen))
            assertContentEquals(
                backup.copyOfRange(prefixLen + decodedLen, backup.size),
                decodeBuf.copyOfRange(prefixLen + decodedLen, decodeBuf.size),
            )
        }
    }

    @Test
    fun decodeDetectInvalidLastSymbol() {
        val engine = standard()
        assertContentEquals(byteArrayOf(0x89.toByte(), 0x85.toByte()), engine.decode("iYU=".bytes()).getOrThrow())
        assertContentEquals(byteArrayOf(0xFF.toByte()), engine.decode("/w==".bytes()).getOrThrow())

        val suffixes =
            listOf(
                "/x==" to 1,
                "/z==" to 1,
                "/0==" to 1,
                "/9==" to 1,
                "/+==" to 1,
                "//==" to 1,
                "iYV=" to 2,
                "iYW=" to 2,
                "iYX=" to 2,
            )
        for ((suffix, offset) in suffixes) {
            for (prefixQuads in 0..255) {
                val encoded = prefixedString("AAAA", prefixQuads, suffix)
                assertDecodeError(
                    DecodeError.InvalidLastSymbol(encoded.length - 4 + offset, suffix.encodeToByteArray()[offset]),
                    engine.decode(encoded.bytes()),
                )
            }
        }
    }

    @Test
    fun decodeDetect1ValidSymbolInLastQuadInvalidLength() {
        for (len in (0 until 256).map { it * 4 + 1 }) {
            for (mode in allPadModes()) {
                val input = MutableList(len) { 'A'.code.toByte() }
                val engine = standardWithPadMode(true, mode)
                assertDecodeError(DecodeError.InvalidLength(len), engine.decode(input.toByteArray()))
                repeat(3) {
                    input.add(PAD_BYTE)
                    assertDecodeError(DecodeError.InvalidByte(len, PAD_BYTE), engine.decode(input.toByteArray()))
                }
            }
        }
    }

    @Test
    fun decodeDetect1InvalidByteInLastQuadInvalidByte() {
        for (prefixLen in (0 until 256).map { it * 4 }) {
            for (mode in allPadModes()) {
                val input = MutableList(prefixLen) { 'A'.code.toByte() }
                input.add('*'.code.toByte())
                val engine = standardWithPadMode(true, mode)
                assertDecodeError(DecodeError.InvalidByte(prefixLen, '*'.code.toByte()), engine.decode(input.toByteArray()))
                repeat(3) {
                    input.add(PAD_BYTE)
                    assertDecodeError(DecodeError.InvalidByte(prefixLen, '*'.code.toByte()), engine.decode(input.toByteArray()))
                }
            }
        }
    }

    @Test
    fun decodeDetectInvalidLastSymbolEveryPossibleTwoSymbols() {
        val engine = standard()
        val valid = mutableMapOf<String, ByteArray>()
        for (b in 0..255) {
            val b64 = ByteArray(4)
            assertEquals(2, engine.internalEncode(byteArrayOf(b.toByte()), b64))
            addPadding(2, b64, 2)
            valid[b64.decodeToString()] = byteArrayOf(b.toByte())
        }

        for (prefixQuads in 0..4) {
            for (s1 in STANDARD.symbols) {
                for (s2 in STANDARD.symbols) {
                    val symbols = byteArrayOf(s1, s2, PAD_BYTE, PAD_BYTE)
                    val expected = valid[symbols.decodeToString()]
                    if (expected != null) {
                        val decoded = engine.decode(prefixedBytes("AAAA", prefixQuads, symbols.decodeToString())).getOrThrow()
                        assertContentEquals(expected, decoded.copyOfRange(prefixQuads * 3, decoded.size))
                    } else {
                        assertDecodeError(DecodeError.InvalidLastSymbol(1, s2), engine.decode(symbols))
                    }
                }
            }
        }
    }

    @Test
    fun decodeDetectInvalidLastSymbolEveryPossibleThreeSymbols() {
        val engine = standard()
        for (prefixQuads in 0..16) {
            for (b1 in 0..255) {
                val bytes = byteArrayOf(b1.toByte(), (b1 * 37).toByte())
                val encoded = engine.encode(bytes)
                val decoded = engine.decode(prefixedBytes("AAAA", prefixQuads, encoded)).getOrThrow()
                assertContentEquals(bytes, decoded.copyOfRange(prefixQuads * 3, decoded.size))
            }
            for (suffix in listOf("iYV=", "iYW=", "iYX=")) {
                val encoded = prefixedString("AAAA", prefixQuads, suffix)
                assertIs<DecodeError.InvalidLastSymbol>(engine.decode(encoded.bytes()).exceptionOrNull())
            }
        }
    }

    @Test
    fun decodeInvalidTrailingBitsIgnoredWhenConfigured() {
        val strict = standard()
        val forgiving = standardAllowTrailingBits()
        var prefix = ""
        repeat(256) {
            assertTrue(strict.decode((prefix + "/w==").bytes()).isSuccess)
            assertTrue(strict.decode((prefix + "iYU=").bytes()).isSuccess)
            assertTolerantDecode(forgiving, prefix, byteArrayOf(255.toByte()), "/x==")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(137.toByte(), 133.toByte()), "iYV=")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(255.toByte()), "/y==")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(137.toByte(), 133.toByte()), "iYW=")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(255.toByte()), "/z==")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(137.toByte(), 133.toByte()), "iYX=")
            prefix += "AAAA"
        }
    }

    @Test
    fun decodeInvalidByteError() {
        val rng = SmallRng.seedFromU64(0xE103uL)
        repeat(1_000) {
            val alphabet = randomAlphabet(rng)
            val engine = randomEngine(rng, alphabet)
            val orig = ByteArray(rng.randomRange(1 until 1000))
            rng.fillBytes(orig)
            val encoded = engine.encode(orig).encodeToByteArray()
            val invalidByte =
                generateSequence { rng.randomRange(0..255).toByte() }
                    .first { byte -> byte !in alphabet.symbols && byte != PAD_BYTE }
            val invalidIndex = rng.randomRange(0 until orig.size)
            encoded[invalidIndex] = invalidByte
            assertDecodeError(DecodeError.InvalidByte(invalidIndex, invalidByte), engine.decodeSliceUnchecked(encoded, ByteArray(orig.size)))
        }
    }

    @Test
    fun decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPadAllModes() {
        val suffixes = listOf("AA==" to 2, "AAA=" to 1, "AAAA" to 0)
        for (mode in padModesAllowingPadding()) {
            decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPad(standardWithPadMode(true, mode), suffixes)
        }
    }

    @Test
    fun decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPadNonCanonicalPaddingSuffix() {
        val suffixes =
            listOf(
                "AA==" to 2,
                "AA=" to 1,
                "AA" to 0,
                "AAA=" to 1,
                "AAA" to 0,
                "AAAA" to 0,
            )
        decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPad(
            standardWithPadMode(true, DecodePaddingMode.Indifferent),
            suffixes,
        )
    }

    @Test
    fun decodePaddingStartsBeforeFinalChunkErrorInvalidByteAtFirstPad() {
        val rng = SmallRng.seedFromU64(0xE105uL)
        for (mode in padModesAllowingPadding()) {
            val engine = standardWithPadMode(true, mode)
            repeat(500) {
                val suffixLen = rng.randomRange(1 until 5)
                val encoded = prefixedBytes("AAAA", rng.randomRange(1 until 256), "").toMutableList()
                repeat(suffixLen) { encoded.add(PAD_BYTE) }
                val paddingLen = rng.randomRange(suffixLen + 1 until encoded.size)
                val paddingStart = encoded.size - paddingLen
                for (index in paddingStart until encoded.size) encoded[index] = PAD_BYTE
                assertDecodeError(DecodeError.InvalidByte(paddingStart, PAD_BYTE), engine.decode(encoded.toByteArray()))
            }
        }
    }

    @Test
    fun decodeTooLittleDataBeforePaddingErrorInvalidByte() {
        val rng = SmallRng.seedFromU64(0xE106uL)
        for (mode in allPadModes()) {
            val engine = standardWithPadMode(true, mode)
            repeat(500) {
                val suffixDataLen = rng.randomRange(0..1)
                val prefixQuadLen = rng.randomRange(0..255)
                for (paddingLen in 1..(4 - suffixDataLen)) {
                    val encoded = prefixedBytes("ABCD", prefixQuadLen, "").toMutableList()
                    repeat(suffixDataLen) { encoded.add('A'.code.toByte()) }
                    repeat(paddingLen) { encoded.add(PAD_BYTE) }
                    assertDecodeError(
                        DecodeError.InvalidByte(prefixQuadLen * 4 + suffixDataLen, PAD_BYTE),
                        engine.decode(encoded.toByteArray()),
                    )
                }
            }
        }
    }

    @Test
    fun decodeMalleabilityTestCase3ByteSuffixValid() {
        assertContentEquals("Hello".bytes(), standard().decode("SGVsbG8=".bytes()).getOrThrow())
    }

    @Test
    fun decodeMalleabilityTestCase3ByteSuffixInvalidTrailingSymbol() {
        assertDecodeError(DecodeError.InvalidLastSymbol(6, 0x39), standard().decode("SGVsbG9=".bytes()))
    }

    @Test
    fun decodeMalleabilityTestCase3ByteSuffixNoPadding() {
        assertDecodeError(DecodeError.InvalidPadding, standard().decode("SGVsbG9".bytes()))
    }

    @Test
    fun decodeMalleabilityTestCase2ByteSuffixValidTwoPaddingSymbols() {
        assertContentEquals("Hell".bytes(), standard().decode("SGVsbA==".bytes()).getOrThrow())
    }

    @Test
    fun decodeMalleabilityTestCase2ByteSuffixShortPadding() {
        assertDecodeError(DecodeError.InvalidPadding, standard().decode("SGVsbA=".bytes()))
    }

    @Test
    fun decodeMalleabilityTestCase2ByteSuffixNoPadding() {
        assertDecodeError(DecodeError.InvalidPadding, standard().decode("SGVsbA".bytes()))
    }

    @Test
    fun decodeMalleabilityTestCase2ByteSuffixTooMuchPadding() {
        assertDecodeError(DecodeError.InvalidByte(6, PAD_BYTE), standard().decode("SGVsbA====".bytes()))
    }

    @Test
    fun decodePadModeRequiresCanonicalAcceptsCanonical() {
        assertAllSuffixesOk(standardWithPadMode(true, DecodePaddingMode.RequireCanonical), listOf("/w==", "iYU=", "AAAA"))
    }

    @Test
    fun decodePadModeRequiresCanonicalRejectsNonCanonical() {
        val engine = standardWithPadMode(true, DecodePaddingMode.RequireCanonical)
        for (numPrefixQuads in 0..255) {
            for (suffix in listOf("/w", "/w=", "iYU")) {
                assertDecodeError(DecodeError.InvalidPadding, engine.decode(prefixedBytes("AAAA", numPrefixQuads, suffix)))
            }
        }
    }

    @Test
    fun decodePadModeRequiresNoPaddingAcceptsNoPadding() {
        assertAllSuffixesOk(standardWithPadMode(true, DecodePaddingMode.RequireNone), listOf("/w", "iYU", "AAAA"))
    }

    @Test
    fun decodePadModeRequiresNoPaddingRejectsAnyPadding() {
        val engine = standardWithPadMode(true, DecodePaddingMode.RequireNone)
        for (numPrefixQuads in 0..255) {
            for (suffix in listOf("/w=", "/w==", "iYU=")) {
                assertDecodeError(DecodeError.InvalidPadding, engine.decode(prefixedBytes("AAAA", numPrefixQuads, suffix)))
            }
        }
    }

    @Test
    fun decodePadModeIndifferentPaddingAcceptsAnything() {
        assertAllSuffixesOk(
            standardWithPadMode(true, DecodePaddingMode.Indifferent),
            listOf("/w", "/w=", "/w==", "iYU", "iYU=", "AAAA"),
        )
    }

    @Test
    fun decodeInvalidTrailingBytesAllPadModesInvalidByte() {
        for (mode in allPadModes()) {
            doInvalidTrailingByte(standardWithPadMode(true, mode))
        }
    }

    @Test
    fun decodeInvalidTrailingBytesInvalidByte() {
        for (mode in padModesAllowingPadding()) {
            doInvalidTrailingByte(standardWithPadMode(true, mode))
        }
    }

    @Test
    fun decodeInvalidTrailingPaddingAsInvalidByteAtFirstPadByte() {
        for (mode in padModesAllowingPadding()) {
            doInvalidTrailingPaddingAsInvalidByteAtFirstPadding(standardWithPadMode(true, mode))
        }
    }

    @Test
    fun decodeInvalidTrailingPaddingAsInvalidByteAtFirstByteAllModes() {
        for (mode in allPadModes()) {
            doInvalidTrailingPaddingAsInvalidByteAtFirstPadding(standardWithPadMode(true, mode))
        }
    }

    @Test
    fun decodeIntoSliceFitsInPreciselySizedSlice() {
        val rng = SmallRng.seedFromU64(0xE107uL)
        repeat(500) {
            val original = ByteArray(rng.randomRange(0 until 1000))
            rng.fillBytes(original)
            val engine = randomEngine(rng)
            val encoded = engine.encode(original).encodeToByteArray()
            val decoded = ByteArray(original.size)

            assertEquals(original.size, engine.decodeSliceUnchecked(encoded, decoded).getOrThrow())
            assertContentEquals(original, decoded)

            decoded.fill(0)
            assertEquals(original.size, engine.decodeSlice(encoded, decoded).getOrThrow())
            assertContentEquals(original, decoded)
        }
    }

    @Test
    fun innerDecodeReportsPaddingPosition() {
        val engine = standard()
        for (padPosition in 1 until 2_000) {
            val b64 =
                buildString {
                    repeat(padPosition) { append('A') }
                    repeat(4 - (padPosition % 4)) { append('=') }
                }.encodeToByteArray()
            val decoded = ByteArray(padPosition)
            val result = engine.internalDecode(b64, decoded)
            if (padPosition % 4 < 2) {
                assertSliceDecodeError(DecodeError.InvalidByte(padPosition, PAD_BYTE), result)
            } else {
                val decodedBytes =
                    padPosition / 4 * 3 +
                        when (padPosition % 4) {
                            0 -> 0
                            2 -> 1
                            3 -> 2
                            else -> error("unreachable")
                        }
                assertEquals(DecodeMetadata.new(decodedBytes, padPosition), result.getOrThrow())
            }
        }
    }

    @Test
    fun decodeLengthEstimateDelta() {
        for (engine in listOf(standard(), standardUnpadded())) {
            for (padding in listOf(true, false)) {
                for (origLen in 0 until 1000) {
                    val encodedLen = encodedLen(origLen, padding) ?: error("unexpected overflow")
                    val decodedEstimate = engine.decodedLenEstimate(encodedLen)
                    assertTrue(decodedEstimate >= origLen)
                    assertTrue(decodedEstimate - origLen < 3)
                }
            }
        }
    }

    @Test
    fun estimateViaU128Inflation() {
        val encodedLengths = (0 until 1000) + ((Int.MAX_VALUE - 1000)..Int.MAX_VALUE)

        for (encodedLen in encodedLengths) {
            val lenWide = encodedLen.toLong()
            val estimate = standard().decodedLenEstimate(encodedLen)

            assertEquals((lenWide + 3L) / 4L * 3L, estimate.toLong())
        }
    }

    @Test
    fun decodeSliceCheckedFailsGracefullyAtAllOutputLengths() {
        if (isJsPlatform) {
            // Disabled on JavaScript: 1.5 million slice allocations and decode attempts cause severe
            // GC thrashing in single-threaded V8. The slice boundary checking is thoroughly validated
            // across JVM, Native, and other targets.
            return
        }

        val rng = SmallRng.seedFromU64(0xE108uL)
        for (originalLen in 0 until 1000) {
            val original = ByteArray(originalLen)
            rng.fillBytes(original)
            for (mode in allPadModes()) {
                val engine =
                    standardWithPadMode(
                        mode != DecodePaddingMode.RequireNone,
                        mode,
                    )
                val encoded = engine.encode(original).encodeToByteArray()
                for (decodeBufLen in 0 until originalLen) {
                    val decodeBuf = ByteArray(decodeBufLen)
                    assertEquals(DecodeSliceError.OutputSliceTooSmall, engine.decodeSlice(encoded, decodeBuf).exceptionOrNull())
                    assertEquals(
                        DecodeSliceError.OutputSliceTooSmall,
                        engine
                            .internalDecode(encoded, decodeBuf)
                            .exceptionOrNull(),
                    )
                }
                val decodeBuf = ByteArray(originalLen)
                assertEquals(originalLen, engine.decodeSlice(encoded, decodeBuf).getOrThrow())
                assertContentEquals(original, decodeBuf)
            }
        }
    }

    private fun decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPad(
        engine: EngineSubject,
        suffixes: List<Pair<String, Int>>,
    ) {
        val rng = SmallRng.seedFromU64(0xE104uL)
        repeat(500) {
            for ((suffix, suffixOffset) in suffixes) {
                val encoded = prefixedBytes("AAAA", rng.randomRange(0..256), suffix)
                val lastNonPaddingOffset = encoded.size - 1 - suffixOffset
                val paddingEnd = rng.randomRange(0 until lastNonPaddingOffset)
                val paddingLen = rng.randomRange(1..minOf(100, paddingEnd + 1))
                val paddingStart = (paddingEnd - paddingLen).coerceAtLeast(0)
                for (index in paddingStart..paddingEnd) encoded[index] = PAD_BYTE
                assertDecodeError(DecodeError.InvalidByte(paddingStart, PAD_BYTE), engine.decode(encoded))
            }
        }
    }

    private fun runRfcVectors(wrapper: EngineWrapper) {
        val data =
            listOf(
                "" to "",
                "f" to "Zg==",
                "fo" to "Zm8=",
                "foo" to "Zm9v",
                "foob" to "Zm9vYg==",
                "fooba" to "Zm9vYmE=",
                "foobar" to "Zm9vYmFy",
            )
        val engine = wrapper.standard()
        val engineNoPadding = wrapper.standardUnpadded()

        for ((orig, encoded) in data) {
            val input = orig.bytes()
            val encodedWithoutPadding = encoded.trimEnd('=')
            val encodeBuf = ByteArray(8)
            val encodeLen = engineNoPadding.internalEncode(input, encodeBuf)
            assertEquals(encodedWithoutPadding, encodeBuf.copyOf(encodeLen).decodeToString())
            assertContentEquals(
                input,
                engineNoPadding.decode(encodedWithoutPadding.bytes()).getOrThrow(),
            )
            if (encoded.contains('=')) {
                assertDecodeError(DecodeError.InvalidPadding, engineNoPadding.decode(encoded.bytes()))
            }

            val paddedBuf = ByteArray(8)
            val paddedLen = engine.internalEncode(input, paddedBuf)
            val padLen = addPadding(paddedLen, paddedBuf, paddedLen)
            assertContentEquals(encoded.bytes(), paddedBuf.copyOf(paddedLen + padLen))
            assertContentEquals(input, engine.decode(encoded.bytes()).getOrThrow())
            if (encoded.contains('=')) {
                assertDecodeError(DecodeError.InvalidPadding, engine.decode(encodedWithoutPadding.bytes()))
            }
        }
    }

    private fun runRoundtripRandom(wrapper: EngineWrapper) {
        val rng = SmallRng.seedFromU64(0xA100uL)
        repeat(100) {
            val engine = wrapper.random(rng)
            val input = ByteArray(rng.randomRange(1 until 1000))
            rng.fillBytes(input)
            val encodedSize = encodedLen(input.size, engine.config().encodePadding()) ?: error("unexpected overflow")
            val encoded = ByteArray(encodedSize)
            val decoded = ByteArray(input.size)

            val encodedLen = engine.encodeSlice(input, encoded).getOrThrow()
            val decodedLen = engine.decodeSliceUnchecked(encoded.copyOf(encodedLen), decoded).getOrThrow()

            assertEquals(input.size, decodedLen)
            assertContentEquals(input, decoded.copyOf(decodedLen))
        }
    }

    private fun runEncodeDoesntWriteExtraBytes(wrapper: EngineWrapper) {
        val rng = SmallRng.seedFromU64(0xA101uL)
        repeat(100) {
            val engine = wrapper.random(rng)
            val input = ByteArray(rng.randomRange(0 until 1000))
            rng.fillBytes(input)
            val output = ByteArray(1024 + input.size * 2) { rng.randomRange(0..255).toByte() }
            val backup = output.copyOf()

            val encodedLenNoPad = engine.internalEncode(input, output)
            assertEquals(encodedLen(input.size, false), encodedLenNoPad)
            assertContentEquals(backup.copyOfRange(encodedLenNoPad, backup.size), output.copyOfRange(encodedLenNoPad, output.size))
            val padLen = if (engine.config().encodePadding()) addPadding(encodedLenNoPad, output, encodedLenNoPad) else 0
            assertContentEquals(input, engine.decode(output.copyOfRange(0, encodedLenNoPad + padLen)).getOrThrow())
        }
    }

    private fun runEncodeSliceFitsPrecisely(wrapper: EngineWrapper) {
        val rng = SmallRng.seedFromU64(0xA102uL)
        repeat(100) {
            val engine = wrapper.random(rng)
            val input = ByteArray(rng.randomRange(0 until 1000))
            rng.fillBytes(input)
            val output = ByteArray(encodedLen(input.size, engine.config().encodePadding()) ?: error("unexpected overflow"))
            assertEquals(output.size, engine.encodeSlice(input, output).getOrThrow())
            assertContentEquals(input, engine.decode(output).getOrThrow())
        }
    }

    private fun runDecodeDoesntWriteExtraBytes(wrapper: EngineWrapper) {
        val rng = SmallRng.seedFromU64(0xA103uL)
        repeat(100) {
            val engine = wrapper.random(rng)
            val input = ByteArray(rng.randomRange(1 until 1000))
            rng.fillBytes(input)
            val encoded = engine.encode(input).bytes()
            val prefixLen = 64
            val output = ByteArray(prefixLen + input.size + 64) { rng.randomRange(0..255).toByte() }
            val backup = output.copyOf()
            val window = ByteArray(output.size - prefixLen)
            val decodedLen = engine.decodeSliceUnchecked(encoded, window).getOrThrow()
            window.copyInto(output, prefixLen, 0, decodedLen)

            assertEquals(input.size, decodedLen)
            assertContentEquals(input, output.copyOfRange(prefixLen, prefixLen + decodedLen))
            assertContentEquals(backup.copyOfRange(0, prefixLen), output.copyOfRange(0, prefixLen))
            assertContentEquals(backup.copyOfRange(prefixLen + decodedLen, backup.size), output.copyOfRange(prefixLen + decodedLen, output.size))
        }
    }

    private fun runInvalidLastSymbolChecks(wrapper: EngineWrapper) {
        val engine = wrapper.standard()
        assertContentEquals(byteArrayOf(0x89.toByte(), 0x85.toByte()), engine.decode("iYU=".bytes()).getOrThrow())
        assertContentEquals(byteArrayOf(0xFF.toByte()), engine.decode("/w==".bytes()).getOrThrow())
        for ((suffix, offset) in listOf("/x==" to 1, "/z==" to 1, "/0==" to 1, "/9==" to 1, "/+==" to 1, "//==" to 1, "iYV=" to 2, "iYW=" to 2, "iYX=" to 2)) {
            for (prefixQuads in 0..32) {
                val encoded = prefixedString("AAAA", prefixQuads, suffix)
                assertDecodeError(DecodeError.InvalidLastSymbol(encoded.length - 4 + offset, suffix.bytes()[offset]), engine.decode(encoded.bytes()))
            }
        }
    }

    private fun runLastQuadInvalidLengthChecks(wrapper: EngineWrapper) {
        for (len in (0 until 32).map { it * 4 + 1 }) {
            for (mode in allPadModes()) {
                val input = MutableList(len) { 'A'.code.toByte() }
                val engine = wrapper.standardWithPadMode(true, mode)
                assertDecodeError(DecodeError.InvalidLength(len), engine.decode(input.toByteArray()))
                repeat(3) {
                    input.add(PAD_BYTE)
                    assertDecodeError(DecodeError.InvalidByte(len, PAD_BYTE), engine.decode(input.toByteArray()))
                }
            }
        }
    }

    private fun runLastQuadInvalidByteChecks(wrapper: EngineWrapper) {
        for (prefixLen in (0 until 32).map { it * 4 }) {
            for (mode in allPadModes()) {
                val input = MutableList(prefixLen) { 'A'.code.toByte() }
                input.add('*'.code.toByte())
                val engine = wrapper.standardWithPadMode(true, mode)
                assertDecodeError(DecodeError.InvalidByte(prefixLen, '*'.code.toByte()), engine.decode(input.toByteArray()))
                repeat(3) {
                    input.add(PAD_BYTE)
                    assertDecodeError(DecodeError.InvalidByte(prefixLen, '*'.code.toByte()), engine.decode(input.toByteArray()))
                }
            }
        }
    }

    private fun runRepresentativeTwoSymbolTailChecks(wrapper: EngineWrapper) {
        val engine = wrapper.standard()
        val valid = mutableMapOf<String, ByteArray>()
        for (byte in 0..255) {
            val b64 = ByteArray(4)
            assertEquals(2, engine.internalEncode(byteArrayOf(byte.toByte()), b64))
            addPadding(2, b64, 2)
            valid[b64.decodeToString()] = byteArrayOf(byte.toByte())
        }

        for (prefixQuads in listOf(0, 1, 32)) {
            val prefix = prefixedBytes("AAAA", prefixQuads, "")
            for (s1 in representativeSymbols()) {
                for (s2 in representativeSymbols()) {
                    val symbols = byteArrayOf(s1, s2, PAD_BYTE, PAD_BYTE)
                    val expected = valid[symbols.decodeToString()]
                    if (expected != null) {
                        val decoded = engine.decode(prefix + symbols).getOrThrow()
                        assertContentEquals(expected, decoded.copyOfRange(prefixQuads * 3, decoded.size))
                    } else {
                        assertDecodeError(DecodeError.InvalidLastSymbol(1, s2), engine.decode(symbols))
                    }
                }
            }
        }
    }

    private fun runRepresentativeThreeSymbolTailChecks(wrapper: EngineWrapper) {
        val engine = wrapper.standard()
        val valid = mutableMapOf<String, ByteArray>()
        for (b1 in 0..255) {
            for (b2 in 0..255) {
                val bytes = byteArrayOf(b1.toByte(), b2.toByte())
                val b64 = ByteArray(4)
                assertEquals(3, engine.internalEncode(bytes, b64))
                addPadding(3, b64, 3)
                valid[b64.decodeToString()] = bytes
            }
        }

        for (prefixQuads in listOf(0, 1, 8)) {
            val prefix = prefixedBytes("AAAA", prefixQuads, "")
            for (s1 in representativeSymbols()) {
                for (s2 in representativeSymbols()) {
                    for (s3 in representativeSymbols()) {
                        val symbols = byteArrayOf(s1, s2, s3, PAD_BYTE)
                        val expected = valid[symbols.decodeToString()]
                        if (expected != null) {
                            val decoded = engine.decode(prefix + symbols).getOrThrow()
                            assertContentEquals(expected, decoded.copyOfRange(prefixQuads * 3, decoded.size))
                        } else {
                            assertDecodeError(DecodeError.InvalidLastSymbol(2, s3), engine.decode(symbols))
                        }
                    }
                }
            }
        }
    }

    private fun runTrailingBitsForgivingChecks(wrapper: EngineWrapper) {
        val strict = wrapper.standard()
        val forgiving = wrapper.standardAllowTrailingBits()
        var prefix = ""
        repeat(32) {
            assertTrue(strict.decode((prefix + "/w==").bytes()).isSuccess)
            assertTrue(strict.decode((prefix + "iYU=").bytes()).isSuccess)
            assertTolerantDecode(forgiving, prefix, byteArrayOf(255.toByte()), "/x==")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(137.toByte(), 133.toByte()), "iYV=")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(255.toByte()), "/y==")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(137.toByte(), 133.toByte()), "iYW=")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(255.toByte()), "/z==")
            assertTolerantDecode(forgiving, prefix, byteArrayOf(137.toByte(), 133.toByte()), "iYX=")
            prefix += "AAAA"
        }
    }

    private fun runInvalidByteChecks(wrapper: EngineWrapper) {
        val rng = SmallRng.seedFromU64(0xA104uL)
        repeat(100) {
            val alphabet = randomAlphabet(rng)
            val engine = wrapper.randomAlphabet(rng, alphabet)
            val input = ByteArray(rng.randomRange(1 until 1000))
            rng.fillBytes(input)
            val encoded = engine.encode(input).bytes()
            val invalidByte = generateSequence { rng.randomRange(0..255).toByte() }.first { byte -> byte !in alphabet.symbols && byte != PAD_BYTE }
            val invalidIndex = rng.randomRange(0 until input.size)
            encoded[invalidIndex] = invalidByte
            assertDecodeError(DecodeError.InvalidByte(invalidIndex, invalidByte), engine.decodeSliceUnchecked(encoded, ByteArray(input.size)))
        }
    }

    private fun runPaddingModeChecks(wrapper: EngineWrapper) {
        val canonical = wrapper.standardWithPadMode(true, DecodePaddingMode.RequireCanonical)
        assertAllSuffixesOk(canonical, listOf("/w==", "iYU=", "AAAA"))
        for (prefixQuads in 0..32) {
            for (suffix in listOf("/w", "/w=", "iYU")) {
                assertDecodeError(DecodeError.InvalidPadding, canonical.decode(prefixedBytes("AAAA", prefixQuads, suffix)))
            }
        }

        val noPadding = wrapper.standardWithPadMode(true, DecodePaddingMode.RequireNone)
        assertAllSuffixesOk(noPadding, listOf("/w", "iYU", "AAAA"))
        for (prefixQuads in 0..32) {
            for (suffix in listOf("/w=", "/w==", "iYU=")) {
                assertDecodeError(DecodeError.InvalidPadding, noPadding.decode(prefixedBytes("AAAA", prefixQuads, suffix)))
            }
        }

        assertAllSuffixesOk(
            wrapper.standardWithPadMode(true, DecodePaddingMode.Indifferent),
            listOf("/w", "/w=", "/w==", "iYU", "iYU=", "AAAA"),
        )
    }

    private fun runDecodeIntoSlicePreciseChecks(wrapper: EngineWrapper) {
        val rng = SmallRng.seedFromU64(0xA105uL)
        repeat(100) {
            val engine = wrapper.random(rng)
            val input = ByteArray(rng.randomRange(0 until 1000))
            rng.fillBytes(input)
            val encoded = engine.encode(input).bytes()
            val decoded = ByteArray(input.size)
            assertEquals(input.size, engine.decodeSliceUnchecked(encoded, decoded).getOrThrow())
            assertContentEquals(input, decoded)
            decoded.fill(0)
            assertEquals(input.size, engine.decodeSlice(encoded, decoded).getOrThrow())
            assertContentEquals(input, decoded)
        }
    }

    private fun runLengthEstimateChecks(wrapper: EngineWrapper) {
        for (engine in listOf(wrapper.standard(), wrapper.standardUnpadded())) {
            for (padding in listOf(true, false)) {
                for (origLen in 0 until 1000) {
                    val encodedLen = encodedLen(origLen, padding) ?: error("unexpected overflow")
                    val decodedEstimate = engine.decodedLenEstimate(encodedLen)
                    assertTrue(decodedEstimate >= origLen)
                    assertTrue(decodedEstimate - origLen < 3)
                }
            }
        }
    }

    private fun runCheckedDecodeSliceOutputLengthChecks(wrapper: EngineWrapper) {
        val rng = SmallRng.seedFromU64(0xA106uL)
        for (originalLen in 0 until 64) {
            val original = ByteArray(originalLen)
            rng.fillBytes(original)
            for (mode in allPadModes()) {
                val engine = wrapper.standardWithPadMode(mode != DecodePaddingMode.RequireNone, mode)
                val encoded = engine.encode(original).bytes()
                for (decodeBufLen in 0 until originalLen) {
                    val decodeBuf = ByteArray(decodeBufLen)
                    assertEquals(DecodeSliceError.OutputSliceTooSmall, engine.decodeSlice(encoded, decodeBuf).exceptionOrNull())
                    assertEquals(DecodeSliceError.OutputSliceTooSmall, engine.internalDecode(encoded, decodeBuf).exceptionOrNull())
                }
                val decodeBuf = ByteArray(originalLen)
                assertEquals(originalLen, engine.decodeSlice(encoded, decodeBuf).getOrThrow())
                assertContentEquals(original, decodeBuf)
            }
        }
    }

    private fun runNoPaddingTrailingByteModeChecks(wrapper: EngineWrapper) {
        for (mode in allPadModes()) {
            doInvalidTrailingByte(wrapper.standardWithPadMode(true, mode))
            doInvalidTrailingPaddingAsInvalidByteAtFirstPadding(wrapper.standardWithPadMode(true, mode))
        }
    }

    private fun runTooMuchPaddingMalleabilityCheck(wrapper: EngineWrapper) {
        assertDecodeError(DecodeError.InvalidByte(6, PAD_BYTE), wrapper.standard().decode("SGVsbA====".bytes()))
    }

    private fun doInvalidTrailingByte(engine: EngineSubject) {
        for (lastByte in listOf('*'.code.toByte(), '\n'.code.toByte())) {
            for (numPrefixQuads in 0..255) {
                val input = prefixedBytes("ABCD", numPrefixQuads, "Cg==").toMutableList()
                input.add(lastByte)
                assertDecodeError(DecodeError.InvalidByte(numPrefixQuads * 4 + 4, lastByte), engine.decode(input.toByteArray()))
            }
        }
    }

    private fun doInvalidTrailingPaddingAsInvalidByteAtFirstPadding(engine: EngineSubject) {
        for (numPrefixQuads in 0..255) {
            for ((suffix, padOffset) in listOf("AA===" to 2, "AAA==" to 3, "AAAA=" to 4)) {
                assertDecodeError(
                    DecodeError.InvalidByte(numPrefixQuads * 4 + padOffset, PAD_BYTE),
                    engine.decode(prefixedBytes("ABCD", numPrefixQuads, suffix)),
                )
            }
        }
    }

    private fun assertAllSuffixesOk(
        engine: EngineSubject,
        suffixes: List<String>,
    ) {
        for (numPrefixQuads in 0..255) {
            for (suffix in suffixes) {
                assertTrue(engine.decode(prefixedBytes("AAAA", numPrefixQuads, suffix)).isSuccess)
            }
        }
    }

    private fun assertTolerantDecode(
        engine: EngineSubject,
        prefix: String,
        expected: ByteArray,
        data: String,
    ) {
        val decoded = engine.decode((prefix + data).bytes()).getOrThrow()
        assertContentEquals(expected, decoded.copyOfRange(prefix.length / 4 * 3, decoded.size))
    }

    private fun assertEncodeSanity(
        encoded: String,
        padded: Boolean,
        inputLen: Int,
    ) {
        val inputRem = inputLen % 3
        val expectedPaddingLen = if (inputRem > 0 && padded) 3 - inputRem else 0
        assertEquals(encodedLen(inputLen, padded), encoded.length)
        assertEquals(expectedPaddingLen, encoded.count { it == '=' })
        assertEquals(encoded, encoded.bytes().decodeToString())
    }

    private fun assertDecodeError(
        expected: DecodeError,
        result: DecodeBytesResult,
    ) {
        assertEquals(expected, result.exceptionOrNull())
    }

    private fun assertDecodeError(
        expected: DecodeError,
        result: DecodeCountResult,
    ) {
        assertEquals(expected, result.exceptionOrNull())
    }

    private fun assertSliceDecodeError(
        expected: DecodeError,
        result: DecodeMetadataResult,
    ) {
        assertEquals(DecodeSliceError.DecodeErrorVariant(expected), result.exceptionOrNull())
    }

    private fun String.bytes(): ByteArray = encodeToByteArray()

    private fun prefixedString(
        quad: String,
        count: Int,
        suffix: String,
    ): String =
        prefixedBytes(quad, count, suffix).decodeToString()

    private fun prefixedBytes(
        quad: String,
        count: Int,
        suffix: String,
    ): ByteArray {
        val quadBytes = quad.encodeToByteArray()
        val suffixBytes = suffix.encodeToByteArray()
        val output = ByteArray(quadBytes.size * count + suffixBytes.size)
        var offset = 0
        repeat(count) {
            quadBytes.copyInto(output, offset)
            offset += quadBytes.size
        }
        suffixBytes.copyInto(output, offset)
        return output
    }

    private fun standard(): EngineSubject = GeneralPurposeWrapper.standard()

    private fun standardUnpadded(): EngineSubject =
        GeneralPurposeWrapper.standardUnpadded()

    private fun standardWithPadMode(
        encodePad: Boolean,
        decodePaddingMode: DecodePaddingMode,
    ): EngineSubject =
        GeneralPurposeWrapper.standardWithPadMode(encodePad, decodePaddingMode)

    private fun standardAllowTrailingBits(): EngineSubject =
        GeneralPurposeWrapper.standardAllowTrailingBits()

    private fun randomEngine(
        rng: Rng,
        alphabet: Alphabet = randomAlphabet(rng),
    ): EngineSubject = GeneralPurposeSubject(GeneralPurpose(alphabet, randomConfig(rng)))

    private fun allEngines(): List<EngineWrapper> =
        listOf(
            GeneralPurposeWrapper,
            NaiveWrapper,
            DecoderReaderEngineWrapper,
        )

    private fun allEnginesExceptDecoderReader(): List<EngineWrapper> =
        listOf(
            GeneralPurposeWrapper,
            NaiveWrapper,
        )

    private fun forAllEngines(block: (EngineWrapper) -> Unit) {
        for (wrapper in allEngines()) {
            block(wrapper)
        }
    }

    private fun forAllEnginesExceptDecoderReader(block: (EngineWrapper) -> Unit) {
        for (wrapper in allEnginesExceptDecoderReader()) {
            block(wrapper)
        }
    }

    private fun allPadModes(): List<DecodePaddingMode> =
        listOf(
            DecodePaddingMode.Indifferent,
            DecodePaddingMode.RequireCanonical,
            DecodePaddingMode.RequireNone,
        )

    private fun padModesAllowingPadding(): List<DecodePaddingMode> =
        listOf(
            DecodePaddingMode.Indifferent,
            DecodePaddingMode.RequireCanonical,
        )

    private fun representativeSymbols(): ByteArray =
        byteArrayOf(
            'A'.code.toByte(),
            'B'.code.toByte(),
            'Z'.code.toByte(),
            'a'.code.toByte(),
            'z'.code.toByte(),
            '0'.code.toByte(),
            '9'.code.toByte(),
            '+'.code.toByte(),
            '/'.code.toByte(),
        )
}

private interface EngineWrapper {
    fun standard(): EngineSubject

    fun standardUnpadded(): EngineSubject

    fun standardWithPadMode(
        encodePad: Boolean,
        decodePaddingMode: DecodePaddingMode,
    ): EngineSubject

    fun standardAllowTrailingBits(): EngineSubject

    fun random(rng: Rng): EngineSubject =
        randomAlphabet(rng).let { alphabet -> randomAlphabet(rng, alphabet) }

    fun randomAlphabet(
        rng: Rng,
        alphabet: Alphabet,
    ): EngineSubject
}

private object GeneralPurposeWrapper : EngineWrapper {
    override fun standard(): EngineSubject =
        GeneralPurposeSubject(STANDARD_ENGINE)

    override fun standardUnpadded(): EngineSubject =
        GeneralPurposeSubject(
            GeneralPurpose(
                STANDARD,
                GeneralPurposeConfig()
                    .withEncodePadding(false)
                    .withDecodePaddingMode(DecodePaddingMode.RequireNone),
            ),
        )

    override fun standardWithPadMode(
        encodePad: Boolean,
        decodePaddingMode: DecodePaddingMode,
    ): EngineSubject =
        GeneralPurposeSubject(
            GeneralPurpose(
                STANDARD,
                GeneralPurposeConfig()
                    .withEncodePadding(encodePad)
                    .withDecodePaddingMode(decodePaddingMode),
            ),
        )

    override fun standardAllowTrailingBits(): EngineSubject =
        GeneralPurposeSubject(
            GeneralPurpose(
                STANDARD,
                GeneralPurposeConfig().withDecodeAllowTrailingBits(true),
            ),
        )

    override fun randomAlphabet(
        rng: Rng,
        alphabet: Alphabet,
    ): EngineSubject =
        GeneralPurposeSubject(GeneralPurpose(alphabet, randomConfig(rng)))
}

private object NaiveWrapper : EngineWrapper {
    override fun standard(): EngineSubject =
        NaiveSubject(
            Naive(
                STANDARD,
                NaiveConfig(
                    shouldEncodePadding = true,
                    decodeAllowTrailingBits = false,
                    decodePaddingMode = DecodePaddingMode.RequireCanonical,
                ),
            ),
        )

    override fun standardUnpadded(): EngineSubject =
        NaiveSubject(
            Naive(
                STANDARD,
                NaiveConfig(
                    shouldEncodePadding = false,
                    decodeAllowTrailingBits = false,
                    decodePaddingMode = DecodePaddingMode.RequireNone,
                ),
            ),
        )

    override fun standardWithPadMode(
        encodePad: Boolean,
        decodePaddingMode: DecodePaddingMode,
    ): EngineSubject =
        NaiveSubject(
            Naive(
                STANDARD,
                NaiveConfig(
                    shouldEncodePadding = encodePad,
                    decodeAllowTrailingBits = false,
                    decodePaddingMode = decodePaddingMode,
                ),
            ),
        )

    override fun standardAllowTrailingBits(): EngineSubject =
        NaiveSubject(
            Naive(
                STANDARD,
                NaiveConfig(
                    shouldEncodePadding = true,
                    decodeAllowTrailingBits = true,
                    decodePaddingMode = DecodePaddingMode.RequireCanonical,
                ),
            ),
        )

    override fun randomAlphabet(
        rng: Rng,
        alphabet: Alphabet,
    ): EngineSubject {
        val mode =
            when (rng.randomRange(0..2)) {
                0 -> DecodePaddingMode.Indifferent
                1 -> DecodePaddingMode.RequireCanonical
                else -> DecodePaddingMode.RequireNone
            }
        return NaiveSubject(
            Naive(
                alphabet,
                NaiveConfig(
                    shouldEncodePadding =
                        when (mode) {
                            DecodePaddingMode.Indifferent -> rng.randomBool()
                            DecodePaddingMode.RequireCanonical -> true
                            DecodePaddingMode.RequireNone -> false
                        },
                    decodeAllowTrailingBits = rng.randomBool(),
                    decodePaddingMode = mode,
                ),
            ),
        )
    }
}

private object DecoderReaderEngineWrapper : EngineWrapper {
    override fun standard(): EngineSubject =
        DecoderReaderSubject(GeneralPurposeWrapper.standard())

    override fun standardUnpadded(): EngineSubject =
        DecoderReaderSubject(GeneralPurposeWrapper.standardUnpadded())

    override fun standardWithPadMode(
        encodePad: Boolean,
        decodePaddingMode: DecodePaddingMode,
    ): EngineSubject =
        DecoderReaderSubject(GeneralPurposeWrapper.standardWithPadMode(encodePad, decodePaddingMode))

    override fun standardAllowTrailingBits(): EngineSubject =
        DecoderReaderSubject(GeneralPurposeWrapper.standardAllowTrailingBits())

    override fun randomAlphabet(
        rng: Rng,
        alphabet: Alphabet,
    ): EngineSubject =
        DecoderReaderSubject(GeneralPurposeWrapper.randomAlphabet(rng, alphabet))
}

private interface EngineSubject {
    fun internalEncode(
        input: ByteArray,
        output: ByteArray,
    ): Int

    fun decodedLenEstimate(inputLen: Int): Int

    fun internalDecode(
        input: ByteArray,
        output: ByteArray,
    ): DecodeMetadataResult

    fun config(): Config

    fun encode(input: ByteArray): String {
        val encodedSize = encodedLen(input.size, config().encodePadding()) ?: error("unexpected overflow")
        val output = ByteArray(encodedSize)
        val bytesWritten = internalEncode(input, output)
        if (config().encodePadding()) {
            addPadding(bytesWritten, output, bytesWritten)
        }
        return output.decodeToString()
    }

    fun encodeSlice(
        input: ByteArray,
        output: ByteArray,
    ): EncodeSliceResult {
        val encodedSize = encodedLen(input.size, config().encodePadding()) ?: error("unexpected overflow")
        if (output.size < encodedSize) {
            return EncodeSliceResult.failure(EncodeSliceError.OutputSliceTooSmall)
        }
        val bytesWritten = internalEncode(input, output)
        if (config().encodePadding()) {
            addPadding(bytesWritten, output, bytesWritten)
        }
        return EncodeSliceResult.ok(encodedSize)
    }

    fun encodeString(
        input: ByteArray,
        output: StringBuilder,
    ) {
        output.append(encode(input))
    }

    fun decode(input: ByteArray): DecodeBytesResult {
        val output = ByteArray(decodedLenEstimate(input.size))
        val outcome = internalDecode(input, output)
        val metadata = outcome.value
        if (metadata != null) {
            return DecodeBytesResult.ok(output.copyOf(metadata.decodedLen))
        }
        return when (val err = checkNotNull(outcome.error)) {
            is DecodeSliceError.DecodeErrorVariant -> DecodeBytesResult.failure(err.error)
            DecodeSliceError.OutputSliceTooSmall -> throw IllegalStateException("Output slice too small")
        }
    }

    fun decodeSlice(
        input: ByteArray,
        output: ByteArray,
    ): DecodeSliceResult {
        val outcome = internalDecode(input, output)
        val metadata = outcome.value
        return if (metadata != null) {
            DecodeSliceResult.ok(metadata.decodedLen)
        } else {
            DecodeSliceResult.failure(checkNotNull(outcome.error))
        }
    }

    fun decodeSliceUnchecked(
        input: ByteArray,
        output: ByteArray,
    ): DecodeCountResult {
        val outcome = internalDecode(input, output)
        val metadata = outcome.value
        if (metadata != null) {
            return DecodeCountResult.ok(metadata.decodedLen)
        }
        return when (val err = checkNotNull(outcome.error)) {
            is DecodeSliceError.DecodeErrorVariant -> DecodeCountResult.failure(err.error)
            DecodeSliceError.OutputSliceTooSmall -> throw IllegalStateException("Output slice is too small")
        }
    }

    fun decodeVec(
        input: ByteArray,
        output: ByteVec,
    ): DecodeVecResult {
        val outcome = decode(input)
        val decoded = outcome.value
        return if (decoded != null) {
            output.addAll(decoded)
            DecodeVecResult.ok()
        } else {
            DecodeVecResult.failure(checkNotNull(outcome.error))
        }
    }
}

private class GeneralPurposeSubject(
    private val engine: GeneralPurpose,
) : EngineSubject {
    override fun internalEncode(
        input: ByteArray,
        output: ByteArray,
    ): Int = engine.internalEncode(input, output)

    override fun decodedLenEstimate(inputLen: Int): Int =
        engine.internalDecodedLenEstimate(inputLen).decodedLenEstimate()

    override fun internalDecode(
        input: ByteArray,
        output: ByteArray,
    ): DecodeMetadataResult =
        engine.internalDecode(input, output, engine.internalDecodedLenEstimate(input.size))

    override fun config(): Config = engine.config()
}

private class NaiveSubject(
    private val engine: Naive,
) : EngineSubject {
    override fun internalEncode(
        input: ByteArray,
        output: ByteArray,
    ): Int = engine.internalEncode(input, output)

    override fun decodedLenEstimate(inputLen: Int): Int =
        engine.internalDecodedLenEstimate(inputLen).decodedLenEstimate()

    override fun internalDecode(
        input: ByteArray,
        output: ByteArray,
    ): DecodeMetadataResult =
        engine.internalDecode(input, output, engine.internalDecodedLenEstimate(input.size))

    override fun config(): Config = engine.config()
}

private class DecoderReaderSubject(
    private val engine: EngineSubject,
) : EngineSubject {
    override fun internalEncode(
        input: ByteArray,
        output: ByteArray,
    ): Int = engine.internalEncode(input, output)

    override fun decodedLenEstimate(inputLen: Int): Int =
        engine.decodedLenEstimate(inputLen)

    override fun internalDecode(
        input: ByteArray,
        output: ByteArray,
    ): DecodeMetadataResult {
        val reader = DecoderReader(ByteArrayReader(input), engine.asEngine())
        val buffer = mutableListOf<Byte>()
        val first = ByteArray(input.size)
        val firstRead =
            reader
                .read(first)
                .getOrElse { err ->
                    val de = err.decodeErrorOrNull()
                    if (de != null) {
                        return DecodeMetadataResult.failure(DecodeSliceError.fromDecodeError(de))
                    }
                    throw IllegalStateException(err.toString())
                }
        for (index in 0 until firstRead) {
            buffer.add(first[index])
        }
        reader
            .readToEnd(buffer)
            .getOrElse { err ->
                val de = err.decodeErrorOrNull()
                if (de != null) {
                    return DecodeMetadataResult.failure(DecodeSliceError.fromDecodeError(de))
                }
                throw IllegalStateException(err.toString())
            }

        if (output.size < buffer.size) {
            return DecodeMetadataResult.failure(DecodeSliceError.OutputSliceTooSmall)
        }
        for (index in buffer.indices) {
            output[index] = buffer[index]
        }
        val paddingOffset = input.indexOf(PAD_BYTE).takeIf { it >= 0 }
        return DecodeMetadataResult.ok(DecodeMetadata.new(buffer.size, paddingOffset))
    }

    override fun config(): Config = engine.config()
}

private fun EngineSubject.asEngine(): Engine<Config, DecodeEstimate> =
    object : Engine<Config, DecodeEstimate> {
        override fun internalEncode(
            input: ByteArray,
            output: ByteArray,
        ): Int = this@asEngine.internalEncode(input, output)

        override fun internalDecodedLenEstimate(inputLen: Int): DecodeEstimate =
            object : DecodeEstimate {
                override fun decodedLenEstimate(): Int =
                    this@asEngine.decodedLenEstimate(inputLen)
            }

        override fun internalDecode(
            input: ByteArray,
            output: ByteArray,
            decodeEstimate: DecodeEstimate,
        ): DecodeMetadataResult =
            this@asEngine.internalDecode(input, output)

        override fun config(): Config =
            this@asEngine.config()
    }
