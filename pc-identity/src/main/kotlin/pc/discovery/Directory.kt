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
     * INTERNAL since M4: the 16-digit hint is no longer shown, typed or dialed (23 Nov 2026). It survives only as the
     * key-derived directory index (`pc-reach:<hint>` d-tag) that [lookupByNumber] uses under the hood after a QR gives the key.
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

    companion object {
        /** Key-move event, signed by the OLD identity's bound Nostr key, addressed by the old hint. */
        fun keyMoveEvent(oldNostrPriv: ByteArray, move: KeyMove, oldHint: String, now: Long): NostrEvent =
            NostrEvent.sign(oldNostrPriv, now, NostrEvent.KIND_APP_DATA, listOf(listOf("d", "pc-move:$oldHint"), listOf("pc-v", "1"),
                listOf("pc-ed25519", move.old.bytes.hex())), move.encode().b64url())
    }
}


/** Directory conflicts feed the badge: equivocation or a stale record served by a relay = RECORD_CONFLICT (red banner). */
fun Match.badgeAnomalies(): Set<pc.security.Anomaly> =
    if (Flag.EQUIVOCATION in flags || Flag.STALE_RECORD_SERVED in flags) setOf(pc.security.Anomaly.RECORD_CONFLICT) else emptySet()
