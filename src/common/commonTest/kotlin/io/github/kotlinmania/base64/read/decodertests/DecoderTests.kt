// port-lint: tests read/decoder_tests.rs
package io.github.kotlinmania.base64.read.decodertests

import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.base64.decode.DecodeError
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.base64.read.decoder.BUF_SIZE
import io.github.kotlinmania.base64.read.decoder.DecoderReader
import io.github.kotlinmania.base64.tests.randomAlphabet
import io.github.kotlinmania.base64.tests.randomConfig
import io.github.kotlinmania.base64.tests.randomEngine
import io.github.kotlinmania.rand.RngCore
import io.github.kotlinmania.rand.rng.Rng
import io.github.kotlinmania.rand.rngs.ThreadRng
import io.github.kotlinmania.rand.threadRng
import io.github.kotlinmania.rustlang.alloc.io.read.Read
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.alloc.vec.new
import io.github.kotlinmania.rustlang.core.clone.clone
import io.github.kotlinmania.rustlang.core.io.cursor.Cursor
import io.github.kotlinmania.rustlang.core.io.error.Error
import io.github.kotlinmania.rustlang.core.io.error.ErrorKind
import io.github.kotlinmania.rustlang.core.mem.PrimitiveLayouts
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.slice.len
import io.github.kotlinmania.rustlang.core.str.len

internal fun <R : Read<R>> consumeWithShortReadsAndValidate(rng: ThreadRng, expectedBytes: List<UByte>, decoded: MutableList<UByte>, shortReader: R) {
    var totalRead = 0
    while (true) {
        check(totalRead <= expectedBytes.size) { "tr $totalRead size ${expectedBytes.size}" }
        if (totalRead == expectedBytes.size) {
            check(expectedBytes == ((decoded).subList(0, totalRead)))
            // should be done
            check(0 == shortReader.read(decoded).unwrap())
            // didn't write anything
            check(expectedBytes == ((decoded).subList(0, totalRead)))
            break
        }
        val decodeLen = rng.genRange(1 until maxOf(2, expectedBytes.size * 2))
        val read = shortReader.read(decoded.subList(totalRead, totalRead + decodeLen)).unwrap()
        totalRead += read
    }
}

/**
 * Limits how many bytes a reader will provide in each read call.
 * Useful for shaking out code that may work fine only with typical input sources that always fill
 * the buffer.
 */
public open class RandomShortRead<R : Read<R>, N : Rng>(
    public var delegate: R,
    public var rng: N,
) : Read<RandomShortRead<R, N>> {
    public override fun read(buf: MutableList<UByte>): Result<Int, Error> {
        // avoid 0 since it means EOF for non-empty buffers
        val effectiveLen = minOf(this.rng.genRange(1 until 20), buf.size)
        return this.delegate.read(buf.subList(0, effectiveLen))
    }

    public companion object
}

public open class ShortRead<R : Read<R>>(
    public var delegate: R,
    public var maxReadLen: Int,
) : Read<ShortRead<R>> {
    public override fun read(buf: MutableList<UByte>): Result<Int, Error> {
        val len = maxOf(this.maxReadLen, buf.size)
        return this.delegate.read(buf.subList(0, len))
    }

    public companion object
}

public class DecoderTestsTests {
    @kotlin.test.Test
    public fun simple() {
        val tests: List<Pair<List<UByte>, List<UByte>>> =
            listOf(
                Pair("0".encodeToByteArray().map { it.toUByte() }, "MA==".encodeToByteArray().map { it.toUByte() }),
                Pair("01".encodeToByteArray().map { it.toUByte() }, "MDE=".encodeToByteArray().map { it.toUByte() }),
                Pair("012".encodeToByteArray().map { it.toUByte() }, "MDEy".encodeToByteArray().map { it.toUByte() }),
                Pair("0123".encodeToByteArray().map { it.toUByte() }, "MDEyMw==".encodeToByteArray().map { it.toUByte() }),
                Pair("01234".encodeToByteArray().map { it.toUByte() }, "MDEyMzQ=".encodeToByteArray().map { it.toUByte() }),
                Pair("012345".encodeToByteArray().map { it.toUByte() }, "MDEyMzQ1".encodeToByteArray().map { it.toUByte() }),
                Pair("0123456".encodeToByteArray().map { it.toUByte() }, "MDEyMzQ1Ng==".encodeToByteArray().map { it.toUByte() }),
                Pair("01234567".encodeToByteArray().map { it.toUByte() }, "MDEyMzQ1Njc=".encodeToByteArray().map { it.toUByte() }),
                Pair("012345678".encodeToByteArray().map { it.toUByte() }, "MDEyMzQ1Njc4".encodeToByteArray().map { it.toUByte() }),
                Pair("0123456789".encodeToByteArray().map { it.toUByte() }, "MDEyMzQ1Njc4OQ==".encodeToByteArray().map { it.toUByte() }),
            )
        for ((textExpected, base64data) in ArrayDeque(tests)) {
            // Read n bytes at a time.
            for (n in 1 until base64data.size + 1) {
                val wrappedReader = Cursor.new(base64data)
                val decoder = DecoderReader.new(wrappedReader, STANDARD)
                // handle errors as you normally would
                val textGot = Vec.new()
                val buffer = Vec.fromElem(0u.toUByte(), n, PrimitiveLayouts.U8)
                while (true) {
                    val matchVal = decoder.read(buffer.asSlice())
                    if (matchVal !is Result.Ok) break
                    val read = matchVal.okValue()
                    if (read == 0) {
                        break
                    }
                    textGot.extendFromSlice(((buffer).asSlice().subList(0, read)))
                }
                check(textGot.asSlice() == textExpected)
            }
        }
    }

