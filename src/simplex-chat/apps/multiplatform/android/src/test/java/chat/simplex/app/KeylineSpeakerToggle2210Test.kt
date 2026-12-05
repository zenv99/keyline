package chat.simplex.app

import android.media.AudioDeviceInfo
import chat.simplex.common.views.call.speakerToggleTargetType
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.10: the call speaker button always showed the struck-through "sound muted" icon (it followed the peer's
 * inferred mic state, not the audio route) and did nothing unless the current device was exactly the earpiece.
 */
class KeylineSpeakerToggle2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val EAR = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
  private val SPK = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
  private val BT = AudioDeviceInfo.TYPE_BLUETOOTH_SCO

  @Test fun earpieceToSpeaker() = assertEquals(SPK, speakerToggleTargetType(EAR, listOf(EAR, SPK)))
  @Test fun speakerToEarpiece() = assertEquals(EAR, speakerToggleTargetType(SPK, listOf(EAR, SPK)))
  @Test fun unknownCurrentGoesToSpeaker() = assertEquals(SPK, speakerToggleTargetType(null, listOf(EAR, SPK)))
  @Test fun headsetCurrentGoesToSpeaker() = assertEquals(SPK, speakerToggleTargetType(BT, listOf(EAR, SPK, BT)))
  @Test fun speakerWithHeadsetNoEarpieceGoesToHeadset() = assertEquals(BT, speakerToggleTargetType(SPK, listOf(SPK, BT)))
  @Test fun nothingToSwitchTo() {
    assertNull(speakerToggleTargetType(SPK, listOf(SPK)))
    assertNull(speakerToggleTargetType(EAR, listOf(EAR)))
    assertNull(speakerToggleTargetType(null, emptyList()))
  }

  @Test fun iconNotDrivenByPeerMic() {
    val v = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt")
    assertEquals(2, Regex("ToggleSoundButton\\(enabled, isSpeaker, false, toggleSound").findAll(v).count())
    assertFalse(v.contains("ToggleSoundButton(enabled, isSpeaker, !call.peerMediaSources.mic"))
    assertFalse(v.contains("if (call.peerMediaSources.mic) it.icon else MR.images.ic_volume_off"))
    assertTrue(v.contains("toggleSound = { callAudioDeviceManager.toggleSpeaker() }"))
  }
}
