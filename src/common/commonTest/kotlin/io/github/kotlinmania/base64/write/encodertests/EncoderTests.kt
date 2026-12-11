// port-lint: tests write/encoder_tests.rs
package io.github.kotlinmania.base64.write.encodertests

import io.github.kotlinmania.base64.alphabet.STANDARD
import io.github.kotlinmania.base64.alphabet.URL_SAFE
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.NO_PAD
import io.github.kotlinmania.base64.engine.generalpurpose.PAD
import io.github.kotlinmania.base64.tests.randomEngine
import io.github.kotlinmania.base64.write.encoder.BUF_SIZE
import io.github.kotlinmania.base64.write.encoder.EncoderWriter
import io.github.kotlinmania.rand.rng.Rng
import io.github.kotlinmania.rand.rng.genRange
import io.github.kotlinmania.rand.threadRng
import io.github.kotlinmania.rustlang.alloc.io.impls.flush
import io.github.kotlinmania.rustlang.alloc.io.impls.write
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.alloc.vec.new
import io.github.kotlinmania.rustlang.core.io.cursor.Cursor
import io.github.kotlinmania.rustlang.core.io.error.Error
import io.github.kotlinmania.rustlang.core.io.error.ErrorKind
import io.github.kotlinmania.rustlang.core.io.write.Write
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.slice.len
import io.github.kotlinmania.rustlang.core.str.fromUtf8
import io.github.kotlinmania.rustlang.core.str.len

public val URL_SAFE_ENGINE: GeneralPurpose = GeneralPurpose.new(URL_SAFE, PAD)

public val NO_PAD_ENGINE: GeneralPurpose = GeneralPurpose.new(STANDARD, NO_PAD)

/**
 * Retry writes until all the data is written or an error that isn't Interrupted is returned.
 */
internal fun <W : Write<W>> retryInterruptedWriteAll(w: W, buf: List<UByte>): Result<Unit, Error> {
    var bytesConsumed = 0
    while (bytesConsumed < buf.size) {
        val res = w.write(((buf).subList(bytesConsumed, (buf).size)))
        when (res) { is Result.Ok<*, *> -> {
            val len = res.okValue()
            bytesConsumed += len
        }; is Result.Err<*, *> -> {
            val e = res.errValue()
            when (e.kind()) {
                ErrorKind.Interrupted -> {
                    continue
                }
                else -> {
                    return Result.Err<Unit, Error>(e)
                }
            }
        } }
    }
    return Result.Ok<Unit, Error>(Unit)
}

internal fun doEncodeRandomConfigMatchesNormalEncode(maxInputLen: Int) {
    val rng = threadRng()
    val origData = Vec.new()
    val streamEncoded = Vec.new()
    val normalEncoded = RustAllocString.new()
    for (unused in 0 until 1000) {
        origData.clear()
        streamEncoded.clear()
        normalEncoded.clear()
        val origLen: Int = rng.genRange(100 until 20000)
        for (unused1 in 0 until origLen) {
            origData.push(rng.gen())
        }
        // encode the normal way
        val engine = randomEngine(rng)
        engine.encodeString(origData, normalEncoded)
        // encode via the stream encoder
        run {
            val streamEncoder = EncoderWriter.new(streamEncoded, engine)
            var bytesConsumed = 0
            while (bytesConsumed < origLen) {
                val inputLen: Int = minOf(rng.genRange(0 until maxInputLen), origLen - bytesConsumed)
                // write a little bit of the data
                streamEncoder.writeAll(((origData).asSlice().subList(bytesConsumed, bytesConsumed + inputLen))).unwrap()
                bytesConsumed += inputLen
            }
            streamEncoder.finish().unwrap()
            check(origLen == bytesConsumed)
        }
        check(normalEncoded == fromUtf8(streamEncoded.asSlice()).unwrap())
    }
}

/**
 * A `Write` implementation that returns Interrupted some fraction of the time, randomly.
 */
public open class InterruptingWriter<W : Write<W>, R : Rng>(
    public var w: W,
    public var rng: R,
    /**
     * In [0, 1]. If a random number in [0, 1] is  `<= threshold`, `Write` methods will return
     * an `Interrupted` error
     */
    public var fraction: Double,
) : Write<InterruptingWriter<W, R>> {
    public override fun write(buf: List<UByte>): Result<Int, Error> {
        if (this.rng.genRange(0.0 until 1.0) <= this.fraction) {
            return Result.Err<Int, Error>(Error.new(ErrorKind.Interrupted, "interrupted"))
        }
        return this.w.write(buf)
    }

    public override fun flush(): Result<Unit, Error> {
        if (this.rng.genRange(0.0 until 1.0) <= this.fraction) {
            return Result.Err<Unit, Error>(Error.new(ErrorKind.Interrupted, "interrupted"))
        }
        return this.w.flush()
    }

    public companion object
}

