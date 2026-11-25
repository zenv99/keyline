package pc.discovery

import kotlinx.serialization.json.*
import pc.identity.*

/**
 * Search-to-connect: find a person by @username, Keyline ID ("+0 XXXX XXXX XXXX XXXX") or full key ("pc1...") in the public
 * Nostr directory, verify everything on the phone, and return the contact link they published in their signed
 * reachability record (spec §5, NIP-33 addressable kind 30078, d = pc-reach:<hint>).
 *
 * Relays are untrusted storage. Every record is checked with the existing verifiers (Nostr BIP-340 + key binding + Ed25519
 * envelope); no new crypto. A username never proves identity: results always say "not verified" until the safety code is checked.
 *
 * [fetch] runs the given NIP-01 filters on every relay and merges the events; it returns null when NO relay answered (offline).
 * [hintOf] is the Keyline ID of a key (Argon2id, slow); injectable for tests.
 */
class KeylineSearch(
    private val fetch: (List<JsonObject>) -> List<NostrEvent>?,
    private val hintOf: (PublicIdentity) -> String = { NumberFormat.shortHint(it) },
    /** Key this phone already saved for a username (existing contact / earlier pick). A name lookup never re-points it. */
    private val pinnedFor: (String) -> PublicIdentity? = { null },
) {
    sealed class Query {
        data class ByUsername(val name: String) : Query()
        data class ById(val hint: String) : Query()
        data class ByKey(val identity: PublicIdentity) : Query()
        data class Invalid(val why: String) : Query()
    }

    /** Why Message/Call may be unavailable for a found person. */
    enum class Listing { OK, NO_LINK, WITHDRAWN, EXPIRED }

    data class Person(
        val identity: PublicIdentity,
        val keylineId: String,
        val username: String?,
        val contactLink: String?,
        val listing: Listing,
        val listedAt: Long?,
        val expiresAt: Long?,
        /** A relay served an older copy than the newest one we accepted (ignored). */
        val olderCopiesIgnored: Boolean = false,
    ) { val canConnect: Boolean get() = listing == Listing.OK && !contactLink.isNullOrBlank() }

    sealed class Result {
        /**
         * One or more people. By username: exactly one person, the name's owner (earliest valid claim), or the key this phone
         * already saved for the name. [ignoredCount] = later claims by other keys (ignored; the UI warns "verify by QR").
         * [pinChanged] = the key saved on this phone no longer owns the name (shown, never silently swapped).
         * By Keyline ID several keys can share an ID only through a forged record: [contested] then lists them all.
         */
        data class Found(val query: String, val people: List<Person>, val contested: Boolean, val ignoredCount: Int = 0,
                         val pinChanged: Boolean = false, val pinned: Person? = null) : Result()
        /** The searched username was given up: its owner's key now uses [newName]. */
        data class Superseded(val oldName: String, val newName: String) : Result()
        /** Only expired records exist: the owner hasn't opened Keyline for over a month. */
        data class Stale(val query: String) : Result()
        data class NotFound(val query: String) : Result()
        object Offline : Result()
        data class Invalid(val why: String) : Result()
    }

    companion object {
        private val HINT_INPUT = Regex("^\\+?0?[\\s\\d-]{16,}$")

        fun parse(input: String): Query {
            val q = input.trim()
            if (q.isEmpty()) return Query.Invalid("Type a @username or a Keyline ID.")
            if (q.startsWith("pc1", ignoreCase = true)) return runCatching { Query.ByKey(NumberFormat.parseFullNumber(q.lowercase())) }
                .getOrElse { Query.Invalid("That full key isn't valid. Check it and try again.") }
            val digits = q.filter { it.isDigit() }
            if ((q.startsWith("+0") || digits.length >= 16) && HINT_INPUT.matches(q)) return runCatching { Query.ById(NumberFormat.parseHint(q)) }
                .getOrElse { Query.Invalid("That Keyline ID isn't valid. It has 16 digits, like +0 1234 5678 9012 3456. Check for a typo.") }
            val name = q.removePrefix("@")
            return when (val c = Username.check(name)) { is Username.Check.Ok -> Query.ByUsername(c.name); is Username.Check.Bad -> Query.Invalid(c.why) }
        }

        private fun kinds() = buildJsonArray { add(NostrEvent.KIND_APP_DATA) }
        fun dFilter(d: String) = buildJsonObject { put("kinds", kinds()); putJsonArray("#d") { add(d) }; put("limit", 50) }
        fun tFilter(t: String) = buildJsonObject { put("kinds", kinds()); putJsonArray("#t") { add(t) }; put("limit", 50) }
        fun authorFilter(pubkeys: List<String>) = buildJsonObject { put("kinds", kinds()); putJsonArray("authors") { pubkeys.forEach { add(it) } }; put("limit", 100) }
    }

    fun search(input: String, now: Long): Result = when (val q = parse(input)) {
        is Query.Invalid -> Result.Invalid(q.why)
        is Query.ByUsername -> byUsername(q.name, now)
        is Query.ById -> byHint(q.hint, null, NumberFormat.displayHint(q.hint), now)
        is Query.ByKey -> byHint(hintOf(q.identity), q.identity, q.identity.fullNumber, now)
    }

    private fun byUsername(u: String, now: Long): Result {
        val events = fetch(listOf(dFilter("pc-user:$u"), tFilter("pc-uskel:" + Username.skeleton(u)))) ?: return Result.Offline
        val claims = events.mapNotNull { Directory.usernameClaimFrom(it, now) }
        val pin = pinnedFor(u)
        val r = UsernameResolver.resolve(u, claims, now, pin, releases = events.mapNotNull { Directory.releaseFrom(it, now) })
        if (r.status == UsernameResolver.Status.NOT_FOUND) {
            // Superseded: a valid release record at this name points to the key's newer name.
            val valid = claims.filter { it.verify(now) == Verdict.VALID }
            val latestPerKey = valid.groupBy { it.identity }.mapValues { (_, l) -> l.maxBy { it.seq } }
            val moved = events.filter { it.tag("d") == "pc-user:$u" && it.tag("pc-release") == u }
                .mapNotNull { Directory.usernameClaimFrom(it, now) }.filter { it.verify(now) == Verdict.VALID }
                .firstOrNull { latestPerKey[it.identity]?.username == it.username }
            if (moved != null) return Result.Superseded(u, moved.username)
            if (claims.any { it.username == u && it.verify(now) == Verdict.EXPIRED }) return Result.Stale(Username.display(u))
            return Result.NotFound(Username.display(u))
        }
        // Owner only: the earliest valid claim. Later claimants are ignored (counted for the warning), never offered.
        val owner = r.winner!!
        val pinnedStill = pin?.takeIf { p -> p != owner.identity && r.claimants.any { it.identity == p } }
        val ids = listOfNotNull(owner.identity, pinnedStill)
        val reach = reachFor(ids, now) ?: return Result.Offline
        val ownerP = reach.getValue(owner.identity).copy(username = owner.claim.username)
        return Result.Found(Username.display(u), listOf(ownerP), contested = false, ignoredCount = r.ignoredCount,
            pinChanged = r.pinChanged, pinned = pinnedStill?.let { reach.getValue(it).copy(username = u) })
    }

    private fun byHint(hint: String, expected: PublicIdentity?, label: String, now: Long): Result {
        val events = fetch(listOf(dFilter("pc-reach:$hint"))) ?: return Result.Offline
        val checked = events.map { it to ReachabilityEvents.verifyReachability(it, Verifier(), now, expected, checkHint = false) }
        val ok = checked.filter { (ev, c) -> c.ok && ev.tag("d") == "pc-reach:$hint" }.map { it.second.value!! }
            .filter { expected == null || it.record.identity == expected }
            .groupBy { it.record.identity }.filterKeys { hintOf(it) == hint } // a record parked under someone else's ID is ignored
        if (ok.isEmpty()) return if (checked.any { it.second.verdict == Verdict.EXPIRED }) Result.Stale(label) else Result.NotFound(label)
        // Usernames: each key's newest valid claim, fetched by the Nostr key bound to it.
        val authors = ok.values.flatten().map { it.binding.nostrPub.hex() }.distinct()
        val nameEvents = fetch(listOf(authorFilter(authors))) ?: emptyList()
        val names = nameEvents.filter { it.tag("d")?.startsWith("pc-user:") == true }.mapNotNull { Directory.usernameClaimFrom(it, now) }
            .filter { it.verify(now) == Verdict.VALID }.groupBy { it.identity }.mapValues { (_, l) -> l.maxBy { it.seq }.username }
        val people = ok.map { (id, list) -> person(id, list, now, hint).copy(username = names[id]) }.sortedBy { it.identity.fullNumber }
        return Result.Found(label, people, contested = people.size > 1)
    }

    /** Fetches and verifies the reachability record of each identity. Null = offline. */
    private fun reachFor(ids: List<PublicIdentity>, now: Long): Map<PublicIdentity, Person>? {
        val hints = ids.associateWith { hintOf(it) }
        val events = fetch(hints.values.distinct().map { dFilter("pc-reach:$it") }) ?: return null
        return ids.associateWith { id ->
            val mine = events.filter { it.tag("d") == "pc-reach:" + hints.getValue(id) }
            val checked = mine.map { ReachabilityEvents.verifyReachability(it, Verifier(), now, id, checkHint = false) }
            val good = checked.filter { it.ok }.map { it.value!! }
            if (good.isNotEmpty()) person(id, good, now, hints.getValue(id))
            else Person(id, NumberFormat.displayHint(hints.getValue(id)), null, null,
                if (checked.any { it.verdict == Verdict.EXPIRED }) Listing.EXPIRED else Listing.NO_LINK, null, null)
        }
    }

    private fun person(id: PublicIdentity, list: List<ReachabilityEvents.Resolved>, now: Long, hint: String = hintOf(id)): Person {
        val top = list.maxBy { it.record.seq }
        val older = list.any { it.record.seq < top.record.seq }
        val raw = top.record.contactAddress.trim()
        val link = raw.takeIf { it.startsWith("simplex:", true) || it.startsWith("https://", true) }
        val listing = when { raw.isEmpty() -> Listing.WITHDRAWN; link == null -> Listing.NO_LINK; else -> Listing.OK }
        return Person(id, NumberFormat.displayHint(hint), null, link, listing,
            top.record.createdAt, top.record.expiresAt, older)
    }
}
