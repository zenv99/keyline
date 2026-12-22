package chat.simplex.common.views.call

import android.content.Context
import android.media.*
import android.media.AudioManager.OnCommunicationDeviceChangedListener
import android.os.Build
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.runtime.*
import chat.simplex.common.platform.*
import dev.icerock.moko.resources.ImageResource
import chat.simplex.res.*
import dev.icerock.moko.resources.StringResource

interface CallAudioDeviceManagerInterface {
  val devices: State<List<AudioDeviceInfo>>
  val currentDevice: MutableState<AudioDeviceInfo?>
  fun start()
  fun stop()
  // AudioDeviceInfo.AudioDeviceType
  fun selectLastExternalDeviceOrDefault(speaker: Boolean, keepAnyExternal: Boolean)
  // AudioDeviceInfo.AudioDeviceType
  fun selectDevice(id: Int)

  // KeyLine 2.2.10: speaker button. Speaker -> earpiece (or the connected headset), anything else -> speaker.
  fun toggleSpeaker() {
    val devs = devices.value
    val targetType = speakerToggleTargetType(currentDevice.value?.type, devs.map { it.type }) ?: return
    // 2.2.11: some phones list the loudspeaker only as TYPE_BUILTIN_SPEAKER_SAFE
    val target = devs.lastOrNull { it.type == targetType } ?: devs.lastOrNull { normalizeSpeakerType(it.type) == targetType } ?: return
    selectDevice(target.id)
  }

  companion object {
    fun new(): CallAudioDeviceManagerInterface =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        PostSCallAudioDeviceManager()
      } else {
        PreSCallAudioDeviceManager()
      }
  }
}

/** Android 12+ TYPE_BUILTIN_SPEAKER_SAFE (value 24; constant kept literal so tests and older SDK stubs compile). */
const val TYPE_BUILTIN_SPEAKER_SAFE_COMPAT = 24

/** 2.2.11 (PC-162): TYPE_BUILTIN_SPEAKER_SAFE counts as the speaker. */
fun isSpeakerType(type: Int?): Boolean = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || type == TYPE_BUILTIN_SPEAKER_SAFE_COMPAT
fun normalizeSpeakerType(type: Int): Int = if (isSpeakerType(type)) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else type
fun AudioDeviceInfo?.isBuiltinSpeaker(): Boolean = isSpeakerType(this?.type)

private fun isInternalAudioType(type: Int) = type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE || isSpeakerType(type)

/** 2.2.11 (PC-162): Compose state is written on the main thread (select*() can run from a background coroutine). */
internal fun onMain(block: () -> Unit) {
  if (Looper.myLooper() == Looper.getMainLooper()) block()
  else mainHandler.post(block) // Handler, not Context.mainExecutor (API 28+): KeyLine still runs on Android 8
}
private val mainHandler by lazy { android.os.Handler(Looper.getMainLooper()) }

/**
 * Which AudioDeviceInfo type the speaker button must switch to, or null when there is nothing to switch to.
 * KeyLine 2.2.10: upstream only switched to the speaker when the current device was exactly the earpiece, so with no
 * current device (or a headset) the button did nothing.
 */
fun speakerToggleTargetType(currentType0: Int?, availableTypes0: List<Int>): Int? {
  val currentType = currentType0?.let(::normalizeSpeakerType)
  val availableTypes = availableTypes0.map(::normalizeSpeakerType)
  if (currentType != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
    return if (AudioDeviceInfo.TYPE_BUILTIN_SPEAKER in availableTypes) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else null
  }
  if (AudioDeviceInfo.TYPE_BUILTIN_EARPIECE in availableTypes) return AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
  return availableTypes.lastOrNull { !isInternalAudioType(it) }
}

@RequiresApi(Build.VERSION_CODES.S)
class PostSCallAudioDeviceManager: CallAudioDeviceManagerInterface {
  private val am = androidAppContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  override val devices: MutableState<List<AudioDeviceInfo>> = mutableStateOf(emptyList())
  override val currentDevice: MutableState<AudioDeviceInfo?> = mutableStateOf(null)

