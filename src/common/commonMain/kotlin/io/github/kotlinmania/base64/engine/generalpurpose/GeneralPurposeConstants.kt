package io.github.kotlinmania.base64.engine.generalpurpose

import io.github.kotlinmania.base64.alphabet.STANDARD
import io.github.kotlinmania.base64.alphabet.URL_SAFE
import io.github.kotlinmania.base64.engine.DecodePaddingMode

public val INVALID_VALUE: UByte = 255u.toUByte()

/**
 * Include padding bytes when encoding, and require that they be present when decoding.
 *
 * This is the standard per the base64 RFC, but consider using [NO_PAD] instead as padding serves
 * little purpose in practice.
 */
public val PAD: GeneralPurposeConfig
    get() = GeneralPurposeConfig.new()

/**
 * A [GeneralPurpose] engine using the [alphabet.Standard] base64 alphabet and [PAD] config.
 */
public val STANDARD: GeneralPurpose
    get() = GeneralPurpose.new(STANDARD, PAD)

/**
 * Don't add padding when encoding, and require no padding when decoding.
 */
public val NO_PAD: GeneralPurposeConfig
    get() = GeneralPurposeConfig.new().withEncodePadding(false).withDecodePaddingMode(DecodePaddingMode.RequireNone)

/**
 * A [GeneralPurpose] engine using the [alphabet.Standard] base64 alphabet and [NO_PAD] config.
 */
public val STANDARD_NO_PAD: GeneralPurpose
    get() = GeneralPurpose.new(STANDARD, NO_PAD)

/**
 * A [GeneralPurpose] engine using the [alphabet.UrlSafe] base64 alphabet and [PAD] config.
 */
public val URL_SAFE: GeneralPurpose
    get() = GeneralPurpose.new(URL_SAFE, PAD)

/**
 * A [GeneralPurpose] engine using the [alphabet.UrlSafe] base64 alphabet and [NO_PAD] config.
 */
public val URL_SAFE_NO_PAD: GeneralPurpose
    get() = GeneralPurpose.new(URL_SAFE, NO_PAD)
