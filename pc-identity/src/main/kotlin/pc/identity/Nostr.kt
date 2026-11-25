package pc.identity

import kotlinx.serialization.json.*

/** NIP-01 event, used only to publish/fetch signed records (spec §8). The Nostr signature only proves the
 *  event came from the bound Nostr key; trust comes from the Ed25519 signatures inside. */
data class NostrEvent(val id: String, val pubkey: String, val createdAt: Long, val kind: Int, val tags: List<List<String>>, val content: String, val sig: String) {
    fun toJson(): String = buildJsonObject {
        put("id", id); put("pubkey", pubkey); put("created_at", createdAt); put("kind", kind)
        putJsonArray("tags") { tags.forEach { t -> addJsonArray { t.forEach { add(it) } } } }
        put("content", content); put("sig", sig)
    }.toString()
    fun tag(name: String): String? = tags.firstOrNull { it.size >= 2 && it[0] == name }?.get(1)

    companion object {
        const val KIND_APP_DATA = 30078 // NIP-78 addressable app-specific data

        /** NIP-01 canonical serialization: [0,pubkey,created_at,kind,tags,content], no whitespace,
         *  only the escapes NIP-01 lists (\n \" \\ \r \t \b \f); everything else raw UTF-8. */
        fun serializeForId(pubkey: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): String {
            val sb = StringBuilder("[0,"); str(sb, pubkey); sb.append(',').append(createdAt).append(',').append(kind).append(",[")
            tags.forEachIndexed { i, t -> if (i > 0) sb.append(','); sb.append('['); t.forEachIndexed { j, v -> if (j > 0) sb.append(','); str(sb, v) }; sb.append(']') }
            sb.append("],"); str(sb, content); sb.append(']'); return sb.toString()
        }
        private fun str(sb: StringBuilder, s: String) {
            sb.append('"')
            for (c in s) when (c) { '\n' -> sb.append("\\n"); '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\"); '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t"); '\b' -> sb.append("\\b"); '\u000C' -> sb.append("\\f"); else -> sb.append(c) }
            sb.append('"')
        }
        fun computeId(pubkey: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): ByteArray =
            Crypto.sha256(serializeForId(pubkey, createdAt, kind, tags, content).toByteArray(Charsets.UTF_8))

        fun sign(nostrPriv: ByteArray, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): NostrEvent {
            val pub = Crypto.secpXOnlyPublic(nostrPriv).hex()
            val id = computeId(pub, createdAt, kind, tags, content)
            return NostrEvent(id.hex(), pub, createdAt, kind, tags, content, Crypto.schnorrSign(nostrPriv, id).hex())
        }

        fun parse(json: String): NostrEvent {
            val o = Json.parseToJsonElement(json).jsonObject
            return NostrEvent(o["id"]!!.jsonPrimitive.content, o["pubkey"]!!.jsonPrimitive.content, o["created_at"]!!.jsonPrimitive.long,
                o["kind"]!!.jsonPrimitive.int, o["tags"]!!.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.content } },
                o["content"]!!.jsonPrimitive.content, o["sig"]!!.jsonPrimitive.content)
        }
    }

    /** NIP-01 checks: id = sha256(serialization) and BIP-340 signature by pubkey. */
    fun verifyNostr(): Boolean = try {
        val idb = computeId(pubkey, createdAt, kind, tags, content)
        idb.hex() == id.lowercase() && Crypto.schnorrVerify(pubkey.unhex(), idb, sig.unhex())
    } catch (e: Exception) { false }
}

/** Builds and checks the reachability / heartbeat events (spec §8). */
object ReachabilityEvents {
    fun reachabilityEvent(nostrPriv: ByteArray, record: SignedEnvelope, binding: KeyBinding, hint: String, now: Long): NostrEvent {
        val r = ReachabilityRecord.parse(record.body)
        return NostrEvent.sign(nostrPriv, now, NostrEvent.KIND_APP_DATA, listOf(
            listOf("d", "pc-reach:$hint"), listOf("pc-v", "1"), listOf("pc-ed25519", r.identity.bytes.hex()),
            listOf("pc-bind", binding.encode().b64url()), listOf("expiration", r.expiresAt.toString())), record.encode().b64url())
    }
    fun heartbeatEvent(nostrPriv: ByteArray, hb: SignedEnvelope, binding: KeyBinding, hint: String, now: Long): NostrEvent {
        val h = Heartbeat.parse(hb.body)
        return NostrEvent.sign(nostrPriv, now, NostrEvent.KIND_APP_DATA, listOf(
            listOf("d", "pc-hb:$hint"), listOf("pc-v", "1"), listOf("pc-ed25519", h.identity.bytes.hex()),
            listOf("pc-bind", binding.encode().b64url()), listOf("expiration", h.expiresAt.toString())), hb.encode().b64url())
    }

    data class Resolved(val record: ReachabilityRecord, val envelope: SignedEnvelope, val binding: KeyBinding)

    /** Full check of a fetched reachability event. [expected] = full number if the user has it (QR/link). */
    fun verifyReachability(ev: NostrEvent, verifier: Verifier, now: Long, expected: PublicIdentity? = null, checkHint: Boolean = true): Checked<Resolved> {
        if (!ev.verifyNostr() || ev.kind != NostrEvent.KIND_APP_DATA) return Checked(Verdict.BAD_SIGNATURE)
        val binding = try { KeyBinding.decode(ev.tag("pc-bind")!!.unb64url()) } catch (e: Exception) { return Checked(Verdict.MALFORMED) }
        binding.verify(now).let { if (it != Verdict.VALID) return Checked(it) }
        if (!binding.nostrPub.contentEquals(ev.pubkey.unhex())) return Checked(Verdict.WRONG_KEY)
        if (ev.tag("pc-ed25519") != binding.identity.bytes.hex()) return Checked(Verdict.WRONG_KEY)
        val bytes = try { ev.content.unb64url() } catch (e: Exception) { return Checked(Verdict.MALFORMED) }
        val c = verifier.reachability(bytes, now, expected ?: binding.identity, commit = false)
        if (!c.ok) return Checked(c.verdict)
        val rec = c.value!!
        if (rec.identity != binding.identity) return Checked(Verdict.WRONG_KEY)
        if (ev.tag("expiration") != rec.expiresAt.toString()) return Checked(Verdict.MALFORMED)
        val d = ev.tag("d") ?: return Checked(Verdict.MALFORMED)
        if (checkHint && d != "pc-reach:" + NumberFormat.shortHint(rec.identity)) return Checked(Verdict.WRONG_KEY)
        val env = SignedEnvelope.decode(bytes)
        verifier.commit(env, rec)
        return Checked(c.verdict, Resolved(rec, env, binding))
    }
}
