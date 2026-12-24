package dev.shaaban.relay.sync

import dev.shaaban.relay.RelayCandidate
import dev.shaaban.relay.RelayCrypto
import dev.shaaban.relay.protocol.ClipboardText
import dev.shaaban.relay.protocol.MAX_TEXT_BYTES
import dev.shaaban.relay.protocol.isValidId
import dev.shaaban.relay.protocol.isWebUrl
import dev.shaaban.relay.protocol.randomId
import dev.shaaban.relay.protocol.utf8Size
import dev.shaaban.relay.protocol.webHost

private const val CLIPBOARD_TTL = 60_000L
private const val COPIED_LINK_TTL = 900_000L
private const val MAX_CLOCK_SKEW = 60_000L
private const val MAX_OFFERED = 128

/** Latest-value clipboard synchronization. A copied link received from the peer is suggested right away. */
internal class ClipboardSync(private val crypto: RelayCrypto) {

    private var outgoing: ClipboardText? = null
    private var lastReceivedId: String? = null
    private val offered = LinkedHashSet<String>()

    var excludedDomains: Set<String> = emptySet()

    fun prepare(text: String, now: Long): ClipboardText =
        ClipboardText(crypto.randomId(), now + CLIPBOARD_TTL, text = text, observedAt = now).also { outgoing = it }

    fun pending(now: Long): List<ClipboardText> = listOfNotNull(outgoing?.takeIf { it.expiresAt > now })

    fun forget() { outgoing = null }

    /** Returns true when [copied] is new rather than a repeat of the current one. */
    fun receive(copied: ClipboardText, now: Long): Boolean {
        validate(copied)
        if (copied.expiresAt <= now || copied.expiresAt > now + CLIPBOARD_TTL + MAX_CLOCK_SKEW) return false

        val isNew = lastReceivedId != copied.id
        lastReceivedId = copied.id
        return isNew
    }

    fun copiedLink(copied: ClipboardText, now: Long): RelayCandidate? {
        val url = copied.text.trim()
        if (!isWebUrl(url) || isExcluded(url) || copied.id in offered) return null

        markOffered(copied.id)
        return RelayCandidate(copied.id, url, expiresAtMillis = now + COPIED_LINK_TTL)
    }

    fun dismiss(id: String) {
        markOffered(id)
        if (lastReceivedId == id) lastReceivedId = null
    }

    fun clear() {
        outgoing = null
        lastReceivedId = null
        offered.clear()
    }

    private fun isExcluded(url: String): Boolean {
        val host = webHost(url)
        return excludedDomains.any { host == it || host.endsWith(".$it") }
    }

    private fun markOffered(id: String) {
        offered += id
        if (offered.size > MAX_OFFERED) offered.remove(offered.first())
    }

    private fun validate(copied: ClipboardText) {
        require(isValidId(copied.id)) { "Invalid clipboard id" }
        require(copied.text.isNotBlank() && copied.text.utf8Size() <= MAX_TEXT_BYTES) { "Invalid clipboard" }
    }
}
