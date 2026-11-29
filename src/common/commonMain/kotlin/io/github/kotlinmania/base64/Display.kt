// port-lint: source display.rs
package io.github.kotlinmania.base64

import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurpose
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeConfig
import io.github.kotlinmania.base64.engine.generalpurpose.GeneralPurposeEstimate
import io.github.kotlinmania.rustlang.core.fmt.Error as FmtError

/** Outcome of formatting a [Base64Display] into a [StringBuilder]. */
public class FormatResult internal constructor(
    public val failed: Boolean = false,
) {
    public val isSuccess: Boolean
        get() = !failed

    public val isFailure: Boolean
        get() = failed

    public fun isOk(): Boolean = !failed

    public fun isErr(): Boolean = failed

    public fun getOrThrow() {
        if (failed) {
            val fmtError = FmtError()
            throw Base64Exception(fmtError.toString(), fmtError)
        }
    }

    public fun unwrap() {
        getOrThrow()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FormatResult) return false
        return failed == other.failed
    }

    override fun hashCode(): Int = failed.hashCode()

    override fun toString(): String = if (!failed) "Ok(())" else "Err(Error)"

    public companion object {
        public fun ok(): FormatResult = FormatResult(failed = false)

        public fun err(): FormatResult = FormatResult(failed = true)
    }
}

/**
 * A convenience wrapper for rendering bytes as base64 text without manually allocating the encoded
 * string first.
 */
// generic by design: parameterized by Engine's Config and DecodeEstimate types.
public class Base64Display<C : Config, D : DecodeEstimate>(
    private val bytes: ByteArray,
    engine: Engine<C, D>,
) {
    private val chunkedEncoder: ChunkedEncoder<C, D> = ChunkedEncoder(engine)

    public fun fmt(formatter: StringBuilder): FormatResult {
        val sink = FormatterSink(formatter)
        val outcome = chunkedEncoder.encode(bytes, sink)
        return if (outcome.isSuccess) FormatResult.ok() else FormatResult.err()
    }

    override fun toString(): String {
        val output = StringBuilder()
        fmt(output).getOrThrow()
        return output.toString()
    }

    public companion object {
        public fun <C : Config, D : DecodeEstimate> new(
            bytes: ByteArray,
            engine: Engine<C, D>,
        ): Base64Display<C, D> = Base64Display(bytes, engine)

        public fun forGeneralPurpose(
            bytes: ByteArray,
            engine: GeneralPurpose,
        ): Base64Display<GeneralPurposeConfig, GeneralPurposeEstimate> = Base64Display(bytes, engine)
    }
}

internal class FormatterSink(
    private val formatter: StringBuilder,
) : Sink {
    override fun writeEncodedBytes(encoded: ByteArray): SinkWriteResult {
        formatter.append(encoded.decodeToString(throwOnInvalidSequence = true))
        return SinkWriteResult.ok()
    }
}
