package chat.simplex.app

import android.media.AudioDeviceInfo
import chat.simplex.common.views.call.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.11 (PC-162): selectDevice updates currentDevice on the main thread; TYPE_BUILTIN_SPEAKER_SAFE counts as speaker. */
class KeylineSpeakerFix2211Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val EAR = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
  private val SPK = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
  private val SAFE = TYPE_BUILTIN_SPEAKER_SAFE_COMPAT
  private val BT = AudioDeviceInfo.TYPE_BLUETOOTH_SCO

  @Test fun safeConstantMatchesAndroid() = assertEquals(24, SAFE) // AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE (API 30+)
  @Test fun speakerSafeIsSpeaker() {
    assertTrue(isSpeakerType(SPK)); assertTrue(isSpeakerType(SAFE))
    assertFalse(isSpeakerType(EAR)); assertFalse(isSpeakerType(BT)); assertFalse(isSpeakerType(null))
  }
  @Test fun safeSpeakerToEarpiece() = assertEquals(EAR, speakerToggleTargetType(SAFE, listOf(EAR, SAFE)))
  @Test fun earpieceToSafeOnlySpeaker() = assertEquals(SPK, speakerToggleTargetType(EAR, listOf(EAR, SAFE)))
  @Test fun onOffOnWithSafeSpeaker() {
    var cur: Int? = EAR
    val avail = listOf(EAR, SAFE)
    val seq = mutableListOf<Int?>()
    repeat(3) { val t = speakerToggleTargetType(cur, avail)!!; cur = if (t == SPK) SAFE else t; seq += cur }
    assertEquals(listOf(SAFE, EAR, SAFE), seq)
  }
  @Test fun twoTenBehaviourKept() {
    assertEquals(SPK, speakerToggleTargetType(EAR, listOf(EAR, SPK)))
    assertEquals(EAR, speakerToggleTargetType(SPK, listOf(EAR, SPK)))
    assertEquals(BT, speakerToggleTargetType(SPK, listOf(SPK, BT)))
  }

  @Test fun currentDeviceWrittenOnMainThread() {
    val m = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallAudioDeviceManager.kt")
    val post = m.substringAfter("class PostSCallAudioDeviceManager").substringBefore("class PreSCallAudioDeviceManager")
    assertTrue(post.contains("if (am.communicationDevice?.id == id) { onMain { currentDevice.value = device }; return }"))
    assertTrue(post.contains("if (am.setCommunicationDevice(device)) onMain { currentDevice.value = device }"))
    assertTrue(post.contains("addOnCommunicationDeviceChangedListener(androidAppContext.mainExecutor, listener)"))
    assertFalse(post.contains("Executors.newSingleThreadExecutor()"))
    // every currentDevice write in the managers goes through onMain
    val writes = Regex("currentDevice\\.value = ").findAll(m).count()
    val onMainWrites = Regex("onMain \\{[^}]*currentDevice\\.value = ").findAll(m).count()
    assertEquals(writes, onMainWrites)
    assertTrue("Android 8 safe", m.contains("android.os.Handler(Looper.getMainLooper())") && !m.contains("androidAppContext.mainExecutor.execute"))
  }
  @Test fun buttonIconUsesSpeakerSafe() {
    val v = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt")
    assertEquals(2, Regex("val isSpeaker = currentDevice\\.value\\.isBuiltinSpeaker\\(\\)").findAll(v).count())
    assertFalse(v.contains("val isSpeaker = currentDevice.value?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER"))
  }
}
