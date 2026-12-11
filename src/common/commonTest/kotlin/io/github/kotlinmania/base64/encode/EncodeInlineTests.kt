// port-lint: tests encode.rs
package io.github.kotlinmania.base64.encode

import io.github.kotlinmania.base64.alphabet.IMAP_MUTF7
import io.github.kotlinmania.base64.alphabet.URL_SAFE
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.NO_PAD
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.base64.tests.assertEncodeSanity
import io.github.kotlinmania.base64.tests.randomConfig
import io.github.kotlinmania.base64.tests.randomEngine
import io.github.kotlinmania.rand.SeedableRng
import io.github.kotlinmania.rand.distr.distribution.Distribution
import io.github.kotlinmania.rand.distr.uniform.Uniform
import io.github.kotlinmania.rand.rng.Rng
import io.github.kotlinmania.rand.rngs.SmallRng
import io.github.kotlinmania.rustlang.alloc.alloc.Global
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.alloc.vec.new
import io.github.kotlinmania.rustlang.core.clone.clone
import io.github.kotlinmania.rustlang.core.mem.PrimitiveLayouts
import io.github.kotlinmania.rustlang.core.mem.get
import io.github.kotlinmania.rustlang.core.slice.len
import io.github.kotlinmania.rustlang.core.str.fromUtf8
import io.github.kotlinmania.rustlang.core.str.len

public val URL_SAFE_NO_PAD_ENGINE: GeneralPurpose = GeneralPurpose.new(URL_SAFE, NO_PAD)

internal fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> assertEncodedLength(inputLen: Int, encLen: Int, engine: E, padded: Boolean) {
    check(encLen == encodedLen(inputLen, padded)!!)
    val bytes: Vec<UByte, Global> = Vec.new<UByte>(PrimitiveLayouts.U8)
    val rng = SmallRng.fromEntropy()
    for (unused in 0 until inputLen) {
        bytes.push(rng.gen())
    }
    val encoded = engine.encode(bytes)
    assertEncodeSanity(encoded, padded, inputLen)
    check(encLen == encoded.len())
}

public class EncodeInlineTests {
    @kotlin.test.Test
    public fun encodedSizeCorrectStandard() {
        assertEncodedLength(0, 0, STANDARD, true)
        assertEncodedLength(1, 4, STANDARD, true)
        assertEncodedLength(2, 4, STANDARD, true)
        assertEncodedLength(3, 4, STANDARD, true)
        assertEncodedLength(4, 8, STANDARD, true)
        assertEncodedLength(5, 8, STANDARD, true)
        assertEncodedLength(6, 8, STANDARD, true)
        assertEncodedLength(7, 12, STANDARD, true)
        assertEncodedLength(8, 12, STANDARD, true)
        assertEncodedLength(9, 12, STANDARD, true)
        assertEncodedLength(54, 72, STANDARD, true)
        assertEncodedLength(55, 76, STANDARD, true)
        assertEncodedLength(56, 76, STANDARD, true)
        assertEncodedLength(57, 76, STANDARD, true)
        assertEncodedLength(58, 80, STANDARD, true)
    }

