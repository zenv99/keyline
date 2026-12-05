package chat.simplex.common

import chat.simplex.common.model.UserOperatorServers

/**
 * KeyLine 2.2.10: the Network & servers row named "Preset relays" (and Flux) must keep the
 * user's On/Off choice. SOCKS is written as soon as it is toggled; operator enabled was only
 * held in memory until a separate Save, so a back press, restart, network change, or the
 * background XFTP-fastest refresh could show the operator as On again. These helpers apply the
 * toggle, and put any enabled flags back if a background writer would have changed them.
 * No cryptography changes. Chats, contacts and keys are not touched.
 */
object KeylineOperatorPersist {
  /** Copy of [servers] with only that operator's enabled flag changed. */
  fun withOperatorEnabled(servers: List<UserOperatorServers>, operatorIndex: Int, enabled: Boolean): List<UserOperatorServers> {
    if (operatorIndex !in servers.indices) return servers
    val cur = servers[operatorIndex]
    val op = cur.operator ?: return servers
    if (op.enabled == enabled) return servers
    return servers.toMutableList().apply {
      this[operatorIndex] = cur.copy(operator = op.copy(enabled = enabled))
    }
  }

  /** True when no operator On/Off flag differs (ids in [after] missing from [before] are ignored). */
  fun operatorEnabledUnchanged(before: List<UserOperatorServers>, after: List<UserOperatorServers>): Boolean {
    val prev = before.mapNotNull { it.operator }.associate { it.operatorId to it.enabled }
    return after.mapNotNull { it.operator }.all { op -> prev[op.operatorId]?.let { it == op.enabled } ?: true }
  }

  /**
   * Put each operator's enabled flag back to what [before] had. Used by background writers
   * (XFTP-fastest refresh, etc.) so they cannot switch Preset relays (or Flux) back on.
   */
  fun restoreOperatorEnabled(before: List<UserOperatorServers>, after: List<UserOperatorServers>): List<UserOperatorServers> {
    if (operatorEnabledUnchanged(before, after)) return after
    val prev = before.mapNotNull { it.operator }.associate { it.operatorId to it.enabled }
    return after.map { row ->
      val op = row.operator ?: return@map row
      val want = prev[op.operatorId] ?: return@map row
      if (op.enabled == want) row else row.copy(operator = op.copy(enabled = want))
    }
  }
}
