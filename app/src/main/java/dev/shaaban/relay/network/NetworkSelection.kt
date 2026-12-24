package dev.shaaban.relay.network

/** Selects a stable local network across overlapping Wi-Fi/Ethernet callback lifetimes. */
internal class NetworkSelection<T>(private val onChange: (T?) -> Unit) {
    private val networks = linkedSetOf<T>()
    val current: T? get() = networks.firstOrNull()

    fun update(network: T, available: Boolean) {
        val previous = current
        if (available) networks.add(network) else networks.remove(network)
        if (previous != current) onChange(current)
    }

    fun clear() = networks.clear()
}
