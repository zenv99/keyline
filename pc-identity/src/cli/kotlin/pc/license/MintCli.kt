package pc.license

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.system.exitProcess

/** Local minting CLI (not shipped in the app). See scripts/mint-key.sh. */
private fun usage(): Nothing {
    System.err.println("""usage:
  mint-key.sh lifetime [founder|plus]          lifetime key (default tier: founder)
  mint-key.sh timed <days|YYYY-MM-DD> [plus]   key that expires after N days or on a date (UTC)
  mint-key.sh free [days]                      free/comp key (default 30 days)
  mint-key.sh verify <KL-PLUS-...>             check a key against the master public key
  mint-key.sh keygen                           create keys-local/license-master.{key,pub} (refuses to overwrite)
options: --key <path> (default keys-local/license-master.key)
         --id <key-id>  signed key ID / label, a-z 0-9 - (max 32), e.g. --id founder-01
  mint-key.sh verify-file <path>          verify a key file; prints only VERIFY_OK / VERIFY_FAIL""")
    exitProcess(2)
}

private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

fun main(argv: Array<String>) {
    val args = argv.toMutableList()
    val ki = args.indexOf("--key"); val keyFile = File(if (ki >= 0) args[ki + 1].also { args.removeAt(ki); args.removeAt(ki) } else "keys-local/license-master.key")
    val ii = args.indexOf("--id"); val keyId = if (ii >= 0) args[ii + 1].also { args.removeAt(ii); args.removeAt(ii) } else ""
    if (!PremiumLicense.validKeyId(keyId)) { System.err.println("--id must be 0-32 chars of a-z 0-9 -"); exitProcess(2) }
    val now = System.currentTimeMillis() / 1000
    fun seed(): ByteArray {
        if (!keyFile.exists()) { System.err.println("missing ${keyFile.path}"); exitProcess(1) }
        val s = hex(keyFile.readLines().first { it.isNotBlank() && !it.startsWith("#") }.trim())
        check(PremiumLicense.publicKeyOf(s).hex() == PremiumLicense.MASTER_PUBLIC_KEY_HEX) { "this master key does not match the public key built into the app" }
        return s
    }
    fun tier(s: String?, d: PremiumLicense.Tier) = when (s?.lowercase()) { null -> d; "founder" -> PremiumLicense.Tier.FOUNDER; "plus" -> PremiumLicense.Tier.PLUS; "free" -> PremiumLicense.Tier.FREE; else -> usage() }
    fun until(s: String): Long = s.toLongOrNull()?.let { now + it * 86_400 } ?: LocalDate.parse(s).atStartOfDay().toEpochSecond(ZoneOffset.UTC)
    val token = when (args.getOrNull(0)) {
        "lifetime" -> PremiumLicense.mint(seed(), tier(args.getOrNull(1), PremiumLicense.Tier.FOUNDER), 0, keyId)
        "timed" -> PremiumLicense.mint(seed(), tier(args.getOrNull(2), PremiumLicense.Tier.PLUS), until(args.getOrNull(1) ?: usage()), keyId)
        "free" -> PremiumLicense.mint(seed(), PremiumLicense.Tier.FREE, until(args.getOrNull(1) ?: "30"), keyId)
        "verify" -> { val r = PremiumLicense.verify(args.getOrNull(1) ?: usage(), now)
            println(when (r) { is PremiumLicense.Result.Valid -> "VALID  " + r.license.statusWithId(now); is PremiumLicense.Result.Expired -> "EXPIRED  " + r.license.statusWithId(now); is PremiumLicense.Result.Invalid -> "INVALID  " + r.reason })
            exitProcess(if (r is PremiumLicense.Result.Valid) 0 else 1) }
        "verify-file" -> {
            val f = File(args.getOrNull(1) ?: usage())
            if (!f.isFile) { println("VERIFY_FAIL"); exitProcess(1) }
            val r = PremiumLicense.verify(f.readText(), now)
            if (r is PremiumLicense.Result.Valid) { println("VERIFY_OK"); exitProcess(0) }
            println("VERIFY_FAIL"); exitProcess(1)
        }
        "keygen" -> { val pub = File(keyFile.path.removeSuffix(".key") + ".pub")
            if (keyFile.exists() || pub.exists()) { System.err.println("refusing to overwrite ${keyFile.path}"); exitProcess(1) }
            val s = ByteArray(32).also(SecureRandom()::nextBytes); keyFile.parentFile?.mkdirs()
            Files.createFile(keyFile.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            keyFile.writeText("# Keyline Plus license MASTER private key (Ed25519 seed, hex). NEVER commit / share.\n${s.hex()}\n")
            pub.writeText(PremiumLicense.publicKeyOf(s).hex() + "\n")
            println("new master public key: ${PremiumLicense.publicKeyOf(s).hex()} (update PremiumLicense.MASTER_PUBLIC_KEY_HEX)"); return }
        else -> usage()
    }
    println(token)
}
