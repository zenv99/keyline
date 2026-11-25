package pc.identity

/**
 * Optional usernames (m3b spec in design-v1 §10). A username is a LOOKUP HANDLE only: it maps to a key the
 * same way a hint does, and never proves identity. Trust still comes from the safety code / QR.
 *
 * Rules: ASCII only (no Unicode at all, so no homoglyph scripts), 3 to 20 chars, a-z 0-9 '.' '_',
 * starts with a letter, no doubled or trailing separators. Uppercase ASCII is folded to lowercase.
 */
object Username {
    const val MIN = 3; const val MAX = 20
    val RESERVED = setOf("admin", "administrator", "root", "support", "help", "helpdesk", "official", "security", "verify", "verified",
        "system", "pc", "privatecall", "privatecalling", "team", "staff", "mod", "moderator", "null", "undefined", "everyone", "here",
        "me", "you", "owner", "info", "abuse", "police", "emergency", "bank", "wallet", "test")

    sealed class Check { data class Ok(val name: String) : Check(); data class Bad(val why: String) : Check() }

    fun check(input: String): Check {
        val s = input.trim().removePrefix("@")
        if (s.any { it.code > 0x7E || it.code < 0x21 }) return Check.Bad("Only English letters a–z, digits, dot and underscore are allowed.")
        val n = s.lowercase()
        if (n.length !in MIN..MAX) return Check.Bad("Use $MIN to $MAX characters.")
        if (!n.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' }) return Check.Bad("Only a–z, 0–9, dot and underscore are allowed.")
        if (n[0] !in 'a'..'z') return Check.Bad("Start with a letter.")
        if (n.last() == '.' || n.last() == '_') return Check.Bad("Can't end with a dot or underscore.")
        if (Regex("[._]{2}").containsMatchIn(n)) return Check.Bad("No two dots or underscores in a row.")
        if (skeleton(n) in RESERVED_SKELETONS) return Check.Bad("That name is reserved.")
        return Check.Ok(n)
    }
    fun normalize(input: String): String = (check(input) as? Check.Ok)?.name ?: throw MalformedException("bad username")
    fun display(name: String) = "@$name"

    /** Confusable skeleton for ASCII: names with the same skeleton look alike (zen.357 / zen_357 / zen.35t / 2en357). */
    fun skeleton(name: String): String {
        var s = name.lowercase().filter { it != '.' && it != '_' && it != '-' }
        s = s.replace("rn", "m").replace("vv", "w").replace("cl", "d")
        s = s.map { when (it) { '0' -> 'o'; '1', 'i', 'j', '|' -> 'l'; '5' -> 's'; '2' -> 'z'; '8' -> 'b'; '3' -> 'e'; '4' -> 'a'; '6', '9', 'q' -> 'g'; '7' -> 't'; 'u' -> 'v'; else -> it } }.joinToString("")
        return s.replace(Regex("(.)\\1+"), "$1") // "zeen" ~ "zen"
    }
    private val RESERVED_SKELETONS = RESERVED.map { skeleton(it) }.toSet()
}

/** Signed claim: identity -> username. firstClaimedAt is carried over on every renewal (self-asserted; see resolver). */
class UsernameClaim(val identity: PublicIdentity, val username: String, val seq: Long, val firstClaimedAt: Long, val createdAt: Long, val expiresAt: Long, val sig: ByteArray) {
    fun statement() = statement(identity, username, seq, firstClaimedAt, createdAt, expiresAt)
    fun encode(): ByteArray = CanonicalWriter("pc-username-env-v1").bytes(statement()).bytes(sig).toByteArray()
    fun digest() = Crypto.sha256(encode())
    fun verify(now: Long): Verdict = when {
        (Username.check(username) as? Username.Check.Ok)?.name != username -> Verdict.MALFORMED
        firstClaimedAt > createdAt || expiresAt <= createdAt -> Verdict.MALFORMED
        expiresAt - createdAt > Time.MAX_LIFETIME -> Verdict.LIFETIME_TOO_LONG
        !identity.verify(statement(), sig) -> Verdict.BAD_SIGNATURE
        createdAt > now + Time.MAX_SKEW -> Verdict.NOT_YET_VALID
        now >= expiresAt -> Verdict.EXPIRED
        else -> Verdict.VALID
    }
    companion object {
        fun statement(id: PublicIdentity, u: String, seq: Long, first: Long, created: Long, expires: Long): ByteArray =
            CanonicalWriter("pc-username-v1").bytes(id.bytes).str(u).u64(seq).u64(first).u64(created).u64(expires).toByteArray()
        fun decode(b: ByteArray): UsernameClaim = CanonicalReader(b, "pc-username-env-v1").run {
            val st = bytes(); val sig = bytes(); end()
            CanonicalReader(st, "pc-username-v1").run { UsernameClaim(PublicIdentity(bytes()), str(), u64(), u64(), u64(), u64(), sig).also { end() } }
        }
        /** New claim or renewal (pass the previous claim to keep firstClaimedAt). Renew monthly, like the heartbeat. */
        fun create(key: IdentityKeyPair, username: String, counter: SeqCounter, now: Long, previous: UsernameClaim? = null, lifetime: Long = Time.MAX_LIFETIME): UsernameClaim {
            val u = Username.normalize(username); val seq = counter.next(now)
            val first = previous?.takeIf { it.username == u && it.identity == key.publicKey }?.firstClaimedAt ?: now
            return UsernameClaim(key.publicKey, u, seq, first, now, now + lifetime, key.sign(statement(key.publicKey, u, seq, first, now, now + lifetime)))
        }
    }
}

/**
 * Resolves a username from fetched claims. Relays can't enforce uniqueness, so Keyline applies one rule on every phone
 * (Zen, 25 Nov 2026): DUPLICATE USERNAMES ARE NOT PERMITTED.
 *  - The earliest valid claim (firstClaimedAt, then key order) is the owner ([Result.winner]). Later claims by other keys are
 *    ignored, but counted ([Result.ignoredCount]) so the UI always warns "others also tried this name, verify by QR".
 *    firstClaimedAt is signed but SELF-ASSERTED: a key can backdate it (never before [EPOCH]). The warning, the safety code
 *    and pinning are the real protection; the rule only makes the honest case deterministic.
 *  - A released name (signed release record, [Release]) is reserved for [RESERVE_AFTER_RELEASE]: claims by other keys are
 *    ignored until then, so nobody can grab a name the moment its owner renames.
 *  - This device pins username -> key on first use (TOFU): [Result.pinChanged] if the pinned key isn't the owner any more.
 * One active username per key: a key's newest claim (highest seq) is its only name.
 */
object UsernameResolver {
    /** Directory launch floor for firstClaimedAt (1 Nov 2026 00:00 UTC): older values are backdated and ignored. */
    const val EPOCH = 1_793_491_200L
    const val RESERVE_AFTER_RELEASE = 30 * Time.DAY

