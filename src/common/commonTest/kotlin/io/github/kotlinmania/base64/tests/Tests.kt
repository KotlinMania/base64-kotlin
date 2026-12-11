// port-lint: tests tests.rs
package io.github.kotlinmania.base64.tests

import io.github.kotlinmania.base64.alphabet.Alphabet
import io.github.kotlinmania.base64.alphabet.BCRYPT
import io.github.kotlinmania.base64.alphabet.BIN_HEX
import io.github.kotlinmania.base64.alphabet.CRYPT
import io.github.kotlinmania.base64.alphabet.IMAP_MUTF7
import io.github.kotlinmania.base64.alphabet.STANDARD
import io.github.kotlinmania.base64.alphabet.URL_SAFE
import io.github.kotlinmania.base64.encode.encodedLen
import io.github.kotlinmania.base64.engine.DecodePaddingMode
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.rand.Distributions
import io.github.kotlinmania.rand.SeedableRng
import io.github.kotlinmania.rand.distr.distribution.Distribution
import io.github.kotlinmania.rand.distr.uniform.Uniform
import io.github.kotlinmania.rand.rng.Rng
import io.github.kotlinmania.rand.rng.gen
import io.github.kotlinmania.rand.rng.genRange
import io.github.kotlinmania.rand.rngs.SmallRng
import io.github.kotlinmania.rand.seq.slice.SliceRandom
import io.github.kotlinmania.rustlang.alloc.alloc.Global
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.alloc.vec.new
import io.github.kotlinmania.rustlang.core.char.rustChars
import io.github.kotlinmania.rustlang.core.mem.PrimitiveLayouts
import io.github.kotlinmania.rustlang.core.str.fromUtf8

public fun assertEncodeSanity(encoded: String, padded: Boolean, inputLen: Int) {
    val inputRem = inputLen % 3
    val expectedPaddingLen =
        if (inputRem > 0) {
            if (padded) {
                3 - inputRem
            } else {
                0
            }
        } else {
            0
        }
    val expectedEncodedLen = encodedLen(inputLen, padded)!!
    check(expectedEncodedLen == encoded.length)
    val paddingLen = encoded.rustChars().filter({ c -> c == '=' }).count()
    check(expectedPaddingLen == paddingLen)
    fromUtf8(encoded.encodeToByteArray().map { it.toUByte() }).expect("Base64 should be valid utf8")
}

internal fun roundtripRandomConfig(inputLenRange: Uniform<Int>, iterations: UInt) {
    val inputBuf: Vec<UByte, Global> = Vec.new<UByte>(PrimitiveLayouts.U8)
    val encodedBuf = RustAllocString.new()
    val rng = SmallRng.fromEntropy()
    for (unused in 0u until iterations) {
        inputBuf.clear()
        encodedBuf.clear()
        val inputLen = inputLenRange.sample(rng)
        val engine = randomEngine(rng)
        for (unused1 in 0 until inputLen) {
            inputBuf.push(rng.gen())
        }
        engine.encodeString(inputBuf, encodedBuf)
        assertEncodeSanity(encodedBuf.asStr(), engine.config().encodePadding(), inputLen)
        check(inputBuf == engine.decode(encodedBuf).unwrap())
    }
}

public fun <R : Rng> randomConfig(rng: R): GeneralPurposeConfig {
    val mode = rng.gen()
    return GeneralPurposeConfig.new().withEncodePadding(when (mode) {
        DecodePaddingMode.Indifferent -> rng.gen()
        DecodePaddingMode.RequireCanonical -> true
        DecodePaddingMode.RequireNone -> false
    })
        .withDecodePaddingMode(mode)
        .withDecodeAllowTrailingBits(rng.gen())
}

public fun <R : Rng> Standard.sample(rng: R): DecodePaddingMode =
    when (rng.genRange(0..2)) {
        0 -> DecodePaddingMode.Indifferent
        1 -> DecodePaddingMode.RequireCanonical
        else -> DecodePaddingMode.RequireNone
    }

public fun <R : Rng> randomAlphabet(rng: R): Alphabet = ALPHABETS.choose(rng).unwrap()

public fun <R : Rng> randomEngine(rng: R): GeneralPurpose {
    val alphabet = randomAlphabet(rng)
    val config = randomConfig(rng)
    return GeneralPurpose.new(alphabet, config)
}

public val ALPHABETS: List<Alphabet> = listOf(URL_SAFE, STANDARD, CRYPT, BCRYPT, IMAP_MUTF7, BIN_HEX)

public class TestsTests {
    @kotlin.test.Test
    public fun roundtripRandomConfigShort() {
        // exercise the slower encode/decode routines that operate on shorter buffers more vigorously
        roundtripRandomConfig(Uniform.new(0, 50), 10000u)
    }

    @kotlin.test.Test
    public fun roundtripRandomConfigLong() {
        roundtripRandomConfig(Uniform.new(0, 1000), 10000u)
    }
}
