package pc.discovery

import kotlinx.serialization.json.*
import pc.identity.*

/** How hints are computed. v1 = NumberFormat.shortHint. Tests inject a weak scheme to create real collisions. */
fun interface HintScheme { fun hint(id: PublicIdentity): String }
val HINT_V1 = HintScheme { NumberFormat.shortHint(it) }

enum class Flag { EQUIVOCATION, STALE_RECORD_SERVED, KEY_MOVED }

/** One identity found under a hint. The UI must show every match and require the safety code to pick one. */
data class Match(val identity: PublicIdentity, val record: ReachabilityRecord, val envelope: SignedEnvelope, val liveness: Liveness,
                 val flags: Set<Flag>, val movedTo: PublicIdentity? = null, val relaysSeen: Int)

data class LookupResult(val hint: String, val matches: List<Match>, val rejected: Map<Verdict, Int>, val expired: List<PublicIdentity>)

/**
 * Publishes and resolves records through one or more relays (direct localhost or via Tor to an onion relay).
 * Relays are untrusted storage: everything is verified client-side (m2-identity-spec §5 to §8).
 * [memory] = this device's SeqTracker of previously accepted records, to flag rollbacks by a relay.
 */
class Directory(private val relays: List<RelayClient>, private val hints: HintScheme = HINT_V1, private val memory: SeqTracker = SeqTracker()) {

    fun publish(ev: NostrEvent): List<RelayClient.PublishResult> = relays.map { it.publish(ev) }

    private fun filter(d: String) = buildJsonObject { putJsonArray("kinds") { add(NostrEvent.KIND_APP_DATA) }; putJsonArray("#d") { add(d) } }

    /**
     * INTERNAL since M4: the 16-digit hint is no longer shown, typed or dialed (Zen, 23 Nov 2026). It survives only as the
     * key-derived directory index (`pc-reach:<hint>` d-tag) that [lookupByNumber] uses under the hood after a QR/username gives the key.
     */
    internal fun lookupByHint(hint: String, now: Long): LookupResult {
        val h = NumberFormat.parseHintLoose(hint)
        val events = relays.flatMap { r -> r.query(filter("pc-reach:$h")).map { it to r } }
        val rejected = HashMap<Verdict, Int>(); val expired = LinkedHashSet<PublicIdentity>()
        val valid = HashMap<PublicIdentity, MutableList<Pair<ReachabilityEvents.Resolved, RelayClient>>>()
        for ((ev, relay) in events) {
            val c = ReachabilityEvents.verifyReachability(ev, Verifier(), now, checkHint = false)
            val d = ev.tag("d")
            if (c.ok && d != "pc-reach:" + hints.hint(c.value!!.record.identity)) { rejected.merge(Verdict.WRONG_KEY, 1, Int::plus); continue } // hint squatting
            if (c.ok) valid.getOrPut(c.value!!.record.identity) { mutableListOf() } += c.value!! to relay
            else {
                rejected.merge(c.verdict, 1, Int::plus)
                if (c.verdict == Verdict.EXPIRED) runCatching { KeyBinding.decode(ev.tag("pc-bind")!!.unb64url()).identity }.getOrNull()?.let { expired += it }
            }
        }
        val hbs = relays.flatMap { it.query(filter("pc-hb:$h")) }
        val moves = relays.flatMap { it.query(filter("pc-move:$h")) }
        val matches = valid.map { (id, list) ->
            val top = list.maxOf { it.first.record.seq }
            val best = list.filter { it.first.record.seq == top }
            val flags = mutableSetOf<Flag>()
            if (best.map { it.first.envelope.digest().toList() }.distinct().size > 1) flags += Flag.EQUIVOCATION
            val chosen = best.first().first
            when (memory.check(id, RecordType.REACHABILITY, chosen.record.seq, chosen.envelope.digest())) {
                Verdict.REPLAY_OLD_SEQ -> flags += Flag.STALE_RECORD_SERVED
                Verdict.EQUIVOCATION -> flags += Flag.EQUIVOCATION
                else -> if (Flag.EQUIVOCATION !in flags) memory.accept(id, RecordType.REACHABILITY, chosen.record.seq, chosen.envelope.digest())
            }
            val hb = hbs.mapNotNull { ev -> heartbeatFor(ev, id, now) }.maxByOrNull { it.seq }
            val move = moves.mapNotNull { ev -> moveFor(ev, id, now) }.maxByOrNull { it.seq }
            if (move != null) flags += Flag.KEY_MOVED
            Match(id, chosen.record, chosen.envelope, HeartbeatPolicy.status(hb, chosen.envelope, now), flags, move?.new, list.map { it.second }.distinct().size)
        }.sortedBy { it.identity.fullNumber }
        return LookupResult(h, matches, rejected, expired.filter { it !in valid.keys })
    }

