package pc.identity

/** Ed25519 identity. The 32-byte seed is the secret; on Android it is stored encrypted with an
 *  Android Keystore (StrongBox where available) AES key, see docs/m2-identity-spec.md §2. */
class IdentityKeyPair private constructor(private val seed: ByteArray) {
    val publicKey: PublicIdentity = PublicIdentity(Crypto.ed25519PublicFromSeed(seed))
    fun sign(msg: ByteArray): ByteArray = Crypto.ed25519Sign(seed, msg)
    fun exportSeed(): ByteArray = seed.copyOf()
    fun wipe() = seed.fill(0)
    companion object {
        fun generate() = IdentityKeyPair(Crypto.random(32))
        fun fromSeed(seed: ByteArray): IdentityKeyPair { require(seed.size == 32); return IdentityKeyPair(seed.copyOf()) }
    }
}

class PublicIdentity(key: ByteArray) {
    val bytes: ByteArray = key.copyOf().also { require(it.size == 32) { "Ed25519 public key must be 32 bytes" } }
    fun verify(msg: ByteArray, sig: ByteArray) = Crypto.ed25519Verify(bytes, msg, sig)
    val fullNumber: String get() = NumberFormat.fullNumber(this)
    override fun equals(other: Any?) = other is PublicIdentity && other.bytes.contentEquals(bytes)
    override fun hashCode() = bytes.contentHashCode()
    override fun toString() = fullNumber
}
