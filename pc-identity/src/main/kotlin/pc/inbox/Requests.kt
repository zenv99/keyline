package pc.inbox

import pc.identity.*

/**
 * First-contact request (M4). Signed by the sender's identity key.
 * The powCapability / powNonce fields remain in the encoding for compatibility, but proof-of-work
 * is disabled (Pow.ENABLED = false, 24 Nov 2026). See design-v1.md §4.
 * statement = canonical("pc-request-v1", sender, recipient, name, note, contactAddress, issuedAt, powCapability)
 * signature covers statement || nonce.
 */
class ContactRequest(val sender: PublicIdentity, val recipient: PublicIdentity, val displayName: String, val note: String, val contactAddress: String,
                     val issuedAt: Long, val powCapability: String, val powNonce: Long, val sig: ByteArray, val invite: ByteArray? = null) {
    fun statement() = statement(sender, recipient, displayName, note, contactAddress, issuedAt, powCapability, invite)
    fun inviteOrNull(): Invite? = invite?.let { runCatching { Invite.decode(it) }.getOrNull() }
    fun digest(): ByteArray = Crypto.sha256(statement())
    fun encode(): ByteArray = CanonicalWriter("pc-request-env-v1").bytes(statement()).u64(powNonce).bytes(sig).toByteArray()
    private fun signed() = CanonicalWriter("pc-request-sig-v1").bytes(statement()).u64(powNonce).toByteArray()

    enum class Check { OK, OK_INVITED, MALFORMED, BAD_SIGNATURE, WRONG_RECIPIENT, TOO_OLD, FROM_FUTURE, WEAK_POW_PARAMS, BAD_POW, BAD_INVITE }

    fun verify(me: PublicIdentity, required: PowParams, now: Long): Check {
        if (displayName.length !in 1..MAX_NAME || note.length > MAX_NOTE || contactAddress.length > MAX_ADDR || displayName.any { it.isISOControl() }) return Check.MALFORMED
        if (recipient != me) return Check.WRONG_RECIPIENT
        if (issuedAt > now + Time.MAX_SKEW) return Check.FROM_FUTURE
        if (now - issuedAt > MAX_AGE) return Check.TOO_OLD
        if (invite != null) {
            val inv = inviteOrNull() ?: return Check.BAD_INVITE
            if (!inv.valid(me, now)) return Check.BAD_INVITE
            return if (sender.verify(signed(), sig)) Check.OK_INVITED else Check.BAD_SIGNATURE
        }
        if (!Pow.ENABLED) {
            return if (sender.verify(signed(), sig)) Check.OK else Check.BAD_SIGNATURE
        }
        val p = runCatching { PowParams.parse(listOf(powCapability)) }.getOrNull() ?: return Check.MALFORMED
        // accept proofs made for the params that were current shortly before (receiver may have just raised them) only if at least as hard
        if (p.bits < required.bits || p.memKiB < required.memKiB || p.iterations < required.iterations) return Check.WEAK_POW_PARAMS
        if (!sender.verify(signed(), sig)) return Check.BAD_SIGNATURE
        if (!Pow.verify(p, Pow.challenge(recipient, sender, issuedAt, digest()), powNonce)) return Check.BAD_POW
        return Check.OK
    }

    companion object {
        const val MAX_NAME = 64; const val MAX_NOTE = 280; const val MAX_ADDR = 2048; const val MAX_AGE = 2 * Time.DAY
        fun statement(s: PublicIdentity, r: PublicIdentity, name: String, note: String, addr: String, t: Long, cap: String, invite: ByteArray? = null): ByteArray =
            CanonicalWriter("pc-request-v1").bytes(s.bytes).bytes(r.bytes).str(name).str(note).str(addr).u64(t).str(cap).opt(invite?.b64url()).toByteArray()
        fun decode(b: ByteArray): ContactRequest = CanonicalReader(b, "pc-request-env-v1").run {
            val st = bytes(); val nonce = u64(); val sig = bytes(); end()
            CanonicalReader(st, "pc-request-v1").run { ContactRequest(PublicIdentity(bytes()), PublicIdentity(bytes()), str(), str(), str(), u64(), str(), nonce, sig, opt()?.unb64url()).also { end() } }
        }
        /** Sender side, invited (scanned my QR / used my link): friction-free, no escalation. */
        fun createInvited(key: IdentityKeyPair, invite: Invite, name: String, note: String, addr: String, now: Long): ContactRequest {
            val inv = invite.encode(); val st = statement(key.publicKey, invite.issuer, name, note, addr, now, "invite", inv)
            return ContactRequest(key.publicKey, invite.issuer, name, note, addr, now, "invite", 0, key.sign(CanonicalWriter("pc-request-sig-v1").bytes(st).u64(0).toByteArray()), inv)
        }
        /** Sender side: builds and signs. Pow.solve is a no-op while Pow.ENABLED is false. */
        fun create(key: IdentityKeyPair, recipient: PublicIdentity, params: PowParams, name: String, note: String, addr: String, now: Long,
                   cancel: () -> Boolean = { false }, progress: (Long) -> Unit = {}): Pair<ContactRequest, Pow.Proof>? {
            val cap = params.capability()
            val st = statement(key.publicKey, recipient, name, note, addr, now, cap)
            val proof = Pow.solve(params, Pow.challenge(recipient, key.publicKey, now, Crypto.sha256(st)), cancel = cancel, progress = progress) ?: return null
            val sig = key.sign(CanonicalWriter("pc-request-sig-v1").bytes(st).u64(proof.nonce).toByteArray())
            return ContactRequest(key.publicKey, recipient, name, note, addr, now, cap, proof.nonce, sig) to proof
        }
    }
}

