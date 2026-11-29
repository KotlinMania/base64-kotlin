// port-lint: source decode.rs
package io.github.kotlinmania.base64

import io.github.kotlinmania.base64.engine.Config
import io.github.kotlinmania.base64.engine.DecodeEstimate
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.rustlang.core.fmt.DebugTuple

/** Errors that can occur while decoding. */
public sealed class DecodeError {
    public abstract val message: String

    /**
     * An invalid byte was found in the input. The offset and offending byte are provided.
     *
     * Padding characters (`=`) interspersed in the encoded form are invalid, as they may only
     * be present as the last 0-2 bytes of input.
     *
     * This error may also indicate that extraneous trailing input bytes are present, causing
     * otherwise valid padding to no longer be the last bytes of input.
     */
    public data class InvalidByte(
        public val index: Int,
        public val byte: Byte,
    ) : DecodeError() {
        override val message: String
            get() = "Invalid symbol ${byte.toInt() and 0xFF}, offset $index."

        override fun toString(): String = message
    }

    /**
     * The length of the input, as measured in valid base64 symbols, is invalid.
     * There must be 2-4 symbols in the last input quad.
     */
    public data class InvalidLength(
        public val len: Int,
    ) : DecodeError() {
        override val message: String
            get() = "Invalid input length: $len"

        override fun toString(): String = message
    }

    /**
     * The last non-padding input symbol's encoded 6 bits have nonzero bits that will be discarded.
     * This is indicative of corrupted or truncated Base64.
     * Unlike [InvalidByte], which reports symbols that aren't in the alphabet,
     * this error is for symbols that are in the alphabet but represent nonsensical encodings.
     */
    public data class InvalidLastSymbol(
        public val index: Int,
        public val byte: Byte,
    ) : DecodeError() {
        override val message: String
            get() = "Invalid last symbol ${byte.toInt() and 0xFF}, offset $index."

        override fun toString(): String = message
    }

    /**
     * The nature of the padding was not as configured: absent or incorrect when it must be
     * canonical, or present when it must be absent, etc.
     */
    public data object InvalidPadding : DecodeError() {
        override val message: String = "Invalid padding"

        override fun toString(): String = message
    }

    public fun clone(): DecodeError =
        when (this) {
            is InvalidByte -> copy()
            is InvalidLength -> copy()
            is InvalidLastSymbol -> copy()
            InvalidPadding -> InvalidPadding
        }

    public fun fmt(f: StringBuilder) {
        f.append(message)
    }

    public fun debugFmt(f: StringBuilder) {
        when (this) {
            is InvalidByte -> DebugTuple(f, "InvalidByte").field(index).field(byte.toInt() and 0xFF).finish()
            is InvalidLength -> DebugTuple(f, "InvalidLength").field(len).finish()
            is InvalidLastSymbol -> DebugTuple(f, "InvalidLastSymbol").field(index).field(byte.toInt() and 0xFF).finish()
            InvalidPadding -> DebugTuple(f, "InvalidPadding").finish()
        }
    }

    override fun toString(): String = message
}

/** Errors that can occur while decoding into a slice. */
public sealed class DecodeSliceError {
    public abstract val message: String

    public open val cause: DecodeError?
        get() = null

    /** A [DecodeError] occurred. */
    public data class DecodeErrorVariant(
        public val error: DecodeError,
    ) : DecodeSliceError() {
        override val message: String
            get() = "DecodeError: $error"

        override val cause: DecodeError
            get() = error

        override fun toString(): String = message
    }

    /** The provided slice is too small. */
    public data object OutputSliceTooSmall : DecodeSliceError() {
        override val message: String = "Output slice too small"

        override fun toString(): String = message
    }

    public fun source(): DecodeError? = cause

    public fun clone(): DecodeSliceError =
        when (this) {
            is DecodeErrorVariant -> DecodeErrorVariant(error.clone())
            OutputSliceTooSmall -> OutputSliceTooSmall
        }

