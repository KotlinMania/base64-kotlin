// port-lint: tests write/encoder_string_writer.rs
package io.github.kotlinmania.base64.write.encoderstringwriter

import io.github.kotlinmania.base64.tests.randomEngine
import io.github.kotlinmania.rand.Rng
import io.github.kotlinmania.rand.rngs.threadRng
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.alloc.vec.Vec
import io.github.kotlinmania.rustlang.alloc.vec.new
import io.github.kotlinmania.rustlang.core.cmp.min
import io.github.kotlinmania.rustlang.core.slice.len
import io.github.kotlinmania.rustlang.core.str.len

public class EncoderStringWriterInlineTests {
    @kotlin.test.Test
    public fun everyPossibleSplitOfInput() {
        val rng = threadRng()
        val origData = Vec.new()
        val normalEncoded = RustAllocString.new()
        val size = 5000
        for (i in 0 until size) {
            origData.clear()
            normalEncoded.clear()
            origData.resize(size, 0)
            rng.fill(origData.asSlice())
            val engine = randomEngine(rng)
            engine.encodeString(origData, normalEncoded)
            val streamEncoder = EncoderStringWriter.new(engine)
            // Write the first i bytes, then the rest
            streamEncoder.writeAll(((origData).asSlice().subList(0, i))).unwrap()
            streamEncoder.writeAll(((origData).asSlice().subList(i, (origData).len()))).unwrap()
            val streamEncoded = streamEncoder.intoInner()
            check(normalEncoded == streamEncoded)
        }
    }

    @kotlin.test.Test
    public fun incrementalWrites() {
        val rng = threadRng()
        val origData = Vec.new()
        val normalEncoded = RustAllocString.new()
        val size = 5000
        for (unused in 0 until size) {
            origData.clear()
            normalEncoded.clear()
            origData.resize(size, 0)
            rng.fill(origData.asSlice())
            val engine = randomEngine(rng)
            engine.encodeString(origData, normalEncoded)
            val streamEncoder = EncoderStringWriter.new(engine)
            // write small nibbles of data
            var offset = 0
            while (offset < size) {
                val nibbleSize = min(rng.genRange(0..64), size - offset)
                val len = streamEncoder.write(((origData).asSlice().subList(offset, offset + nibbleSize))).unwrap()
                offset += len
            }
            val streamEncoded = streamEncoder.intoInner()
            check(normalEncoded == streamEncoded)
        }
    }
}