/**
 * Invite (M4, Zen): contacts who come through MY invite (QR shown in person, or a link I shared) stay friction-free.
 * Signed by me; expires; limited uses. A request carries the invite; my inbox checks it.
 */
class Invite(val issuer: PublicIdentity, val id: ByteArray, val expiresAt: Long, val maxUses: Int, val sig: ByteArray) {
    fun statement() = CanonicalWriter("pc-invite-v1").bytes(issuer.bytes).bytes(id).u64(expiresAt).u8(maxUses).toByteArray()
    fun encode(): ByteArray = CanonicalWriter("pc-invite-env-v1").bytes(statement()).bytes(sig).toByteArray()
    fun valid(me: PublicIdentity, now: Long) = issuer == me && id.size == 16 && now < expiresAt && maxUses in 1..255 && issuer.verify(statement(), sig)
    /** Text form used inside the QR / link: "pcinv1:<full number>:<b64url invite>". */
    fun toText(username: String? = null) = "pcinv1:" + issuer.fullNumber + ":" + encode().b64url() + (username?.let { ":$it" } ?: "")
    companion object {
        const val QR_LIFETIME = 30 * Time.DAY
        fun create(key: IdentityKeyPair, now: Long, lifetime: Long = QR_LIFETIME, maxUses: Int = 50): Invite {
            val id = Crypto.random(16); val st = CanonicalWriter("pc-invite-v1").bytes(key.publicKey.bytes).bytes(id).u64(now + lifetime).u8(maxUses).toByteArray()
            return Invite(key.publicKey, id, now + lifetime, maxUses, key.sign(st))
        }
        fun decode(b: ByteArray): Invite = CanonicalReader(b, "pc-invite-env-v1").run {
            val st = bytes(); val sig = bytes(); end()
            CanonicalReader(st, "pc-invite-v1").run { Invite(PublicIdentity(bytes()), bytes(), u64(), u8(), sig).also { end() } }
        }
        /** Parses a scanned QR / link. Also accepts a bare full number (then there is no invite; the request goes through the inbox). */
        fun parseText(t: String): Pair<PublicIdentity, Invite?>? = parse(t)?.let { it.first to it.second }
        /** (key, invite, username shown by the inviter: a hint only, not proof). */
        fun parse(t: String): Triple<PublicIdentity, Invite?, String?>? = runCatching {
            if (t.startsWith("pcinv1:")) { val parts = t.split(':'); val inv = decode(parts[2].unb64url()); val id = NumberFormat.parseFullNumber(parts[1])
                val u = parts.getOrNull(3)?.let { (Username.check(it) as? Username.Check.Ok)?.name }
                if (inv.issuer != id) null else Triple(id, inv, u) } else Triple(NumberFormat.parseFullNumber(t.trim()), null, null)
        }.getOrNull()
    }
}

/** Sliding-window limits. Per sender key and global; blocked/reported senders are dropped silently. */
data class RateLimits(val perSenderMax: Int = 3, val perSenderWindow: Long = Time.DAY, val globalMax: Int = 60, val globalWindow: Long = 3600)

class RateLimiter(private val limits: RateLimits) {
    private val perSender = HashMap<PublicIdentity, ArrayDeque<Long>>(); private val global = ArrayDeque<Long>()
    @Synchronized fun allow(sender: PublicIdentity, now: Long): Boolean {
        fun ArrayDeque<Long>.prune(w: Long) { while (isNotEmpty() && first() <= now - w) removeFirst() }
        global.prune(limits.globalWindow); val q = perSender.getOrPut(sender) { ArrayDeque() }; q.prune(limits.perSenderWindow)
        if (global.size >= limits.globalMax || q.size >= limits.perSenderMax) return false
        global.addLast(now); q.addLast(now); return true
    }
}

/**
 * Request inbox: every first contact lands here, never directly in chats or as a ringing call.
 * Order of checks is cheap-first: size/decode → blocklist → rate limit → signature (PoW verification is a no-op).
 * "Report" is LOCAL ONLY in the MVP: it blocks the sender and stores a report record on the device; nothing is sent anywhere.
 */