    public fun fmt(f: StringBuilder) {
        f.append(message)
    }

    public fun debugFmt(f: StringBuilder) {
        when (this) {
            is DecodeErrorVariant -> {
                val innerDebug = StringBuilder()
                error.debugFmt(innerDebug)
                DebugTuple(f, "DecodeError").field(innerDebug).finish()
            }
            OutputSliceTooSmall -> DebugTuple(f, "OutputSliceTooSmall").finish()
        }
    }

    override fun toString(): String = message

    public companion object {
        /** Lift a [DecodeError] into a [DecodeSliceError]. */
        public fun fromDecodeError(e: DecodeError): DecodeSliceError = DecodeErrorVariant(e)

        /** Lift a [DecodeError] into a [DecodeSliceError]. */
        public fun from(e: DecodeError): DecodeSliceError = fromDecodeError(e)
    }
}

/**
 * Growable byte buffer used by [Engine.decodeVec] and [decodeEngineVec], corresponding to a
 * dynamically sized byte vector without exposing mutable stdlib collection wrappers across ABI
 * boundaries.
 */
public class ByteVec internal constructor(
    private var data: ByteArray,
    private var length: Int,
) {
    public constructor() : this(ByteArray(0), 0)

    public constructor(initialCapacity: Int) : this(
        ByteArray(requireNotNull(initialCapacity.takeIf { it >= 0 }) { "initialCapacity must be non-negative" }),
        0,
    )

    public val size: Int
        get() = length

    public fun len(): Int = length

    public fun isEmpty(): Boolean = length == 0

    public fun isNotEmpty(): Boolean = length > 0

    public operator fun get(index: Int): Byte {
        if (index < 0 || index >= length) {
            throw IndexOutOfBoundsException("index $index out of bounds for length $length")
        }
        return data[index]
    }

    public operator fun set(index: Int, value: Byte) {
        if (index < 0 || index >= length) {
            throw IndexOutOfBoundsException("index $index out of bounds for length $length")
        }
        data[index] = value
    }

    public fun push(value: Byte) {
        ensureCapacity(length + 1)
        data[length] = value
        length += 1
    }

    public fun add(value: Byte) {
        push(value)
    }

    public fun extendFromSlice(
        bytes: ByteArray,
        offset: Int = 0,
        count: Int = bytes.size - offset,
    ) {
        require(offset >= 0 && count >= 0 && offset + count <= bytes.size)
        if (count == 0) return
        ensureCapacity(length + count)
        bytes.copyInto(data, length, offset, offset + count)
        length += count
    }

    public fun addAll(bytes: ByteArray) {
        extendFromSlice(bytes)
    }

    public fun addAll(other: ByteVec) {
        if (other.length == 0) return
        ensureCapacity(length + other.length)
        other.data.copyInto(data, length, 0, other.length)
        length += other.length
    }

    public fun resize(newLen: Int, value: Byte) {
        require(newLen >= 0) { "newLen must be non-negative" }
        if (newLen > length) {
            ensureCapacity(newLen)
            data.fill(value, length, newLen)
        }
        length = newLen
    }

    public fun truncate(len: Int) {
        if (len in 0 until length) {
            length = len
        }
    }

    public fun clear() {
        length = 0
    }

    public fun toByteArray(): ByteArray = data.copyOf(length)

    public fun toList(): List<Byte> = data.copyOf(length).toList()

    private fun ensureCapacity(minCapacity: Int) {
        if (minCapacity < 0) {
            throw IllegalStateException("Overflow when calculating output buffer length")
        }
        if (minCapacity <= data.size) return
        val doubled = if (data.isEmpty()) 16 else data.size.coerceAtMost(Int.MAX_VALUE / 2) * 2
        val newCapacity = maxOf(doubled, minCapacity)
        data = data.copyOf(newCapacity)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ByteVec) return false
        if (length != other.length) return false
        for (i in 0 until length) {
            if (data[i] != other.data[i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = 1
        for (i in 0 until length) {
            result = 31 * result + data[i]
        }
        return result
    }

    override fun toString(): String = toList().toString()

    public companion object {
        public fun new(): ByteVec = ByteVec()

        public fun withCapacity(capacity: Int): ByteVec = ByteVec(capacity)

        public fun fromBytes(bytes: ByteArray): ByteVec = ByteVec(bytes.copyOf(), bytes.size)
    }
}

/** Outcome of decoding Base64 into a newly allocated [ByteArray]. */
public class DecodeBytesResult internal constructor(
    public val value: ByteArray?,
    public val error: DecodeError?,
) {
    init {
        require((value == null) != (error == null)) {
            "DecodeBytesResult must carry exactly one of value or error"
        }
    }

    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun getOrNull(): ByteArray? = value

    public fun errorOrNull(): DecodeError? = error

    public fun exceptionOrNull(): DecodeError? = error

    public fun getOrThrow(): ByteArray {
        val currentValue = value
        if (currentValue != null) return currentValue
        val err = checkNotNull(error)
        throw Base64Exception(err.toString(), err)
    }

    public fun unwrap(): ByteArray = getOrThrow()

    public fun unwrapErr(): DecodeError =
        error ?: throw IllegalStateException("called unwrapErr on a successful DecodeBytesResult")

    internal inline fun getOrElse(onFailure: (DecodeError) -> ByteArray): ByteArray {
        val currentValue = value
        if (currentValue != null) return currentValue
        return onFailure(checkNotNull(error))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodeBytesResult) return false
        val bytesEqual =
            when {
                value != null && other.value != null -> value.contentEquals(other.value)
                else -> value === other.value
            }
        return bytesEqual && error == other.error
    }

    override fun hashCode(): Int {
        var result = value?.contentHashCode() ?: 0
        result = 31 * result + (error?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        if (value != null) "Ok(${value.contentToString()})" else "Err($error)"

    public companion object {
        public fun ok(value: ByteArray): DecodeBytesResult = DecodeBytesResult(value, null)

        public fun failure(error: DecodeError): DecodeBytesResult = DecodeBytesResult(null, error)
    }
}

/** Outcome of decoding Base64 into a caller-supplied [ByteArray] slice. */
public class DecodeSliceResult internal constructor(
    public val value: Int?,
    public val error: DecodeSliceError?,
) {
    init {
        require((value == null) != (error == null)) {
            "DecodeSliceResult must carry exactly one of value or error"
        }
    }

    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun getOrNull(): Int? = value

    public fun errorOrNull(): DecodeSliceError? = error

    public fun exceptionOrNull(): DecodeSliceError? = error

    public fun getOrThrow(): Int {
        val currentValue = value
        if (currentValue != null) return currentValue
        val err = checkNotNull(error)
        throw Base64Exception(err.toString(), err)
    }

    public fun unwrap(): Int = getOrThrow()

    public fun unwrapErr(): DecodeSliceError =
        error ?: throw IllegalStateException("called unwrapErr on a successful DecodeSliceResult: $value")

    internal inline fun getOrElse(onFailure: (DecodeSliceError) -> Int): Int {
        val currentValue = value
        if (currentValue != null) return currentValue
        return onFailure(checkNotNull(error))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodeSliceResult) return false
        return value == other.value && error == other.error
    }

    override fun hashCode(): Int = 31 * (value ?: 0) + (error?.hashCode() ?: 0)

    override fun toString(): String = if (value != null) "Ok($value)" else "Err($error)"

    public companion object {
        public fun ok(value: Int): DecodeSliceResult = DecodeSliceResult(value, null)

        public fun failure(error: DecodeSliceError): DecodeSliceResult = DecodeSliceResult(null, error)
    }
}

/** Outcome of unchecked-length Base64 decoding into a caller-supplied [ByteArray] slice. */
public class DecodeCountResult internal constructor(
    public val value: Int?,
    public val error: DecodeError?,
) {
    init {
        require((value == null) != (error == null)) {
            "DecodeCountResult must carry exactly one of value or error"
        }
    }

    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun getOrNull(): Int? = value

    public fun errorOrNull(): DecodeError? = error

    public fun exceptionOrNull(): DecodeError? = error

    public fun getOrThrow(): Int {
        val currentValue = value
        if (currentValue != null) return currentValue
        val err = checkNotNull(error)
        throw Base64Exception(err.toString(), err)
    }

    public fun unwrap(): Int = getOrThrow()

    public fun unwrapErr(): DecodeError =
        error ?: throw IllegalStateException("called unwrapErr on a successful DecodeCountResult: $value")

    internal inline fun getOrElse(onFailure: (DecodeError) -> Int): Int {
        val currentValue = value
        if (currentValue != null) return currentValue
        return onFailure(checkNotNull(error))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodeCountResult) return false
        return value == other.value && error == other.error
    }

    override fun hashCode(): Int = 31 * (value ?: 0) + (error?.hashCode() ?: 0)

    override fun toString(): String = if (value != null) "Ok($value)" else "Err($error)"

    public companion object {
        public fun ok(value: Int): DecodeCountResult = DecodeCountResult(value, null)

        public fun failure(error: DecodeError): DecodeCountResult = DecodeCountResult(null, error)
    }
}

/** Outcome of appending decoded Base64 bytes into a [ByteVec]. */
public class DecodeVecResult internal constructor(
    public val error: DecodeError?,
) {
    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun errorOrNull(): DecodeError? = error

    public fun exceptionOrNull(): DecodeError? = error

    public fun getOrThrow() {
        val err = error
        if (err != null) {
            throw Base64Exception(err.toString(), err)
        }
    }

    public fun unwrap() {
        getOrThrow()
    }

    public fun unwrapErr(): DecodeError =
        error ?: throw IllegalStateException("called unwrapErr on a successful DecodeVecResult")

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodeVecResult) return false
        return error == other.error
    }

    override fun hashCode(): Int = error?.hashCode() ?: 0

    override fun toString(): String = if (error == null) "Ok(())" else "Err($error)"

    public companion object {
        public fun ok(): DecodeVecResult = DecodeVecResult(null)

        public fun failure(error: DecodeError): DecodeVecResult = DecodeVecResult(error)
    }
}