  private val audioCallback = object: AudioDeviceCallback() {
    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
      Log.d(TAG, "Added audio devices: ${addedDevices.map { it.type }}")
      super.onAudioDevicesAdded(addedDevices)
      val oldDevices = devices.value
      devices.value = am.availableCommunicationDevices
      Log.d(TAG, "Added audio devices2: ${devices.value.map { it.type }}")

      if (devices.value.size - oldDevices.size > 0) {
        selectLastExternalDeviceOrDefault(chatModel.activeCall.value?.hasVideo == true, false)
      }
    }

    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
      Log.d(TAG, "Removed audio devices: ${removedDevices.map { it.type }}")
      super.onAudioDevicesRemoved(removedDevices)
      devices.value = am.availableCommunicationDevices
    }
  }

  private val listener: OnCommunicationDeviceChangedListener = OnCommunicationDeviceChangedListener { device ->
    val list = am.availableCommunicationDevices
    val comm = device ?: am.communicationDevice // null on devices without FEATURE_TELEPHONY
    onMain { devices.value = list; currentDevice.value = comm }
  }

  override fun start() {
    am.mode = AudioManager.MODE_IN_COMMUNICATION
    val list = am.availableCommunicationDevices
    val comm = am.communicationDevice
    onMain { devices.value = list; currentDevice.value = comm }
    am.registerAudioDeviceCallback(audioCallback, null)
    // 2.2.11: main executor, so a route change recomposes the speaker button
    am.addOnCommunicationDeviceChangedListener(androidAppContext.mainExecutor, listener)
  }

  override fun stop() {
    try {
      am.unregisterAudioDeviceCallback(audioCallback)
      am.removeOnCommunicationDeviceChangedListener(listener)
    } catch (e: Exception) {
      Log.e(TAG, e.stackTraceToString())
    }
  }

  override fun selectLastExternalDeviceOrDefault(speaker: Boolean, keepAnyExternal: Boolean) {
    Log.d(TAG, "selectLastExternalDeviceOrDefault: set audio mode, speaker enabled: $speaker")
    val commDevice = am.communicationDevice
    if (keepAnyExternal && commDevice != null && !isInternalAudioType(commDevice.type)) {
      // some external device selected already, no need to change it
      return
    }

    val preferredInternalDevice = if (speaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
    val externalDevice = devices.value.lastOrNull { !isInternalAudioType(it.type) }
    // External device already selected
    if (externalDevice != null && externalDevice.type == am.communicationDevice?.type) {
      return
    }
    if (externalDevice != null) {
      selectDevice(externalDevice.id)
    } else if (am.communicationDevice?.type?.let(::normalizeSpeakerType) != preferredInternalDevice) {
      (am.availableCommunicationDevices.firstOrNull { it.type == preferredInternalDevice }
        ?: am.availableCommunicationDevices.firstOrNull { normalizeSpeakerType(it.type) == preferredInternalDevice })?.let {
        selectDevice(it.id)
      }
    }
  }

  override fun selectDevice(id: Int) {
    val device = devices.value.lastOrNull { it.id == id } ?: am.availableCommunicationDevices.lastOrNull { it.id == id } ?: return
    // 2.2.11 (PC-162): currentDevice is always updated, on the main thread. Before, an already-active device or a
    // background-thread write left the button on the old icon, so the next tap did nothing.
    if (am.communicationDevice?.id == id) { onMain { currentDevice.value = device }; return }
    // show the new route at once; the change listener corrects it if the system disagrees
    if (am.setCommunicationDevice(device)) onMain { currentDevice.value = device }
  }
}

class PreSCallAudioDeviceManager: CallAudioDeviceManagerInterface {
  private val am = androidAppContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  override val devices: MutableState<List<AudioDeviceInfo>> = mutableStateOf(emptyList())
  override val currentDevice: MutableState<AudioDeviceInfo?> = mutableStateOf(null)

