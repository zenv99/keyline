package pc.android.home

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext

/**
 * KeyLine 2.2.47: while a backup restore has stopped chat to copy and replace data, nothing else may start chat again.
 * The restore's own restart runs inside [ownStart], which carries a permit in the coroutine context.
 */
object KeylineRestoreHold {
    class OwnStart : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<OwnStart>
    }

    @Volatile private var held = false

    fun begin() { held = true }
    fun end() { held = false }
    fun isHeld(): Boolean = held

    /** True when a start from outside the restore must be refused. */
    suspend fun blocksStart(): Boolean = held && coroutineContext[OwnStart] == null

    /** Runs the restore's own chat start, which is allowed while the hold is on. */
    suspend fun <T> ownStart(block: suspend () -> T): T = withContext(OwnStart()) { block() }
}

/**
 * KeyLine 2.2.47: order of a backup restore.
 * 1. check the backup (a wrong password or bad file stops here, chat keeps running, nothing changes)
 * 2. stage the backup's extra data (still nothing changed on the phone)
 * 3. hold chat starts, stop chat completely and wait until it has stopped
 * 4. make the rollback copy
 * 5. delete and replace data
 * If stopping chat or making the rollback copy fails, existing data is left as it is and chat is started again if it was running.
 */
object KeylineRestoreOrder {
    enum class Result { REFUSED, STOP_FAILED, COPY_FAILED, RESTORED, ROLLED_BACK, ROLLBACK_FAILED }

    suspend fun run(
        verifyBackup: suspend () -> Boolean,
        stage: suspend () -> Boolean,
        chatRunning: () -> Boolean,
        stopChatAndWait: suspend () -> Unit,
        makeRollbackCopy: () -> Unit,
        dropRollbackCopy: () -> Unit,
        replaceData: suspend () -> Unit,
        rollback: suspend () -> Unit,
        restartChatIfWasRunning: suspend (wasRunning: Boolean) -> Unit,
        dropStaged: () -> Unit = {},
        onRefused: (stageFailed: Boolean) -> Unit = {},
    ): Result {
        if (!verifyBackup()) { onRefused(false); return Result.REFUSED }
        if (!stage()) { onRefused(true); return Result.REFUSED }
        KeylineRestoreHold.begin()
        var wasRunning = false
        try {
            wasRunning = chatRunning()
            if (wasRunning) {
                try {
                    stopChatAndWait()
                    if (chatRunning()) throw IllegalStateException("chat still running")
                } catch (e: Exception) {
                    dropStaged()
                    if (!chatRunning()) KeylineRestoreHold.ownStart { restartChatIfWasRunning(true) }
                    return Result.STOP_FAILED
                }
            }
            try {
                makeRollbackCopy()
            } catch (e: Exception) {
                dropRollbackCopy()
                KeylineRestoreHold.ownStart { restartChatIfWasRunning(wasRunning) }
                return Result.COPY_FAILED
            }
            return try {
                replaceData()
                Result.RESTORED
            } catch (e: Exception) {
                try {
                    KeylineRestoreHold.ownStart { rollback() }
                    Result.ROLLED_BACK
                } catch (e2: Exception) {
                    Result.ROLLBACK_FAILED
                }
            }
        } finally {
            KeylineRestoreHold.end()
        }
    }
}
