package pc.android

import pc.identity.*
import java.io.File

/**
 * On-device identity store. Secrets are kept only as Keystore-wrapped blobs ([SeedWrapper]); public data in clear.
 * File "identity.v1" (app-private, no-backup dir): canonical encoding, written atomically (tmp + rename).
 */
class IdentityRepository(private val dir: File, private val wrapper: SeedWrapper, private val clock: () -> Long = { System.currentTimeMillis() / 1000 }) {
    class State(val identity: IdentityKeyPair, val nostrSecret: ByteArray, val counter: SeqCounter, val hint: String,
                val previous: List<PublicIdentity>, val moves: List<KeyMove>, val createdAt: Long) {
        val publicKey get() = identity.publicKey
        val fullNumber get() = identity.publicKey.fullNumber
        val fingerprint get() = SafetyCode.fingerprint(identity.publicKey)
    }
    data class Contact(val name: String, val trust: ContactTrust, val verifiedAt: Long?)
    /**
     * relays: explicit relays for the reachability heartbeat only (EMPTY, the default = nothing is sent anywhere). socksPort: Tor SOCKS for
     * .onion relays. powBits: legacy field, kept in settings encoding; first-contact PoW is disabled (24 Nov 2026).
     * 1.1.0: the old @username slot in settings.v1 is skipped on read and written empty (usernames removed 27 Nov 2026).
     */
    data class Settings(val relays: List<String> = emptyList(), val socksPort: Int? = null,
                        val powBits: Int = pc.inbox.PowParams.DEFAULT.bits, val contactAddress: String? = null,
                        val lastHeartbeatAt: Long? = null, val lastHeartbeatResult: String? = null, val backupPromptDismissedAt: Long? = null, val backupDoneAt: Long? = null) {
        val powParams get() = pc.inbox.PowParams(pc.inbox.PowParams.DEFAULT.memKiB, pc.inbox.PowParams.DEFAULT.iterations, powBits)
    }

    private val file = File(dir, "identity.v1"); private val contactsFile = File(dir, "contacts.v1"); private val settingsFile = File(dir, "settings.v1")

    fun settings(): Settings = if (!settingsFile.exists()) Settings() else CanonicalReader(settingsFile.readBytes(), "pc-android-settings-v1").run {
        opt() /* legacy @username slot, ignored */; val relays = strList(); val socks = opt()?.toInt(); val bits = u8()
        val addr = opt(); val hbAt = opt()?.toLong(); val hbRes = opt(); val bpd = opt()?.toLong(); val bd = opt()?.toLong(); end()
        Settings(relays, socks, bits, addr, hbAt, hbRes, bpd, bd)
    }
    fun saveSettings(st: Settings) { dir.mkdirs(); val tmp = File(dir, "settings.v1.tmp")
        tmp.writeBytes(CanonicalWriter("pc-android-settings-v1").opt(null).strList(st.relays).opt(st.socksPort?.toString()).u8(st.powBits)
            .opt(st.contactAddress).opt(st.lastHeartbeatAt?.toString()).opt(st.lastHeartbeatResult)
            .opt(st.backupPromptDismissedAt?.toString()).opt(st.backupDoneAt?.toString()).toByteArray()); check(tmp.renameTo(settingsFile)) }
    // 1.1.0 (27 Nov 2026): usernames removed. No username claims, no directory listing, no relay traffic for names.
    // Files left by older builds (outbox.v1, listing.v1) are only deleted, never read or sent.
    private val outboxFile get() = File(dir, "outbox.v1"); private val listingFile get() = File(dir, "listing.v1")
    val hardwareBacked get() = wrapper.hardwareBacked
    val strongBox get() = wrapper.strongBox

    fun exists() = file.exists()

    /** Generates a fresh identity (Ed25519 seed + bound secp256k1 Nostr key). Slow part: Argon2id hint (64 MiB). */
    fun create(): State {
        check(!exists()) { "identity already exists" }
        val s = State(IdentityKeyPair.generate(), Crypto.newSecpKey(), SeqCounter(), "", emptyList(), emptyList(), clock())
        return save(withHint(s))
    }