  private val audioCallback = object: AudioDeviceCallback() {
    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
      Log.d(TAG, "Added audio devices: ${addedDevices.map { it.type }}")
      super.onAudioDevicesAdded(addedDevices)
      devices.value = readOutputs() // 2.2.33
      selectLastExternalDeviceOrDefault(chatModel.activeCall.value?.hasVideo == true, false)
    }

    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
      Log.d(TAG, "Removed audio devices: ${removedDevices.map { it.type }}")
      super.onAudioDevicesRemoved(removedDevices)
      devices.value = readOutputs() // 2.2.33
      selectLastExternalDeviceOrDefault(chatModel.activeCall.value?.hasVideo == true, true)
    }
  }

  // 2.2.33: the outputs as last read. devices (Compose state) is written on the main thread, so background callers
  // (selectLastExternalDeviceOrDefault runs from withBGApi) read this copy instead of a not-yet-applied state.
  @Volatile private var cachedOutputs: List<AudioDeviceInfo> = emptyList()

  private fun readOutputs(): List<AudioDeviceInfo> =
    am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.hasSupportedType() }.excludeSameType().excludeEarpieceIfWired()
      .also { cachedOutputs = it }

  private fun publishOutputs() {
    val list = readOutputs()
    onMain { devices.value = list }
  }

  override fun start() {
    am.mode = AudioManager.MODE_IN_COMMUNICATION
    am.registerAudioDeviceCallback(audioCallback, null)
    // 2.2.33 (Android 8-11): read the outputs now, so the list and current route never depend on a later device change.
    // If the list was empty, the speaker button found nothing to switch to and did nothing.
    publishOutputs()
    selectLastExternalDeviceOrDefault(chatModel.activeCall.value?.hasVideo == true, true)
    if (currentDevice.value == null) {
      val list = cachedOutputs
      val guess = if (am.isBluetoothScoOn) list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        else if (am.isSpeakerphoneOn) list.firstOrNull { isSpeakerType(it.type) }
        else list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE } ?: list.firstOrNull { !isInternalAudioType(it.type) }
      if (guess != null) onMain { if (currentDevice.value == null) currentDevice.value = guess }
    }
  }

  override fun stop() {
    am.unregisterAudioDeviceCallback(audioCallback)
    am.stopBluetoothSco()
  }

  override fun selectLastExternalDeviceOrDefault(speaker: Boolean, keepAnyExternal: Boolean) {
    Log.d(TAG, "selectLastExternalDeviceOrDefault: set audio mode, speaker enabled: $speaker")
    val preferredInternalDevice = if (speaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
    val outputs = cachedOutputs.ifEmpty { readOutputs() } // 2.2.33: never an empty list just because the state write is pending
    val externalDevice = outputs.lastOrNull { it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE && it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    if (externalDevice != null) {
      selectDevice(externalDevice.id)
    } else {
      am.stopBluetoothSco()
      am.isWiredHeadsetOn = false
      am.isSpeakerphoneOn = preferredInternalDevice == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
      am.isBluetoothScoOn = false
      val newCurrentDevice = outputs.firstOrNull { it.type == preferredInternalDevice }
      adaptToCurrentlyActiveDevice(newCurrentDevice)
    }
  }

  override fun selectDevice(id: Int) {
    val device = devices.value.lastOrNull { it.id == id } ?: cachedOutputs.lastOrNull { it.id == id } // 2.2.33
    val isExternalDevice = device != null && device.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE && device.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    if (isExternalDevice) {
      am.isSpeakerphoneOn = false
      if (device?.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || device?.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) {
        am.isWiredHeadsetOn = true
        am.stopBluetoothSco()
        am.isBluetoothScoOn = false
      } else {
        am.isWiredHeadsetOn = false
        am.startBluetoothSco()
        am.isBluetoothScoOn = true
      }
      adaptToCurrentlyActiveDevice(device)
    } else {
      am.stopBluetoothSco()
      am.isWiredHeadsetOn = false
      am.isSpeakerphoneOn = device?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
      am.isBluetoothScoOn = false
      adaptToCurrentlyActiveDevice(device)
    }
  }

  private fun adaptToCurrentlyActiveDevice(newCurrentDevice: AudioDeviceInfo?) {
    onMain { currentDevice.value = newCurrentDevice }
  }

  private fun AudioDeviceInfo.hasSupportedType(): Boolean = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> true
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> true

    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> true
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> true
    else -> false
  }

  private fun List<AudioDeviceInfo>.excludeSameType(): List<AudioDeviceInfo> =
    groupBy { it.type }.flatMap { devices -> listOf(devices.value.minByOrNull { it.id }!!) }

  // Earpiece will not work if there is a wired connection
  private fun List<AudioDeviceInfo>.excludeEarpieceIfWired(): List<AudioDeviceInfo> =
    if (any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES })
      filter { it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
    else this
}

val AudioDeviceInfo.icon: ImageResource
  get() = when (this.type) {
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> MR.images.ic_volume_down
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER_SAFE_COMPAT -> MR.images.ic_volume_up

    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER -> MR.images.ic_bluetooth

    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> MR.images.ic_headphones

    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> MR.images.ic_usb
    else -> MR.images.ic_brand_awareness_filled
  }

val AudioDeviceInfo.name: StringResource?
  get() = when (this.type) {
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> MR.strings.audio_device_earpiece
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER_SAFE_COMPAT -> MR.strings.audio_device_speaker

    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      // Use product name instead
      null
    } else {
      MR.strings.audio_device_bluetooth
    }

    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> MR.strings.audio_device_wired_headphones

    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> null // Use product name instead
    else -> null // Use product name instead
  }