    enum class Status { NOT_FOUND, UNIQUE, CONTESTED }
    data class Claimant(val identity: PublicIdentity, val claim: UsernameClaim, val pinned: Boolean)
    /** [identity] released [username] at [at] (createdAt of its successor claim). */
    data class Release(val identity: PublicIdentity, val username: String, val at: Long)
    data class Result(val username: String, val status: Status, val claimants: List<Claimant>, val pinChanged: Boolean, val lookalikes: List<String>,
                      val reservedUntil: Long? = null, val reservedBy: PublicIdentity? = null) {
        /** The owner: earliest valid claim. Never null when status != NOT_FOUND. */
        val winner: Claimant? get() = claimants.firstOrNull()
        /** Later claims by other keys that are ignored (shown only as a warning). */
        val ignoredCount: Int get() = (claimants.size - 1).coerceAtLeast(0)
        fun ownedBy(id: PublicIdentity) = winner?.identity == id
        fun reservedFor(id: PublicIdentity, now: Long) = reservedUntil != null && now < reservedUntil && reservedBy != id
    }

    fun resolve(username: String, claims: List<UsernameClaim>, now: Long, pinned: PublicIdentity? = null, lookalikeClaims: List<UsernameClaim> = emptyList(),
                releases: List<Release> = emptyList()): Result {
        val u = Username.normalize(username)
        val latestPerKey = (claims + lookalikeClaims).filter { it.verify(now) == Verdict.VALID && it.firstClaimedAt >= EPOCH }
            .groupBy { it.identity }.mapValues { (_, l) -> l.maxBy { it.seq } }
        // Newest release of this name by a key that really moved off it, still inside the cooldown.
        val hold = releases.filter { it.username == u && latestPerKey[it.identity]?.username != u && now < it.at + RESERVE_AFTER_RELEASE }.maxByOrNull { it.at }
        val active = latestPerKey.values.filter { it.username == u }
            // A release only blocks NEW claims (made after it). It never knocks out a claim that already existed, so a stranger
            // publishing a fake "release" can't take a name from its owner (at worst it holds a FREE name for 30 days).
            .filter { hold == null || it.identity == hold.identity || it.firstClaimedAt < hold.at }
            .sortedWith(compareBy<UsernameClaim> { it.firstClaimedAt }.thenBy { it.identity.fullNumber })
        val claimants = active.map { Claimant(it.identity, it, it.identity == pinned) }
        val status = when (claimants.size) { 0 -> Status.NOT_FOUND; 1 -> Status.UNIQUE; else -> Status.CONTESTED }
        val pinChanged = pinned != null && claimants.firstOrNull()?.identity != pinned
        val sk = Username.skeleton(u)
        val look = latestPerKey.values.map { it.username }.filter { it != u && Username.skeleton(it) == sk }.distinct().sorted()
        val held = hold?.takeIf { claimants.isEmpty() }
        return Result(u, status, claimants, pinChanged, look, held?.let { it.at + RESERVE_AFTER_RELEASE }, held?.identity)
    }
}
