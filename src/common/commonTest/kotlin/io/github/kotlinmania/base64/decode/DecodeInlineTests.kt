// port-lint: tests decode.rs
package io.github.kotlinmania.base64.decode

import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.NO_PAD
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.base64.tests.assertEncodeSanity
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
import io.github.kotlinmania.rustlang.core.slice.copyFromSlice
import io.github.kotlinmania.rustlang.core.slice.len
import io.github.kotlinmania.rustlang.core.str.len

internal fun doDecodeSliceDoesntClobberExistingPrefixOrSuffix(callDecode: (GeneralPurpose, List<UByte>, MutableList<UByte>) -> Int) {
    val origData = Vec.new()
    val encodedData = RustAllocString.new()
    val decodeBuf = Vec.new()
    val decodeBufCopy: Vec<UByte, Global> = Vec.new<UByte>(PrimitiveLayouts.U8)
    val inputLenRange = Uniform.new(0, 1000)
    val rng = SmallRng.fromEntropy()
    for (unused in 0 until 10000) {
        origData.clear()
        encodedData.clear()
        decodeBuf.clear()
        decodeBufCopy.clear()
        val inputLen = inputLenRange.sample(rng)
        for (unused1 in 0 until inputLen) {
            origData.push(rng.gen())
        }
        val engine = randomEngine(rng)
        engine.encodeString(origData, encodedData)
        assertEncodeSanity(encodedData, engine.config().encodePadding(), inputLen)
        // fill the buffer with random garbage, long enough to have some room before and after
        for (unused2 in 0 until 5000) {
            decodeBuf.push(rng.gen())
        }
        // keep a copy for later comparison
        decodeBufCopy.extend(ArrayDeque(decodeBuf.asSlice()))
        val offset = 1000
        // decode into the non-empty buf
        val decodeBytesWritten = run { val subSlice2 = decodeBuf.asSlice().subList(offset, decodeBuf.len()).toMutableList(); try { callDecode(engine, encodedData.asBytes(), subSlice2) } finally { for (subIdx2 in subSlice2.indices) decodeBuf.set((offset) + subIdx2, subSlice2[subIdx2]) } }
        check(origData.len() == decodeBytesWritten)
        check(origData.asSlice() == ((decodeBuf).asSlice().subList(offset, (offset + decodeBytesWritten))))
        check(((decodeBufCopy).asSlice().subList(0, offset)) == ((decodeBuf).asSlice().subList(0, offset)))
        check(((decodeBufCopy).asSlice().subList(offset + decodeBytesWritten, (decodeBufCopy).len())) == ((decodeBuf).asSlice().subList(offset + decodeBytesWritten, (decodeBuf).len())))
    }
}

public class DecodeInlineTests {
    @kotlin.test.Test
    public fun decodeIntoNonemptyVecDoesntClobberExistingPrefix() {
        val origData = Vec.new()
        val encodedData = RustAllocString.new()
        val decodedWithPrefix = Vec.new()
        val decodedWithoutPrefix = Vec.new()
        val prefix = Vec.new()
        val prefixLenRange = Uniform.new(0, 1000)
        val inputLenRange = Uniform.new(0, 1000)
        val rng = SmallRng.fromEntropy()
        for (unused in 0 until 10000) {
            origData.clear()
            encodedData.clear()
            decodedWithPrefix.clear()
            decodedWithoutPrefix.clear()
            prefix.clear()
            val inputLen = inputLenRange.sample(rng)
            for (unused1 in 0 until inputLen) {
                origData.push(rng.gen())
            }
            val engine = randomEngine(rng)
            engine.encodeString(origData, encodedData)
            assertEncodeSanity(encodedData, engine.config().encodePadding(), inputLen)
            val prefixLen = prefixLenRange.sample(rng)
            // fill the buf with a prefix
            for (unused2 in 0 until prefixLen) {
                prefix.push(rng.gen())
            }
            decodedWithPrefix.resize(prefixLen, 0)
            decodedWithPrefix.copyFromSlice(prefix)
            // decode into the non-empty buf
            engine.decodeVec(encodedData, decodedWithPrefix).unwrap()
            // also decode into the empty buf
            engine.decodeVec(encodedData, decodedWithoutPrefix).unwrap()
            check(prefixLen + decodedWithoutPrefix.len() == decodedWithPrefix.len())
            check(origData == decodedWithoutPrefix)
            // append plain decode onto prefix
            prefix.append(decodedWithoutPrefix)
            check(prefix == decodedWithPrefix)
        }
    }