    // Make sure we error out on trailing junk.
    @kotlin.test.Test
    public fun trailingJunk() {
        val tests: List<List<UByte>> = listOf("MDEyMzQ1Njc4*!@#\$%^&".encodeToByteArray().map { it.toUByte() }, "MDEyMzQ1Njc4OQ== ".encodeToByteArray().map { it.toUByte() })
        for (base64data in ArrayDeque(tests)) {
            // Read n bytes at a time.
            for (n in 1 until base64data.size + 1) {
                val wrappedReader = Cursor.new(base64data)
                val decoder = DecoderReader.new(wrappedReader, STANDARD)
                // handle errors as you normally would
                val buffer = Vec.fromElem(0u.toUByte(), n, PrimitiveLayouts.U8)
                var sawError = false
                while (true) {
                    run {
                        val matchVal = decoder.read(buffer.asSlice())
                        when {
                            matchVal is Result.Err -> {
                                sawError = true
                                break
                            }
                            matchVal is Result.Ok && matchVal.okValue() == 0 -> {
                                break
                            }
                            matchVal is Result.Ok -> Unit
                            else -> error("unreachable")
                        }
                    }
                }
                check(sawError)
            }
        }
    }

    @kotlin.test.Test
    public fun handlesShortReadFromDelegate() {
        var rng = threadRng()
        val bytes = Vec.new()
        val b64 = RustAllocString.new()
        val decoded = Vec.new()
        for (unused in 0 until 10000) {
            bytes.clear()
            b64.clear()
            decoded.clear()
            val size = rng.genRange(0 until (10 * BUF_SIZE))
            bytes.extend(Iter.repeat(0u.toUByte()).take(size))
            bytes.truncate(size)
            run { val subSlice0 = bytes.asSlice().subList(0, size).toMutableList(); try { rng.fillBytes(subSlice0) } finally { for (subIdx0 in subSlice0.indices) bytes.set(subIdx0, subSlice0[subIdx0]) } }
            check(size == bytes.len())
            val engine = randomEngine(rng)
            engine.encodeString((bytes).asSlice(), b64)
            val wrappedReader = Cursor.new(b64.asBytes())
            val shortReader = RandomShortRead(delegate = wrappedReader, rng = rng)
            val decoder = DecoderReader.new(shortReader, engine)
            val decodedLen = decoder.readToEnd(decoded).unwrap()
            check(size == decodedLen)
            check((bytes).asSlice() == (decoded).asSlice())
        }
    }

    @kotlin.test.Test
    public fun readInShortIncrements() {
        val rng = threadRng()
        val bytes = Vec.new()
        val b64 = RustAllocString.new()
        val decoded = Vec.new<UByte>(PrimitiveLayouts.U8)
        for (unused in 0 until 10000) {
            bytes.clear()
            b64.clear()
            decoded.clear()
            val size = rng.genRange(0 until (10 * BUF_SIZE))
            bytes.extend(Iter.repeat(0u.toUByte()).take(size))
            // leave room to play around with larger buffers
            decoded.extend(Iter.repeat(0u.toUByte()).take(size * 3))
            rng.fillBytes(bytes.asSlice())
            check(size == bytes.len())
            val engine = randomEngine(rng)
            engine.encodeString((bytes).asSlice(), b64)
            val wrappedReader = Cursor.new(b64)
            val decoder = DecoderReader.new(wrappedReader, engine)
            consumeWithShortReadsAndValidate(rng, (bytes).asSlice(), decoded.asMutSlice(), decoder)
        }
    }

