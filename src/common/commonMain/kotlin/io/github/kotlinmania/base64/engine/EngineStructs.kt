package io.github.kotlinmania.base64.engine

/**
 * Metadata about the result of a decode operation
 */
public open class DecodeMetadata(
    /**
     * Number of decoded bytes output
     */
    public var decodedLen: Int,
    /**
     * Offset of the first padding byte in the input, if any
     */
    public var paddingOffset: Int?,
) {
    public companion object {
        public fun new(decodedBytes: Int, paddingIndex: Int?): DecodeMetadata = DecodeMetadata(decodedLen = decodedBytes, paddingOffset = paddingIndex)
    }
}
