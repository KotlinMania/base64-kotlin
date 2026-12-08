// port-lint: tests chunked_encoder.rs
package io.github.kotlinmania.base64.chunkedencoder

import io.github.kotlinmania.base64.alphabet.STANDARD
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.base64.engine.generalpurpose.PAD
import io.github.kotlinmania.base64.tests.randomEngine
import io.github.kotlinmania.rand.Rng
import io.github.kotlinmania.rand.SeedableRng
import io.github.kotlinmania.rand.distr.Distribution
import io.github.kotlinmania.rand.distr.Uniform
import io.github.kotlinmania.rand.rngs.SmallRng
import io.github.kotlinmania.rustlang.alloc.alloc.Global
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.alloc.vec.new

public fun <S : SinkTestHelper> chunkedEncodeMatchesNormalEncodeRandom(sinkTestHelper: S) {
    val inputBuf: Vec<UByte, Global> = Vec.new()
    val outputBuf = RustAllocString.new()
    val rng = SmallRng.fromEntropy()
    val inputLenRange = Uniform.new(1, 10000)
    for (unused in 0 until 20000) {
        inputBuf.clear()
        outputBuf.clear()
        val bufLen = inputLenRange.sample(rng)
        for (unused1 in 0 until bufLen) {
            inputBuf.push(rng.gen())
        }
        val engine = randomEngine(rng)
        val chunkEncodedString = sinkTestHelper.encodeToString(engine, inputBuf)
        engine.encodeString(inputBuf, outputBuf)
        check(outputBuf == chunkEncodedString)
    }
}

internal fun chunkedEncodeStr(bytes: List<UByte>, config: GeneralPurposeConfig): RustAllocString {
    val s = RustAllocString.new()
    val sink = StringSink.new(s)
    val engine = GeneralPurpose.new(STANDARD, config)
    val encoder = ChunkedEncoder.new(engine)
    encoder.encode(bytes, sink).unwrap()
    return s
}

// An abstraction around sinks so that we can have tests that easily to any sink implementation
public interface SinkTestHelper {
    public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> encodeToString(engine: E, bytes: List<UByte>): RustAllocString
}

public open class StringSinkTestHelper : SinkTestHelper {
    public override fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> encodeToString(engine: E, bytes: List<UByte>): RustAllocString {
        val encoder = ChunkedEncoder.new(engine)
        val s = RustAllocString.new()
        val sink = StringSink.new(s)
        encoder.encode(bytes, sink).unwrap()
        return s
    }

    public companion object
}

public class ChunkedEncoderInlineTests {
    @kotlin.test.Test
    public fun chunkedEncodeEmpty() {
        check("" == chunkedEncodeStr(listOf(), PAD))
    }

    @kotlin.test.Test
    public fun chunkedEncodeIntermediateFastLoop() {
        // > 8 bytes input, will enter the pretty fast loop
        check("Zm9vYmFyYmF6cXV4" == chunkedEncodeStr("foobarbazqux".encodeToByteArray().map { it.toUByte() }, PAD))
    }

    @kotlin.test.Test
    public fun chunkedEncodeFastLoop() {
        // > 32 bytes input, will enter the uber fast loop
        check("Zm9vYmFyYmF6cXV4cXV1eGNvcmdlZ3JhdWx0Z2FycGx5eg==" == chunkedEncodeStr("foobarbazquxquuxcorgegraultgarplyz".encodeToByteArray().map { it.toUByte() }, PAD))
    }

    @kotlin.test.Test
    public fun chunkedEncodeSlowLoopOnly() {
        // < 8 bytes input, slow loop only
        check("Zm9vYmFy" == chunkedEncodeStr("foobar".encodeToByteArray().map { it.toUByte() }, PAD))
    }

    @kotlin.test.Test
    public fun chunkedEncodeMatchesNormalEncodeRandomStringSink() {
        val helper = StringSinkTestHelper()
        chunkedEncodeMatchesNormalEncodeRandom(helper)
    }
}