    @kotlin.test.Test
    public fun readInShortIncrementsWithShortDelegateReads() {
        var rng = threadRng()
        val bytes = Vec.new()
        val b64 = RustAllocString.new()
        val decoded = Vec.new<UByte>(PrimitiveLayouts.U8)
        for (unused in 0 until 10000) {
            bytes.clear()
            b64.clear()
            decoded.clear()
            val size = rng.genRange(0 until (10 * BUF_SIZE))
            bytes.extend(Iter.repeat(0u.toUByte()).take(size))
            // leave room to play around with larger buffers
            decoded.extend(Iter.repeat(0u.toUByte()).take(size * 3))
            rng.fillBytes(bytes.asSlice())
            check(size == bytes.len())
            val engine = randomEngine(rng)
            engine.encodeString((bytes).asSlice(), b64)
            val baseReader = Cursor.new(b64)
            val decoder = DecoderReader.new(baseReader, engine)
            val shortReader = RandomShortRead(delegate = decoder, rng = threadRng())
            consumeWithShortReadsAndValidate(rng, (bytes).asSlice(), decoded.asMutSlice(), shortReader)
        }
    }

    @kotlin.test.Test
    public fun reportsInvalidLastSymbolCorrectly() {
        val rng = threadRng()
        val bytes = Vec.new()
        val b64 = RustAllocString.new()
        val b64Bytes = Vec.new()
        val decoded = Vec.new()
        val bulkDecoded = Vec.new()
        for (unused in 0 until 1000) {
            bytes.clear()
            b64.clear()
            b64Bytes.clear()
            val size = rng.genRange(1 until (10 * BUF_SIZE))
            bytes.extend(Iter.repeat(0u.toUByte()).take(size))
            decoded.extend(Iter.repeat(0u.toUByte()).take(size))
            rng.fillBytes(bytes.asSlice())
            check(size == bytes.len())
            val config = randomConfig(rng)
            val alphabet = randomAlphabet(rng)
            // changing padding will cause invalid padding errors when we twiddle the last byte
            val engine = GeneralPurpose.new(alphabet, config.withEncodePadding(false))
            engine.encodeString((bytes).asSlice(), b64)
            b64Bytes.extend(b64.bytes())
            check(b64Bytes.len() == b64.len())
            // change the last character to every possible symbol. Should behave the same as bulk
            // decoding whether invalid or valid.
            for (s1 in alphabet.symbols) {
                decoded.clear()
                bulkDecoded.clear()
                // replace the last
                b64Bytes.last()!! = s1
                val bulkRes = engine.decodeVec((b64Bytes).asSlice(), bulkDecoded)
                val wrappedReader = Cursor.new((b64Bytes).asSlice())
                val decoder = DecoderReader.new(wrappedReader, engine)
                val streamRes =
                    decoder.readToEnd(decoded).map({ Unit }).mapErr({ e ->
                        e.intoInner().andThen({ e1 -> e1.downcast<DecodeError>().ok() })
                    })
                check((bulkRes.mapErr({ e -> e })).rustEquals(streamRes))
            }
        }
    }

    @kotlin.test.Test
    public fun reportsInvalidByteCorrectly() {
        val rng = threadRng()
        val bytes = Vec.new()
        val b64 = RustAllocString.new()
        val streamDecoded = Vec.new()
        val bulkDecoded = Vec.new()
        for (unused in 0 until 10000) {
            bytes.clear()
            b64.clear()
            streamDecoded.clear()
            bulkDecoded.clear()
            val size = rng.genRange(1 until (10 * BUF_SIZE))
            bytes.extend(Iter.repeat(0u.toUByte()).take(size))
            run { val subSlice0 = bytes.asSlice().subList(0, size).toMutableList(); try { rng.fillBytes(subSlice0) } finally { for (subIdx0 in subSlice0.indices) bytes.set(subIdx0, subSlice0[subIdx0]) } }
            check(size == bytes.len())
            val engine = GeneralPurpose.new(io.github.kotlinmania.base64.alphabet.STANDARD, randomConfig(rng))
            engine.encodeString((bytes).asSlice(), b64)
            // replace one byte, somewhere, with '*', which is invalid
            val badBytePos = rng.genRange(0 until b64.len())
            val b64Bytes = Vec.from(b64.bytes().toList(), PrimitiveLayouts.U8)
            b64Bytes.set(badBytePos, 42u.toUByte())
            val wrappedReader = Cursor.new(b64Bytes.clone())
            val decoder = DecoderReader.new(wrappedReader, engine)
            val readDecodeErr =
                decoder
                    .readToEnd(streamDecoded).mapErr({ e ->
                    val kind = e.kind()
                    val inner = e.intoInner().andThen({ e1 -> e1.downcast<DecodeError>().ok() })
                    inner.map({ i -> Pair(i, kind) })
                })
                    .err()
                    .andThen({ o -> o })
            val bulkDecodeErr = engine.decodeVec((b64Bytes).asSlice(), bulkDecoded).err()
            // it's tricky to predict where the invalid data's offset will be since if it's in the last
            // chunk it will be reported at the first padding location because it's treated as invalid
            // padding. So, we just check that it's the same as it is for decoding all at once.
            check(bulkDecodeErr?.let({ e -> Pair(e, ErrorKind.InvalidData) }) == readDecodeErr)
        }
    }

