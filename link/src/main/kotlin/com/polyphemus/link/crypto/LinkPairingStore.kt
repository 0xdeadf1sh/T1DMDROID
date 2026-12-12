package com.polyphemus.link.crypto

/** Durable state, `:app` binds to `kv`, material Keystore-wrapped; [material] null on loopback. */
interface LinkPairingStore {
    suspend fun load(): Pairing?
    suspend fun save(pairing: Pairing)
    suspend fun clear()

    data class Pairing(val epoch: Int, val bonded: Boolean, val material: LinkKeyMaterial?)
}

class InMemoryLinkPairingStore : LinkPairingStore {
    private var pairing: LinkPairingStore.Pairing? = null
    override suspend fun load() = pairing
    override suspend fun save(pairing: LinkPairingStore.Pairing) { this.pairing = pairing }
    override suspend fun clear() { pairing = null }
}
