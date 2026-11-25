package pc.identity

import kotlin.test.*

class BackupAndMoveTest {
    private val now = 1_795_440_000L
    private val pass = "correct horse battery".toCharArray()

    @Test fun backup_roundtrip_and_tamper() {
        val k = IdentityKeyPair.generate(); val n = Crypto.newSecpKey()
        val f = BackupCodec.encrypt(pass, BackupPayload(k.exportSeed(), n, 42, now, listOf(IdentityKeyPair.generate().publicKey.bytes)))
        val p = BackupCodec.decrypt(pass, f)
        assertContentEquals(k.exportSeed(), p.identitySeed); assertContentEquals(n, p.nostrSecret); assertEquals(42, p.seqLast); assertEquals(1, p.previousIdentities.size)
        assertEquals(k.publicKey, IdentityKeyPair.fromSeed(p.identitySeed).publicKey)
        assertFailsWith<BackupException> { BackupCodec.decrypt("wrong passphrase!!".toCharArray(), f) }
        for (i in listOf(10, f.size / 2, f.size - 1)) { val t = f.copyOf(); t[i] = (t[i].toInt() xor 1).toByte(); assertFailsWith<BackupException> { BackupCodec.decrypt(pass, t) } }
        assertFailsWith<IllegalArgumentException> { BackupCodec.encrypt("short".toCharArray(), p) }
        // two backups of the same payload differ (fresh salt + nonce)
        assertFalse(f.contentEquals(BackupCodec.encrypt(pass, p)))
    }

    @Test fun backup_rejects_weakened_parameters() {
        val f = BackupCodec.encrypt(pass, BackupPayload(ByteArray(32) { 1 }, ByteArray(32) { 2 }, 1, now))
        val (header, ct) = CanonicalReader(f, "pcbak1-file").run { bytes() to bytes() }
        val r = CanonicalReader(header, "pcbak1"); val magic = r.bytes(); r.u64(); r.u64(); r.u64(); val salt = r.bytes(); val nonce = r.bytes()
        val weak = CanonicalWriter("pcbak1").bytes(magic).u64(8).u64(1).u64(1).bytes(salt).bytes(nonce).toByteArray()
        val forged = CanonicalWriter("pcbak1-file").bytes(weak).bytes(ct).toByteArray()
        assertEquals("unsupported parameters", assertFailsWith<BackupException> { BackupCodec.decrypt(pass, forged) }.message)
    }

    @Test fun key_move_rules() {
        val old = IdentityKeyPair.generate(); val c = SeqCounter()
        val (nk, m) = KeyMove.rotate(old, c, now, "device-change")
        assertEquals(Verdict.VALID, m.verify(now)); assertEquals(nk.publicKey, m.new)
        val d = KeyMove.decode(m.encode()); assertEquals(Verdict.VALID, d.verify(now))
        // only old key signed (attacker without the new key's cooperation can't fake possession) / swapped new key
        val evil = IdentityKeyPair.generate().publicKey
        assertEquals(Verdict.BAD_SIGNATURE, KeyMove(old.publicKey, evil, m.seq, m.createdAt, m.reason, m.oldSig, m.newSig).verify(now))
        assertEquals(Verdict.BAD_SIGNATURE, KeyMove(m.old, m.new, m.seq, m.createdAt, "scheduled", m.oldSig, m.newSig).verify(now))
        assertEquals(Verdict.NOT_YET_VALID, m.verify(now - 3600))
        val trust = TrustRules.applyMove(ContactTrust(old.publicKey, verified = true, keyChanged = false), m, now)
        assertEquals(nk.publicKey, trust.key); assertFalse(trust.verified); assertTrue(trust.keyChanged); assertEquals(old.publicKey, trust.rotatedFrom)
        assertFailsWith<IllegalArgumentException> { TrustRules.applyMove(ContactTrust(evil, true, false), m, now) }
        assertFailsWith<IllegalArgumentException> { KeyMove.rotate(old, c, now, "because") }
    }
}
