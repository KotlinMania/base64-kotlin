// port-lint: source alphabet.rs
@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.kotlinmania.base64.alphabet

import io.github.kotlinmania.base64.PAD_BYTE
import io.github.kotlinmania.rustlang.core.error.Error
import io.github.kotlinmania.rustlang.core.fmt.Formatter
import io.github.kotlinmania.rustlang.core.mem.FieldSpec
import io.github.kotlinmania.rustlang.core.mem.PrimitiveArrayLayouts
import io.github.kotlinmania.rustlang.core.mem.PrimitiveLayouts
import io.github.kotlinmania.rustlang.core.mem.ReprKind
import io.github.kotlinmania.rustlang.core.mem.StructLayout
import io.github.kotlinmania.rustlang.core.mem.StructTypeLayout
import io.github.kotlinmania.rustlang.core.result.Result
import io.github.kotlinmania.rustlang.core.str.fromUtf8

// Provides [Alphabet] and constants for alphabets commonly used in the wild.

public val ALPHABET_SIZE: Int = 64

/**
 * An alphabet defines the 64 ASCII characters (symbols) used for base64.
 *
 * Common alphabets are provided as constants, and custom alphabets
 * can be made via `fromStr` or the `TryFrom<String>` implementation.
 *
 * # Examples
 *
 * Building and using a custom Alphabet:
 *
 * ```kotlin
 * import base64.alphabet.Alphabet
 * import base64.engine.GeneralPurpose
 * import base64.engine.generalpurpose.PAD
 *
 * val custom = Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").unwrap()
 * val engine = GeneralPurpose.new(custom, PAD)
 * ```
 *
 * Building a const:
 *
 * ```kotlin
 * import base64.alphabet.Alphabet
 * import io.github.kotlinmania.rustlang.core.result.Result
 *
 * val CUSTOM: Alphabet = run {
 *     val matchVal = Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/")
 *     when (matchVal) { is Result.Ok<*, *> -> {
 *         val x = matchVal.okValue()
 *         x
 *     }; is Result.Err<*, *> -> {
 *         error("creation of alphabet failed")
 *     } }
 * }
 * ```
 *
 * Building lazily:
 *
 * ```kotlin
 * import base64.alphabet.Alphabet
 * import base64.engine.GeneralPurposeConfig
 * import base64.engine.generalpurpose.GeneralPurpose
 * import oncecell.sync.Lazy
 *
 * val CUSTOM: Lazy<Alphabet> = Lazy.new({ Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").unwrap() })
 * ```
 */
public open class Alphabet(
    public var symbols: UByteArray,
) {
    public open fun clone(): Alphabet = Alphabet(symbols)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Alphabet) return false
        if (!this.symbols.contentEquals(other.symbols)) return false
        return true
    }

    override fun hashCode(): Int = this.symbols.contentHashCode()

    override fun toString(): String = "Alphabet(symbols=$symbols)"

    /**
     * Create a `String` from the symbols in the `Alphabet`
     */
    public open fun asStr(): String = fromUtf8(this.symbols.asList()).unwrap()

    public companion object {
        public val TYPE_LAYOUT: StructTypeLayout<Alphabet> =
            StructTypeLayout(
                StructLayout.compute(
                    name = "Alphabet",
                    fields = listOf(
                        FieldSpec("symbols", ((ALPHABET_SIZE).toLong() * (PrimitiveLayouts.U8).strideBytes), 1L),
                    ),
                    repr = ReprKind.RUST,
                ),
                { addr ->
                    Alphabet(
                        (PrimitiveArrayLayouts.uByteArray(ALPHABET_SIZE)).readNative(addr),
                    )
                },
                { addr, value ->
                    (PrimitiveArrayLayouts.uByteArray(ALPHABET_SIZE)).writeNative(addr, value.symbols)
                },
            )

        public fun typeLayout(): StructTypeLayout<Alphabet> = TYPE_LAYOUT

        /**
         * Performs no checks so that it can be const.
         * Used only for known-valid strings.
         */
        public fun fromStrUnchecked(alphabet: String): Alphabet {
            var symbols = UByteArray(ALPHABET_SIZE) { 0u.toUByte() }
            val sourceBytes = alphabet.encodeToByteArray().map { it.toUByte() }
            // a way to copy that's allowed in const fn
            var index = 0
            while (index < ALPHABET_SIZE) {
                symbols[index] = sourceBytes[index]
                index += 1
            }
            return Alphabet(symbols = symbols)
        }

        /**
         * Create an `Alphabet` from a string of 64 unique printable ASCII bytes.
         *
         * The `=` byte is not allowed as it is used for padding.
         */
        public fun new(alphabet: String): Result<Alphabet, ParseAlphabetError> {
            val bytes = alphabet.encodeToByteArray().map { it.toUByte() }
            if (bytes.size != ALPHABET_SIZE) {
                return Result.Err<Alphabet, ParseAlphabetError>(ParseAlphabetError.InvalidLength)
            }
            run {
                var index = 0
                while (index < ALPHABET_SIZE) {
                    val byte = bytes[index]
                    // must be ascii printable. 127 (DEL) is commonly considered printable
                    // for some reason but clearly unsuitable for base64.
                    if (!(byte >= 32u.toUByte() && byte <= 126u.toUByte())) {
                        return Result.Err<Alphabet, ParseAlphabetError>(ParseAlphabetError.UnprintableByte(byte))
                    }
                    // = is assumed to be padding, so cannot be used as a symbol
                    if (byte == PAD_BYTE) {
                        return Result.Err<Alphabet, ParseAlphabetError>(ParseAlphabetError.ReservedByte(byte))
                    }
                    // Check for duplicates while staying within what const allows.
                    // It's n^2, but only over 64 hot bytes, and only once, so it's likely in the single digit
                    // microsecond range.
                    var probeIndex = 0
                    while (probeIndex < ALPHABET_SIZE) {
                        if (probeIndex == index) {
                            probeIndex += 1
                            continue
                        }
                        val probeByte = bytes[probeIndex]
                        if (byte == probeByte) {
                            return Result.Err<Alphabet, ParseAlphabetError>(ParseAlphabetError.DuplicatedByte(byte))
                        }
                        probeIndex += 1
                    }
                    index += 1
                }
            }
            return Result.Ok<Alphabet, ParseAlphabetError>(Alphabet.fromStrUnchecked(alphabet))
        }

        public fun tryFrom(value: String): Result<Alphabet, ParseAlphabetError> = Alphabet.new(value)
    }
}