    /** Lookup when the user has the full number (QR/link): only that identity is accepted. */
    fun lookupByNumber(full: String, now: Long): Match? {
        val id = NumberFormat.parseFullNumber(full)
        return lookupByHint(hints.hint(id), now).matches.firstOrNull { it.identity == id }
    }

    private fun heartbeatFor(ev: NostrEvent, id: PublicIdentity, now: Long): Heartbeat? {
        if (!ev.verifyNostr() || ev.tag("pc-ed25519") != id.bytes.hex()) return null
        val b = runCatching { KeyBinding.decode(ev.tag("pc-bind")!!.unb64url()) }.getOrNull() ?: return null
        if (b.verify(now) != Verdict.VALID || b.identity != id || !b.nostrPub.contentEquals(ev.pubkey.unhex())) return null
        val c = Verifier().heartbeat(ev.content.unb64url(), now, expected = id)
        return if (c.ok) c.value else null
    }
    private fun moveFor(ev: NostrEvent, id: PublicIdentity, now: Long): KeyMove? {
        if (!ev.verifyNostr()) return null
        val m = runCatching { KeyMove.decode(ev.content.unb64url()) }.getOrNull() ?: return null
        return if (m.old == id && m.verify(now) == Verdict.VALID) m else null
    }

    // ---- usernames (lookup handles; never proof of identity) ----
    fun lookupUsername(name: String, now: Long, pinned: PublicIdentity? = null): UsernameResolver.Result {
        val u = Username.normalize(name)
        val exact = relays.flatMap { it.query(filter("pc-user:$u")) }
        val look = relays.flatMap { r -> r.query(buildJsonObject { putJsonArray("kinds") { add(NostrEvent.KIND_APP_DATA) }; putJsonArray("#t") { add("pc-uskel:" + Username.skeleton(u)) } }) }
        return resolveUsernameEvents(u, exact, look, now, pinned)
    }

