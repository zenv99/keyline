package pc.android

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import pc.android.home.KeylineRestoreHold
import pc.android.home.KeylineRestoreOrder
import java.io.File

class Keyline2247RestoreOrderTest {
    private class Run {
        val steps = mutableListOf<String>()
        var running = true
        var data = "chats-before"
        var copyFails = false
        var replaceFails = false
        var verified = true
        var heldDuringCopy = false
        var outsideStartBlocked = false
        suspend fun go() = KeylineRestoreOrder.run(
            verifyBackup = { steps += "verify"; verified },
            stage = { steps += "stage"; true },
            chatRunning = { running },
            stopChatAndWait = { steps += "stop"; running = false },
            makeRollbackCopy = {
                steps += "copy"
                heldDuringCopy = KeylineRestoreHold.isHeld()
                runBlocking { outsideStartBlocked = KeylineRestoreHold.blocksStart() }
                if (running) data = "torn"
                if (copyFails) throw java.io.IOException("copy failed")
            },
            dropRollbackCopy = { steps += "drop-copy" },
            replaceData = {
                steps += "replace"
                assertFalse("chat must be stopped before replacing", running)
                data = "restored"
                if (replaceFails) throw Exception("replace failed")
                running = true
            },
            rollback = { steps += "rollback"; data = "chats-before"; if (!running) { running = true } },
            restartChatIfWasRunning = { was -> steps += "restart"; if (was) running = true },
        )
    }

    @Test fun backup_is_checked_then_chat_stops_then_rollback_copy_then_replace() { runBlocking {
        val r = Run()
        assertEquals(KeylineRestoreOrder.Result.RESTORED, r.go())
        assertEquals(listOf("verify", "stage", "stop", "copy", "replace"), r.steps)
        assertTrue(r.heldDuringCopy)
        assertTrue("other starts are refused while copying", r.outsideStartBlocked)
        assertFalse(KeylineRestoreHold.isHeld())
    } }

    @Test fun failed_rollback_copy_restarts_chat_and_leaves_data_unchanged() { runBlocking {
        val r = Run(); r.copyFails = true
        assertEquals(KeylineRestoreOrder.Result.COPY_FAILED, r.go())
        assertEquals(listOf("verify", "stage", "stop", "copy", "drop-copy", "restart"), r.steps)
        assertEquals("chats-before", r.data)
        assertTrue(r.running)
        assertFalse(KeylineRestoreHold.isHeld())
    } }

    @Test fun wrong_password_leaves_running_chat_untouched() { runBlocking {
        val r = Run(); r.verified = false
        assertEquals(KeylineRestoreOrder.Result.REFUSED, r.go())
        assertEquals(listOf("verify"), r.steps)
        assertTrue(r.running)
        assertEquals("chats-before", r.data)
    } }

    @Test fun failed_replace_rolls_back_after_the_copy() { runBlocking {
        val r = Run(); r.replaceFails = true
        assertEquals(KeylineRestoreOrder.Result.ROLLED_BACK, r.go())
        assertEquals(listOf("verify", "stage", "stop", "copy", "replace", "rollback"), r.steps)
        assertEquals("chats-before", r.data)
    } }

    @Test fun hold_blocks_other_starts_but_allows_the_restore_restart() { runBlocking {
        KeylineRestoreHold.begin()
        try {
            assertTrue(KeylineRestoreHold.blocksStart())
            assertFalse(KeylineRestoreHold.ownStart { KeylineRestoreHold.blocksStart() })
        } finally { KeylineRestoreHold.end() }
        assertFalse(KeylineRestoreHold.blocksStart())
        launch { yield() }
    } }

    @Test fun restore_screen_uses_the_order_and_checks_the_backup_first() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
        val f = File(root, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
        val src = f.readText()
        val body = src.substring(src.indexOf("private fun importKeylineBackupAndStart("))
        val check = body.indexOf("KeylineRestoreGuard.checkBackup")
        val order = body.indexOf("KeylineRestoreOrder.run(")
        val stop = body.indexOf("stopChatAndWait =")
        val copy = body.indexOf("makeRollbackCopy = { journal!!.prepare() }")
        val replace = body.indexOf("replaceData =")
        assertTrue(check in 0 until order)
        assertTrue(order < stop && stop < copy && copy < replace)
        assertEquals("prepare is only called as the rollback copy step", 1, Regex("journal!!\\.prepare\\(\\)").findAll(body.substring(0, body.indexOf("private fun ", 10).let { if (it < 0) body.length else it })).count())
        val api = File(root, "src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").readText()
        assertEquals(2, Regex("KeylineRestoreHold\\.blocksStart\\(\\)").findAll(api).count())
    }
}
