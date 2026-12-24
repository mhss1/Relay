package dev.shaaban.relay.sync

import dev.shaaban.relay.RelayCrypto
import dev.shaaban.relay.pairing.PeerStore
import dev.shaaban.relay.pairing.OpenedUrl
import dev.shaaban.relay.protocol.OpenUrl
import dev.shaaban.relay.protocol.MAX_TITLE_LENGTH
import dev.shaaban.relay.protocol.isValidId
import dev.shaaban.relay.protocol.isWebUrl
import dev.shaaban.relay.protocol.randomId

private const val OPEN_URL_TTL = 600_000L
private const val OPENED_URL_TTL = 1_200_000L
private const val MAX_PENDING = 10
private const val MAX_OPENED_URLS = 256

/**
 * Persistent at-least-once delivery of shared URLs, remembering opened ones on the receiving side so a URL
 * resent after a lost acknowledgement or a restart is opened only once.
 */
internal class Outbox(private val store: PeerStore, private val crypto: RelayCrypto) {

    val size: Int get() = store.pairing?.pendingUrls?.size ?: 0

    fun pending(now: Long): List<OpenUrl> = store.pairing?.pendingUrls.orEmpty().filter { it.expiresAt > now }

    fun nextExpiry(): Long? = store.pairing?.pendingUrls?.minOfOrNull { it.expiresAt }

    fun add(url: String, title: String, now: Long): OpenUrl {
        val pairing = checkNotNull(store.pairing) { "Pair your Mac first" }
        require(pairing.pendingUrls.size < MAX_PENDING) { "Too many links are waiting for your Mac" }
        val openUrl = OpenUrl(crypto.randomId(), url, now + OPEN_URL_TTL, title.take(MAX_TITLE_LENGTH))
        store.pairing = pairing.with(pendingUrls = pairing.pendingUrls + openUrl)
        return openUrl
    }

    fun acknowledge(id: String): Boolean {
        val pairing = store.pairing ?: return false
        if (pairing.pendingUrls.none { it.id == id }) return false
        store.pairing = pairing.with(pendingUrls = pairing.pendingUrls.filterNot { it.id == id })
        return true
    }

    /** Returns true when an expired URL was dropped. */
    fun dropExpired(now: Long): Boolean {
        val pairing = store.pairing ?: return false
        val live = pairing.pendingUrls.filter { it.expiresAt > now }
        if (live.size == pairing.pendingUrls.size) return false
        store.pairing = pairing.with(pendingUrls = live)
        return true
    }

    /** Returns false when the URL was already opened. */
    fun markReceived(openUrl: OpenUrl, now: Long): Boolean {
        require(isValidId(openUrl.id) && isWebUrl(openUrl.url) && openUrl.title.length <= MAX_TITLE_LENGTH) { "Invalid link" }
        val pairing = checkNotNull(store.pairing)
        val openedUrls = pairing.openedUrls.filter { it.expiresAt > now }
        if (openedUrls.any { it.id == openUrl.id }) return false
        require(openedUrls.size < MAX_OPENED_URLS) { "Too many recent links" }
        store.pairing = pairing.with(openedUrls = openedUrls + OpenedUrl(openUrl.id, now + OPENED_URL_TTL))
        return true
    }
}
