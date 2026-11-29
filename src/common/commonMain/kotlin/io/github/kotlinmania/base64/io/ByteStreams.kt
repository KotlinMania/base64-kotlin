package io.github.kotlinmania.base64.io

import io.github.kotlinmania.base64.Base64Exception
import io.github.kotlinmania.base64.DecodeError
import io.github.kotlinmania.rustlang.core.fmt.DebugStruct

public enum class StreamErrorKind {
    Interrupted,
    InvalidData,
    Other,
}

public class StreamError(
    public val kind: StreamErrorKind,
    public val message: String,
    public val decodeError: DecodeError? = null,
) {
    public fun fmt(f: StringBuilder) {
        f.append(message)
    }

    public fun debugFmt(f: StringBuilder) {
        DebugStruct(f, "StreamError")
            .field("kind", kind)
            .field("message", message)
            .field("decodeError", decodeError)
            .finish()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StreamError) return false
        return kind == other.kind && message == other.message && decodeError == other.decodeError
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + message.hashCode()
        result = 31 * result + (decodeError?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String = message
}

/** Outcome of a streaming byte count operation ([ByteReader.read] or [ByteWriter.write]). */
public class StreamIoCountResult internal constructor(
    public val value: Int?,
    public val error: StreamError?,
) {
    init {
        require((value == null) != (error == null)) {
            "StreamIoCountResult must carry exactly one of value or error"
        }
    }

    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun getOrNull(): Int? = value

    public fun errorOrNull(): StreamError? = error

    public fun exceptionOrNull(): StreamError? = error

    public fun getOrThrow(): Int {
        val currentValue = value
        if (currentValue != null) return currentValue
        val err = checkNotNull(error)
        throw Base64Exception(err.toString(), err)
    }

    public fun unwrap(): Int = getOrThrow()

    public fun unwrapErr(): StreamError =
        error ?: throw IllegalStateException("called unwrapErr on a successful StreamIoCountResult: $value")

    internal inline fun getOrElse(onFailure: (StreamError) -> Int): Int {
        val currentValue = value
        if (currentValue != null) return currentValue
        return onFailure(checkNotNull(error))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StreamIoCountResult) return false
        return value == other.value && error == other.error
    }

    override fun hashCode(): Int = 31 * (value ?: 0) + (error?.hashCode() ?: 0)

    override fun toString(): String = if (value != null) "Ok($value)" else "Err($error)"

    public companion object {
        public fun ok(value: Int): StreamIoCountResult = StreamIoCountResult(value, null)

        public fun failure(error: StreamError): StreamIoCountResult = StreamIoCountResult(null, error)
    }
}

/** Outcome of a unit streaming I/O operation ([ByteWriter.flush] or `EncoderWriter.close`). */
public class StreamIoUnitResult internal constructor(
    public val error: StreamError?,
) {
    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun errorOrNull(): StreamError? = error

    public fun exceptionOrNull(): StreamError? = error

    public fun getOrThrow() {
        val err = error
        if (err != null) {
            throw Base64Exception(err.toString(), err)
        }
    }

    public fun unwrap() {
        getOrThrow()
    }

    public fun unwrapErr(): StreamError =
        error ?: throw IllegalStateException("called unwrapErr on a successful StreamIoUnitResult")

    internal inline fun getOrElse(onFailure: (StreamError) -> Unit) {
        val err = error
        if (err != null) {
            onFailure(err)
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StreamIoUnitResult) return false
        return error == other.error
    }

    override fun hashCode(): Int = error?.hashCode() ?: 0

    override fun toString(): String = if (error == null) "Ok(())" else "Err($error)"

    public companion object {
        public fun ok(): StreamIoUnitResult = StreamIoUnitResult(null)

        public fun failure(error: StreamError): StreamIoUnitResult = StreamIoUnitResult(error)
    }
}

public interface ByteReader {
    public fun read(
        buffer: ByteArray,
        offset: Int = 0,
        length: Int = buffer.size - offset,
    ): StreamIoCountResult
}

public interface ByteWriter {
    public fun write(
        buffer: ByteArray,
        offset: Int = 0,
        length: Int = buffer.size - offset,
    ): StreamIoCountResult

    public fun flush(): StreamIoUnitResult = StreamIoUnitResult.ok()
}

public class ByteArrayReader(
    private val bytes: ByteArray,
) : ByteReader {
    private var offset: Int = 0

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): StreamIoCountResult {
        require(offset >= 0)
        require(length >= 0)
        require(offset + length <= buffer.size)

        if (length == 0) {
            return StreamIoCountResult.ok(0)
        }

        val copied = minOf(length, bytes.size - this.offset)
        if (copied <= 0) {
            return StreamIoCountResult.ok(0)
        }

        bytes.copyInto(buffer, offset, this.offset, this.offset + copied)
        this.offset += copied
        return StreamIoCountResult.ok(copied)
    }
}

public class MutableByteArrayWriter : ByteWriter {
    private val bytes = mutableListOf<Byte>()

    override fun write(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): StreamIoCountResult {
        require(offset >= 0)
        require(length >= 0)
        require(offset + length <= buffer.size)

        for (index in offset until offset + length) {
            bytes.add(buffer[index])
        }
        return StreamIoCountResult.ok(length)
    }

    public fun toByteArray(): ByteArray = bytes.toByteArray()
}