/**
 * Decode base64 using the standard engine.
 *
 * See [Engine.decode].
 */
public fun decode(input: ByteArray): DecodeBytesResult = STANDARD.decode(input)

/**
 * Decode octets using the specified [Engine].
 *
 * See [Engine.decode].
 */
public fun <C : Config, D : DecodeEstimate> decodeEngine(
    input: ByteArray,
    engine: Engine<C, D>,
): DecodeBytesResult = engine.decode(input)

/**
 * Decode octets into [buffer] using the specified [Engine].
 *
 * See [Engine.decodeVec].
 */
public fun <C : Config, D : DecodeEstimate> decodeEngineVec(
    input: ByteArray,
    buffer: ByteVec,
    engine: Engine<C, D>,
): DecodeVecResult = engine.decodeVec(input, buffer)

/**
 * Decode the input into the provided output slice.
 *
 * See [Engine.decodeSlice].
 */
public fun <C : Config, D : DecodeEstimate> decodeEngineSlice(
    input: ByteArray,
    output: ByteArray,
    engine: Engine<C, D>,
): DecodeSliceResult = engine.decodeSlice(input, output)

/**
 * Returns a conservative estimate of the decoded size of [encodedLen] base64 symbols, rounded up
 * to the next group of 3 decoded bytes.
 *
 * The resulting length will be a safe choice for the size of a decode buffer, but may have up to
 * 2 trailing bytes that won't end up being needed.
 */
public fun decodedLenEstimate(encodedLen: Int): Int =
    STANDARD
        .internalDecodedLenEstimate(encodedLen)
        .decodedLenEstimate()
