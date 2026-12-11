// port-lint: tests engine/tests.rs
@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.engine.tests

import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.alphabet.Alphabet
import io.github.kotlinmania.base64.alphabet.STANDARD
import io.github.kotlinmania.base64.decode.DecodeError
import io.github.kotlinmania.base64.decode.DecodeSliceError
import io.github.kotlinmania.base64.encode.addPadding
import io.github.kotlinmania.base64.encode.encodedLen
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.DecodeMetadata
import io.github.kotlinmania.base64.engine.DecodePaddingMode
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.base64.engine.generalpurpose.NO_PAD
import io.github.kotlinmania.base64.engine.generalpurpose.PAD
import io.github.kotlinmania.base64.engine.generalpurpose.decode.GeneralPurposeEstimate
import io.github.kotlinmania.base64.engine.naive.Naive
import io.github.kotlinmania.base64.engine.naive.NaiveConfig
import io.github.kotlinmania.base64.read.decoder.DecoderReader
import io.github.kotlinmania.base64.tests.assertEncodeSanity
import io.github.kotlinmania.base64.tests.randomAlphabet
import io.github.kotlinmania.base64.tests.randomConfig
import io.github.kotlinmania.rand.SeedableRng
import io.github.kotlinmania.rand.distr.distribution.Distribution
import io.github.kotlinmania.rand.distr.uniform.Uniform
import io.github.kotlinmania.rand.distributions
import io.github.kotlinmania.rand.rng.Rng
import io.github.kotlinmania.rand.rng.gen
import io.github.kotlinmania.rand.rngs.SmallRng
import io.github.kotlinmania.rstest.rstest
import io.github.kotlinmania.rstestreuse.apply
import io.github.kotlinmania.rstestreuse.template
import io.github.kotlinmania.rustlang.alloc.alloc.Global
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.alloc.vec.new
import io.github.kotlinmania.rustlang.alloc.vec.withCapacity
import io.github.kotlinmania.rustlang.core.U128
import io.github.kotlinmania.rustlang.core.clone.clone
import io.github.kotlinmania.rustlang.core.mem.NativeHandleTypeLayout
import io.github.kotlinmania.rustlang.core.mem.PrimitiveLayouts
import io.github.kotlinmania.rustlang.core.mem.ReprKind
import io.github.kotlinmania.rustlang.core.mem.StructLayout
import io.github.kotlinmania.rustlang.core.mem.StructTypeLayout
import io.github.kotlinmania.rustlang.core.mem.TransparentTypeLayout
import io.github.kotlinmania.rustlang.core.mem.TypeLayout
import io.github.kotlinmania.rustlang.core.mem.allocateNativeCell
import io.github.kotlinmania.rustlang.core.mem.get
import io.github.kotlinmania.rustlang.core.num.saturatingSub
import io.github.kotlinmania.rustlang.core.ptr.MutPtr
import io.github.kotlinmania.rustlang.core.ptr.mutptr.len
import io.github.kotlinmania.rustlang.core.ptr.mutptr.read
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.slice.len
import io.github.kotlinmania.rustlang.core.str.fromUtf8
import io.github.kotlinmania.rustlang.core.str.len

// the case.foo syntax includes the "foo" in the generated test method names
internal fun <Engine, E : EngineWrapper<Engine>> allEngines(engineWrapper: E) {}

/**
 * Some decode tests don't make sense for use with `DecoderReader` as they are difficult to
 * reason about or otherwise inapplicable given how DecoderReader slice up its input along
 * chunk boundaries.
 */
internal fun <Engine, E : EngineWrapper<Engine>> allEnginesExceptDecoderReader(engineWrapper: E) {}

