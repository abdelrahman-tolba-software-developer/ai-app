package com.bonsai.chat.agent.receipts

import kotlinx.cinterop.BetaInteropApi
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.precomposedStringWithCanonicalMapping

/**
 * iOS NFC normalisation for the idempotency-key canonicalisation, using
 * Foundation's precomposed canonical mapping — the same composed form the JVM
 * actual produces, so a key hashes identically on both platforms. The
 * Objective-C `NSString *` result bridges straight to a Kotlin [String].
 */
@OptIn(BetaInteropApi::class)
internal actual fun normalizeNfc(input: String): String =
    NSString.create(string = input).precomposedStringWithCanonicalMapping()