    @kotlin.test.Test
    public fun internalPaddingErrorWithShortReadConcatenatedTextsInvalidByteError() {
        val rng = threadRng()
        val bytes = Vec.new()
        val b64 = RustAllocString.new()
        val readerDecoded = Vec.new()
        val bulkDecoded = Vec.new()
        // encodes with padding, requires that padding be present so we don't get InvalidPadding
        // just because padding is there at all
        val engine = STANDARD
        for (unused in 0 until 10000) {
            bytes.clear()
            b64.clear()
            readerDecoded.clear()
            bulkDecoded.clear()
            // at least 2 bytes so there can be a split point between bytes
            val size = rng.genRange(2 until (10 * BUF_SIZE))
            bytes.resize(size, 0)
            run { val subSlice0 = bytes.asSlice().subList(0, size).toMutableList(); try { rng.fillBytes(subSlice0) } finally { for (subIdx0 in subSlice0.indices) bytes.set(subIdx0, subSlice0[subIdx0]) } }
            // Concatenate two valid b64s, yielding padding in the middle.
            // This avoids scenarios that are challenging to assert on, like random padding location
            // that might be InvalidLastSymbol when decoded at certain buffer sizes but InvalidByte
            // when done all at once.
            val split =
                run loopBlock0@{
                    while (true) {
                        // find a split point that will produce padding on the first part
                        val s = rng.genRange(1 until size)
                        if (s % 3 != 0) {
                            // short enough to need padding
                            return@loopBlock0 s
                        }
                    }
                    error("unreachable")
                }
            engine.encodeString(((bytes).asSlice().subList(0, split)), b64)
            check(b64.contains('=')) { "split: $split, b64: $b64" }
            b64.find('=')!!
            engine.encodeString(((bytes).asSlice().subList(split, (bytes).len())), b64)
            val b64Bytes = b64.asBytes()
            // short read to make it plausible for padding to happen on a read boundary
            val readLen = rng.genRange(1 until 10)
            val wrappedReader = ShortRead(maxReadLen = readLen, delegate = Cursor.new(b64Bytes))
            val decoder = DecoderReader.new(wrappedReader, engine)
            val readDecodeErr =
                decoder
                    .readToEnd(readerDecoded).mapErr({ e ->
                        e.intoInner().andThen({ e1 -> e1.downcast<DecodeError>().ok() }).unwrap()
                    })
                    .unwrapErr()
            val bulkDecodeErr = engine.decodeVec(b64Bytes, bulkDecoded).unwrapErr()
            check(bulkDecodeErr == readDecodeErr)
            check(DecodeError.InvalidByte(split / 3 * 4 +
                when (split % 3) {
                    1 -> 2
                    2 -> 3
                    else -> error("unreachable")
                }, PAD_BYTE) == readDecodeErr)
        }
    }

    @kotlin.test.Test
    public fun internalPaddingAnywhereError() {
        val rng = threadRng()
        val bytes = Vec.new()
        val b64 = RustAllocString.new()
        val readerDecoded = Vec.new()
        // encodes with padding, requires that padding be present so we don't get InvalidPadding
        // just because padding is there at all
        val engine = STANDARD
        for (unused in 0 until 10000) {
            bytes.clear()
            b64.clear()
            readerDecoded.clear()
            bytes.resize(10 * BUF_SIZE, 0)
            rng.fillBytes(bytes.asSlice())
            // Just shove a padding byte in there somewhere.
            // The specific error to expect is challenging to predict precisely because it
            // will vary based on the position of the padding in the quad and the read buffer
            // length, but SOMETHING should go wrong.
            engine.encodeString((bytes).asSlice(), b64)
            val b64Bytes = Vec.from(b64.asBytes())
            // put padding somewhere other than the last quad
            b64Bytes.set(rng.genRange(0 until bytes.len() - 4), PAD_BYTE)
            // short read to make it plausible for padding to happen on a read boundary
            val readLen = rng.genRange(1 until 10)
            val wrappedReader = ShortRead(maxReadLen = readLen, delegate = Cursor.new(b64Bytes))
            val decoder = DecoderReader.new(wrappedReader, engine)
            val result = decoder.readToEnd(readerDecoded)
            check(result.isErr())
        }
    }
}