    fun load(): State? {
        runCatching { outboxFile.delete(); listingFile.delete() } // leftovers from username builds: never sent
        if (!exists()) return null
        return CanonicalReader(file.readBytes(), "pc-android-store-v1").run {
            val seed = wrapper.unwrap(bytes()); val nostr = wrapper.unwrap(bytes()); val seq = u64(); val created = u64(); val hint = str()
            val prev = strList().map { NumberFormat.parseFullNumber(it) }; val moves = strList().map { KeyMove.decode(it.unb64url()) }; end()
            try { State(IdentityKeyPair.fromSeed(seed), nostr, SeqCounter(seq), hint, prev, moves, created) } finally { seed.fill(0) }
        }
    }

    fun save(s: State): State {
        dir.mkdirs()
        val seed = s.identity.exportSeed()
        val bytes = try {
            CanonicalWriter("pc-android-store-v1").bytes(wrapper.wrap(seed)).bytes(wrapper.wrap(s.nostrSecret)).u64(s.counter.current)
                .u64(s.createdAt).str(s.hint).strList(s.previous.map { it.fullNumber }).strList(s.moves.map { it.encode().b64url() }).toByteArray()
        } finally { seed.fill(0) }
        val tmp = File(dir, "identity.v1.tmp"); tmp.writeBytes(bytes)
        check(tmp.renameTo(file)) { "atomic rename failed" }
        return s
    }

    /** Key rotation: new identity, cross-signed key-move (old -> new). Caller republishes the record/binding/heartbeat. */
    fun rotate(s: State, reason: String): Pair<State, KeyMove> {
        val (nk, move) = KeyMove.rotate(s.identity, s.counter, clock(), reason)
        val ns = withHint(State(nk, Crypto.newSecpKey(), s.counter, "", s.previous + s.publicKey, s.moves + move, clock()))
        return save(ns) to move
    }

    fun exportBackup(s: State, passphrase: CharArray): ByteArray {
        val seed = s.identity.exportSeed()
        try { return BackupCodec.encrypt(passphrase, BackupPayload(seed, s.nostrSecret.copyOf(), s.counter.current, clock(), s.previous.map { it.bytes })) }
        finally { seed.fill(0) }
    }

    /** Restore replaces the local identity. The seq counter resumes from max(backup seq, now) so old records can't win. */
    fun restore(file: ByteArray, passphrase: CharArray): State {
        val p = BackupCodec.decrypt(passphrase, file)
        try {
            val s = State(IdentityKeyPair.fromSeed(p.identitySeed), p.nostrSecret.copyOf(), SeqCounter(maxOf(p.seqLast, clock())), "",
                p.previousIdentities.map { PublicIdentity(it) }, emptyList(), p.createdAt)
            // Older backups may also carry an @username; 1.1.0 has no usernames, so it is ignored.
            return save(withHint(s))
        } finally { p.wipe() }
    }

    fun delete() { file.delete(); contactsFile.delete(); settingsFile.delete(); inboxFile.delete(); outboxFile.delete(); listingFile.delete() }

    /** Backup prompt: never at signup; shown from the 2nd day, again 7 days after "Later", gone once a backup exists. */
    fun showBackupPrompt(s: State, now: Long = clock()): Boolean { val st = settings()
        return st.backupDoneAt == null && now - s.createdAt >= Time.DAY && (st.backupPromptDismissedAt == null || now - st.backupPromptDismissedAt >= 7 * Time.DAY) }

    /** Invite QR / link (30 days, single use since 1.1.0). Cached and renewed when near expiry; a cached multi-use invite from an older version is replaced. */
    fun currentInvite(s: State, now: Long = clock()): pc.inbox.Invite {
        val f = File(dir, "invite.v1")
        if (f.exists()) runCatching { pc.inbox.Invite.decode(f.readBytes()) }.getOrNull()?.takeIf { it.issuer == s.publicKey && it.maxUses == 1 && it.expiresAt - now > 7 * Time.DAY }?.let { return it }
        return pc.inbox.Invite.create(s.identity, now).also { dir.mkdirs(); f.writeBytes(it.encode()) }
    }

    // ---- request inbox (M4) ----
    private val inboxFile = File(dir, "inbox.v1")
    fun inbox(s: State): pc.inbox.RequestInbox = if (inboxFile.exists()) pc.inbox.RequestInbox.decode(inboxFile.readBytes(), s.publicKey, clock = clock).also { it.params = settings().powParams }
        else pc.inbox.RequestInbox(settings().powParams, me = s.publicKey, clock = clock)
    fun saveInbox(i: pc.inbox.RequestInbox) { dir.mkdirs(); val tmp = File(dir, "inbox.v1.tmp"); tmp.writeBytes(i.encode()); check(tmp.renameTo(inboxFile)) }