/**
 * A `Write` implementation that sometimes will only write part of its input.
 */
public open class PartialInterruptingWriter<W : Write<W>, R : Rng>(
    public var w: W,
    public var rng: R,
    /**
     * In [0, 1]. If a random number in [0, 1] is  `<= threshold`, `write()` will write all its
     * input. Otherwise, it will write a random substring
     */
    public var fullInputFraction: Double,
    public var noInterruptFraction: Double,
) : Write<PartialInterruptingWriter<W, R>> {
    public override fun write(buf: List<UByte>): Result<Int, Error> {
        if (this.rng.genRange(0.0 until 1.0) > this.noInterruptFraction) {
            return Result.Err<Int, Error>(Error.new(ErrorKind.Interrupted, "interrupted"))
        }
        return if (this.rng.genRange(0.0 until 1.0) <= this.fullInputFraction || buf.isEmpty()) {
            // pass through the buf untouched
            this.w.write(buf)
        } else {
            // only use a prefix of it
            this.w.write(((buf).subList(0, (this.rng.genRange(0 until (buf.size - 1))))))
        }
    }

    public override fun flush(): Result<Unit, Error> = this.w.flush()

    public companion object
}

public class EncoderTestsTests {
    @kotlin.test.Test
    public fun encodeThreeBytes() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, URL_SAFE_ENGINE)
            val sz = enc.write("abc".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz == 3)
        }
        check(c.getRef() == URL_SAFE_ENGINE.encode("abc").asBytes())
    }

    @kotlin.test.Test
    public fun encodeNineBytesTwoWrites() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, URL_SAFE_ENGINE)
            val sz = enc.write("abcdef".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz == 6)
            val sz1 = enc.write("ghi".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz1 == 3)
        }
        check(c.getRef() == URL_SAFE_ENGINE.encode("abcdefghi").asBytes())
    }

    @kotlin.test.Test
    public fun encodeOneThenTwoBytes() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, URL_SAFE_ENGINE)
            val sz = enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz == 1)
            val sz1 = enc.write("bc".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz1 == 2)
        }
        check(c.getRef() == URL_SAFE_ENGINE.encode("abc").asBytes())
    }

    @kotlin.test.Test
    public fun encodeOneThenFiveBytes() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, URL_SAFE_ENGINE)
            val sz = enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz == 1)
            val sz1 = enc.write("bcdef".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz1 == 5)
        }
        check(c.getRef() == URL_SAFE_ENGINE.encode("abcdef").asBytes())
    }

    @kotlin.test.Test
    public fun encode123Bytes() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, URL_SAFE_ENGINE)
            val sz = enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz == 1)
            val sz1 = enc.write("bc".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz1 == 2)
            val sz2 = enc.write("def".encodeToByteArray().map { it.toUByte() }).unwrap()
            check(sz2 == 3)
        }
        check(c.getRef() == URL_SAFE_ENGINE.encode("abcdef").asBytes())
    }

    @kotlin.test.Test
    public fun encodeWithPadding() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, URL_SAFE_ENGINE)
            enc.writeAll("abcd".encodeToByteArray()).unwrap()
            enc.flush().unwrap()
        }
        check(c.getRef() == URL_SAFE_ENGINE.encode("abcd").asBytes())
    }

    @kotlin.test.Test
    public fun encodeWithPaddingMultipleWrites() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, URL_SAFE_ENGINE)
            check(1 == enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap())
            check(2 == enc.write("bc".encodeToByteArray().map { it.toUByte() }).unwrap())
            check(3 == enc.write("def".encodeToByteArray().map { it.toUByte() }).unwrap())
            check(1 == enc.write("g".encodeToByteArray().map { it.toUByte() }).unwrap())
            enc.flush().unwrap()
        }
        check(c.getRef() == URL_SAFE_ENGINE.encode("abcdefg").asBytes())
    }

    @kotlin.test.Test
    public fun finishWritesExtraByte() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, URL_SAFE_ENGINE)
            check(6 == enc.write("abcdef".encodeToByteArray().map { it.toUByte() }).unwrap())
            // will be in extra
            check(1 == enc.write("g".encodeToByteArray().map { it.toUByte() }).unwrap())
            // 1 trailing byte = 2 encoded chars
            enc.finish().unwrap()
        }
        check(c.getRef() == URL_SAFE_ENGINE.encode("abcdefg").asBytes())
    }

    @kotlin.test.Test
    public fun writePartialChunkEncodesPartialChunk() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, NO_PAD_ENGINE)
            // nothing encoded yet
            check(2 == enc.write("ab".encodeToByteArray().map { it.toUByte() }).unwrap())
            // encoded here
            enc.finish().unwrap()
        }
        check(c.getRef() == NO_PAD_ENGINE.encode("ab").asBytes())
        check(3 == c.getRef().len())
    }

    @kotlin.test.Test
    public fun write1ChunkEncodesCompleteChunk() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, NO_PAD_ENGINE)
            check(3 == enc.write("abc".encodeToByteArray().map { it.toUByte() }).unwrap())
            enc.finish().unwrap()
        }
        check(c.getRef() == NO_PAD_ENGINE.encode("abc").asBytes())
        check(4 == c.getRef().len())
    }

    @kotlin.test.Test
    public fun write1ChunkAndPartialEncodesOnlyCompleteChunk() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, NO_PAD_ENGINE)
            // "d" not consumed since it's not a full chunk
            check(3 == enc.write("abcd".encodeToByteArray().map { it.toUByte() }).unwrap())
            enc.finish().unwrap()
        }
        check(c.getRef() == NO_PAD_ENGINE.encode("abc").asBytes())
        check(4 == c.getRef().len())
    }

    @kotlin.test.Test
    public fun write2PartialsToExactlyCompleteChunkEncodesCompleteChunk() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, NO_PAD_ENGINE)
            check(1 == enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap())
            check(2 == enc.write("bc".encodeToByteArray().map { it.toUByte() }).unwrap())
            enc.finish().unwrap()
        }
        check(c.getRef() == NO_PAD_ENGINE.encode("abc").asBytes())
        check(4 == c.getRef().len())
    }

    @kotlin.test.Test
    public fun writePartialThenEnoughToCompleteChunkButNotCompleteAnotherChunkEncodesCompleteChunkWithoutConsumingRemaining() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, NO_PAD_ENGINE)
            check(1 == enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap())
            // doesn't consume "d"
            check(2 == enc.write("bcd".encodeToByteArray().map { it.toUByte() }).unwrap())
            enc.finish().unwrap()
        }
        check(c.getRef() == NO_PAD_ENGINE.encode("abc").asBytes())
        check(4 == c.getRef().len())
    }

    @kotlin.test.Test
    public fun writePartialThenEnoughToCompleteChunkAndAnotherChunkEncodesCompleteChunks() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, NO_PAD_ENGINE)
            check(1 == enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap())
            // completes partial chunk, and another chunk
            check(5 == enc.write("bcdef".encodeToByteArray().map { it.toUByte() }).unwrap())
            enc.finish().unwrap()
        }
        check(c.getRef() == NO_PAD_ENGINE.encode("abcdef").asBytes())
        check(8 == c.getRef().len())
    }

    @kotlin.test.Test
    public fun writePartialThenEnoughToCompleteChunkAndAnotherChunkAndAnotherPartialChunkEncodesOnlyCompleteChunks() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, NO_PAD_ENGINE)
            check(1 == enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap())
            // completes partial chunk, and another chunk, with one more partial chunk that's not
            // consumed
            check(5 == enc.write("bcdefe".encodeToByteArray().map { it.toUByte() }).unwrap())
            enc.finish().unwrap()
        }
        check(c.getRef() == NO_PAD_ENGINE.encode("abcdef").asBytes())
        check(8 == c.getRef().len())
    }

    @kotlin.test.Test
    public fun dropCallsFinishForYou() {
        val c = Cursor.new(Vec.new())
        run {
            val enc = EncoderWriter.new(c, NO_PAD_ENGINE)
            check(1 == enc.write("a".encodeToByteArray().map { it.toUByte() }).unwrap())
        }
        check(c.getRef() == NO_PAD_ENGINE.encode("a").asBytes())
        check(2 == c.getRef().len())
    }

    @kotlin.test.Test
    public fun everyPossibleSplitOfInput() {
        val rng = threadRng()
        val origData = Vec.new()
        val streamEncoded = Vec.new()
        val normalEncoded = RustAllocString.new()
        val size = 5000
        for (i in 0 until size) {
            origData.clear()
            streamEncoded.clear()
            normalEncoded.clear()
            for (unused in 0 until size) {
                origData.push(rng.gen())
            }
            val engine = randomEngine(rng)
            engine.encodeString(origData, normalEncoded)
            run {
                val streamEncoder = EncoderWriter.new(streamEncoded, engine)
                // Write the first i bytes, then the rest
                streamEncoder.writeAll(((origData).asSlice().subList(0, i))).unwrap()
                streamEncoder.writeAll(((origData).asSlice().subList(i, (origData).len()))).unwrap()
            }
            check(normalEncoded == fromUtf8(streamEncoded.asSlice()).unwrap())
        }
    }

    @kotlin.test.Test
    public fun encodeRandomConfigMatchesNormalEncodeReasonableInputLen() {
        // choose up to 2 * buf size, so ~half the time it'll use a full buffer
        doEncodeRandomConfigMatchesNormalEncode(BUF_SIZE * 2)
    }

    @kotlin.test.Test
    public fun encodeRandomConfigMatchesNormalEncodeTinyInputLen() {
        doEncodeRandomConfigMatchesNormalEncode(10)
    }

    @kotlin.test.Test
    public fun retryingWritesThatErrorWithInterruptedWorks() {
        var rng = threadRng()
        val origData = Vec.new()
        val streamEncoded = Vec.new()
        val normalEncoded = RustAllocString.new()
        for (unused in 0 until 1000) {
            origData.clear()
            streamEncoded.clear()
            normalEncoded.clear()
            val origLen: Int = rng.genRange(100 until 20000)
            for (unused1 in 0 until origLen) {
                origData.push(rng.gen())
            }
            // encode the normal way
            val engine = randomEngine(rng)
            engine.encodeString(origData, normalEncoded)
            // encode via the stream encoder
            run {
                val interruptRng = threadRng()
                val interruptingWriter = InterruptingWriter(w = streamEncoded, rng = interruptRng, fraction = 0.8)
                val streamEncoder = EncoderWriter.new(interruptingWriter, engine)
                var bytesConsumed = 0
                while (bytesConsumed < origLen) {
                    // use short inputs since we want to use `extra` a lot as that's what needs rollback
                    // when errors occur
                    val inputLen: Int = minOf(rng.genRange(0 until 10), origLen - bytesConsumed)
                    retryInterruptedWriteAll(streamEncoder, ((origData).asSlice().subList(bytesConsumed, bytesConsumed + inputLen))).unwrap()
                    bytesConsumed += inputLen
                }
                while (true) {
                    val res = streamEncoder.finish()
                    when (res) { is Result.Ok<*, *> -> {
                        break
                    }; is Result.Err<*, *> -> {
                        val e = res.errValue()
                        when (e.kind()) {
                            ErrorKind.Interrupted -> {
                                continue
                            }
                            else -> error("$e")
                        }
                    } }
                }
                check(origLen == bytesConsumed)
            }
            check(normalEncoded == fromUtf8(streamEncoded.asSlice()).unwrap())
        }
    }

    @kotlin.test.Test
    public fun writesThatOnlyWritePartOfInputAndSometimesInterruptProduceCorrectEncodedData() {
        var rng = threadRng()
        val origData = Vec.new()
        val streamEncoded = Vec.new()
        val normalEncoded = RustAllocString.new()
        for (unused in 0 until 1000) {
            origData.clear()
            streamEncoded.clear()
            normalEncoded.clear()
            val origLen: Int = rng.genRange(100 until 20000)
            for (unused1 in 0 until origLen) {
                origData.push(rng.gen())
            }
            // encode the normal way
            val engine = randomEngine(rng)
            engine.encodeString(origData, normalEncoded)
            // encode via the stream encoder
            run {
                val partialRng = threadRng()
                val partialWriter = PartialInterruptingWriter(w = streamEncoded, rng = partialRng, fullInputFraction = 0.1, noInterruptFraction = 0.1)
                val streamEncoder = EncoderWriter.new(partialWriter, engine)
                var bytesConsumed = 0
                while (bytesConsumed < origLen) {
                    // use at most medium-length inputs to exercise retry logic more aggressively
                    val inputLen: Int = minOf(rng.genRange(0 until 100), origLen - bytesConsumed)
                    val res = streamEncoder.write(((origData).asSlice().subList(bytesConsumed, bytesConsumed + inputLen)))
                    // retry on interrupt
                    when (res) { is Result.Ok<*, *> -> {
                        val len = res.okValue()
                        bytesConsumed += len
                    }; is Result.Err<*, *> -> {
                        val e = res.errValue()
                        when (e.kind()) {
                            ErrorKind.Interrupted -> {
                                continue
                            }
                            else -> {
                                error("should not see other errors")
                            }
                        }
                    } }
                }
                streamEncoder.finish().unwrap()
                check(origLen == bytesConsumed)
            }
            check(normalEncoded == fromUtf8(streamEncoded.asSlice()).unwrap())
        }
    }
}