    companion object {
        /** Verifies fetched events client-side and resolves [name]. Release records (see [usernameReleaseEvent]) count as the key's newer claim. */
        fun resolveUsernameEvents(name: String, exact: List<NostrEvent>, look: List<NostrEvent>, now: Long, pinned: PublicIdentity? = null): UsernameResolver.Result =
            UsernameResolver.resolve(Username.normalize(name), exact.mapNotNull { usernameClaimFrom(it, now) }, now, pinned, look.mapNotNull { usernameClaimFrom(it, now) },
                (exact + look).mapNotNull { releaseFrom(it, now) })

        /** A verified release record: the key moved from the `pc-release` name to its successor claim's name. */
        fun releaseFrom(ev: NostrEvent, now: Long): UsernameResolver.Release? {
            val released = ev.tag("pc-release") ?: return null
            val c = usernameClaimFrom(ev, now)?.takeIf { it.verify(now) == Verdict.VALID } ?: return null
            return UsernameResolver.Release(c.identity, released, c.createdAt)
        }

        /**
         * Accepts a plain claim (d = pc-user:<claim.username>) or a release record (d = pc-user:<released>, pc-release = <released>,
         * content = the same key's NEWER claim for a different name). Signatures and the key binding are checked exactly as before.
         */
        internal fun usernameClaimFrom(ev: NostrEvent, now: Long): UsernameClaim? {
            if (!ev.verifyNostr() || ev.kind != NostrEvent.KIND_APP_DATA) return null
            val b = runCatching { KeyBinding.decode(ev.tag("pc-bind")!!.unb64url()) }.getOrNull() ?: return null
            if (b.verify(now) != Verdict.VALID || !b.nostrPub.contentEquals(ev.pubkey.unhex())) return null
            val c = runCatching { UsernameClaim.decode(ev.content.unb64url()) }.getOrNull() ?: return null
            if (c.identity != b.identity) return null
            val d = ev.tag("d"); val released = ev.tag("pc-release")
            return when {
                released == null -> c.takeIf { d == "pc-user:" + c.username }
                else -> c.takeIf { released != c.username && d == "pc-user:$released" && (Username.check(released) as? Username.Check.Ok)?.name == released }
            }
        }

        fun usernameEvent(nostrPriv: ByteArray, claim: UsernameClaim, binding: KeyBinding, now: Long): NostrEvent =
            NostrEvent.sign(nostrPriv, now, NostrEvent.KIND_APP_DATA, listOf(listOf("d", "pc-user:" + claim.username), listOf("t", "pc-uskel:" + Username.skeleton(claim.username)),
                listOf("pc-v", "1"), listOf("pc-ed25519", claim.identity.bytes.hex()), listOf("pc-bind", binding.encode().b64url()), listOf("expiration", claim.expiresAt.toString())),
                claim.encode().b64url())

        /**
         * Username release (editable usernames). Nostr has no reliable delete, so the old name is released with a SIGNED SUPERSEDING
         * RECORD: an addressable event at the OLD name's address (d = pc-user:<old>) whose content is the key's NEW claim
         * ([successor], higher seq). Relays that follow NIP-33 replace the old claim (same pubkey, kind, d); clients that still see
         * the old claim drop it because a key's newest claim is its only name ([UsernameResolver]). Reuses the existing
         * UsernameClaim/KeyBinding/Nostr signatures; no new crypto. Lives until the successor expires (the old claim expires sooner).
         */
        fun usernameReleaseEvent(nostrPriv: ByteArray, oldUsername: String, successor: UsernameClaim, binding: KeyBinding, now: Long): NostrEvent {
            val old = Username.normalize(oldUsername); require(old != successor.username) { "release must point to a different name" }
            return NostrEvent.sign(nostrPriv, now, NostrEvent.KIND_APP_DATA, listOf(listOf("d", "pc-user:$old"), listOf("t", "pc-uskel:" + Username.skeleton(old)),
                listOf("pc-v", "1"), listOf("pc-ed25519", successor.identity.bytes.hex()), listOf("pc-bind", binding.encode().b64url()), listOf("pc-release", old),
                listOf("expiration", successor.expiresAt.toString())), successor.encode().b64url())
        }

        /** Key-move event, signed by the OLD identity's bound Nostr key, addressed by the old hint. */
        fun keyMoveEvent(oldNostrPriv: ByteArray, move: KeyMove, oldHint: String, now: Long): NostrEvent =
            NostrEvent.sign(oldNostrPriv, now, NostrEvent.KIND_APP_DATA, listOf(listOf("d", "pc-move:$oldHint"), listOf("pc-v", "1"),
                listOf("pc-ed25519", move.old.bytes.hex())), move.encode().b64url())
    }
}


/** Directory conflicts feed the badge: equivocation or a stale record served by a relay = RECORD_CONFLICT (red banner). */
fun Match.badgeAnomalies(): Set<pc.security.Anomaly> =
    if (Flag.EQUIVOCATION in flags || Flag.STALE_RECORD_SERVED in flags) setOf(pc.security.Anomaly.RECORD_CONFLICT) else emptySet()
