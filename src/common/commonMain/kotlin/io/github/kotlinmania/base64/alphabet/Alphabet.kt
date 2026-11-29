// port-lint: source alphabet.rs
// Provides [Alphabet] and constants for alphabets commonly used in the wild.

package io.github.kotlinmania.base64.alphabet

import io.github.kotlinmania.base64.Base64Exception
import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.rustlang.core.fmt.DebugStruct
import io.github.kotlinmania.rustlang.core.fmt.DebugTuple

private const val ALPHABET_SIZE: Int = 64

/**
 * Outcome of constructing an [Alphabet] from a [String].
 */
public class AlphabetParseResult internal constructor(
    public val value: Alphabet?,
    public val error: ParseAlphabetError?,
) {
    init {
        require((value == null) != (error == null)) {
            "AlphabetParseResult must carry exactly one of value or error"
        }
    }

    public val isSuccess: Boolean
        get() = error == null

    public val isFailure: Boolean
        get() = error != null

    public fun isOk(): Boolean = error == null

    public fun isErr(): Boolean = error != null

    public fun getOrNull(): Alphabet? = value

    public fun errorOrNull(): ParseAlphabetError? = error

    public fun exceptionOrNull(): ParseAlphabetError? = error

    public fun getOrThrow(): Alphabet {
        val currentValue = value
        if (currentValue != null) return currentValue
        val err = checkNotNull(error)
        throw Base64Exception(err.toString(), err)
    }

    public fun unwrap(): Alphabet = getOrThrow()

    public fun unwrapErr(): ParseAlphabetError =
        error ?: throw IllegalStateException("called unwrapErr on a successful AlphabetParseResult: $value")

    internal inline fun getOrElse(onFailure: (ParseAlphabetError) -> Alphabet): Alphabet {
        val currentValue = value
        if (currentValue != null) return currentValue
        return onFailure(checkNotNull(error))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AlphabetParseResult) return false
        return value == other.value && error == other.error
    }

    override fun hashCode(): Int {
        var result = value?.hashCode() ?: 0
        result = 31 * result + (error?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        if (value != null) "Ok($value)" else "Err($error)"

    public companion object {
        public fun ok(value: Alphabet): AlphabetParseResult = AlphabetParseResult(value, null)

        public fun failure(error: ParseAlphabetError): AlphabetParseResult = AlphabetParseResult(null, error)
    }
}

/**
 * An alphabet defines the 64 ASCII characters (symbols) used for base64.
 *
 * Common alphabets are provided as constants, and custom alphabets
 * can be made via [Alphabet.new] or the [Alphabet.tryFrom] companion.
 *
 * # Examples
 *
 * Building and using a custom Alphabet:
 *
 * ```kotlin
 * val custom = Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").getOrThrow()
 *
 * val engine = GeneralPurpose(custom, PAD)
 * ```
 *
 * Building a top-level constant:
 *
 * ```kotlin
 * import io.github.kotlinmania.base64.alphabet.Alphabet
 *
 * val CUSTOM: Alphabet =
 *     Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").getOrThrow()
 * ```
 *
 * Building lazily:
 *
 * ```kotlin
 * import io.github.kotlinmania.base64.alphabet.Alphabet
 *
 * val CUSTOM: Alphabet by lazy {
 *     Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").getOrThrow()
 * }
 * ```
 */
// Lifted from upstream attributes: derives Clone, Debug, Eq, PartialEq.
public class Alphabet internal constructor(
    internal val symbols: ByteArray,
) {
    /**
     * Create a String from the symbols in the [Alphabet].
     */
    public fun asString(): String = symbols.decodeToString(throwOnInvalidSequence = true)

    /** Create a String from the symbols in the [Alphabet]. */
    public fun asStr(): String = asString()

    /** Create a copy of this [Alphabet]. */
    public fun clone(): Alphabet = Alphabet(symbols.copyOf())

    /** Render structured debug output into [f]. */
    public fun fmt(f: StringBuilder) {
        DebugStruct(f, "Alphabet")
            .field("symbols", asStr())
            .finish()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Alphabet) return false
        return symbols.contentEquals(other.symbols)
    }

    override fun hashCode(): Int = symbols.contentHashCode()

    override fun toString(): String {
        val out = StringBuilder()
        fmt(out)
        return out.toString()
    }

    public companion object {
        /**
         * Performs no checks so that it can match the upstream constant-construction shape.
         * Used only for known-valid strings.
         */
        private fun fromStrUnchecked(alphabet: String): Alphabet {
            val symbols = ByteArray(ALPHABET_SIZE)
            val sourceBytes = alphabet.encodeToByteArray()

            // element-by-element copy mirroring the upstream while-loop
            var index = 0
            while (index < ALPHABET_SIZE) {
                symbols[index] = sourceBytes[index]
                index += 1
            }

            return Alphabet(symbols)
        }

        /**
         * Create an [Alphabet] from a string of 64 unique printable ASCII bytes.
         *
         * The `=` byte is not allowed as it is used for padding.
         */
        public fun new(alphabet: String): AlphabetParseResult {
            val bytes = alphabet.encodeToByteArray()
            if (bytes.size != ALPHABET_SIZE) {
                return AlphabetParseResult.failure(ParseAlphabetError.InvalidLength)
            }

            run {
                var index = 0
                while (index < ALPHABET_SIZE) {
                    val byte = bytes[index]

                    // must be ascii printable. 127 (DEL) is commonly considered printable
                    // for some reason but clearly unsuitable for base64.
                    val unsigned = byte.toInt() and 0xFF
                    if (unsigned !in 32..126) {
                        return AlphabetParseResult.failure(ParseAlphabetError.UnprintableByte(byte))
                    }
                    // = is assumed to be padding, so cannot be used as a symbol
                    if (byte == PAD_BYTE) {
                        return AlphabetParseResult.failure(ParseAlphabetError.ReservedByte(byte))
                    }

                    // Check for duplicates over the 64-byte symbol table.
                    var probeIndex = 0
                    while (probeIndex < ALPHABET_SIZE) {
                        if (probeIndex == index) {
                            probeIndex += 1
                            continue
                        }

                        val probeByte = bytes[probeIndex]

                        if (byte == probeByte) {
                            return AlphabetParseResult.failure(ParseAlphabetError.DuplicatedByte(byte))
                        }

                        probeIndex += 1
                    }

                    index += 1
                }
            }

            return AlphabetParseResult.ok(fromStrUnchecked(alphabet))
        }

        /**
         * Try to construct an [Alphabet] from a [String]. Equivalent to [new].
         */
        public fun tryFrom(value: String): AlphabetParseResult = new(value)

        /**
         * The standard alphabet (with `+` and `/`) specified in [RFC 4648][].
         *
         * [RFC 4648]: https://datatracker.ietf.org/doc/html/rfc4648#section-4
         */
        public val STANDARD: Alphabet =
            fromStrUnchecked(
                "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/",
            )

        /**
         * The URL-safe alphabet (with `-` and `_`) specified in [RFC 4648][].
         *
         * [RFC 4648]: https://datatracker.ietf.org/doc/html/rfc4648#section-5
         */
        public val URL_SAFE: Alphabet =
            fromStrUnchecked(
                "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_",
            )

        /**
         * The `crypt(3)` alphabet (with `.` and `/` as the _first_ two characters).
         *
         * Not standardized, but folk wisdom on the net asserts that this alphabet is what crypt uses.
         */
        public val CRYPT: Alphabet =
            fromStrUnchecked(
                "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz",
            )

        /**
         * The bcrypt alphabet.
         */
        public val BCRYPT: Alphabet =
            fromStrUnchecked(
                "./ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789",
            )

        /**
         * The alphabet used in IMAP-modified UTF-7 (with `+` and `,`).
         *
         * See [RFC 3501](https://tools.ietf.org/html/rfc3501#section-5.1.3)
         */
        public val IMAP_MUTF7: Alphabet =
            fromStrUnchecked(
                "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+,",
            )

        /**
         * The alphabet used in BinHex 4.0 files.
         *
         * See [BinHex 4.0 Definition](http://files.stairways.com/other/binhex-40-specs-info.txt)
         */
        public val BIN_HEX: Alphabet =
            fromStrUnchecked(
                "!\"#$%&'()*+,-012345689@ABCDEFGHIJKLMNPQRSTUVXYZ[`abcdefhijklmpqr",
            )
    }
}

