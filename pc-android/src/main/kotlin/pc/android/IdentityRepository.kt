package pc.android

import pc.identity.*
import java.io.File

/**
 * On-device identity store. Secrets are kept only as Keystore-wrapped blobs ([SeedWrapper]); public data in clear.
 * File "identity.v1" (app-private, no-backup dir): canonical encoding, written atomically (tmp + rename).
 */
/**
 * Where username claims are checked and published (relay directory). Implemented by [pc.android.net.RelayUsernameDirectory];
 * tests use an in-memory fake. publish returns how many relays acked (NIP-01 OK true); lookup throws if no relay answered.
 */
interface UsernameDirectory {
    val relayCount: Int
    fun lookup(name: String, now: Long): UsernameResolver.Result
    fun publish(ev: NostrEvent): Int
    /** Runs NIP-01 filters on every relay and merges the events; null = no relay answered. Used by search. */
    fun query(filters: List<kotlinx.serialization.json.JsonObject>): List<NostrEvent>? = throw UnsupportedOperationException("query")
}

class IdentityRepository(private val dir: File, private val wrapper: SeedWrapper, private val clock: () -> Long = { System.currentTimeMillis() / 1000 }) {
    class State(val identity: IdentityKeyPair, val nostrSecret: ByteArray, val counter: SeqCounter, val hint: String,
                val previous: List<PublicIdentity>, val moves: List<KeyMove>, val createdAt: Long) {
        val publicKey get() = identity.publicKey
        val fullNumber get() = identity.publicKey.fullNumber
        val fingerprint get() = SafetyCode.fingerprint(identity.publicKey)
    }
    data class Contact(val name: String, val trust: ContactTrust, val verifiedAt: Long?)
    /**
     * relays: directory relays to publish to. EMPTY = use [pc.android.net.KeylineRelays.DEFAULT] (public Nostr relays, Zen's OK
     * 24 Nov 2026) for usernames only, and only while the profile is Public. The reachability heartbeat still needs explicit relays. socksPort: Tor SOCKS for .onion relays. powBits: legacy field, kept in settings encoding; first-contact PoW is disabled (24 Nov 2026).
     */
    data class Settings(val username: UsernameClaim? = null, val relays: List<String> = emptyList(), val socksPort: Int? = null,
                        val powBits: Int = pc.inbox.PowParams.DEFAULT.bits, val contactAddress: String? = null,
                        val lastHeartbeatAt: Long? = null, val lastHeartbeatResult: String? = null, val backupPromptDismissedAt: Long? = null, val backupDoneAt: Long? = null) {
        val powParams get() = pc.inbox.PowParams(pc.inbox.PowParams.DEFAULT.memKiB, pc.inbox.PowParams.DEFAULT.iterations, powBits)
    }

    private val file = File(dir, "identity.v1"); private val contactsFile = File(dir, "contacts.v1"); private val settingsFile = File(dir, "settings.v1")

    fun settings(): Settings = if (!settingsFile.exists()) Settings() else CanonicalReader(settingsFile.readBytes(), "pc-android-settings-v1").run {
        val u = opt()?.let { UsernameClaim.decode(it.unb64url()) }; val relays = strList(); val socks = opt()?.toInt(); val bits = u8()
        val addr = opt(); val hbAt = opt()?.toLong(); val hbRes = opt(); val bpd = opt()?.toLong(); val bd = opt()?.toLong(); end()
        Settings(u, relays, socks, bits, addr, hbAt, hbRes, bpd, bd)
    }
    fun saveSettings(st: Settings) { dir.mkdirs(); val tmp = File(dir, "settings.v1.tmp")
        tmp.writeBytes(CanonicalWriter("pc-android-settings-v1").opt(st.username?.encode()?.b64url()).strList(st.relays).opt(st.socksPort?.toString()).u8(st.powBits)
            .opt(st.contactAddress).opt(st.lastHeartbeatAt?.toString()).opt(st.lastHeartbeatResult)
            .opt(st.backupPromptDismissedAt?.toString()).opt(st.backupDoneAt?.toString()).toByteArray()); check(tmp.renameTo(settingsFile)) }
    /** Creates (or renews) the signed username claim locally. Publishing is [publishCurrentUsername] / [changeUsername]. */
    fun claimUsername(s: State, name: String): UsernameClaim = synchronized(LOCK) {
        val prev = settings().username
        val c = UsernameClaim.create(s.identity, name, s.counter, clock(), prev); save(s); saveSettings(settings().copy(username = c)); c
    }

