package io.github.kotlinmania.base64

internal const val PAD_BYTE: Byte = '='.code.toByte()

internal class Base64Exception(
    message: String,
    val errorValue: Any,
) : IllegalArgumentException(message)
