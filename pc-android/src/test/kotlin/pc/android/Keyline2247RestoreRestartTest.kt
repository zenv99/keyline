package pc.android

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineRestoreJournal
import pc.android.home.KeylineRestoreOrder
import pc.android.home.KeylineRestoreWasRunning
import java.io.File

/**
 * KeyLine 2.2.47: a failed restore must start chat again if chat was running before the restore stopped it.
 * The screen's chatRunning check is also called after the stop; that later call must not change the saved answer.
 */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class Keyline2247RestoreRestartTest {
    /** Mirrors importKeylineBackupAndStart: same saved-state object, same rollback wiring, same outer catch. */
    private class Screen {
        val chatWas = KeylineRestoreWasRunning()
        var wasRunning = false
        var running = true
        var data = "chats-before"
        var replaceFails = true
        var throwOutsideOrder = false
        val restarts = mutableListOf<String>()
        var result: KeylineRestoreOrder.Result? = null

        suspend fun restore() {
            try {
                result = KeylineRestoreOrder.run(
                    verifyBackup = { true },
                    stage = { true },
                    chatRunning = { chatWas.observe(running) },
                    stopChatAndWait = { running = false },
                    makeRollbackCopy = { },
                    dropRollbackCopy = { },
                    replaceData = {
                        data = "half-restored"
                        if (throwOutsideOrder) throw Error("not an Exception")
                        if (replaceFails) throw Exception("replace failed")
                        data = "restored"; running = true
                    },
                    rollback = { was ->
                        wasRunning = was
                        data = "chats-before"
                        if (wasRunning && !running) { running = true; restarts += "rollback" }
                    },
                    restartChatIfWasRunning = { was -> if (was && !running) { running = true; restarts += "restart" } },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                wasRunning = chatWas.wasRunning()
                data = "chats-before"
                if (wasRunning && !running) { running = true; restarts += "outer" }
            }
        }
    }

    @Test fun failed_replace_starts_chat_again_when_it_was_running() { runBlocking {
        val s = Screen()
        s.restore()
        assertEquals(KeylineRestoreOrder.Result.ROLLED_BACK, s.result)
        assertEquals("chats-before", s.data)
        assertTrue("chat was running before the restore and must run again", s.running)
        assertEquals(listOf("rollback"), s.restarts)
    } }

    @Test fun outer_catch_starts_chat_again_when_it_was_running() { runBlocking {
        val s = Screen(); s.throwOutsideOrder = true
        s.restore()
        assertEquals("chats-before", s.data)
        assertTrue("outer catch must start chat again", s.running)
        assertEquals(listOf("outer"), s.restarts)
    } }

    @Test fun chat_that_was_stopped_stays_stopped_after_a_failed_replace() { runBlocking {
        val s = Screen(); s.running = false
        s.restore()
        assertEquals("chats-before", s.data)
        assertFalse(s.running)
        assertTrue(s.restarts.isEmpty())
    } }

    @Test fun saved_answer_is_only_taken_from_the_first_check() {
        val w = KeylineRestoreWasRunning()
        assertTrue(w.observe(true))
        assertFalse(w.observe(false))
        assertTrue(w.wasRunning())
        val stopped = KeylineRestoreWasRunning()
        stopped.observe(false); stopped.observe(true)
        assertFalse(stopped.wasRunning())
    }

    @Test fun cancelled_replace_rolls_back_and_starts_chat_again() { runBlocking {
        var running = true
        var data = "chats-before"
        var rolledBack = false
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = CoroutineScope(Dispatchers.Default).launch {
            KeylineRestoreOrder.run(
                verifyBackup = { true }, stage = { true },
                chatRunning = { running },
                stopChatAndWait = { running = false },
                makeRollbackCopy = { }, dropRollbackCopy = { },
                replaceData = { data = "half-restored"; started.complete(Unit); kotlinx.coroutines.awaitCancellation() },
                rollback = { was -> rolledBack = true; data = "chats-before"; if (was) running = true },
                restartChatIfWasRunning = { was -> if (was) running = true },
            )
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(rolledBack)
        assertEquals("chats-before", data)
        assertTrue(running)
        assertFalse(pc.android.home.KeylineRestoreHold.isHeld())
    } }

    @Test fun rollback_after_a_finished_restore_keeps_the_restored_data() {
        val root = File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "rr-" + System.nanoTime()).also { it.mkdirs() }
        val live = File(root, "data/files_chat.db").also { it.parentFile!!.mkdirs(); it.writeText("old") }
        val j = KeylineRestoreJournal(File(root, "kl-restore-journal"), mapOf("db/files_chat.db" to live))
        j.prepare()
        j.markSwapping()
        live.writeText("restored")
        j.markDone()
        assertTrue(j.finished())
        j.rollback()
        assertEquals("restored", live.readText())
        assertFalse(j.pending())
    }

    @Test fun restore_screen_keeps_the_saved_running_state() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
        val src = File(root, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        val body = src.substring(src.indexOf("private fun importKeylineBackupAndStart(")).let { it.substring(0, it.indexOf("\n}\n")) }
        assertTrue(body.contains("chatRunning = { chatWas.observe(chatModel.chatRunning.value == true) },"))
        assertFalse("chatRunning must not overwrite wasRunning", Regex("chatRunning = \\{[^}]*wasRunning\\s*=").containsMatchIn(body))
        assertTrue(body.contains("rollback = { was ->\n          wasRunning = was"))
        assertTrue(body.contains("wasRunning = chatWas.wasRunning()"))
    }
}
