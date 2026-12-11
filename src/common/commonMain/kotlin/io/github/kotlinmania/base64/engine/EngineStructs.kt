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
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodeMetadata) return false
        if (this.decodedLen != other.decodedLen) return false
        if (this.paddingOffset != other.paddingOffset) return false
        return true
    }

    override fun hashCode(): Int {
        var result = this.decodedLen.hashCode()
        result = 31 * result + (this.paddingOffset?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String = "DecodeMetadata(decodedLen=$decodedLen, paddingOffset=$paddingOffset)"

    public companion object {
        public fun new(decodedBytes: Int, paddingIndex: Int?): DecodeMetadata = DecodeMetadata(decodedLen = decodedBytes, paddingOffset = paddingIndex)
    }
}
