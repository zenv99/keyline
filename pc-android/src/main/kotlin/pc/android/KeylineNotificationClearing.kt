package pc.android

/** Process-wide clearing hooks, installed by the Android app independently of the background service. */
object KeylineNotificationClearing {
  sealed class Event {
    data class PhoneThread(val lineId: String, val thread: String) : Event()
    data class PhoneCalls(val lineId: String) : Event()
    data class PhoneLine(val lineId: String) : Event()
    data class BridgeChat(val kindId: String, val chatId: String) : Event()
    data class BridgeKind(val kindId: String) : Event()
  }

  @Volatile var handler: ((Event) -> Boolean)? = null

  fun clear(event: Event): Boolean = runCatching { handler?.invoke(event) == true }.getOrDefault(false)
}
