// port-lint: tests alphabet.rs
package io.github.kotlinmania.base64.alphabet

// Provides [Alphabet] and constants for alphabets commonly used in the wild.

public class AlphabetInlineTests {
    @kotlin.test.Test
    public fun detectsDuplicateStart() {
        check(ParseAlphabetError.DuplicatedByte(65u.toUByte()) == Alphabet.new("AACDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").unwrapErr())
    }

    @kotlin.test.Test
    public fun detectsDuplicateEnd() {
        check(ParseAlphabetError.DuplicatedByte(47u.toUByte()) == Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789//").unwrapErr())
    }

    @kotlin.test.Test
    public fun detectsDuplicateMiddle() {
        check(ParseAlphabetError.DuplicatedByte(90u.toUByte()) == Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZZbcdefghijklmnopqrstuvwxyz0123456789+/").unwrapErr())
    }

    @kotlin.test.Test
    public fun detectsLength() {
        check(ParseAlphabetError.InvalidLength == Alphabet.new("xxxxxxxxxABCDEFGHIJKLMNOPQRSTUVWXYZZbcdefghijklmnopqrstuvwxyz0123456789+/").unwrapErr())
    }

    @kotlin.test.Test
    public fun detectsPadding() {
        check(ParseAlphabetError.ReservedByte(61u.toUByte()) == Alphabet.new("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+=").unwrapErr())
    }

    @kotlin.test.Test
    public fun detectsUnprintable() {
        // form feed
        check(ParseAlphabetError.UnprintableByte(0xcu.toUByte()) == Alphabet.new("\u000cBCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").unwrapErr())
    }

    @kotlin.test.Test
    public fun sameAsUnchecked() {
        check(STANDARD == Alphabet.tryFrom("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").unwrap())
    }

    @kotlin.test.Test
    public fun strSameAsInput() {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val a = Alphabet.tryFrom(alphabet).unwrap()
        check(alphabet == a.asStr())
    }
}