/**
 * Possible errors when constructing an [Alphabet] from a `String`.
 */
public sealed class ParseAlphabetError : Error {
    /**
     * Alphabets must be 64 ASCII bytes
     */
    public data object InvalidLength : ParseAlphabetError()

    /**
     * All bytes must be unique
     */
    public data class DuplicatedByte(
        public var value: UByte,
    ) : ParseAlphabetError()

    /**
     * All bytes must be printable (in the range `[32, 126]`).
     */
    public data class UnprintableByte(
        public var value: UByte,
    ) : ParseAlphabetError()

    /**
     * `=` cannot be used
     */
    public data class ReservedByte(
        public var value: UByte,
    ) : ParseAlphabetError()

    public fun rustEquals(other: ParseAlphabetError): Boolean = this == other

    public open fun fmt(f: Formatter): Result<Unit, io.github.kotlinmania.rustlang.core.fmt.Error> =
        when (this) {
            ParseAlphabetError.InvalidLength -> f.writeStr("Invalid length - must be 64 bytes")
            is ParseAlphabetError.DuplicatedByte -> {
                val (b) = this
                f.writeStr("Duplicated byte: $b")
            }
            is ParseAlphabetError.UnprintableByte -> {
                val (b1) = this
                f.writeStr("Unprintable byte: $b1")
            }
            is ParseAlphabetError.ReservedByte -> {
                val (b2) = this
                f.writeStr("Reserved byte: $b2")
            }
        }
}

/**
 * The standard alphabet (with `+` and `/`) specified in [RFC 4648][].
 *
 * [RFC 4648]: https://datatracker.ietf.org/doc/html/rfc4648#section-4
 */
public val STANDARD: Alphabet
    get() = Alphabet.fromStrUnchecked("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/")

/**
 * The URL-safe alphabet (with `-` and `_`) specified in [RFC 4648][].
 *
 * [RFC 4648]: https://datatracker.ietf.org/doc/html/rfc4648#section-5
 */
public val URL_SAFE: Alphabet
    get() = Alphabet.fromStrUnchecked("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")

/**
 * The `crypt(3)` alphabet (with `.` and `/` as the _first_ two characters).
 *
 * Not standardized, but folk wisdom on the net asserts that this alphabet is what crypt uses.
 */
public val CRYPT: Alphabet
    get() = Alphabet.fromStrUnchecked("./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz")

/**
 * The bcrypt alphabet.
 */
public val BCRYPT: Alphabet
    get() = Alphabet.fromStrUnchecked("./ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789")

/**
 * The alphabet used in IMAP-modified UTF-7 (with `+` and `,`).
 *
 * See [RFC 3501](https://tools.ietf.org/html/rfc3501#section-5.1.3)
 */
public val IMAP_MUTF7: Alphabet
    get() = Alphabet.fromStrUnchecked("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+,")

/**
 * The alphabet used in BinHex 4.0 files.
 *
 * See [BinHex 4.0 Definition](http://files.stairways.com/other/binhex-40-specs-info.txt)
 */
public val BIN_HEX: Alphabet
    get() = Alphabet.fromStrUnchecked("!\"#\$%&'()*+,-012345689@ABCDEFGHIJKLMNPQRSTUVXYZ[`abcdefhijklmpqr")