    // ---- records for the directory (M4 heartbeat) ----
    /** Builds the signed records to publish now: reachability, key binding, heartbeat. (A leftover PoW capability string may still be encoded; it is not enforced.) */
    fun recordsToPublish(s: State, now: Long = clock()): List<NostrEvent>? {
        val st = settings(); val addr = st.contactAddress ?: return null
        val f = RecordFactory(s.identity, s.counter)
        val rec = f.reachability(now, addr, caps = listOf("voice-relay", st.powParams.capability()))
        val bind = KeyBinding.create(s.identity, s.nostrSecret, s.counter, now)
        val hb = f.heartbeat(now, rec, bind)
        save(s)
        val ev = mutableListOf(ReachabilityEvents.reachabilityEvent(s.nostrSecret, rec, bind, s.hint, now), ReachabilityEvents.heartbeatEvent(s.nostrSecret, hb, bind, s.hint, now))
        return ev
    }

    // ---- contacts (trust state shown by the badge) ----
    fun contacts(): List<Contact> = if (!contactsFile.exists()) emptyList() else CanonicalReader(contactsFile.readBytes(), "pc-android-contacts-v1").run {
        strList().map { line -> val f = line.split('\u0001')
            Contact(f[0], ContactTrust(NumberFormat.parseFullNumber(f[1]), f[2] == "1", f[3] == "1", f[4].takeIf { it.isNotEmpty() }?.let { NumberFormat.parseFullNumber(it) },
                f.getOrNull(6)?.takeIf { it.isNotEmpty() }?.let { VerifyMethod.valueOf(it) }), f[5].toLongOrNull()) }
            .also { end() }
    }
    fun saveContact(c: Contact) {
        dir.mkdirs()
        val all = contacts().filter { it.trust.key != c.trust.key && it.trust.key != c.trust.rotatedFrom && it.name != c.name } + c
        val lines = all.map { listOf(it.name.replace('\u0001', ' '), it.trust.key.fullNumber, if (it.trust.verified) "1" else "0", if (it.trust.keyChanged) "1" else "0",
            it.trust.rotatedFrom?.fullNumber ?: "", it.verifiedAt?.toString() ?: "", it.trust.method?.name ?: "").joinToString("\u0001") }
        val tmp = File(dir, "contacts.v1.tmp"); tmp.writeBytes(CanonicalWriter("pc-android-contacts-v1").strList(lines).toByteArray()); check(tmp.renameTo(contactsFile))
    }
    /**
     * TOFU: called whenever a contact's key is seen (lookup, incoming call). First key is pinned silently; a different key
     * marks keyChanged (the badge turns red with a banner) until the user accepts it.
     */
    fun observeKey(name: String, key: PublicIdentity, move: KeyMove? = null): Tofu.Observation {
        val existing = contacts().firstOrNull { it.trust.key == key || it.name == name }
        val obs = Tofu.observe(existing?.trust, key, move, clock())
        when (obs) {
            Tofu.Observation.FIRST_USE -> saveContact(Contact(name, ContactTrust(key, verified = false, keyChanged = false), null))
            Tofu.Observation.SAME_KEY -> {}
            Tofu.Observation.KEY_CHANGED, Tofu.Observation.KEY_ROTATED -> saveContact(Contact(name, ContactTrust(key, verified = false, keyChanged = true,
                rotatedFrom = existing!!.trust.key.takeIf { obs == Tofu.Observation.KEY_ROTATED }), null))
        }
        return obs
    }
    /** "I know, they got a new phone": re-pin the new key. Any earlier in-person verification is dropped. */
    fun acceptNewKey(name: String): Contact? = contacts().firstOrNull { it.name == name && it.trust.keyChanged }?.let {
        Contact(it.name, it.trust.copy(keyChanged = false, verified = false, method = null), null).also { c -> saveContact(c) } }

    /** Optional (Settings): called only after an in-person QR scan matched (SafetyQr). Informational; Secure doesn't need it. */
    fun markVerified(name: String, key: PublicIdentity, method: VerifyMethod): Contact =
        Contact(name, ContactTrust(key, verified = true, keyChanged = false, method = method), clock()).also { saveContact(it) }

    companion object { private val LOCK = Any() }

    private fun withHint(s: State) = State(s.identity, s.nostrSecret, s.counter, NumberFormat.shortHint(s.identity.publicKey), s.previous, s.moves, s.createdAt)
}
