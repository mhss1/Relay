@file:OptIn(ExperimentalEncodingApi::class)

package dev.shaaban.relay.protocol

import dev.shaaban.relay.RelayCrypto
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal fun ByteArray.toBase64Url(): String = Base64.UrlSafe.encode(this)

internal fun String.fromBase64Url(): ByteArray = Base64.UrlSafe.decode(this)

internal fun RelayCrypto.randomId(): String = randomBytes(16).toBase64Url()

internal fun isValidId(value: String): Boolean =
    value.length in 20..64 && value.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '=' }

fun isWebUrl(value: String): Boolean {
    if (value.length !in 9..MAX_URL_LENGTH || value.any { it.isWhitespace() || it.code < 32 || it == '\\' }) return false
    val rest = when {
        value.startsWith("https://", ignoreCase = true) -> value.substring(8)
        value.startsWith("http://", ignoreCase = true) -> value.substring(7)
        else -> return false
    }
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    return authority.isNotBlank() && '@' !in authority
}

internal fun String.utf8Size(): Int = encodeToByteArray().size

/** Lower-case host of an http(s) URL, without user info or port. */
internal fun webHost(url: String): String =
    url.substringAfter("://")
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringAfterLast('@')
        .substringBefore(':')
        .removePrefix("www.")
        .lowercase()

/** Normalizes user input such as "https://www.GitHub.com/x" or "github.com" to "github.com". */
fun normalizeDomain(input: String): String = webHost(input.trim().let { if ("://" in it) it else "https://$it" })