    // ---- editable usernames + directory publish (24 Nov 2026) ----
    sealed class UsernameChange {
        /** published = new claim acked by >= 1 relay; queued = waiting in the outbox; oldReleased = release record acked (null = there was no old name). */
        data class Changed(val claim: UsernameClaim, val published: Boolean, val queued: Boolean, val oldReleased: Boolean?) : UsernameChange()
        /** Nothing changed: the old name (if any) is still yours. */
        data class Failed(val why: String) : UsernameChange()
    }

    /**
     * Change @username. Order: validate (same rules as onboarding) -> availability check on the directory -> publish the NEW
     * claim -> only after >= 1 relay acks it, save it and publish the signed release record for the OLD name. If the new claim
     * can't be published, nothing is saved and the old name stays. [dir] null = publishing is off (Anonymous profile / no
     * directory): the change is local only and nothing is sent anywhere. Blocking network: call off the main thread.
     */
    fun changeUsername(s: State, input: String, dir: UsernameDirectory?): UsernameChange {
        val n = when (val c = Username.check(input)) { is Username.Check.Bad -> return UsernameChange.Failed(c.why); is Username.Check.Ok -> c.name }
        val old = settings().username
        if (old?.username == n) return UsernameChange.Failed("That's already your username.")
        val keep = old?.let { " You're still ${Username.display(it.username)}." } ?: ""
        if (dir != null) {
            val r = runCatching { dir.lookup(n, clock()) }.getOrElse { return UsernameChange.Failed("Couldn't reach the directory to check ${Username.display(n)}. Try again later.$keep") }
            if (r.reservedFor(s.publicKey, clock())) return UsernameChange.Failed("${Username.display(n)} was just released by its owner and is reserved for 30 days. Try another name.$keep")
            if (r.claimants.any { it.identity != s.publicKey }) return UsernameChange.Failed("${Username.display(n)} is already taken. Try another name.$keep")
        }
        val now = clock()
        val (claim, bind) = synchronized(LOCK) {
            UsernameClaim.create(s.identity, n, s.counter, now, old) to KeyBinding.create(s.identity, s.nostrSecret, s.counter, now).also { save(s) }
        }
        if (dir == null) { synchronized(LOCK) { saveSettings(settings().copy(username = claim)) }; return UsernameChange.Changed(claim, published = false, queued = false, oldReleased = null) }
        val acks = runCatching { dir.publish(pc.discovery.Directory.usernameEvent(s.nostrSecret, claim, bind, now)) }.getOrDefault(0)
        if (acks == 0) return UsernameChange.Failed("Couldn't publish ${Username.display(n)} to any directory relay. Nothing changed.$keep")
        synchronized(LOCK) { saveSettings(settings().copy(username = claim)) }
        val confirmed = acks >= requiredAcks(dir)
        val claimEv = pc.discovery.Directory.usernameEvent(s.nostrSecret, claim, bind, now)
        if (!confirmed) queueOutbox(listOf(claimEv))
        if (old == null) return UsernameChange.Changed(claim, published = true, queued = !confirmed, oldReleased = null)
        // The old name is released only after the new claim is confirmed; until then the release waits in the outbox.
        val rel = pc.discovery.Directory.usernameReleaseEvent(s.nostrSecret, old.username, claim, bind, now)
        val relAcks = if (confirmed) runCatching { dir.publish(rel) }.getOrDefault(0) else 0
        if (relAcks == 0) queueOutbox(listOf(rel))
        return UsernameChange.Changed(claim, published = true, queued = relAcks == 0 || !confirmed, oldReleased = relAcks > 0)
    }

    /**
     * Publishes (renews) the current claim, e.g. after onboarding or on app open. If no relay acks, it is queued in the outbox
     * for a later retry. Returns null when there is no username. Blocking network.
     */
    fun publishCurrentUsername(s: State, dir: UsernameDirectory, now: Long = clock()): Boolean? = publishCurrentUsernameAcks(s, dir, now)?.let { it > 0 }

