// port-lint: source write/encoder_string_writer.rs
package io.github.kotlinmania.base64.write.encoderstringwriter

import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.write.encoder.EncoderWriter
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.core.io.error.Error
import io.github.kotlinmania.rustlang.core.io.write.Write
import io.github.kotlinmania.rustlang.core.mem.NativeHandleTypeLayout
import io.github.kotlinmania.rustlang.core.mem.TransparentTypeLayout
import io.github.kotlinmania.rustlang.core.mem.TypeLayout
import io.github.kotlinmania.rustlang.core.mem.allocateNativeCell
import io.github.kotlinmania.rustlang.core.ptr.MutPtr
import io.github.kotlinmania.rustlang.core.ptr.mutptr.write
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.str.fromUtf8

/**
 * A `Write` implementation that base64-encodes data using the provided config and accumulates the
 * resulting base64 utf8 `String` in a [StrConsumer] implementation (typically `String`), which is
 * then exposed via `intoInner()`.
 *
 * # Examples
 *
 * Buffer base64 in a new String:
 *
 * ```kotlin
 * import base64.engine.generalPurpose
 * import base64.engine.generalpurpose.STANDARD
 * import base64.write.EncoderStringWriter
 * import io.github.kotlinmania.rustlang.core.io.write.Write
 *
 * var enc = EncoderStringWriter.new(STANDARD)
 * enc.writeAll("asdf".encodeToByteArray()).unwrap()
 * // get the resulting String
 * val b64String = enc.intoInner()
 * check("YXNkZg==" == b64String)
 * ```
 *
 * Or, append to an existing `String`, which implements `StrConsumer`:
 *
 * ```kotlin
 * import base64.engine.generalPurpose
 * import base64.engine.generalpurpose.STANDARD
 * import base64.write.EncoderStringWriter
 * import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
 * import io.github.kotlinmania.rustlang.core.io.write.Write
 *
 * var buf = RustAllocString.from("base64: ")
 * var enc = EncoderStringWriter.fromConsumer(buf, STANDARD)
 * enc.writeAll("asdf".encodeToByteArray()).unwrap()
 * // release the reference on buf
 * enc.intoInner()
 * check("base64: YXNkZg==" == buf)
 * ```
 *
 * # Performance
 *
 * Because it has to validate that the base64 is UTF-8, it is about 80% as fast as writing plain
 * bytes to a `io.Write`.
 */