class RequestInbox(var params: PowParams = PowParams.DEFAULT, limits: RateLimits = RateLimits(), private val me: PublicIdentity, private val clock: () -> Long) {
    enum class State { PENDING, ACCEPTED, BLOCKED, REPORTED }
    enum class Outcome { ADDED, ACCEPTED_INVITED, DUPLICATE, DROPPED_BLOCKED, RATE_LIMITED, REJECTED, ALREADY_CONTACT }
    data class Entry(val request: ContactRequest, val receivedAt: Long, val state: State, val liveness: Liveness? = null)
    data class Report(val sender: PublicIdentity, val requestDigest: ByteArray, val reason: String, val at: Long)
    data class Received(val outcome: Outcome, val check: ContactRequest.Check? = null)

    private val limiter = RateLimiter(limits)
    private val entries = LinkedHashMap<PublicIdentity, Entry>()
    val blocked = LinkedHashSet<PublicIdentity>(); val reports = ArrayList<Report>(); val contacts = LinkedHashSet<PublicIdentity>()
    val inviteUses = LinkedHashMap<String, Int>()

    fun receive(bytes: ByteArray): Received {
        if (bytes.size > 4096) return Received(Outcome.REJECTED, ContactRequest.Check.MALFORMED)
        val r = runCatching { ContactRequest.decode(bytes) }.getOrNull() ?: return Received(Outcome.REJECTED, ContactRequest.Check.MALFORMED)
        val now = clock()
        if (r.sender in blocked) return Received(Outcome.DROPPED_BLOCKED)
        if (r.sender in contacts) return Received(Outcome.ALREADY_CONTACT)
        entries[r.sender]?.let { if (it.request.digest().contentEquals(r.digest())) return Received(Outcome.DUPLICATE) }
        if (!limiter.allow(r.sender, now)) return Received(Outcome.RATE_LIMITED)
        val c = r.verify(me, params, now)
        if (c == ContactRequest.Check.OK_INVITED) {
            val inv = r.inviteOrNull()!!; val k = inv.id.b64url(); val used = inviteUses[k] ?: 0
            if (used >= inv.maxUses) return Received(Outcome.REJECTED, ContactRequest.Check.BAD_INVITE)
            inviteUses[k] = used + 1; entries[r.sender] = Entry(r, now, State.ACCEPTED); contacts += r.sender
            return Received(Outcome.ACCEPTED_INVITED, c)
        }
        if (c != ContactRequest.Check.OK) return Received(Outcome.REJECTED, c)
        entries[r.sender] = Entry(r, now, State.PENDING)
        return Received(Outcome.ADDED, c)
    }
    fun pending(): List<Entry> = entries.values.filter { it.state == State.PENDING }.sortedByDescending { it.receivedAt }
    fun all(): List<Entry> = entries.values.toList()
    fun setLiveness(sender: PublicIdentity, l: Liveness) { entries[sender]?.let { entries[sender] = it.copy(liveness = l) } }
    fun accept(sender: PublicIdentity): ContactRequest? = entries[sender]?.let { entries[sender] = it.copy(state = State.ACCEPTED); contacts += sender; it.request }
    fun block(sender: PublicIdentity) { blocked += sender; entries[sender]?.let { entries[sender] = it.copy(state = State.BLOCKED) } }
    fun report(sender: PublicIdentity, reason: String) {
        val e = entries[sender] ?: return
        reports += Report(sender, e.request.digest(), reason.take(200), clock()); block(sender); entries[sender] = e.copy(state = State.REPORTED)
    }

    // ---- persistence (app-private file) ----
    fun encode(): ByteArray {
        val w = CanonicalWriter("pc-inbox-v1").u8(params.memKiB / 1024).u8(params.iterations).u8(params.bits)
        w.u64(entries.size.toLong()); entries.values.forEach { w.bytes(it.request.encode()).u64(it.receivedAt).u8(it.state.ordinal) }
        w.u64(blocked.size.toLong()); blocked.forEach { w.bytes(it.bytes) }
        w.u64(contacts.size.toLong()); contacts.forEach { w.bytes(it.bytes) }
        w.u64(reports.size.toLong()); reports.forEach { w.bytes(it.sender.bytes).bytes(it.requestDigest).str(it.reason).u64(it.at) }
        w.u64(inviteUses.size.toLong()); inviteUses.forEach { (k, v) -> w.str(k).u64(v.toLong()) }
        return w.toByteArray()
    }
    companion object {
        fun decode(b: ByteArray, me: PublicIdentity, limits: RateLimits = RateLimits(), clock: () -> Long): RequestInbox = CanonicalReader(b, "pc-inbox-v1").run {
            val inbox = RequestInbox(PowParams(u8() * 1024, u8(), u8()), limits, me, clock)
            repeat(u64().toInt()) { val r = ContactRequest.decode(bytes()); inbox.entries[r.sender] = Entry(r, u64(), State.entries[u8()]) }
            repeat(u64().toInt()) { inbox.blocked += PublicIdentity(bytes()) }
            repeat(u64().toInt()) { inbox.contacts += PublicIdentity(bytes()) }
            repeat(u64().toInt()) { inbox.reports += Report(PublicIdentity(bytes()), bytes(), str(), u64()) }
            repeat(u64().toInt()) { inbox.inviteUses[str()] = u64().toInt() }
            end(); inbox
        }
    }
}
