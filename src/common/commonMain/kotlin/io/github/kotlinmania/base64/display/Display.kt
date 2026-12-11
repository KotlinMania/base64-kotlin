// port-lint: source display.rs
package io.github.kotlinmania.base64.display

import io.github.kotlinmania.base64.chunkedencoder.ChunkedEncoder
import io.github.kotlinmania.base64.chunkedencoder.Sink
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.rustlang.core.fmt.Error
import io.github.kotlinmania.rustlang.core.fmt.Formatter
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.str.fromUtf8

// Enables base64'd output anywhere you might use a `Display` implementation, like a format string.
//
// ```kotlin
// import base64.display.Base64Display
// import base64.engine.generalpurpose.STANDARD
// import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
//
// val data = Vec.from(listOf(0x0, 0x1, 0x2, 0x3))
// val wrapper = Base64Display.new(data, STANDARD)
// check("base64: AAECAw==" == RustAllocString.from("base64: $wrapper"))
// ```

/**
 * A convenience wrapper for base64'ing bytes into a format string without heap allocation.
 */
public open class Base64Display<E : Engine<Config, DecodeEstimate>, Config, DecodeEstimate> internal constructor(
    public var bytes: List<UByte>,
    chunkedEncoderCtorArg: ChunkedEncoder<E, Config, DecodeEstimate>,
) {
    public var chunkedEncoder: ChunkedEncoder<E, Config, DecodeEstimate> = chunkedEncoderCtorArg
        internal set

    public open fun fmt(formatter: Formatter): Result<Unit, Error> {
        val sink = FormatterSink(f = formatter)
        return this.chunkedEncoder.encode(this.bytes, sink)
    }

    public companion object {
        public operator fun <E : Engine<Config, DecodeEstimate>, Config, DecodeEstimate> invoke(
            bytes: List<UByte>,
            chunkedEncoder: ChunkedEncoder<E, Config, DecodeEstimate>,
        ): Base64Display<E, Config, DecodeEstimate> = Base64Display<E, Config, DecodeEstimate>(
            bytes = bytes,
            chunkedEncoderCtorArg = chunkedEncoder,
        )

        /**
         * Create a `Base64Display` with the provided engine.
         */
        public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> new(bytes: List<UByte>, engine: E): Base64Display<E, Config, DecodeEstimate> = Base64Display(bytes = bytes, chunkedEncoder = ChunkedEncoder.new(engine))
    }
}

public open class FormatterSink(
    public var f: Formatter,
) : Sink<Error> {
    public override fun writeEncodedBytes(encoded: List<UByte>): Result<Unit, Error> {
        // Avoid unchecked. If max performance is needed, write your own display wrapper that uses
        // unchecked here to gain about 10-15%.
        return run {
            this.f.writeStr(fromUtf8(encoded).expect("base64 data was not utf8"))
            Result.Ok<Unit, Error>(Unit)
        }
    }

    public companion object
}