    @kotlin.test.Test
    public fun encodedSizeCorrectNoPad() {
        assertEncodedLength(0, 0, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(1, 2, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(2, 3, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(3, 4, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(4, 6, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(5, 7, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(6, 8, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(7, 10, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(8, 11, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(9, 12, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(54, 72, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(55, 74, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(56, 75, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(57, 76, URL_SAFE_NO_PAD_ENGINE, false)
        assertEncodedLength(58, 78, URL_SAFE_NO_PAD_ENGINE, false)
    }

    @kotlin.test.Test
    public fun encodedSizeOverflow() {
        check(null == encodedLen(Int.MAX_VALUE, true))
    }

    @kotlin.test.Test
    public fun encodeEngineStringIntoNonemptyBufferDoesntClobberPrefix() {
        val origData = Vec.new()
        val prefix = RustAllocString.new()
        val encodedDataNoPrefix = RustAllocString.new()
        val encodedDataWithPrefix = RustAllocString.new()
        val decoded = Vec.new()
        val prefixLenRange = Uniform.new(0, 1000)
        val inputLenRange = Uniform.new(0, 1000)
        val rng = SmallRng.fromEntropy()
        for (unused in 0 until 10000) {
            origData.clear()
            prefix.clear()
            encodedDataNoPrefix.clear()
            encodedDataWithPrefix.clear()
            decoded.clear()
            val inputLen = inputLenRange.sample(rng)
            for (unused1 in 0 until inputLen) {
                origData.push(rng.gen())
            }
            val prefixLen = prefixLenRange.sample(rng)
            for (unused2 in 0 until prefixLen) {
                // getting convenient random single-byte printable chars that aren't base64 is
                // annoying
                prefix.push('#')
            }
            encodedDataWithPrefix.pushStr(prefix.asStr())
            val engine = randomEngine(rng)
            engine.encodeString(origData, encodedDataNoPrefix)
            engine.encodeString(origData, encodedDataWithPrefix)
            check(encodedDataNoPrefix.len() + prefixLen == encodedDataWithPrefix.len())
            assertEncodeSanity(encodedDataNoPrefix, engine.config().encodePadding(), inputLen)
            assertEncodeSanity(encodedDataWithPrefix[prefixLen until encodedDataWithPrefix.size], engine.config().encodePadding(), inputLen)
            // append plain encode onto prefix
            prefix.pushStr(encodedDataNoPrefix.asStr())
            check(prefix == encodedDataWithPrefix)
            engine.decodeVec(encodedDataNoPrefix, decoded).unwrap()
            check(origData == decoded)
        }
    }

    @kotlin.test.Test
    public fun encodeEngineSliceIntoNonemptyBufferDoesntClobberSuffix() {
        val origData = Vec.new()
        val encodedData = Vec.new()
        val encodedDataOriginalState = Vec.new()
        val decoded = Vec.new()
        val inputLenRange = Uniform.new(0, 1000)
        val rng = SmallRng.fromEntropy()
        for (unused in 0 until 10000) {
            origData.clear()
            encodedData.clear()
            encodedDataOriginalState.clear()
            decoded.clear()
            val inputLen = inputLenRange.sample(rng)
            for (unused1 in 0 until inputLen) {
                origData.push(rng.gen())
            }
            // plenty of existing garbage in the encoded buffer
            for (unused2 in 0 until 10 * inputLen) {
                encodedData.push(rng.gen())
            }
            encodedDataOriginalState.extendFromSlice(encodedData.asSlice())
            val engine = randomEngine(rng)
            val encodedSize = encodedLen(inputLen, engine.config().encodePadding())!!
            check(encodedSize == engine.encodeSlice(origData, encodedData.asMutSlice()).unwrap())
            assertEncodeSanity(fromUtf8(((encodedData).asSlice().subList(0, encodedSize))).unwrap(), engine.config().encodePadding(), inputLen)
            check(((encodedData).asSlice().subList(encodedSize, (encodedData).len())) == ((encodedDataOriginalState).asSlice().subList(encodedSize, (encodedDataOriginalState).len())))
            engine.decodeVec(((encodedData).asSlice().subList(0, encodedSize)), decoded).unwrap()
            check(origData == decoded)
        }
    }

    @kotlin.test.Test
    public fun encodeToSliceRandomValidUtf8() {
        val input = Vec.new()
        val output = Vec.new()
        val inputLenRange = Uniform.new(0, 1000)
        val rng = SmallRng.fromEntropy()
        for (unused in 0 until 10000) {
            input.clear()
            output.clear()
            val inputLen = inputLenRange.sample(rng)
            for (unused1 in 0 until inputLen) {
                input.push(rng.gen())
            }
            val config = randomConfig(rng)
            val engine = randomEngine(rng)
            // fill up the output buffer with garbage
            val encodedSize = encodedLen(inputLen, config.encodePadding())!!
            for (unused2 in 0 until encodedSize) {
                output.push(rng.gen())
            }
            val origOutputBuf = output.clone()
            val bytesWritten = engine.internalEncode(input.asSlice(), output.asMutSlice())
            // make sure the part beyond bytesWritten is the same garbage it was before
            check(((origOutputBuf).asSlice().subList(bytesWritten, (origOutputBuf).len())) == ((output).asSlice().subList(bytesWritten, (output).len())))
            // make sure the encoded bytes are UTF-8
            fromUtf8(((output).asSlice().subList(0, bytesWritten))).unwrap()
        }
    }

    @kotlin.test.Test
    public fun encodeWithPaddingRandomValidUtf8() {
        val input = Vec.new<UByte>(PrimitiveLayouts.U8)
        val output = Vec.new()
        val inputLenRange = Uniform.new(0, 1000)
        val rng = SmallRng.fromEntropy()
        for (unused in 0 until 10000) {
            input.clear()
            output.clear()
            val inputLen = inputLenRange.sample(rng)
            for (unused1 in 0 until inputLen) {
                input.push(rng.gen())
            }
            val engine = randomEngine(rng)
            // fill up the output buffer with garbage
            val encodedSize = encodedLen(inputLen, engine.config().encodePadding())!!
            for (unused2 in 0 until encodedSize + 1000) {
                output.push(rng.gen())
            }
            val origOutputBuf = output.clone()
            run { val subSlice1 = output.asSlice().subList(0, encodedSize).toMutableList(); try { encodeWithPadding(input.asSlice(), subSlice1, engine, encodedSize) } finally { for (subIdx1 in subSlice1.indices) output.set(subIdx1, subSlice1[subIdx1]) } }
            // make sure the part beyond b64 is the same garbage it was before
            check(((origOutputBuf).asSlice().subList(encodedSize, (origOutputBuf).len())) == ((output).asSlice().subList(encodedSize, (output).len())))
            // make sure the encoded bytes are UTF-8
            fromUtf8(((output).asSlice().subList(0, encodedSize))).unwrap()
        }
    }

    @kotlin.test.Test
    public fun addPaddingRandomValidUtf8() {
        val output = Vec.new<UByte>(PrimitiveLayouts.U8)
        val rng = SmallRng.fromEntropy()
        // cover our bases for length % 4
        for (unpaddedOutputLen in 0 until 20) {
            output.clear()
            // fill output with random
            for (unused in 0 until 100) {
                output.push(rng.gen())
            }
            val origOutputBuf = output.clone()
            val bytesWritten = addPadding(unpaddedOutputLen, output.asMutSlice())
            // make sure the part beyond bytesWritten is the same garbage it was before
            check(((origOutputBuf).asSlice().subList(bytesWritten, (origOutputBuf).len())) == ((output).asSlice().subList(bytesWritten, (output).len())))
            // make sure the encoded bytes are UTF-8
            fromUtf8(((output).asSlice().subList(0, bytesWritten))).unwrap()
        }
    }

    @kotlin.test.Test
    public fun encodeImap() {
        check(GeneralPurpose.new(IMAP_MUTF7, NO_PAD).encode("ûÿ".encodeToByteArray()) == GeneralPurpose.new(io.github.kotlinmania.base64.alphabet.STANDARD, NO_PAD).encode("ûÿ".encodeToByteArray()).replace('/', ","))
    }
}