    @kotlin.test.Test
    public fun decodeSliceDoesntClobberExistingPrefixOrSuffix() {
        doDecodeSliceDoesntClobberExistingPrefixOrSuffix({ e: GeneralPurpose, input: List<UByte>, output: MutableList<UByte> ->
            e.decodeSlice(input, output).unwrap()
        })
    }

    @kotlin.test.Test
    public fun decodeSliceUncheckedDoesntClobberExistingPrefixOrSuffix() {
        doDecodeSliceDoesntClobberExistingPrefixOrSuffix({ e: GeneralPurpose, input: List<UByte>, output: MutableList<UByte> ->
            e.decodeSliceUnchecked(input, output).unwrap()
        })
    }

    @kotlin.test.Test
    public fun decodeEngineEstimationWorksForVariousLengths() {
        val engine = GeneralPurpose.new(io.github.kotlinmania.base64.alphabet.STANDARD, NO_PAD)
        for (numPrefixQuads in 0 until 100) {
            for (suffix in listOf("AA", "AAA", "AAAA")) {
                val prefix = "AAAA".repeat(numPrefixQuads)
                prefix.pushStr(suffix)
                // make sure no overflow (and thus a panic) occurs
                val res = engine.decode(prefix)
                check(res.isOk())
            }
        }
    }

    @kotlin.test.Test
    public fun decodeSliceOutputLengthErrors() {
        for (numQuads in 1 until 100) {
            val input = "AAAA".repeat(numQuads)
            val vec = Vec.fromElem(0, (numQuads - 1) * 3)
            check(DecodeSliceError.OutputSliceTooSmall == STANDARD.decodeSlice(input, vec).unwrapErr())
            vec.push(0)
            check(DecodeSliceError.OutputSliceTooSmall == STANDARD.decodeSlice(input, vec).unwrapErr())
            vec.push(0)
            check(DecodeSliceError.OutputSliceTooSmall == STANDARD.decodeSlice(input, vec).unwrapErr())
            vec.push(0)
            // now it works
            check(numQuads * 3 == STANDARD.decodeSlice(input, vec).unwrap())
        }
    }
}

public class DecodeCoverageGamingInlineTests {
    @kotlin.test.Test
    public fun decodeError() {
        RustAllocString.from("${DecodeError.InvalidPadding.clone()}")
        RustAllocString.from("${DecodeError.InvalidByte(0, 0u.toUByte())} ${DecodeError.InvalidLength(0)} ${DecodeError.InvalidLastSymbol(0, 0u.toUByte())} ${DecodeError.InvalidPadding}")
    }

    @kotlin.test.Test
    public fun decodeSliceError() {
        RustAllocString.from("${DecodeSliceError.OutputSliceTooSmall.clone()}")
        RustAllocString.from("${DecodeSliceError.OutputSliceTooSmall} ${DecodeSliceError.DecodeError(DecodeError.InvalidPadding)}")
        DecodeSliceError.OutputSliceTooSmall.source()
        DecodeSliceError.DecodeError(DecodeError.InvalidPadding).source()
    }

    @kotlin.test.Test
    public fun deprecatedFns() {
        decode("")
        decodeEngine("", STANDARD)
        decodeEngineVec("", Vec.new(), STANDARD)
        decodeEngineSlice("", mutableListOf(), STANDARD)
    }

    @kotlin.test.Test
    public fun decodedLenEst() {
        check(3 == decodedLenEstimate(4))
    }
}
