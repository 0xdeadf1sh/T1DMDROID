package com.polyphemus.link.crypto

/** A pairing: [id] is STATUS device_id in 16 hex digits; [address] the last one connected. */
data class LinkDevice(val id: String, val name: String, val address: String?)

interface LinkDeviceStore {
    suspend fun load(): List<LinkDevice>
    suspend fun put(device: LinkDevice)
    suspend fun remove(id: String)
}

/** Per-pairing persistence: keys and nonce ceilings never cross from one device to another. */
interface LinkStores {
    val devices: LinkDeviceStore
    fun pairing(id: String): LinkPairingStore
    fun nonces(id: String): NonceStore
}

class InMemoryLinkStores : LinkStores {
    private val pairings = HashMap<String, LinkPairingStore>()
    private val nonceStores = HashMap<String, NonceStore>()

    override val devices = object : LinkDeviceStore {
        private val list = LinkedHashMap<String, LinkDevice>()
        override suspend fun load() = synchronized(list) { list.values.toList() }
        override suspend fun put(device: LinkDevice) = synchronized(list) { list[device.id] = device }
        override suspend fun remove(id: String) = synchronized(list) { list.remove(id); Unit }
    }

    override fun pairing(id: String) = synchronized(pairings) { pairings.getOrPut(id) { InMemoryLinkPairingStore() } }

    override fun nonces(id: String) = synchronized(nonceStores) { nonceStores.getOrPut(id) { InMemoryNonceStore() } }
}
