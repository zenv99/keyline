package chat.simplex.app

/** Installing this does not initialize NtfManager; the first clearing event does. */
object KeylineNotificationHooks {
  fun install() {
    pc.android.KeylineNotificationClearing.handler = { e ->
      when (e) {
        is pc.android.KeylineNotificationClearing.Event.PhoneThread -> chat.simplex.app.model.NtfManager.cancelJmpText(e.lineId, e.thread)
        is pc.android.KeylineNotificationClearing.Event.PhoneCalls -> chat.simplex.app.model.NtfManager.cancelJmpMissedCalls(e.lineId)
        is pc.android.KeylineNotificationClearing.Event.PhoneLine -> chat.simplex.app.model.NtfManager.cancelJmpLine(e.lineId)
        is pc.android.KeylineNotificationClearing.Event.BridgeChat -> chat.simplex.app.model.NtfManager.cancelBridgeText(e.kindId, e.chatId)
        is pc.android.KeylineNotificationClearing.Event.BridgeKind -> chat.simplex.app.model.NtfManager.cancelBridgeKind(e.kindId)
      }
      true
    }
  }
}