/**
 * The standard alphabet (with `+` and `/`) specified in RFC 4648.
 */
public val STANDARD: Alphabet = Alphabet.STANDARD

/**
 * The URL-safe alphabet (with `-` and `_`) specified in RFC 4648.
 */
public val URL_SAFE: Alphabet = Alphabet.URL_SAFE

/** The alphabet used by crypt. */
public val CRYPT: Alphabet = Alphabet.CRYPT

/** The alphabet used by bcrypt. */
public val BCRYPT: Alphabet = Alphabet.BCRYPT

/** The alphabet used in IMAP-modified UTF-7. */
public val IMAP_MUTF7: Alphabet = Alphabet.IMAP_MUTF7

/** The alphabet used in BinHex 4.0 files. */
public val BIN_HEX: Alphabet = Alphabet.BIN_HEX

/**
 * Possible errors when constructing an [Alphabet] from a [String].
 */
public sealed class ParseAlphabetError {
    public abstract val message: String

    /** Alphabets must be 64 ASCII bytes. */
    public data object InvalidLength : ParseAlphabetError() {
        override val message: String = "Invalid length - must be 64 bytes"

        override fun toString(): String = message
    }

    /** All bytes must be unique. */
    public data class DuplicatedByte(
        public val b: Byte,
    ) : ParseAlphabetError() {
        override val message: String
            get() = "Duplicated byte: ${formatPaddedHex(b)}"

        override fun toString(): String = message
    }

    /** All bytes must be printable (in the range `[32, 126]`). */
    public data class UnprintableByte(
        public val b: Byte,
    ) : ParseAlphabetError() {
        override val message: String
            get() = "Unprintable byte: ${formatPaddedHex(b)}"

        override fun toString(): String = message
    }

    /** `=` cannot be used. */
    public data class ReservedByte(
        public val b: Byte,
    ) : ParseAlphabetError() {
        override val message: String
            get() = "Reserved byte: ${formatPaddedHex(b)}"

        override fun toString(): String = message
    }

    public fun fmt(f: StringBuilder) {
        f.append(message)
    }

    public fun debugFmt(f: StringBuilder) {
        when (this) {
            InvalidLength -> DebugTuple(f, "InvalidLength").finish()
            is DuplicatedByte -> DebugTuple(f, "DuplicatedByte").field(b.toInt() and 0xFF).finish()
            is UnprintableByte -> DebugTuple(f, "UnprintableByte").field(b.toInt() and 0xFF).finish()
            is ReservedByte -> DebugTuple(f, "ReservedByte").field(b.toInt() and 0xFF).finish()
        }
    }

    override fun toString(): String = message
}

// Format a byte as lowercase hex with two digits and a leading 0x.
private fun formatPaddedHex(b: Byte): String {
    val unsigned = b.toInt() and 0xFF
    return "0x" + unsigned.toString(16).padStart(2, '0')
}