    /** Re-signs (renews) the current claim and publishes it. Returns how many relays acked (0 = queued for retry), null = no username. */
    fun publishCurrentUsernameAcks(s: State, dir: UsernameDirectory, now: Long = clock()): Int? {
        val ev = synchronized(LOCK) {
            val cur = settings().username ?: return null
            val renewed = UsernameClaim.create(s.identity, cur.username, s.counter, now, cur)
            val bind = KeyBinding.create(s.identity, s.nostrSecret, s.counter, now)
            save(s); saveSettings(settings().copy(username = renewed))
            pc.discovery.Directory.usernameEvent(s.nostrSecret, renewed, bind, now)
        }
        val acks = runCatching { dir.publish(ev) }.getOrDefault(0)
        if (acks < requiredAcks(dir)) queueOutbox(listOf(ev)) // not confirmed on enough relays: keep retrying
        return acks
    }

    /**
     * Onboarding: the first time the profile is public, claim [handle] (the name shown on the profile) if it is valid and free.
     * Returns the claimed name, or null if nothing was claimed (already have one, invalid, taken or directory unreachable).
     */
    fun ensureUsername(s: State, handle: String, dir: UsernameDirectory): String? {
        if (settings().username != null) return null
        val n = (Username.check(handle) as? Username.Check.Ok)?.name ?: return null
        val r = runCatching { dir.lookup(n, clock()) }.getOrNull() ?: return null
        if (r.claimants.any { it.identity != s.publicKey } || r.reservedFor(s.publicKey, clock())) return null
        claimUsername(s, n); publishCurrentUsername(s, dir); return n
    }

    // ---- search listing (search-to-connect, 24 Nov 2026) ----
    /** What this phone last published as its directory listing: the contact link ("" = withdrawn) and when. */
    data class Listing(val link: String, val publishedAt: Long)
    private val listingFile get() = File(dir, "listing.v1")
    fun listing(): Listing? = runCatching { CanonicalReader(listingFile.readBytes(), "pc-android-listing-v1").run { Listing(str(), u64()).also { end() } } }.getOrNull()
    private fun saveListing(l: Listing) { dir.mkdirs(); val tmp = File(dir, "listing.v1.tmp")
        tmp.writeBytes(CanonicalWriter("pc-android-listing-v1").str(l.link).u64(l.publishedAt).toByteArray()); check(tmp.renameTo(listingFile)) }

    /**
     * Publishes the signed reachability record that lets people who search for this user's @username or Keyline ID reach them:
     * [link] is the messaging contact link ("" withdraws it, e.g. after switching to Anonymous). Uses the existing
     * ReachabilityRecord + KeyBinding + Nostr event (d = pc-reach:<Keyline ID>); a newer seq supersedes older copies.
     * Returns true if >= 1 relay acked; otherwise the event waits in the outbox. Blocking network.
     */
    fun publishListing(s: State, dir: UsernameDirectory, link: String, now: Long = clock()): Boolean {
        val ev = synchronized(LOCK) {
            val rec = RecordFactory(s.identity, s.counter).reachability(now, link)
            val bind = KeyBinding.create(s.identity, s.nostrSecret, s.counter, now)
            save(s)
            ReachabilityEvents.reachabilityEvent(s.nostrSecret, rec, bind, s.hint, now)
        }
        val ok = runCatching { dir.publish(ev) }.getOrDefault(0) > 0
        if (!ok) queueOutbox(listOf(ev))
        saveListing(Listing(link, now))
        return ok
    }

    /** Signed events waiting for a relay ack (new claims or releases). Expired ones are dropped (relays would refuse them). */
    fun outbox(now: Long = clock()): List<NostrEvent> = synchronized(LOCK) {
        if (!outboxFile.exists()) return emptyList()
        runCatching { CanonicalReader(outboxFile.readBytes(), "pc-android-outbox-v1").run { strList().also { end() } }.map { NostrEvent.parse(it) } }.getOrDefault(emptyList())
            .filter { e -> e.tag("expiration")?.toLongOrNull()?.let { it > now } ?: true }
    }
    /** Adds events; an older queued event for the same address (pubkey + d) is replaced, like a NIP-33 relay would. */
    fun queueOutbox(evs: List<NostrEvent>) = synchronized(LOCK) {
        val keys = evs.map { it.pubkey to it.tag("d") }.toSet()
        writeOutbox((outbox().filter { (it.pubkey to it.tag("d")) !in keys } + evs).takeLast(50))
    }
    /** Retries every queued event; acked ones leave the queue. Returns how many are still waiting. Blocking network. */
    /** Relays that must ack before a claim counts as confirmed: 2 (or every relay if fewer are configured). */
    fun requiredAcks(dir: UsernameDirectory) = dir.relayCount.coerceIn(1, 2)

