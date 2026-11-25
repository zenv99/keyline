package pc.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pc.android.ui.PcTheme
import pc.identity.*
import java.io.File

/** Runs on an emulator/device: real AndroidKeyStore, real libsecp256k1 for Android, Compose on the device. */
@RunWith(AndroidJUnit4::class)
class DeviceTests {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val rule = createComposeRule()

    @Test fun keystore_wrap_roundtrip_and_tamper() {
        val w = KeystoreSeedWrapper(ctx, "pc-test-" + System.nanoTime())
        try {
            val seed = Crypto.random(32); val a = w.wrap(seed); val b = w.wrap(seed)
            assertFalse(a.contentEquals(b)); assertArrayEquals(seed, w.unwrap(a))
            val t = a.copyOf(); t[t.size - 1] = (t[t.size - 1].toInt() xor 1).toByte()
            try { w.unwrap(t); fail("tampered blob must fail") } catch (e: Exception) {}
            android.util.Log.i("PC-M3", "keystore hardwareBacked=${w.hardwareBacked} strongBox=${w.strongBox}")
        } finally { w.destroy() }
    }

    @Test fun identity_on_device_with_keystore_and_schnorr() {
        val alias = "pc-test-" + System.nanoTime(); val w = KeystoreSeedWrapper(ctx, alias)
        try {
            val repo = IdentityRepository(File(ctx.noBackupFilesDir, alias), w)
            val t0 = System.nanoTime(); val s = repo.create(); val ms = (System.nanoTime() - t0) / 1_000_000
            android.util.Log.i("PC-M3", "keygen+hint ms=$ms number=${s.fullNumber}")
            assertEquals(s.publicKey, repo.load()!!.publicKey)
            val b = KeyBinding.create(s.identity, s.nostrSecret, s.counter, System.currentTimeMillis() / 1000)
            assertEquals(Verdict.VALID, b.verify(System.currentTimeMillis() / 1000)) // BIP-340 via Android JNI
            repo.delete()
        } finally { w.destroy() }
    }

    @Test fun app_onboarding_on_device() {
        val alias = "pc-ui-" + System.nanoTime(); val w = KeystoreSeedWrapper(ctx, alias)
        try {
            val repo = IdentityRepository(File(ctx.noBackupFilesDir, alias), w)
            rule.setContent { PcTheme { PrivateNumberApp(repo) } }
            rule.onNodeWithTag("pc-skip").performClick()
            val t0 = System.nanoTime()
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("pc-username").fetchSemanticsNodes().isNotEmpty() }
            android.util.Log.i("PC-M4", "onboarding-to-card ms=${(System.nanoTime() - t0) / 1_000_000}")
            rule.onNodeWithTag("pc-hint").assertDoesNotExist()
            repo.delete()
        } finally { w.destroy() }
    }
}