internal fun <Engine, E : EngineWrapper<Engine>> rfcTestVectorsStdAlphabet(engineWrapper: E, standardEFn: () -> Engine, standardUnpaddedEFn: () -> Engine) {
    val data = Vec.from(listOf(Pair("", ""), Pair("f", "Zg=="), Pair("fo", "Zm8="), Pair("foo", "Zm9v"), Pair("foob", "Zm9vYg=="), Pair("fooba", "Zm9vYmE="), Pair("foobar", "Zm9vYmFy")), NativeHandleTypeLayout<Pair<String, String>>())
    val engine = standardEFn()
    val engineNoPadding = standardUnpaddedEFn()
    for ((orig, encoded) in data) {
        val encodedWithoutPadding = encoded.trimEnd('=')
        // unpadded
        run {
            val encodeBuf = UByteArray(8) { 0u.toUByte() }
            val decodeBuf = UByteArray(6) { 0u.toUByte() }
            val encodeLen = engineNoPadding.internalEncode(orig.encodeToByteArray().map { it.toUByte() }, encodeBuf.toMutableList())
            check(encodedWithoutPadding == fromUtf8(((encodeBuf).sliceArray(0 until encodeLen)).asList()).unwrap())
            val decodeLen = engineNoPadding.decodeSliceUnchecked(encodedWithoutPadding.encodeToByteArray().map { it.toUByte() }, decodeBuf.toMutableList()).unwrap()
            check(orig.length == decodeLen)
            check(orig == fromUtf8(((decodeBuf).sliceArray(0 until decodeLen)).asList()).unwrap())
            // if there was any padding originally, the no padding engine won't decode it
            if (encoded.encodeToByteArray().map { it.toUByte() }.contains(PAD_BYTE)) {
                check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidPadding)).rustEquals(engineNoPadding.decode(encoded)))
            }
        }
        // padded
        run {
            val encodeBuf1 = UByteArray(8) { 0u.toUByte() }
            val decodeBuf1 = UByteArray(6) { 0u.toUByte() }
            val encodeLen1 = engine.internalEncode(orig.encodeToByteArray().map { it.toUByte() }, encodeBuf1.toMutableList())
            check(encodedWithoutPadding == fromUtf8(((encodeBuf1).sliceArray(0 until encodeLen1)).asList()).unwrap())
            val padLen = run { val subSlice1 = encodeBuf1.sliceArray(encodeLen1 until encodeBuf1.size); try { addPadding(encodeLen1, subSlice1) } finally { subSlice1.copyInto(encodeBuf1, destinationOffset = encodeLen1) } }
            check(encoded.encodeToByteArray().map { it.toUByte() } == ((encodeBuf1).sliceArray(0 until encodeLen1 + padLen)))
            val decodeLen1 = engine.decodeSliceUnchecked(encoded.encodeToByteArray().map { it.toUByte() }, decodeBuf1.toMutableList()).unwrap()
            check(orig.length == decodeLen1)
            check(orig == fromUtf8(((decodeBuf1).sliceArray(0 until decodeLen1)).asList()).unwrap())
            // if there was (canonical) padding, and we remove it, the standard engine won't decode
            if (encoded.encodeToByteArray().map { it.toUByte() }.contains(PAD_BYTE)) {
                check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidPadding)).rustEquals(engine.decode(encodedWithoutPadding)))
            }
        }
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> roundtripRandom(engineWrapper: E, randomEFn: (R) -> Engine) {
    val rng = seededRng()
    val origData = Vec.new<UByte>(PrimitiveLayouts.U8)
    val encodeBuf = Vec.new<UByte>(PrimitiveLayouts.U8)
    val decodeBuf = Vec.new()
    val lenRange = Uniform.new(1, 1000)
    for (unused in 0 until 10000) {
        val engine = randomEFn(rng)
        origData.clear()
        encodeBuf.clear()
        decodeBuf.clear()
        val (origLen, _, encodedLen) = generateRandomEncodedData(engine, origData, encodeBuf, rng, lenRange)
        // exactly the right size
        decodeBuf.resize(origLen, 0)
        val decLen = engine.decodeSliceUnchecked(((encodeBuf).asSlice().subList(0, encodedLen)), decodeBuf.asSlice()).unwrap()
        check(origLen == decLen)
        check((origData).asSlice() == ((decodeBuf).asSlice().subList(0, decLen)))
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> encodeDoesntWriteExtraBytes(engineWrapper: E, randomEFn: (R) -> Engine) {
    val rng = seededRng()
    val origData = Vec.new<UByte>(PrimitiveLayouts.U8)
    val encodeBuf = Vec.new<UByte>(PrimitiveLayouts.U8)
    val encodeBufBackup = Vec.new()
    val inputLenRange = Uniform.new(0, 1000)
    for (unused in 0 until 10000) {
        val engine = randomEFn(rng)
        val padded = engine.config().encodePadding()
        origData.clear()
        encodeBuf.clear()
        encodeBufBackup.clear()
        val origLen = fillRand(origData, rng, inputLenRange)
        val prefixLen = 1024
        // plenty of prefix and suffix
        fillRandLen(encodeBuf, rng, prefixLen * 2 + origLen * 2)
        encodeBufBackup.extendFromSlice((encodeBuf).asSlice())
        val expectedEncodeLenNoPad = encodedLen(origLen, false)!!
        val encodedLenNoPad = run { val subSlice1 = encodeBuf.asSlice().subList(prefixLen, encodeBuf.len()).toMutableList(); try { engine.internalEncode((origData).asSlice(), subSlice1) } finally { for (subIdx1 in subSlice1.indices) encodeBuf.set((prefixLen) + subIdx1, subSlice1[subIdx1]) } }
        check(expectedEncodeLenNoPad == encodedLenNoPad)
        // no writes past what it claimed to write
        check(((encodeBufBackup).asSlice().subList(0, prefixLen)) == ((encodeBuf).asSlice().subList(0, prefixLen)))
        check(((encodeBufBackup).asSlice().subList((prefixLen + encodedLenNoPad), (encodeBufBackup).len())) == ((encodeBuf).asSlice().subList((prefixLen + encodedLenNoPad), (encodeBuf).len())))
        val encodedData = ((encodeBuf).asSlice().subList(prefixLen, (prefixLen + encodedLenNoPad)))
        assertEncodeSanity(fromUtf8(encodedData).unwrap(), false, origLen)
        // pad so we can decode it in case our random engine requires padding
        val padLen =
            if (padded) {
                run { val subSlice1 = encodeBuf.asSlice().subList(prefixLen + encodedLenNoPad, encodeBuf.len()).toMutableList(); try { addPadding(encodedLenNoPad, subSlice1) } finally { for (subIdx1 in subSlice1.indices) encodeBuf.set((prefixLen + encodedLenNoPad) + subIdx1, subSlice1[subIdx1]) } }
            } else {
                0
            }
        check(origData == engine.decode(((encodeBuf).asSlice().subList(prefixLen, (prefixLen + encodedLenNoPad + padLen)))).unwrap())
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> encodeEngineSliceFitsIntoPreciselySizedSlice(engineWrapper: E, randomEFn: (R) -> Engine) {
    val origData = Vec.new()
    val encodedData = Vec.new()
    val decoded = Vec.new()
    val inputLenRange = Uniform.new(0, 1000)
    val rng = SmallRng.fromEntropy()
    for (unused in 0 until 10000) {
        origData.clear()
        encodedData.clear()
        decoded.clear()
        val inputLen = inputLenRange.sample(rng)
        for (unused1 in 0 until inputLen) {
            origData.push(rng.gen())
        }
        val engine = randomEFn(rng)
        val encodedSize = encodedLen(inputLen, engine.config().encodePadding())!!
        encodedData.resize(encodedSize, 0)
        check(encodedSize == engine.encodeSlice(origData, encodedData.asMutSlice()).unwrap())
        assertEncodeSanity(fromUtf8(((encodedData).asSlice().subList(0, encodedSize))).unwrap(), engine.config().encodePadding(), inputLen)
        engine.decodeVec(((encodedData).asSlice().subList(0, encodedSize)), decoded).unwrap()
        check(origData == decoded)
    }
}

internal fun <Engine, E> decodeDoesntWriteExtraBytes(engineWrapper: E, randomEFn: (R) -> Engine) where E : EngineWrapper<Engine> {
    val rng = seededRng()
    val origData = Vec.new<UByte>(PrimitiveLayouts.U8)
    val encodeBuf = Vec.new()
    val decodeBuf = Vec.new<UByte>(PrimitiveLayouts.U8)
    val decodeBufBackup = Vec.new()
    val lenRange = Uniform.new(1, 1000)
    for (unused in 0 until 10000) {
        val engine = randomEFn(rng)
        origData.clear()
        encodeBuf.clear()
        decodeBuf.clear()
        decodeBufBackup.clear()
        val origLen = fillRand(origData, rng, lenRange)
        encodeBuf.resize(origLen * 2 + 100, 0)
        val encodedLen = engine.encodeSlice((origData).asSlice(), encodeBuf.asSlice()).unwrap()
        encodeBuf.truncate(encodedLen)
        // oversize decode buffer so we can easily tell if it writes anything more than
        // just the decoded data
        val prefixLen = 1024
        // plenty of prefix and suffix
        fillRandLen(decodeBuf, rng, prefixLen * 2 + origLen * 2)
        decodeBufBackup.extendFromSlice((decodeBuf).asSlice())
        val decLen = run { val subSlice1 = decodeBuf.asSlice().subList(prefixLen, decodeBuf.len()).toMutableList(); try { engine.decodeSliceUnchecked(encodeBuf, subSlice1) } finally { for (subIdx1 in subSlice1.indices) decodeBuf.set((prefixLen) + subIdx1, subSlice1[subIdx1]) } }.unwrap()
        check(origLen == decLen)
        check((origData).asSlice() == ((decodeBuf).asSlice().subList(prefixLen, prefixLen + decLen)))
        check(((decodeBufBackup).asSlice().subList(0, prefixLen)) == ((decodeBuf).asSlice().subList(0, prefixLen)))
        check(((decodeBufBackup).asSlice().subList(prefixLen + decLen, (decodeBufBackup).len())) == ((decodeBuf).asSlice().subList(prefixLen + decLen, (decodeBuf).len())))
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeDetectInvalidLastSymbol(engineWrapper: E, standardEFn: () -> Engine) {
    // 0xFF -> "/w==", so all letters > w, 0-9, and '+', '/' should get InvalidLastSymbol
    val engine = standardEFn()
    check((Result.Ok<Vec<UByte, Global>, DecodeError>(Vec.from(listOf(0x89u.toUByte(), 0x85u.toUByte()), PrimitiveLayouts.U8))).rustEquals(engine.decode("iYU=")))
    check((Result.Ok<Vec<UByte, Global>, DecodeError>(Vec.from(listOf(0xFFu.toUByte()), PrimitiveLayouts.U8))).rustEquals(engine.decode("/w==")))
    for ((suffix, offset) in Vec.from(listOf(Pair("/x==", 1), Pair("/z==", 1), Pair("/0==", 1), Pair("/9==", 1), Pair("/+==", 1), Pair("//==", 1), Pair("iYV=", 2), Pair("iYW=", 2), Pair("iYX=", 2)), NativeHandleTypeLayout<Pair<String, Int>>())) {
        for (prefixQuads in 0 until 256) {
            val encoded = "AAAA".repeat(prefixQuads)
            encoded.pushStr(suffix)
            check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidLastSymbol(encoded.len() - 4 + offset, suffix.encodeToByteArray().map { it.toUByte() }[offset]))).rustEquals(engine.decode(encoded.asStr())))
        }
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeDetect1ValidSymbolInLastQuadInvalidLength(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    for (len in (0 until 256).map({ len -> len * 4 + 1 })) {
        for (mode in allPadModes()) {
            val input = Vec.fromElem(65u.toUByte(), (len).toInt(), PrimitiveLayouts.U8)
            val engine = standardWithPadModeEFn(true, mode)
            check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidLength(len))).rustEquals(engine.decode(input)))
            // if we add padding, then the first pad byte in the quad is invalid because it should
            // be the second symbol
            for (unused in 0 until 3) {
                input.push(PAD_BYTE)
                check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidByte(len, PAD_BYTE))).rustEquals(engine.decode(input)))
            }
        }
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeDetect1InvalidByteInLastQuadInvalidByte(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    for (prefixLen in (0 until 256).map({ len -> len * 4 })) {
        for (mode in allPadModes()) {
            val input = Vec.fromElem(65u.toUByte(), (prefixLen).toInt(), PrimitiveLayouts.U8)
            input.push(42u.toUByte())
            val engine = standardWithPadModeEFn(true, mode)
            check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidByte(prefixLen, 42u.toUByte()))).rustEquals(engine.decode(input)))
            // adding padding doesn't matter
            for (unused in 0 until 3) {
                input.push(PAD_BYTE)
                check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidByte(prefixLen, 42u.toUByte()))).rustEquals(engine.decode(input)))
            }
        }
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeDetectInvalidLastSymbolEveryPossibleTwoSymbols(engineWrapper: E, standardEFn: () -> Engine) {
    val engine = standardEFn()
    val base64ToBytes = mutableMapOf()
    for (b in 0u.toUByte()..255u.toUByte()) {
        val b64 = Vec.fromElem(0u.toUByte(), 4, PrimitiveLayouts.U8)
        check(2 == engine.internalEncode(listOf(b), b64.asSlice()))
        run { val subSlice1 = b64.asSlice().subList(2, b64.len()).toMutableList(); try { addPadding(2, subSlice1) } finally { for (subIdx1 in subSlice1.indices) b64.set((2) + subIdx1, subSlice1[subIdx1]) } }
        check(base64ToBytes.put(b64, Vec.from(listOf(b), PrimitiveLayouts.U8)) == null)
    }
    // every possible combination of trailing symbols must either decode to 1 byte or get InvalidLastSymbol, with or without any leading chunks
    val prefix = Vec.new()
    for (unused in 0 until 256) {
        val clone = prefix.clone()
        val symbols = UByteArray(4) { 0u.toUByte() }
        for (s1 in STANDARD.symbols.iter()) {
            symbols[0] = s1
            for (s2 in STANDARD.symbols.iter()) {
                symbols[1] = s2
                symbols[2] = PAD_BYTE
                symbols[3] = PAD_BYTE
                // chop off previous symbols
                clone.truncate(prefix.len())
                clone.extendFromSlice(symbols)
                val decodedPrefixLen = prefix.len() / 4 * 3
                when (val matchVal = base64ToBytes.get(symbols)) {
                    null -> check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidLastSymbol(1, s2))).rustEquals(engine.decode(symbols)))
                    else -> {
                        val bytes = matchVal
                        val res = engine.decode(clone).map({ decoded -> Vec.from(((decoded).asSlice().subList(decodedPrefixLen, (decoded).len()))) })
                        check((Result.Ok<U, DecodeError>(bytes.clone())).rustEquals(res))
                    }
                }
            }
        }
        prefix.extendFromSlice("AAAA".encodeToByteArray())
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeDetectInvalidLastSymbolEveryPossibleThreeSymbols(engineWrapper: E, standardEFn: () -> Engine) {
    val engine = standardEFn()
    val base64ToBytes = mutableMapOf()
    val bytes = UByteArray(2) { 0u.toUByte() }
    for (b1 in 0u.toUByte()..255u.toUByte()) {
        bytes[0] = b1
        for (b2 in 0u.toUByte()..255u.toUByte()) {
            bytes[1] = b2
            val b64 = Vec.fromElem(0u.toUByte(), 4, PrimitiveLayouts.U8)
            check(3 == engine.internalEncode(bytes.asList(), b64.asSlice()))
            run { val subSlice1 = b64.asSlice().subList(3, b64.len()).toMutableList(); try { addPadding(3, subSlice1) } finally { for (subIdx1 in subSlice1.indices) b64.set((3) + subIdx1, subSlice1[subIdx1]) } }
            val v = Vec.withCapacity(2)
            v.extendFromSlice(bytes)
            check(base64ToBytes.put(b64, v) == null)
        }
    }
    // every possible combination of symbols must either decode to 2 bytes or get InvalidLastSymbol, with or without any leading chunks
    val prefix = Vec.new()
    val input = Vec.new()
    for (unused in 0 until 256) {
        input.clear()
        input.extendFromSlice(prefix.asSlice())
        val symbols = UByteArray(4) { 0u.toUByte() }
        for (s1 in STANDARD.symbols.iter()) {
            symbols[0] = s1
            for (s2 in STANDARD.symbols.iter()) {
                symbols[1] = s2
                for (s3 in STANDARD.symbols.iter()) {
                    symbols[2] = s3
                    symbols[3] = PAD_BYTE
                    // chop off previous symbols
                    input.truncate(prefix.len())
                    input.extendFromSlice(symbols)
                    val decodedPrefixLen = prefix.len() / 4 * 3
                    when (val matchVal = base64ToBytes.get(symbols)) {
                        null -> check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidLastSymbol(2, s3))).rustEquals(engine.decode(symbols)))
                        else -> {
                            val bytes1 = matchVal
                            val res = engine.decode(input).map({ decoded -> Vec.from(((decoded).asSlice().subList(decodedPrefixLen, (decoded).len()))) })
                            check((Result.Ok<U, DecodeError>(bytes1.clone())).rustEquals(res))
                        }
                    }
                }
            }
        }
        prefix.extendFromSlice("AAAA".encodeToByteArray())
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeInvalidTrailingBitsIgnoredWhenConfigured(engineWrapper: E, standardEFn: () -> Engine, standardAllowTrailingBitsEFn: () -> Engine) {
    fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> assertTolerantDecode(engine: E, input: RustAllocString, b64PrefixLen: Int, expectedDecodeBytes: Vec<UByte, Global>, data: String) {
        val prefixed = prefixedData(input, b64PrefixLen, data)
        val decoded = engine.decode(prefixed)
        // prefix is always complete chunks
        val decodedPrefixLen = b64PrefixLen / 4 * 3
        check((Result.Ok<U, DecodeError>(expectedDecodeBytes)).rustEquals(decoded.map({ v -> Vec.from(((v).asSlice().subList(decodedPrefixLen, (v).len()))) })))
    }
    val strict = standardEFn()
    val forgiving = standardAllowTrailingBitsEFn()
    val prefix = RustAllocString.new()
    for (unused in 0 until 256) {
        val input = prefix.clone()
        // example from https://github.com/marshallpierce/rust-base64/issues/75
        check(strict.decode(prefixedData(input, prefix.len(), "/w==")).isOk())
        check(strict.decode(prefixedData(input, prefix.len(), "iYU=")).isOk())
        // trailing 01
        assertTolerantDecode(forgiving, input, prefix.len(), Vec.from(listOf(255)), "/x==")
        assertTolerantDecode(forgiving, input, prefix.len(), Vec.from(listOf(137, 133)), "iYV=")
        // trailing 10
        assertTolerantDecode(forgiving, input, prefix.len(), Vec.from(listOf(255)), "/y==")
        assertTolerantDecode(forgiving, input, prefix.len(), Vec.from(listOf(137, 133)), "iYW=")
        // trailing 11
        assertTolerantDecode(forgiving, input, prefix.len(), Vec.from(listOf(255)), "/z==")
        assertTolerantDecode(forgiving, input, prefix.len(), Vec.from(listOf(137, 133)), "iYX=")
        prefix.pushStr("AAAA")
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeInvalidByteError(engineWrapper: E, randomAlphabetEFn: (R, Alphabet) -> Engine) {
    val rng = seededRng()
    val origData = Vec.new<UByte>(PrimitiveLayouts.U8)
    val encodeBuf = Vec.new<UByte>(PrimitiveLayouts.U8)
    val decodeBuf = Vec.new()
    val lenRange = Uniform.new(1, 1000)
    for (unused in 0 until 100000) {
        val alphabet = randomAlphabet(rng)
        val engine = randomAlphabetEFn(rng, alphabet)
        origData.clear()
        encodeBuf.clear()
        decodeBuf.clear()
        val (origLen, encodedLenJustData, encodedLenWithPadding) = generateRandomEncodedData(engine, origData, encodeBuf, rng, lenRange)
        // exactly the right size
        decodeBuf.resize(origLen, 0)
        // replace one encoded byte with an invalid byte
        val invalidByte: UByte =
            run loopBlock0@{
                while (true) {
                    val byte: UByte = rng.gen()
                    if (alphabet.symbols.contains(byte) || byte == PAD_BYTE) {
                        continue
                    } else {
                        return@loopBlock0 byte
                    }
                }
                error("unreachable")
            }
        val invalidRange = Uniform.new(0, origLen)
        val invalidIndex = invalidRange.sample(rng)
        encodeBuf.set(invalidIndex, invalidByte)
        check((Result.Err<Int, DecodeError>(DecodeError.InvalidByte(invalidIndex, invalidByte))).rustEquals(engine.decodeSliceUnchecked(((encodeBuf).asSlice().subList(0, encodedLenWithPadding)), decodeBuf.asSlice())))
    }
}

/**
 * Any amount of padding anywhere before the final non padding character = invalid byte at first
 * pad byte.
 * From this and [decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPadNonCanonicalPaddingSuffixAllModes],
 * we know padding must extend contiguously to the end of the input.
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPadAllModes(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    // Different amounts of padding, w/ offset from end for the last non-padding char.
    // Only canonical padding, so Canonical mode will work.
    val suffixes = listOf(Pair("AA==", 2), Pair("AAA=", 1), Pair("AAAA", 0))
    for (mode in padModesAllowingPadding()) {
        // We don't encode, so we don't care about encode padding.
        val engine = standardWithPadModeEFn(true, mode)
        decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPad(engine, suffixes.asSlice())
    }
}

/**
 * See [decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPadAllModes]
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPadNonCanonicalPaddingSuffix(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    // Different amounts of padding, w/ offset from end for the last non-padding char, and
    // non-canonical padding.
    val suffixes = listOf(Pair("AA==", 2), Pair("AA=", 1), Pair("AA", 0), Pair("AAA=", 1), Pair("AAA", 0), Pair("AAAA", 0))
    // We don't encode, so we don't care about encode padding.
    // Decoding is indifferent so that we don't get caught by missing padding on the last quad
    val engine = standardWithPadModeEFn(true, DecodePaddingMode.Indifferent)
    decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPad(engine, suffixes.asSlice())
}

internal fun decodePaddingBeforeFinalNonPaddingCharErrorInvalidByteAtFirstPad(engine: Engine, suffixes: List<Pair<String, Int>>) {
    val rng = seededRng()
    val prefixQuadsRange = Uniform.from(0..256)
    for (unused in 0 until 100000) {
        for ((suffix, suffixOffset) in ArrayDeque(suffixes)) {
            val s = "AAAA".repeat(prefixQuadsRange.sample(rng))
            s.pushStr(suffix)
            val encoded = s.intoBytes()
            // calculate a range to write padding into that leaves at least one non padding char
            val lastNonPaddingOffset = encoded.len() - 1 - suffixOffset
            // don't include last non padding char as it must stay not padding
            val paddingEnd = rng.genRange(0 until lastNonPaddingOffset)
            // don't use more than 100 bytes of padding, but also use shorter lengths when
            // paddingEnd is near the start of the encoded data to avoid biasing to padding
            // the entire prefix on short lengths
            val paddingLen = rng.genRange(1..minOf(100, paddingEnd + 1))
            val paddingStart = paddingEnd.saturatingSub(paddingLen)
            encoded[paddingStart..paddingEnd].fill(PAD_BYTE)
            // should still have non-padding before any final padding
            check(PAD_BYTE != encoded[lastNonPaddingOffset])
            check((Result.Err<Vec<UByte>, DecodeError>(DecodeError.InvalidByte(paddingStart, PAD_BYTE))).rustEquals(engine.decode(encoded)))
        }
    }
}

/**
 * Any amount of padding before final chunk that crosses over into final chunk with 1-4 bytes =
 * invalid byte at first pad byte.
 * From this we know the padding must start in the final chunk.
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodePaddingStartsBeforeFinalChunkErrorInvalidByteAtFirstPad(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    val rng = seededRng()
    // must have at least one prefix quad
    val prefixQuadsRange = Uniform.from(1 until 256)
    val suffixPadLenRange = Uniform.from(1..4)
    // don't use no-padding mode, as the reader decode might decode a block that ends with
    // valid padding, which should then be referenced when encountering the later invalid byte
    for (mode in padModesAllowingPadding()) {
        // we don't encode so we don't care about encode padding
        val engine = standardWithPadModeEFn(true, mode)
        for (unused in 0 until 100000) {
            val suffixLen = suffixPadLenRange.sample(rng)
            // all 0 bits so we don't hit InvalidLastSymbol with the reader decoder
            val encoded = "AAAA".repeat(prefixQuadsRange.sample(rng)).intoBytes()
            encoded.resize(encoded.len() + suffixLen, PAD_BYTE)
            // amount of padding must be long enough to extend back from suffix into previous
            // quads
            val paddingLen = rng.genRange(suffixLen + 1 until encoded.len())
            // no non-padding after padding in this test, so padding goes to the end
            val paddingStart = encoded.len() - paddingLen
            encoded[paddingStart until encoded.size].fill(PAD_BYTE)
            check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidByte(paddingStart, PAD_BYTE))).rustEquals(engine.decode(encoded)))
        }
    }
}

/**
 * 0-1 bytes of data before any amount of padding in final chunk = invalid byte, since padding
 * is not valid data (consistent with error for pad bytes in earlier chunks).
 * From this we know there must be 2-3 bytes of data before padding
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodeTooLittleDataBeforePaddingErrorInvalidByte(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    val rng = seededRng()
    // want to test no prefix quad case, so start at 0
    val prefixQuadsRange = Uniform.from(0 until 256)
    val suffixDataLenRange = Uniform.from(0..1)
    for (mode in allPadModes()) {
        // we don't encode so we don't care about encode padding
        val engine = standardWithPadModeEFn(true, mode)
        for (unused in 0 until 100000) {
            val suffixDataLen = suffixDataLenRange.sample(rng)
            val prefixQuadLen = prefixQuadsRange.sample(rng)
            // for all possible padding lengths
            for (paddingLen in 1..(4 - suffixDataLen)) {
                val encoded = "ABCD".repeat(prefixQuadLen).intoBytes()
                encoded.resize(encoded.len() + suffixDataLen, 65u.toUByte())
                encoded.resize(encoded.len() + paddingLen, PAD_BYTE)
                check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidByte(prefixQuadLen * 4 + suffixDataLen, PAD_BYTE))).rustEquals(engine.decode(encoded)))
            }
        }
    }
}

// https://eprint.iacr.org/2022/361.pdf table 2, test 1
internal fun <Engine, E : EngineWrapper<Engine>> decodeMalleabilityTestCase3ByteSuffixValid(engineWrapper: E, standardEFn: () -> Engine) {
    check(("Hello".encodeToByteArray()).asList() == standardEFn().decode("SGVsbG8=").unwrap())
}

// https://eprint.iacr.org/2022/361.pdf table 2, test 2
internal fun <Engine, E : EngineWrapper<Engine>> decodeMalleabilityTestCase3ByteSuffixInvalidTrailingSymbol(engineWrapper: E, standardEFn: () -> Engine) {
    check(DecodeError.InvalidLastSymbol(6, 0x39u.toUByte()) == standardEFn().decode("SGVsbG9=").unwrapErr())
}

// https://eprint.iacr.org/2022/361.pdf table 2, test 3
internal fun <Engine, E : EngineWrapper<Engine>> decodeMalleabilityTestCase3ByteSuffixNoPadding(engineWrapper: E, standardEFn: () -> Engine) {
    check(DecodeError.InvalidPadding == standardEFn().decode("SGVsbG9").unwrapErr())
}

// https://eprint.iacr.org/2022/361.pdf table 2, test 4
internal fun <Engine, E : EngineWrapper<Engine>> decodeMalleabilityTestCase2ByteSuffixValidTwoPaddingSymbols(engineWrapper: E, standardEFn: () -> Engine) {
    check(("Hell".encodeToByteArray()).asList() == standardEFn().decode("SGVsbA==").unwrap())
}

// https://eprint.iacr.org/2022/361.pdf table 2, test 5
internal fun <Engine, E : EngineWrapper<Engine>> decodeMalleabilityTestCase2ByteSuffixShortPadding(engineWrapper: E, standardEFn: () -> Engine) {
    check(DecodeError.InvalidPadding == standardEFn().decode("SGVsbA=").unwrapErr())
}

// https://eprint.iacr.org/2022/361.pdf table 2, test 6
internal fun <Engine, E : EngineWrapper<Engine>> decodeMalleabilityTestCase2ByteSuffixNoPadding(engineWrapper: E, standardEFn: () -> Engine) {
    check(DecodeError.InvalidPadding == standardEFn().decode("SGVsbA").unwrapErr())
}

// https://eprint.iacr.org/2022/361.pdf table 2, test 7
// DecoderReader pseudo-engine gets InvalidByte at 8 (extra padding) since it decodes the first
// two complete quads correctly.
internal fun <Engine, E : EngineWrapper<Engine>> decodeMalleabilityTestCase2ByteSuffixTooMuchPadding(engineWrapper: E, standardEFn: () -> Engine) {
    check(DecodeError.InvalidByte(6, PAD_BYTE) == standardEFn().decode("SGVsbA====").unwrapErr())
}

/**
 * Requires canonical padding -> accepts 2 + 2, 3 + 1, 4 + 0 final quad configurations
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodePadModeRequiresCanonicalAcceptsCanonical(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    assertAllSuffixesOk(standardWithPadModeEFn(true, DecodePaddingMode.RequireCanonical), Vec.from(listOf("/w==", "iYU=", "AAAA"), NativeHandleTypeLayout<String>()))
}

/**
 * Requires canonical padding -> rejects 2 + 0-1, 3 + 0 final chunk configurations
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodePadModeRequiresCanonicalRejectsNonCanonical(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    val engine = standardWithPadModeEFn(true, DecodePaddingMode.RequireCanonical)
    val suffixes = listOf("/w", "/w=", "iYU")
    for (numPrefixQuads in 0 until 256) {
        for (suffix in ArrayDeque(suffixes)) {
            val encoded = "AAAA".repeat(numPrefixQuads)
            encoded.pushStr(suffix)
            val res = engine.decode(encoded)
            check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidPadding)).rustEquals(res))
        }
    }
}

/**
 * Requires no padding -> accepts 2 + 0, 3 + 0, 4 + 0 final chunk configuration
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodePadModeRequiresNoPaddingAcceptsNoPadding(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    assertAllSuffixesOk(standardWithPadModeEFn(true, DecodePaddingMode.RequireNone), Vec.from(listOf("/w", "iYU", "AAAA"), NativeHandleTypeLayout<String>()))
}

/**
 * Requires no padding -> rejects 2 + 1-2, 3 + 1 final chunk configuration
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodePadModeRequiresNoPaddingRejectsAnyPadding(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    val engine = standardWithPadModeEFn(true, DecodePaddingMode.RequireNone)
    val suffixes = listOf("/w=", "/w==", "iYU=")
    for (numPrefixQuads in 0 until 256) {
        for (suffix in ArrayDeque(suffixes)) {
            val encoded = "AAAA".repeat(numPrefixQuads)
            encoded.pushStr(suffix)
            val res = engine.decode(encoded)
            check((Result.Err<Vec<UByte, Global>, DecodeError>(DecodeError.InvalidPadding)).rustEquals(res))
        }
    }
}

/**
 * Indifferent padding accepts 2 + 0-2, 3 + 0-1, 4 + 0 final chunk configuration
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodePadModeIndifferentPaddingAcceptsAnything(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    assertAllSuffixesOk(standardWithPadModeEFn(true, DecodePaddingMode.Indifferent), Vec.from(listOf("/w", "/w=", "/w==", "iYU", "iYU=", "AAAA"), NativeHandleTypeLayout<String>()))
}

// DecoderReader pseudo-engine can't handle DecodePaddingMode.RequireNone since it will decode
// a complete quad with padding in it before encountering the stray byte that makes it an invalid
// length

/**
 * 1 trailing byte that's not padding is detected as invalid byte even though there's padding
 * in the middle of the input. This is essentially mandating the eager check for 1 trailing byte
 * to catch the \n suffix case.
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodeInvalidTrailingBytesAllPadModesInvalidByte(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    for (mode in allPadModes()) {
        doInvalidTrailingByte(standardWithPadModeEFn(true, mode), mode)
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeInvalidTrailingBytesInvalidByte(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    // excluding no padding mode because the DecoderWrapper pseudo-engine will fail with
    // InvalidPadding because it will decode the last complete quad with padding first
    for (mode in padModesAllowingPadding()) {
        doInvalidTrailingByte(standardWithPadModeEFn(true, mode), mode)
    }
}

internal fun doInvalidTrailingByte(engine: Engine, mode: DecodePaddingMode) {
    for (lastByte in ubyteArrayOf(42u.toUByte(), 10u.toUByte())) {
        for (numPrefixQuads in 0 until 256) {
            val s: RustAllocString = "ABCD".repeat(numPrefixQuads)
            s.pushStr("Cg==")
            val input = s.intoBytes()
            input.push(lastByte)
            // The case of trailing newlines is common enough to warrant a test for a good error
            // message.
            check((Result.Err<Vec<UByte>, DecodeError>(DecodeError.InvalidByte(numPrefixQuads * 4 + 4, lastByte))).rustEquals(engine.decode(input)))
        }
    }
}

/**
 * When there's 1 trailing byte, but it's padding, it's only InvalidByte if there isn't padding
 * earlier.
 */
internal fun <Engine, E : EngineWrapper<Engine>> decodeInvalidTrailingPaddingAsInvalidByteAtFirstPadByte(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    // excluding no padding mode because the DecoderWrapper pseudo-engine will fail with
    // InvalidPadding because it will decode the last complete quad with padding first
    for (mode in padModesAllowingPadding()) {
        doInvalidTrailingPaddingAsInvalidByteAtFirstPadding(standardWithPadModeEFn(true, mode), mode)
    }
}

// DecoderReader pseudo-engine can't handle DecodePaddingMode.RequireNone since it will decode
// a complete quad with padding in it before encountering the stray byte that makes it an invalid
// length
internal fun <Engine, E : EngineWrapper<Engine>> decodeInvalidTrailingPaddingAsInvalidByteAtFirstByteAllModes(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    for (mode in allPadModes()) {
        doInvalidTrailingPaddingAsInvalidByteAtFirstPadding(standardWithPadModeEFn(true, mode), mode)
    }
}

internal fun doInvalidTrailingPaddingAsInvalidByteAtFirstPadding(engine: Engine, mode: DecodePaddingMode) {
    for (numPrefixQuads in 0 until 256) {
        for ((suffix, padOffset) in listOf(Pair("AA===", 2), Pair("AAA==", 3), Pair("AAAA=", 4))) {
            val s: RustAllocString = "ABCD".repeat(numPrefixQuads)
            s.pushStr(suffix)
            check((Result.Err<Vec<UByte>, DecodeError>(DecodeError.InvalidByte(numPrefixQuads * 4 + padOffset, PAD_BYTE))).rustEquals(engine.decode(s)))
        }
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeIntoSliceFitsInPreciselySizedSlice(engineWrapper: E, randomEFn: (R) -> Engine) {
    val origData = Vec.new()
    val encodedData = RustAllocString.new()
    val decodeBuf = Vec.new()
    val inputLenRange = Uniform.new(0, 1000)
    val rng = SmallRng.fromEntropy()
    for (unused in 0 until 10000) {
        origData.clear()
        encodedData.clear()
        decodeBuf.clear()
        val inputLen = inputLenRange.sample(rng)
        for (unused1 in 0 until inputLen) {
            origData.push(rng.gen())
        }
        val engine = randomEFn(rng)
        engine.encodeString(origData, encodedData)
        assertEncodeSanity(encodedData, engine.config().encodePadding(), inputLen)
        decodeBuf.resize(inputLen, 0)
        // decode into the non-empty buf
        val decodeBytesWritten = engine.decodeSliceUnchecked(encodedData.asBytes(), decodeBuf.asSlice()).unwrap()
        check(origData.len() == decodeBytesWritten)
        check(origData == decodeBuf)
        // same for checked variant
        decodeBuf.clear()
        decodeBuf.resize(inputLen, 0)
        // decode into the non-empty buf
        val decodeBytesWritten1 = engine.decodeSlice(encodedData.asBytes(), decodeBuf.asSlice()).unwrap()
        check(origData.len() == decodeBytesWritten1)
        check(origData == decodeBuf)
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> innerDecodeReportsPaddingPosition(engineWrapper: E, standardEFn: () -> Engine) {
    val b64 = RustAllocString.new()
    val decoded = Vec.new()
    val engine = standardEFn()
    for (padPosition in 1 until 10000) {
        b64.clear()
        decoded.clear()
        // plenty of room for original data
        decoded.resize(padPosition, 0)
        for (unused in 0 until padPosition) {
            b64.push('A')
        }
        // finish the quad with padding
        for (unused1 in 0 until (4 - (padPosition % 4))) {
            b64.push('=')
        }
        val decodeRes = engine.internalDecode(b64.asBytes(), decoded.asSlice(), engine.internalDecodedLenEstimate(b64.len()))
        if (padPosition % 4 < 2) {
            // impossible padding
            check((Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.DecodeError(DecodeError.InvalidByte(padPosition, PAD_BYTE)))).rustEquals(decodeRes))
        } else {
            val decodedBytes =
                padPosition / 4 * 3 +
                    when (padPosition % 4) {
                        0 -> 0
                        2 -> 1
                        3 -> 2
                        else -> error("unreachable")
                    }
            check((Result.Ok<DecodeMetadata, DecodeSliceError>(DecodeMetadata.new(decodedBytes, padPosition))).rustEquals(decodeRes))
        }
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeLengthEstimateDelta(engineWrapper: E, standardEFn: () -> Engine, standardUnpaddedEFn: () -> Engine) {
    for (engine in listOf(standardEFn(), standardUnpaddedEFn())) {
        for (padding in booleanArrayOf(true, false)) {
            for (origLen in 0 until 1000) {
                val encodedLen = encodedLen(origLen, padding)!!
                val decodedEstimate = engine.internalDecodedLenEstimate(encodedLen).decodedLenEstimate()
                check(decodedEstimate >= origLen)
                check(decodedEstimate - origLen < 3) { "estimate: $decodedEstimate, encoded: $encodedLen, orig: $origLen" }
            }
        }
    }
}

internal fun <Engine, E : EngineWrapper<Engine>> estimateViaU128Inflation(engineWrapper: E, standardEFn: () -> Engine) {
    // cover both ends of Int
    (0 until 1000).chain(Int.MAX_VALUE - 1000..Int.MAX_VALUE).forEach({ encodedLen ->
        // inflate to 128 bit type to be able to safely use the easy formulas
        val len128 = U128.fromLong(encodedLen.toLong())
        val estimate = standardEFn().internalDecodedLenEstimate(encodedLen).decodedLenEstimate()
        // This check is a little too strict: it requires using the (len + 3) / 4 * 3 formula
        // or equivalent, but until other engines come along that use a different formula
        // requiring that we think more carefully about what the allowable criteria are, this
        // will do.
        check(((len128 + U128(0x0uL, 0x3uL)) / U128(0x0uL, 0x4uL) * U128(0x0uL, 0x3uL)).toInt() == estimate)
    })
}

internal fun <Engine, E : EngineWrapper<Engine>> decodeSliceCheckedFailsGracefullyAtAllOutputLengths(engineWrapper: E, standardWithPadModeEFn: (Boolean, DecodePaddingMode) -> Engine) {
    val rng = seededRng()
    for (originalLen in 0 until 1000) {
        val original = Vec.fromElem(0, originalLen)
        rng.fill(original.asSlice())
        for (mode in allPadModes()) {
            val engine =
                standardWithPadModeEFn(when (mode) {
                    DecodePaddingMode.Indifferent, DecodePaddingMode.RequireCanonical -> true
                    DecodePaddingMode.RequireNone -> false
                }, mode)
            val encoded = engine.encode(original)
            val decodeBuf = Vec.withCapacity(originalLen)
            for (decodeBufLen in 0 until originalLen) {
                decodeBuf.resize(decodeBufLen, 0)
                check(DecodeSliceError.OutputSliceTooSmall == engine.decodeSlice(encoded, decodeBuf.asSlice()).unwrapErr())
                // internal method works the same
                check(DecodeSliceError.OutputSliceTooSmall == engine.internalDecode(encoded.asBytes(), decodeBuf.asSlice(), engine.internalDecodedLenEstimate(encoded.len())).unwrapErr())
            }
            decodeBuf.resize(originalLen, 0)
            rng.fill(decodeBuf.asSlice())
            check(originalLen == engine.decodeSlice(encoded, decodeBuf.asSlice()).unwrap())
            check(original == decodeBuf)
        }
    }
}

/**
 * Returns a tuple of the original data length, the encoded data length (just data), and the length including padding.
 *
 * Vecs provided should be empty.
 */
internal fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>, R : Rng, D : Distribution<Int>> generateRandomEncodedData(engine: E, origData: Vec<UByte, Global>, encodeBuf: Vec<UByte, Global>, rng: R, lengthDistribution: D): Triple<Int, Int, Int> {
    val padding: Boolean = engine.config().encodePadding()
    val origLen = fillRand(origData, rng, lengthDistribution)
    val expectedEncodedLen = encodedLen(origLen, padding)!!
    encodeBuf.resize(expectedEncodedLen, 0)
    val baseEncodedLen = engine.internalEncode((origData).asSlice(), encodeBuf.asSlice())
    val encLenWithPadding =
        if (padding) {
            baseEncodedLen + run { val subSlice1 = encodeBuf.asSlice().subList(baseEncodedLen, encodeBuf.len()).toMutableList(); try { addPadding(baseEncodedLen, subSlice1) } finally { for (subIdx1 in subSlice1.indices) encodeBuf.set((baseEncodedLen) + subIdx1, subSlice1[subIdx1]) } }
        } else {
            baseEncodedLen
        }
    check(expectedEncodedLen == encLenWithPadding)
    return Triple(origLen, baseEncodedLen, encLenWithPadding)
}

// fill to a random length
internal fun <R : Rng, D : Distribution<Int>> fillRand(vec: Vec<UByte, Global>, rng: R, lengthDistribution: D): Int {
    val len = lengthDistribution.sample(rng)
    for (unused in 0 until len) {
        vec.push(rng.gen())
    }
    return len
}

internal fun <R : Rng> fillRandLen(vec: Vec<UByte, Global>, rng: R, len: Int) {
    for (unused in 0 until len) {
        vec.push(rng.gen())
    }
}

internal fun prefixedData(inputWithPrefix: RustAllocString, prefixLen: Int, data: String): String {
    inputWithPrefix.truncate(prefixLen)
    inputWithPrefix.pushStr(data)
    return inputWithPrefix.asStr()
}

/**
 * A wrapper to make using engines in rstest fixtures easier.
 * The functions don't need to be instance methods, but rstest does seem
 * to want an instance, so instances are passed to test functions and then ignored.
 */
public interface EngineWrapper<out Engine> {
    /**
     * Return an engine configured for RFC standard base64
     */
    public fun standard(): Engine

    /**
     * Return an engine configured for RFC standard base64, except with no padding appended on
     * encode, and required no padding on decode.
     */
    public fun standardUnpadded(): Engine

    /**
     * Return an engine configured for RFC standard alphabet with the provided encode and decode
     * pad settings
     */
    public fun standardWithPadMode(encodePad: Boolean, decodePadMode: DecodePaddingMode): Engine

    /**
     * Return an engine configured for RFC standard base64 that allows invalid trailing bits
     */
    public fun standardAllowTrailingBits(): Engine

    /**
     * Return an engine configured with a randomized alphabet and config
     */
    public fun <R : Rng> random(rng: R): Engine

    /**
     * Return an engine configured with the specified alphabet and randomized config
     */
    public fun <R : Rng> randomAlphabet(rng: R, alphabet: Alphabet): Engine
}

public open class GeneralPurposeWrapper : EngineWrapper<GeneralPurpose> {
    public override fun standard(): GeneralPurpose = Companion.standard()

    public override fun standardUnpadded(): GeneralPurpose = Companion.standardUnpadded()

    public override fun standardWithPadMode(encodePad: Boolean, decodePadMode: DecodePaddingMode): GeneralPurpose = Companion.standardWithPadMode(encodePad, decodePadMode)

    public override fun standardAllowTrailingBits(): GeneralPurpose = Companion.standardAllowTrailingBits()

    public override fun <R : Rng> random(rng: R): GeneralPurpose = Companion.random<R>(rng)

    public override fun <R : Rng> randomAlphabet(rng: R, alphabet: Alphabet): GeneralPurpose = Companion.randomAlphabet<R>(rng, alphabet)

    public companion object {
        public val TYPE_LAYOUT: StructTypeLayout<GeneralPurposeWrapper> =
            StructTypeLayout(
                StructLayout.compute(
                    name = "GeneralPurposeWrapper",
                    fields = emptyList(),
                    repr = ReprKind.RUST,
                ),
                { addr ->
                    GeneralPurposeWrapper()
                },
                { addr, value ->
                },
            )

        public fun typeLayout(): StructTypeLayout<GeneralPurposeWrapper> = TYPE_LAYOUT

        public fun standard(): GeneralPurpose = GeneralPurpose.new(STANDARD, PAD)

        public fun standardUnpadded(): GeneralPurpose = GeneralPurpose.new(STANDARD, NO_PAD)

        public fun standardWithPadMode(encodePad: Boolean, decodePadMode: DecodePaddingMode): GeneralPurpose = GeneralPurpose.new(STANDARD, GeneralPurposeConfig.new().withEncodePadding(encodePad).withDecodePaddingMode(decodePadMode))

        public fun standardAllowTrailingBits(): GeneralPurpose = GeneralPurpose.new(STANDARD, GeneralPurposeConfig.new().withDecodeAllowTrailingBits(true))

        public fun <R : Rng> random(rng: R): GeneralPurpose {
            val alphabet = randomAlphabet(rng)
            return GeneralPurposeWrapper.randomAlphabet(rng, alphabet)
        }

        public fun <R : Rng> randomAlphabet(rng: R, alphabet: Alphabet): GeneralPurpose = GeneralPurpose.new(alphabet, randomConfig(rng))
    }
}

public open class NaiveWrapper : EngineWrapper<Naive> {
    public override fun standard(): Naive = Companion.standard()

    public override fun standardUnpadded(): Naive = Companion.standardUnpadded()

    public override fun standardWithPadMode(encodePad: Boolean, decodePadMode: DecodePaddingMode): Naive = Companion.standardWithPadMode(encodePad, decodePadMode)

    public override fun standardAllowTrailingBits(): Naive = Companion.standardAllowTrailingBits()

    public override fun <R : Rng> random(rng: R): Naive = Companion.random<R>(rng)

    public override fun <R : Rng> randomAlphabet(rng: R, alphabet: Alphabet): Naive = Companion.randomAlphabet<R>(rng, alphabet)

    public companion object {
        public val TYPE_LAYOUT: StructTypeLayout<NaiveWrapper> =
            StructTypeLayout(
                StructLayout.compute(
                    name = "NaiveWrapper",
                    fields = emptyList(),
                    repr = ReprKind.RUST,
                ),
                { addr ->
                    NaiveWrapper()
                },
                { addr, value ->
                },
            )

        public fun typeLayout(): StructTypeLayout<NaiveWrapper> = TYPE_LAYOUT

        public fun standard(): Naive = Naive.new(STANDARD, NaiveConfig(encodePadding = true, decodeAllowTrailingBits = false, decodePaddingMode = DecodePaddingMode.RequireCanonical))

        public fun standardUnpadded(): Naive = Naive.new(STANDARD, NaiveConfig(encodePadding = false, decodeAllowTrailingBits = false, decodePaddingMode = DecodePaddingMode.RequireNone))

        public fun standardWithPadMode(encodePad: Boolean, decodePadMode: DecodePaddingMode): Naive = Naive.new(STANDARD, NaiveConfig(encodePadding = encodePad, decodeAllowTrailingBits = false, decodePaddingMode = decodePadMode))

        public fun standardAllowTrailingBits(): Naive = Naive.new(STANDARD, NaiveConfig(encodePadding = true, decodeAllowTrailingBits = true, decodePaddingMode = DecodePaddingMode.RequireCanonical))

        public fun <R : Rng> random(rng: R): Naive {
            val alphabet = randomAlphabet(rng)
            return NaiveWrapper.randomAlphabet(rng, alphabet)
        }

        public fun <R : Rng> randomAlphabet(rng: R, alphabet: Alphabet): Naive {
            val mode = rng.gen()
            val config =
                NaiveConfig(encodePadding = when (mode) {
                    DecodePaddingMode.Indifferent -> rng.gen()
                    DecodePaddingMode.RequireCanonical -> true
                    DecodePaddingMode.RequireNone -> false
                }, decodeAllowTrailingBits = rng.gen(), decodePaddingMode = mode)
            return Naive.new(alphabet, config)
        }
    }
}

/**
 * A pseudo-Engine that routes all decoding through [DecoderReader]
 */
public open class DecoderReaderEngine<E : Engine<Config, DecodeEstimate>, Config, DecodeEstimate> internal constructor(
    public val fieldStorage: MutPtr,
    public val fieldLayout: TypeLayout<E> = NativeHandleTypeLayout(),
) : Engine<Config, DecodeEstimate> {
    public var engine: E
        get() = fieldLayout.readNative(fieldStorage.rawAddress)
        set(value) { fieldLayout.writeNative(fieldStorage.rawAddress, value) }

    internal constructor(engine: E, fieldLayout: TypeLayout<E> = NativeHandleTypeLayout()) : this(allocateNativeCell(engine, fieldLayout), fieldLayout)

    public fun pointerLayout(): TypeLayout<DecoderReaderEngine<E, Config, DecodeEstimate>> = TransparentTypeLayout(fieldLayout, { ptr, layout -> DecoderReaderEngine<E, Config, DecodeEstimate>(ptr, layout) }, { it.engine })

    public override fun internalEncode(input: List<UByte>, output: MutableList<UByte>): Int = this.engine.internalEncode(input, output)

    public override fun internalDecodedLenEstimate(inputLen: Int): DecodeEstimate = this.engine.internalDecodedLenEstimate(inputLen)

    public override fun internalDecode(input: List<UByte>, output: MutableList<UByte>, decodeEstimate: DecodeEstimate): Result<DecodeMetadata, DecodeSliceError> {
        val reader = DecoderReader.new(input, this.engine)
        val buf = Vec.fromElem(0, input.size)
        // to avoid effects like not detecting invalid length due to progressively growing
        // the output buffer in readToEnd etc, read into a big enough buffer in one go
        // to make behavior more consistent with normal engines
        when (val tryResult = reader.read(buf.asMutSlice()).andThen({ len ->
            buf.truncate(len)
            // make sure we got everything
            reader.readToEnd(buf)
        }).mapErr({ ioError ->
            ioError.intoInner().andThen({ inner -> inner.downcast<DecodeError>().ok() }).unwrap()
        })) {
            is Result.Ok<*, *> -> tryResult.okValue()
            is Result.Err<*, *> -> return Result.Err<DecodeMetadata, DecodeSliceError>(tryResult.errValue())
        }
        if (output.size < buf.len()) {
            return Result.Err<DecodeMetadata, DecodeSliceError>(DecodeSliceError.OutputSliceTooSmall)
        }
        run { val dstTmp1 = output; val srcTmp1 = buf; for (idxTmp1 in srcTmp1.indices) dstTmp1[idxTmp1] = srcTmp1[idxTmp1] }
        return Result.Ok<DecodeMetadata, DecodeSliceError>(DecodeMetadata.new(buf.len(), input
            .mapIndexed { index, item -> Pair(index, item) }
            .filter({ (offset, byte) -> byte == PAD_BYTE })
            .map({ (offset, byte) -> offset })
            .next()))
    }

    public override fun config(): Config = this.engine.config()

    public companion object {
        public operator fun <E : Engine<Config, DecodeEstimate>, Config, DecodeEstimate> invoke(engine: E, fieldLayout: TypeLayout<E> = NativeHandleTypeLayout()): DecoderReaderEngine<E, Config, DecodeEstimate> = DecoderReaderEngine<E, Config, DecodeEstimate>(engine, fieldLayout)

        public fun <E : Engine<Config, DecodeEstimate>, Config, DecodeEstimate> fromFieldStorage(fieldStorage: MutPtr, fieldLayout: TypeLayout<E> = NativeHandleTypeLayout()): DecoderReaderEngine<E, Config, DecodeEstimate> = DecoderReaderEngine<E, Config, DecodeEstimate>(fieldStorage, fieldLayout)

        public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> from(value: E, fieldLayout: TypeLayout<E> = NativeHandleTypeLayout()): DecoderReaderEngine<E, Config, DecodeEstimate> = DecoderReaderEngine(engine = value, fieldLayout = fieldLayout)
    }
}

public open class DecoderReaderEngineWrapper : EngineWrapper<DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate>> {
    public override fun standard(): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = Companion.standard()

    public override fun standardUnpadded(): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = Companion.standardUnpadded()

    public override fun standardWithPadMode(encodePad: Boolean, decodePadMode: DecodePaddingMode): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = Companion.standardWithPadMode(encodePad, decodePadMode)

    public override fun standardAllowTrailingBits(): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = Companion.standardAllowTrailingBits()

    public override fun <R : Rng> random(rng: R): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = Companion.random<R>(rng)

    public override fun <R : Rng> randomAlphabet(rng: R, alphabet: Alphabet): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = Companion.randomAlphabet<R>(rng, alphabet)

    public companion object {
        public val TYPE_LAYOUT: StructTypeLayout<DecoderReaderEngineWrapper> =
            StructTypeLayout(
                StructLayout.compute(
                    name = "DecoderReaderEngineWrapper",
                    fields = emptyList(),
                    repr = ReprKind.RUST,
                ),
                { addr ->
                    DecoderReaderEngineWrapper()
                },
                { addr, value ->
                },
            )

        public fun typeLayout(): StructTypeLayout<DecoderReaderEngineWrapper> = TYPE_LAYOUT

        public fun standard(): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = GeneralPurposeWrapper.standard()

        public fun standardUnpadded(): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = GeneralPurposeWrapper.standardUnpadded()

        public fun standardWithPadMode(encodePad: Boolean, decodePadMode: DecodePaddingMode): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = GeneralPurposeWrapper.standardWithPadMode(encodePad, decodePadMode)

        public fun standardAllowTrailingBits(): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = GeneralPurposeWrapper.standardAllowTrailingBits()

        public fun <R : Rng> random(rng: R): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = GeneralPurposeWrapper.random(rng)

        public fun <R : Rng> randomAlphabet(rng: R, alphabet: Alphabet): DecoderReaderEngine<GeneralPurpose, GeneralPurposeConfig, GeneralPurposeEstimate> = GeneralPurposeWrapper.randomAlphabet(rng, alphabet)
    }
}

internal fun seededRng(): Rng = SmallRng.fromEntropy()

internal fun allPadModes(): Vec<DecodePaddingMode, Global> = Vec.from(listOf(DecodePaddingMode.Indifferent, DecodePaddingMode.RequireCanonical, DecodePaddingMode.RequireNone), NativeHandleTypeLayout<DecodePaddingMode>())

internal fun padModesAllowingPadding(): Vec<DecodePaddingMode, Global> = Vec.from(listOf(DecodePaddingMode.Indifferent, DecodePaddingMode.RequireCanonical), NativeHandleTypeLayout<DecodePaddingMode>())

internal fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> assertAllSuffixesOk(engine: E, suffixes: Vec<String, Global>) {
    for (numPrefixQuads in 0 until 256) {
        for (suffix in ArrayDeque(suffixes.asSlice())) {
            val encoded = "AAAA".repeat(numPrefixQuads)
            encoded.pushStr(suffix)
            val res = engine.decode(encoded)
            check(res.isOk())
        }
    }
}