public open class EncoderStringWriter<E : Engine<Config, DecodeEstimate>, S : StrConsumer, Config, DecodeEstimate> internal constructor(
    public val fieldStorage: MutPtr,
    public val fieldLayout: TypeLayout<EncoderWriter<E, Utf8SingleCodeUnitWriter<S>, Config, DecodeEstimate>> = NativeHandleTypeLayout(),
) : Write<EncoderStringWriter<E, S, Config, DecodeEstimate>> {
    public var encoder: EncoderWriter<E, Utf8SingleCodeUnitWriter<S>, Config, DecodeEstimate>
        get() = fieldLayout.readNative(fieldStorage.rawAddress)
        internal set(value) { fieldLayout.writeNative(fieldStorage.rawAddress, value) }

    internal constructor(encoder: EncoderWriter<E, Utf8SingleCodeUnitWriter<S>, Config, DecodeEstimate>, fieldLayout: TypeLayout<EncoderWriter<E, Utf8SingleCodeUnitWriter<S>, Config, DecodeEstimate>> = NativeHandleTypeLayout()) : this(allocateNativeCell(encoder, fieldLayout), fieldLayout)

    public fun pointerLayout(): TypeLayout<EncoderStringWriter<E, S, Config, DecodeEstimate>> = TransparentTypeLayout(fieldLayout, { ptr, layout -> EncoderStringWriter<E, S, Config, DecodeEstimate>(ptr, layout) }, { it.encoder })

    /**
     * Encode all remaining buffered data, including any trailing incomplete input triples and
     * associated padding.
     *
     * Returns the base64-encoded form of the accumulated written data.
     */
    public open fun intoInner(): S = this.encoder.finish().expect("Writing to a consumer should never fail").strConsumer

    public override fun write(buf: List<UByte>): Result<Int, Error> = this.encoder.write(buf)

    public override fun flush(): Result<Unit, Error> = this.encoder.flush()

    public companion object {
        public operator fun <E : Engine<Config, DecodeEstimate>, S : StrConsumer, Config, DecodeEstimate> invoke(encoder: EncoderWriter<E, Utf8SingleCodeUnitWriter<S>, Config, DecodeEstimate>, fieldLayout: TypeLayout<EncoderWriter<E, Utf8SingleCodeUnitWriter<S>, Config, DecodeEstimate>> = NativeHandleTypeLayout()): EncoderStringWriter<E, S, Config, DecodeEstimate> = EncoderStringWriter<E, S, Config, DecodeEstimate>(encoder, fieldLayout)

        public fun <E : Engine<Config, DecodeEstimate>, S : StrConsumer, Config, DecodeEstimate> fromFieldStorage(fieldStorage: MutPtr, fieldLayout: TypeLayout<EncoderWriter<E, Utf8SingleCodeUnitWriter<S>, Config, DecodeEstimate>> = NativeHandleTypeLayout()): EncoderStringWriter<E, S, Config, DecodeEstimate> = EncoderStringWriter<E, S, Config, DecodeEstimate>(fieldStorage, fieldLayout)

        /**
         * Create a EncoderStringWriter that will append to the provided `StrConsumer`.
         */
        public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>, S : StrConsumer> fromConsumer(strConsumer: S, engine: E, fieldLayout: TypeLayout<EncoderWriter<E, Utf8SingleCodeUnitWriter<S>, Config, DecodeEstimate>> = NativeHandleTypeLayout()): EncoderStringWriter<E, S, Config, DecodeEstimate> = EncoderStringWriter(encoder = EncoderWriter.new(Utf8SingleCodeUnitWriter(strConsumer = strConsumer), engine), fieldLayout = fieldLayout)
    }
}

/**
 * Create a EncoderStringWriter that will encode into a new `String` with the provided config.
 */
public fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> EncoderStringWriter.Companion.new(engine: E, fieldLayout: TypeLayout<EncoderWriter<E, Utf8SingleCodeUnitWriter<RustAllocString>, Config, DecodeEstimate>> = NativeHandleTypeLayout()): EncoderStringWriter<E, RustAllocString, Config, DecodeEstimate> = EncoderStringWriter.fromConsumer(RustAllocString.new(), engine, fieldLayout = fieldLayout)

/**
 * An abstraction around consuming `String`s produced by base64 encoding.
 */
public interface StrConsumer {
    /**
     * Consume the base64 encoded data in `buf`
     */
    public fun consume(buf: String)
}

/**
 * Pushes the str onto the end of the String
 */
public fun RustAllocString.consume(buf: String) {
    this.pushStr(buf)
}

/**
 * A `Write` that only can handle bytes that are valid single-byte UTF-8 code units.
 *
 * This is safe because we only use it when writing base64, which is always valid UTF-8.
 */
public open class Utf8SingleCodeUnitWriter<S : StrConsumer>(
    public var strConsumer: S,
) : Write<Utf8SingleCodeUnitWriter<S>> {
    public override fun write(buf: List<UByte>): Result<Int, Error> {
        // Because we expect all input to be valid utf-8 individual bytes, we can encode any buffer
        // length
        val s = fromUtf8(buf).expect("Input must be valid UTF-8")
        this.strConsumer.consume(s)
        return Result.Ok<Int, Error>(buf.size)
    }

    public override fun flush(): Result<Unit, Error> {
        // no op
        return Result.Ok<Unit, Error>(Unit)
    }

    public companion object
}
