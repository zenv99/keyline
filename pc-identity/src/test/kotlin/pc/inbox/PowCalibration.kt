package pc.inbox

import kotlin.test.Test

/** LEGACY: opt-in hash timing for the withdrawn PoW path. Not used in first-contact anti-spam (24 Nov 2026). */
class PowCalibration {
    @Test fun calibrate() {
        if (System.getenv("PC_CALIBRATE") == null) return
        val c = ByteArray(32)
        for (m in listOf(8 * 1024, 16 * 1024, 32 * 1024)) { val p = PowParams(m, 1, 0)
            repeat(3) { Pow.hash(p, c, it.toLong()) }
            val t0 = System.nanoTime(); repeat(20) { Pow.hash(p, c, it.toLong() + 100) }
            println("CAL m=${m / 1024}MiB t=1 hash_ms=${"%.1f".format((System.nanoTime() - t0) / 20e6)}")
        }
    }
}
