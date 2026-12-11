// port-lint: source chunked_encoder.rs
package io.github.kotlinmania.base64.chunkedencoder

import io.github.kotlinmania.base64.encode.addPadding
import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.core.mem.get
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.slice.chunks
import io.github.kotlinmania.rustlang.core.str.fromUtf8

public typealias Error = Unit

/**
 * The output mechanism for ChunkedEncoder's encoded bytes.
 */
public interface Sink<Error> {
    /**
     * Handle a chunk of encoded base64 data (as UTF-8 bytes)
     */
    public fun writeEncodedBytes(encoded: List<UByte>): Result<Unit, Error>
}

/**
 * A base64 encoder that emits encoded bytes in chunks without heap allocation.
 */
public open class ChunkedEncoder<E : Engine<Config, DecodeEstimate>, Config, DecodeEstimate>(
    public var engine: E,
) {
    public open fun <Error, S : Sink<Error>> encode(bytes: List<UByte>, sink: S): Result<Unit, Error> {
        val BUF_SIZE: Int = 1024
        val CHUNK_SIZE: Int = BUF_SIZE / 4 * 3
        val buf = MutableList(BUF_SIZE) { 0 }
        for (chunk in bytes.chunks(CHUNK_SIZE)) {
            var len = this.engine.internalEncode(chunk, buf)
            if (chunk.size != CHUNK_SIZE && this.engine.config().encodePadding()) {
                // Final, potentially partial, chunk.
                // Only need to consider if padding is needed on a partial chunk since full chunk
                // is a multiple of 3, which therefore won't be padded.
                // Pad output to multiple of four bytes if required by config.
                len += addPadding(len, buf.subList(len, buf.size))
            }
            when (val tryResult = sink.writeEncodedBytes(buf[0 until len])) {
                is Result.Ok<*, *> -> tryResult.okValue()
                is Result.Err<*, *> -> return Result.Err<Unit, Error>(tryResult.errValue())
            }
        }
        return Result.Ok<Unit, Error>(Unit)
    }

    public companion object {
        public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> new(engine: E): ChunkedEncoder<E, Config, DecodeEstimate> = ChunkedEncoder(engine = engine)
    }
}

// A really simple sink that just appends to a string
public open class StringSink(
    public var string: RustAllocString,
) : Sink<Unit> {
    public override fun writeEncodedBytes(encoded: List<UByte>): Result<Unit, Unit> {
        this.string.pushStr(fromUtf8(encoded).unwrap())
        return Result.Ok<Unit, Unit>(Unit)
    }

    public companion object {
        public fun new(s: RustAllocString): StringSink = StringSink(string = s)
    }
}
