// port-lint: tests display.rs
package io.github.kotlinmania.base64.display

import io.github.kotlinmania.base64.chunkedencoder.SinkTestHelper
import io.github.kotlinmania.base64.chunkedencoder.chunkedEncodeMatchesNormalEncodeRandom
import io.github.kotlinmania.base64.engine.Engine
import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
import io.github.kotlinmania.rustlang.core.mem.ReprKind
import io.github.kotlinmania.rustlang.core.mem.StructLayout
import io.github.kotlinmania.rustlang.core.mem.StructTypeLayout

// Enables base64'd output anywhere you might use a `Display` implementation, like a format string.
//
// ```kotlin
// import engine.generalpurpose.STANDARD
// import io.github.kotlinmania.rustlang.alloc.string.RustAllocString
//
// val data = Vec.from(listOf(0x0, 0x1, 0x2, 0x3))
// val wrapper = Base64Display.new(data.asSlice(), STANDARD)
// check("base64: AAECAw==" == RustAllocString.from("base64: $wrapper"))
// ```

public open class DisplaySinkTestHelper : SinkTestHelper {
    public override fun <Config, DecodeEstimate, E : Engine<Config, DecodeEstimate>> encodeToString(engine: E, bytes: List<UByte>): RustAllocString = RustAllocString.from("${Base64Display.new(bytes, engine)}")

    public companion object {
        public val TYPE_LAYOUT: StructTypeLayout<DisplaySinkTestHelper> =
            StructTypeLayout(
                StructLayout.compute(
                    name = "DisplaySinkTestHelper",
                    fields = emptyList(),
                    repr = ReprKind.RUST,
                ),
                { addr ->
                    DisplaySinkTestHelper()
                },
                { addr, value ->
                },
            )

        public fun typeLayout(): StructTypeLayout<DisplaySinkTestHelper> = TYPE_LAYOUT
    }
}

public class DisplayInlineTests {
    @kotlin.test.Test
    public fun basicDisplay() {
        check("~\$Zm9vYmFy#*" == RustAllocString.from("~\$" + (Base64Display.new("foobar".encodeToByteArray().map { it.toUByte() }, STANDARD)) + "#*"))
        check("~\$Zm9vYmFyZg==#*" == RustAllocString.from("~\$" + (Base64Display.new("foobarf".encodeToByteArray().map { it.toUByte() }, STANDARD)) + "#*"))
    }

    @kotlin.test.Test
    public fun displayEncodeMatchesNormalEncode() {
        val helper = DisplaySinkTestHelper()
        chunkedEncodeMatchesNormalEncodeRandom(helper)
    }
}
