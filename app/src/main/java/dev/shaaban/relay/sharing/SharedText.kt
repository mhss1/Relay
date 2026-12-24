package dev.shaaban.relay.sharing

import dev.shaaban.relay.protocol.isWebUrl

private val CHROME_SELECTION = Regex("""^"(.+)"\s+https?://\S+:~:text=\S+$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

internal fun linkOrNull(text: String): String? = text.trim().takeIf(::isWebUrl)

internal fun withoutChromePageLink(text: String): String {
    val trimmed = text.trim()
    return CHROME_SELECTION.find(trimmed)?.groupValues?.get(1)?.trim() ?: trimmed
}