    fun flushOutbox(dir: UsernameDirectory): Int {
        val pending = outbox(); if (pending.isEmpty()) return 0
        val need = requiredAcks(dir)
        val confirmed = mutableSetOf<String>(); val unconfirmedClaimBy = mutableSetOf<String>()
        pending.filter { it.tag("pc-release") == null }.forEach { ev ->
            val a = runCatching { dir.publish(ev) }.getOrDefault(0)
            if (a >= need || (!ev.tag("d").orEmpty().startsWith("pc-user:") && a > 0)) confirmed += ev.id
            else if (ev.tag("d").orEmpty().startsWith("pc-user:")) unconfirmedClaimBy += ev.pubkey
        }
        // Releases go out only once the same key's new claim is confirmed.
        pending.filter { it.tag("pc-release") != null && it.pubkey !in unconfirmedClaimBy }.forEach { ev ->
            if (runCatching { dir.publish(ev) }.getOrDefault(0) > 0) confirmed += ev.id
        }
        val acked: Set<String> = confirmed
        return synchronized(LOCK) { outbox().filter { it.id !in acked }.also { writeOutbox(it) }.size }
    }
    private fun writeOutbox(evs: List<NostrEvent>) { dir.mkdirs()
        if (evs.isEmpty()) { outboxFile.delete(); return }
        val tmp = File(dir, "outbox.v1.tmp"); tmp.writeBytes(CanonicalWriter("pc-android-outbox-v1").strList(evs.map { it.toJson() }).toByteArray()); check(tmp.renameTo(outboxFile)) }
    private val outboxFile get() = File(dir, "outbox.v1")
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
        try { return BackupCodec.encrypt(passphrase, BackupPayload(seed, s.nostrSecret.copyOf(), s.counter.current, clock(), s.previous.map { it.bytes },
            username = settings().username?.username)) }
        finally { seed.fill(0) }
    }

    /** Restore replaces the local identity. The seq counter resumes from max(backup seq, now) so old records can't win. */
    fun restore(file: ByteArray, passphrase: CharArray): State {
        val p = BackupCodec.decrypt(passphrase, file)
        try {
            val s = State(IdentityKeyPair.fromSeed(p.identitySeed), p.nostrSecret.copyOf(), SeqCounter(maxOf(p.seqLast, clock())), "",
                p.previousIdentities.map { PublicIdentity(it) }, emptyList(), p.createdAt)
            val saved = save(withHint(s))
            // 1.3.7: the backup also carries the @username. Re-claim it locally with the restored key (same owner);
            // the directory publish happens on the next app open while the profile is Public.
            p.username?.let { u -> runCatching { claimUsername(saved, u) } }
            return saved
        } finally { p.wipe() }
    }

    fun delete() { file.delete(); contactsFile.delete(); settingsFile.delete(); inboxFile.delete(); outboxFile.delete(); listingFile.delete() }

    /** Backup prompt: never at signup; shown from the 2nd day, again 7 days after "Later", gone once a backup exists. */
    fun showBackupPrompt(s: State, now: Long = clock()): Boolean { val st = settings()
        return st.backupDoneAt == null && now - s.createdAt >= Time.DAY && (st.backupPromptDismissedAt == null || now - st.backupPromptDismissedAt >= 7 * Time.DAY) }

    /** Invite QR / link (30 days, 50 uses). Contacts who use it stay friction-free. Cached and renewed when near expiry. */
    fun currentInvite(s: State, now: Long = clock()): pc.inbox.Invite {
        val f = File(dir, "invite.v1")
        if (f.exists()) runCatching { pc.inbox.Invite.decode(f.readBytes()) }.getOrNull()?.takeIf { it.issuer == s.publicKey && it.expiresAt - now > 7 * Time.DAY }?.let { return it }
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
        st.username?.let { u -> val renewed = UsernameClaim.create(s.identity, u.username, s.counter, now, u); saveSettings(settings().copy(username = renewed))
            ev += pc.discovery.Directory.usernameEvent(s.nostrSecret, renewed, bind, now) }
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
